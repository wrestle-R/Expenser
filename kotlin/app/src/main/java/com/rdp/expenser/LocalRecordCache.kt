package com.rdp.expenser

internal data class CachedEdit(
    val seq: Long,
    val table: String,
    val id: String,
    val verb: String,
    val bodyJson: String,
)

internal class LocalRecordCache {
    private data class RecordKey(val owner: String, val bucket: String, val id: String) {
        val bucketKey: Pair<String, String> get() = owner to bucket
    }

    private class TxMutations {
        val written = LinkedHashMap<RecordKey, String>()
        val erased = HashSet<RecordKey>()
        val touchedBuckets = HashSet<Pair<String, String>>()
        var editsChanged = false
        var transactionsChanged = false
    }

    @Volatile var transactionRevision = 0L
        private set

    private val lock = Any()
    private val bucketVersions = HashMap<Pair<String, String>, Long>()
    // A full bucket supersedes any partial lookups for the same owner and bucket.
    private val partialRows = HashMap<Pair<String, String>, MutableMap<String, String?>>()
    private val bucketCache = HashMap<Pair<String, String>, LinkedHashMap<String, String>>()
    private var editsVersion = 0L
    private val editsCache = HashMap<Pair<String, String?>, List<CachedEdit>>()
    private val activeTx = ThreadLocal<TxMutations?>()

    fun isCacheable(owner: String, bucket: String): Boolean =
        bucket != "sms" && !(owner == "app" && bucket == "settings")

    private fun inTransaction(): Boolean = activeTx.get() != null

    fun beginTx() {
        check(activeTx.get() == null) { "Nested cache transaction is unsupported" }
        activeTx.set(TxMutations())
    }

    fun endTx(commit: Boolean, finish: () -> Unit) {
        val tx = checkNotNull(activeTx.get())
        try {
            if (commit) synchronized(lock) {
                finish()
                applyMutations(tx)
            } else finish()
        } finally {
            activeTx.remove()
        }
    }

    fun recordWrite(owner: String, bucket: String, id: String, serialized: String) {
        val tx = activeTx.get() ?: return
        if (!isCacheable(owner, bucket)) return
        val key = RecordKey(owner, bucket, id)
        tx.erased.remove(key)
        // Re-inserting preserves SQLite INSERT OR REPLACE rowid ordering.
        tx.written.remove(key)
        tx.written[key] = serialized
        tx.touchedBuckets.add(key.bucketKey)
        if (bucket == "transactions") tx.transactionsChanged = true
    }

    fun recordErase(owner: String, bucket: String, id: String) {
        val tx = activeTx.get() ?: return
        if (!isCacheable(owner, bucket)) return
        val key = RecordKey(owner, bucket, id)
        tx.written.remove(key)
        tx.erased.add(key)
        tx.touchedBuckets.add(key.bucketKey)
        if (bucket == "transactions") tx.transactionsChanged = true
    }

    fun recordEditsChanged() {
        activeTx.get()?.editsChanged = true
    }

    private fun applyMutations(tx: TxMutations) {
        for (bucketKey in tx.touchedBuckets) {
            bucketVersions[bucketKey] = (bucketVersions[bucketKey] ?: 0L) + 1L
        }
        for (key in tx.erased) {
            val bucket = key.bucketKey
            val rows = bucketCache[bucket]
            if (rows != null) rows.remove(key.id)
            else partialRows.getOrPut(bucket) { HashMap() }[key.id] = null
        }
        for ((key, raw) in tx.written) {
            val bucket = key.bucketKey
            val rows = bucketCache[bucket]
            if (rows != null) {
                rows.remove(key.id)
                rows[key.id] = raw
            } else partialRows.getOrPut(bucket) { HashMap() }[key.id] = raw
        }
        if (tx.editsChanged) {
            editsVersion++
            editsCache.clear()
        }
        if (tx.transactionsChanged) transactionRevision++
    }

    fun getRow(owner: String, bucket: String, id: String, load: () -> String?): String? {
        if (inTransaction() || !isCacheable(owner, bucket)) return load()
        val bucketKey = owner to bucket
        val versionBefore = synchronized(lock) {
            bucketCache[bucketKey]?.let { return it[id] }
            partialRows[bucketKey]?.let { if (it.containsKey(id)) return it[id] }
            bucketVersions[bucketKey] ?: 0L
        }
        val raw = load()
        if (!inTransaction()) synchronized(lock) {
            if (bucketKey !in bucketCache && (bucketVersions[bucketKey] ?: 0L) == versionBefore) {
                partialRows.getOrPut(bucketKey) { HashMap() }[id] = raw
            }
        }
        return raw
    }

    fun getBucket(owner: String, bucket: String, load: () -> LinkedHashMap<String, String>): LinkedHashMap<String, String> {
        if (inTransaction() || !isCacheable(owner, bucket)) return load()
        val bucketKey = owner to bucket
        val versionBefore = synchronized(lock) {
            bucketCache[bucketKey]?.let { return LinkedHashMap(it) }
            bucketVersions[bucketKey] ?: 0L
        }
        val rows = load()
        if (!inTransaction()) synchronized(lock) {
            if ((bucketVersions[bucketKey] ?: 0L) == versionBefore) {
                bucketCache[bucketKey] = LinkedHashMap(rows)
                partialRows.remove(bucketKey)
            }
        }
        return rows
    }

    fun <T> mapBucket(
        owner: String,
        bucket: String,
        load: () -> LinkedHashMap<String, String>,
        mapRow: (String) -> T,
    ): List<T> {
        if (inTransaction() || !isCacheable(owner, bucket)) return load().values.map(mapRow)
        val bucketKey = owner to bucket
        var cachedValues: List<String>? = null
        var versionBefore = 0L
        synchronized(lock) {
            val rows = bucketCache[bucketKey]
            if (rows != null) cachedValues = rows.values.toList()
            versionBefore = bucketVersions[bucketKey] ?: 0L
        }
        cachedValues?.let { return it.map(mapRow) }

        val rows = load()
        val result = rows.values.map(mapRow)
        if (!inTransaction()) synchronized(lock) {
            if ((bucketVersions[bucketKey] ?: 0L) == versionBefore) {
                bucketCache[bucketKey] = rows
                partialRows.remove(bucketKey)
            }
        }
        return result
    }

    fun getIdSet(owner: String, bucket: String, load: () -> Set<String>): Set<String> {
        if (!inTransaction() && isCacheable(owner, bucket)) synchronized(lock) {
            bucketCache[owner to bucket]?.let { return HashSet(it.keys) }
        }
        return load()
    }

    fun getCount(owner: String, bucket: String, load: () -> Int): Int {
        if (!inTransaction() && isCacheable(owner, bucket)) synchronized(lock) {
            bucketCache[owner to bucket]?.let { return it.size }
        }
        return load()
    }

    fun getEdits(owner: String, bucket: String? = null, load: () -> List<CachedEdit>): List<CachedEdit> {
        if (inTransaction()) return load()
        val key = owner to bucket
        val versionBefore = synchronized(lock) {
            editsCache[key]?.let { return it }
            editsVersion
        }
        val rows = load()
        if (!inTransaction()) synchronized(lock) {
            if (editsVersion == versionBefore) {
                editsCache[key] = rows.toList()
            }
        }
        return rows
    }
}
