package com.rdp.expenser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.time.Instant
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val DEVICE_OWNER = "device"
internal const val PROFILE_ID = "profile"
internal fun json(vararg entries: Pair<String, Any?>) = JSONObject().apply {
    for ((key, value) in entries) put(key, value ?: JSONObject.NULL)
}
internal fun JSONObject.copy() = JSONObject(toString())
internal fun JSONObject.text(key: String) = optString(key, "").takeUnless { isNull(key) }.orEmpty()
internal fun JSONObject.number(key: String) = optDouble(key, 0.0)
internal fun JSONArray?.objects() = if (this == null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONArray?.strings() = if (this == null) emptyList() else
    (0 until length()).map { getString(it) }

internal data class Edit(
    val seq: Long,
    val table: String,
    val id: String,
    val verb: String,
    val body: JSONObject
)

internal class LocalData(context: Context) : SQLiteOpenHelper(context, "expenser.db", null, 2) {
    val revision = MutableStateFlow(0L)
    @Volatile var transactionRevision = 0L
        private set

    private val cacheLock = Any()
    private val bucketVersions = HashMap<Pair<String, String>, Long>()
    private val rowCache = HashMap<Triple<String, String, String>, String>() // "" = absent sentinel
    private val bucketCache = HashMap<Pair<String, String>, LinkedHashMap<String, String>>()
    @Volatile private var editsVersion = 0L
    private val editsCache = HashMap<String, Pair<Long, List<Edit>>>()

    private class TxMutations {
        val written = HashMap<Triple<String, String, String>, String>()
        val erased = HashSet<Triple<String, String, String>>()
        val touchedBuckets = HashSet<Pair<String, String>>()
        var editsChanged = false
        var transactionsChanged = false
    }

    private val activeTx = ThreadLocal<TxMutations?>()

    private fun bucketVersionLocked(owner: String, bucket: String): Long =
        bucketVersions[owner to bucket] ?: 0L

    private fun recordWrite(owner: String, bucket: String, id: String, serialized: String) {
        val tx = activeTx.get() ?: return
        val key = Triple(owner, bucket, id)
        val bucketKey = owner to bucket
        tx.erased.remove(key)
        tx.written[key] = serialized
        tx.touchedBuckets.add(bucketKey)
        if (bucket == "transactions") tx.transactionsChanged = true
    }

    private fun recordErase(owner: String, bucket: String, id: String) {
        val tx = activeTx.get() ?: return
        val key = Triple(owner, bucket, id)
        val bucketKey = owner to bucket
        tx.written.remove(key)
        tx.erased.add(key)
        tx.touchedBuckets.add(bucketKey)
        if (bucket == "transactions") tx.transactionsChanged = true
    }

    private fun applyMutations(tx: TxMutations) = synchronized(cacheLock) {
        for (bucketKey in tx.touchedBuckets) {
            bucketVersions[bucketKey] = (bucketVersions[bucketKey] ?: 0L) + 1L
            if (bucketKey.second != "sms") {
                val cached = bucketCache[bucketKey]
                if (cached != null) {
                    for (key in tx.erased) if (key.first == bucketKey.first && key.second == bucketKey.second) cached.remove(key.third)
                    for ((key, raw) in tx.written) if (key.first == bucketKey.first && key.second == bucketKey.second) {
                        cached.remove(key.third)
                        cached[key.third] = raw
                    }
                }
            }
        }
        for (key in tx.erased) if (key.second != "sms") rowCache[key] = ""
        for ((key, raw) in tx.written) if (key.second != "sms") rowCache[key] = raw
        if (tx.editsChanged) {
            editsVersion++
            editsCache.clear()
        }
        if (tx.transactionsChanged) transactionRevision++
    }

    init {
        setWriteAheadLoggingEnabled(true)
    }
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("expenser-local-v1", null) as? SecretKey)
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder("expenser-local-v1",
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE records (owner TEXT, bucket TEXT, id TEXT, payload BLOB NOT NULL, PRIMARY KEY(owner,bucket,id))")
        db.execSQL("CREATE TABLE edits (seq INTEGER PRIMARY KEY AUTOINCREMENT, owner TEXT, bucket TEXT, id TEXT, verb TEXT, payload BLOB NOT NULL)")
        db.execSQL("CREATE INDEX edits_owner ON edits(owner,seq)")
        createEditIndex(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createEditIndex(db)
    }

    private fun createEditIndex(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX edits_owner_bucket_id ON edits(owner,bucket,id)")
    }

    private fun seal(record: JSONObject, scope: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD(scope.toByteArray())
        }
        return cipher.iv + cipher.doFinal(record.toString().toByteArray())
    }

    private fun unseal(bytes: ByteArray, scope: String): JSONObject {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            updateAAD(scope.toByteArray())
        }
        return JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
    }

    private fun write(db: SQLiteDatabase, owner: String, bucket: String, id: String, value: JSONObject) {
        val serialized = value.toString()
        db.insertWithOnConflict("records", null, ContentValues().apply {
            put("owner", owner)
            put("bucket", bucket)
            put("id", id)
            put("payload", seal(serialized, "$owner/$bucket/$id"))
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        recordWrite(owner, bucket, id, serialized)
    }

    private fun seal(serialized: String, scope: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD(scope.toByteArray())
        }
        return cipher.iv + cipher.doFinal(serialized.toByteArray())
    }

    private fun unsealText(bytes: ByteArray, scope: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            updateAAD(scope.toByteArray())
        }
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }

    private fun erase(db: SQLiteDatabase, owner: String, bucket: String, id: String) {
        db.delete("records", "owner=? AND bucket=? AND id=?", arrayOf(owner, bucket, id))
        recordErase(owner, bucket, id)
    }

    private fun loadBucketRaw(owner: String, bucket: String): LinkedHashMap<String, String> {
        val bucketKey = owner to bucket
        val versionBefore = synchronized(cacheLock) {
            if (bucket != "sms") bucketCache[bucketKey]?.let { return LinkedHashMap(it) }
            bucketVersionLocked(owner, bucket)
        }
        val rows = LinkedHashMap<String, String>()
        readableDatabase.query("records", arrayOf("id", "payload"), "owner=? AND bucket=?",
            arrayOf(owner, bucket), null, null, "rowid").use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                rows[id] = unsealText(cursor.getBlob(1), "$owner/$bucket/$id")
            }
        }
        if (bucket != "sms" && activeTx.get() == null) synchronized(cacheLock) {
            if (bucketVersionLocked(owner, bucket) == versionBefore) {
                bucketCache[bucketKey] = LinkedHashMap(rows)
                for ((id, raw) in rows) rowCache[Triple(owner, bucket, id)] = raw
            }
        }
        return rows
    }

    fun list(owner: String, bucket: String): List<JSONObject> =
        loadBucketRaw(owner, bucket).values.map(::JSONObject)

    fun idSet(owner: String, bucket: String): Set<String> {
        if (bucket != "sms") synchronized(cacheLock) {
            bucketCache[owner to bucket]?.let { return HashSet(it.keys) }
        }
        return readableDatabase.query("records", arrayOf("id"), "owner=? AND bucket=?",
            arrayOf(owner, bucket), null, null, null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
    }

    fun get(owner: String, bucket: String, id: String): JSONObject? {
        val key = Triple(owner, bucket, id)
        val versionBefore = synchronized(cacheLock) {
            if (bucket != "sms") {
                val cached = rowCache[key]
                if (cached != null) return if (cached.isEmpty()) null else JSONObject(cached)
            }
            bucketVersionLocked(owner, bucket)
        }
        val raw = readableDatabase.query("records", arrayOf("payload"), "owner=? AND bucket=? AND id=?",
            arrayOf(owner, bucket, id), null, null, null).use {
            if (it.moveToFirst()) unsealText(it.getBlob(0), "$owner/$bucket/$id") else null
        }
        if (bucket != "sms" && activeTx.get() == null) synchronized(cacheLock) {
            if (bucketVersionLocked(owner, bucket) == versionBefore) {
                rowCache[key] = raw.orEmpty()
            }
        }
        return raw?.let(::JSONObject)
    }

    fun put(owner: String, bucket: String, id: String, value: JSONObject) = transaction {
        write(it, owner, bucket, id, value)
    }

    fun remove(owner: String, bucket: String, id: String) = transaction {
        erase(it, owner, bucket, id)
    }

    // Keep completed IDs in the original bucket. UI counts and workers only touch live envelopes.
    fun pendingSms(owner: String) = count(owner, "sms_pending")
    fun reviewCount(owner: String) = count(owner, "reviews")

    private fun count(owner: String, bucket: String): Int {
        if (bucket != "sms") synchronized(cacheLock) {
            bucketCache[owner to bucket]?.let { return it.size }
        }
        return readableDatabase.rawQuery(
            "SELECT count(*) FROM records WHERE owner=? AND bucket=?", arrayOf(owner, bucket)
        ).use { it.moveToFirst(); it.getInt(0) }
    }

    fun prepareSms(owner: String) {
        if (get(owner, "settings", "sms-queue-v3") != null) return
        transactionIfChanged { db ->
            if (get(owner, "settings", "sms-queue-v3") != null) return@transactionIfChanged false
            val migrateQueue = get(owner, "settings", "sms-queue-v2") == null
            val legacy = if (migrateQueue) list(owner, "sms") else emptyList()
            for (row in legacy) {
                if (row.optBoolean("done")) continue
                val id = row.getString("_id")
                write(db, owner, "sms_pending", id, row)
                erase(db, owner, "sms", id)
            }
            for (row in list(owner, "reviews")) {
                val id = row.getString("_id")
                val text = row.text("message")
                val envelope = row.optJSONObject("envelope")
                if (FinancialSmsCandidateDetector.isPromotion(text)) {
                    erase(db, owner, "reviews", id)
                } else if (envelope != null && FinancialSmsCandidateDetector.hasUpdatedParser(text)) {
                    write(db, owner, "sms_pending", id, envelope.put("_id", id))
                }
            }
            write(db, owner, "settings", "sms-queue-v3", json("ready" to true))
            true
        }
    }

    data class Captured(val added: Int, val retried: Int) {
        val queued get() = added + retried
    }

    fun capture(owner: String, messages: List<JSONObject>, retryUnparsed: Boolean = false): Captured {
        var count = 0
        var retried = 0
        transactionIfChanged { db ->
            for (envelope in messages) {
                val id = envelope.getString("_id")
                val known = db.rawQuery(
                    "SELECT bucket FROM records WHERE owner=? AND bucket IN ('sms','sms_pending') AND id=?",
                    arrayOf(owner, id)
                ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
                if ("sms_pending" in known) continue
                if ("sms" in known) {
                    // Never resurrect a completed, manually converted or dismissed message.
                    if (!retryUnparsed) continue
                    val review = get(owner, "reviews", id) ?: continue
                    if (!review.has("envelope") || review.text("eventType").isNotBlank()) continue
                    retried++
                } else count++
                write(db, owner, "sms_pending", id, envelope)
            }
            count + retried > 0
        }
        return Captured(count, retried)
    }

    @Volatile var smsRevision = 0L
        private set

    fun finishSms(owner: String, id: String, review: JSONObject?, transaction: JSONObject?, notify: Boolean) =
        transaction { db ->
            if (get(owner, "sms_pending", id) == null) return@transaction
            erase(db, owner, "sms_pending", id)
            if (review != null) write(db, owner, "reviews", id, review.put("_id", id))
            else erase(db, owner, "reviews", id)
            if (transaction != null) {
                val transactionId = transaction.getString("_id")
                val current = get(owner, "transactions", transactionId)
                if (!hasPendingEdit(db, owner, "transactions", transactionId)) {
                    write(db, owner, "transactions", transactionId, transaction)
                    smsRevision++
                }
                if (notify && transaction.text("reviewStatus") == "needs_category" &&
                    current?.text("reviewStatus") != "active" &&
                    get(owner, "notified", transactionId) == null) {
                    write(db, owner, "notifications", transactionId, transaction)
                }
            }
            write(db, owner, "sms", id, json("_id" to id, "done" to true))
        }

    fun retryMessage(owner: String, id: String) = transaction { db ->
        val review = get(owner, "reviews", id) ?: return@transaction
        val message = review.optJSONObject("envelope") ?: return@transaction
        write(db, owner, "sms_pending", id, message.put("_id", id))
    }

    fun markNotified(owner: String, id: String) = transaction { db ->
        erase(db, owner, "notifications", id)
        write(db, owner, "notified", id, JSONObject())
    }

    fun remoteId(owner: String, bucket: String, id: String): String =
        get(owner, "ids", "$bucket/$id")?.text("remote") ?: id

    fun edit(owner: String, bucket: String, id: String, verb: String, body: JSONObject, optimistic: JSONObject?,
        reviewId: String? = null) =
        transaction { db ->
            if (optimistic == null) erase(db, owner, bucket, id)
            else write(db, owner, bucket, id, optimistic.copy().put("_id", id))
            if (reviewId != null) erase(db, owner, "reviews", reviewId)
            if (owner == DEVICE_OWNER) return@transaction
            queue(db, owner, bucket, id, verb, body)
        }

    private fun queue(db: SQLiteDatabase, owner: String, bucket: String, id: String, verb: String, body: JSONObject) {
        db.insertOrThrow("edits", null, ContentValues().apply {
            put("owner", owner)
            put("bucket", bucket)
            put("id", id)
            put("verb", verb)
            put("payload", seal(body.toString(), "$owner/$bucket/$id/$verb"))
        })
        activeTx.get()?.editsChanged = true
    }

    fun importLegacy(owner: String, session: JSONObject, records: Map<String, List<JSONObject>>, edits: List<Edit>) =
        transaction { db ->
            if (get("app", "settings", "lite-migrated") != null || get("app", "settings", "session") != null) return@transaction
            for ((bucket, rows) in records) {
                for (value in rows) {
                    val id = value.text("_id")
                    if (id.isNotEmpty()) write(db, owner, bucket, id, value)
                }
            }
            for (edit in edits) {
                queue(db, owner, edit.table, edit.id, edit.verb, edit.body)
                if (edit.verb == "DELETE") erase(db, owner, edit.table, edit.id)
            }
            write(db, "app", "settings", "session", session)
            write(db, "app", "settings", "lite-migrated", JSONObject())
        }

    fun importLegacyDevice(records: Map<String, List<JSONObject>>, theme: String?, hidden: Boolean) =
        transactionIfChanged { db ->
            if (get(DEVICE_OWNER, "settings", "lite-local-migrated") != null || records.values.all { it.isEmpty() }) {
                return@transactionIfChanged false
            }
            for ((bucket, rows) in records) {
                for (row in rows) {
                    val id = row.text("_id")
                    if (id.isNotBlank() && get(DEVICE_OWNER, bucket, id) == null) write(db, DEVICE_OWNER, bucket, id, row)
                }
            }
            val defaults = mapOf(
                "start" to json("local" to true),
                "theme" to json("mode" to theme?.titleCase()),
                "privacy" to json("hidden" to hidden),
            )
            for ((key, value) in defaults) {
                if (get(DEVICE_OWNER, "settings", key) == null) write(db, DEVICE_OWNER, "settings", key, value)
            }
            write(db, DEVICE_OWNER, "settings", "lite-local-migrated", JSONObject())
            true
        }

    fun edits(owner: String, bucket: String? = null): List<Edit> {
        val versionBefore = synchronized(cacheLock) {
            val cached = editsCache[owner]
            if (cached != null && cached.first == editsVersion) {
                return if (bucket == null) cached.second else cached.second.filter { it.table == bucket }
            }
            editsVersion
        }
        val rows = readableDatabase.query(
            "edits", arrayOf("seq", "bucket", "id", "verb", "payload"), "owner=?",
            arrayOf(owner), null, null, "seq"
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val rowBucket = cursor.getString(1)
                    val id = cursor.getString(2)
                    val verb = cursor.getString(3)
                    add(Edit(cursor.getLong(0), rowBucket, id, verb, unseal(cursor.getBlob(4), "$owner/$rowBucket/$id/$verb")))
                }
            }
        }
        synchronized(cacheLock) {
            if (editsVersion == versionBefore) editsCache[owner] = versionBefore to rows
        }
        return if (bucket == null) rows else rows.filter { it.table == bucket }
    }

    private fun hasPendingEdit(db: SQLiteDatabase, owner: String, bucket: String, id: String): Boolean =
        db.rawQuery("SELECT 1 FROM edits WHERE owner=? AND bucket=? AND id=? LIMIT 1", arrayOf(owner, bucket, id))
            .use { it.moveToFirst() }

    fun acknowledge(owner: String, edit: Edit, row: JSONObject?) = transaction { db ->
        val remoteId = row?.text("_id").orEmpty()
        if (remoteId.isNotEmpty() && remoteId != edit.id && edit.table in listOf("transactions", "workflows", "categories")) {
            write(db, owner, "ids", "${edit.table}/${edit.id}", json(
                "bucket" to edit.table, "local" to edit.id, "remote" to remoteId))
        }
        db.delete("edits", "seq=? AND owner=?", arrayOf(edit.seq.toString(), owner))
        activeTx.get()?.editsChanged = true
        if (row != null && !hasPendingEdit(db, owner, edit.table, edit.id)) {
            val value = row.copy().put("_id", edit.id)
            if (edit.table == "transactions" && edit.body.text("exchangeExpenseId").isNotEmpty()) {
                value.put("exchangeExpenseId", edit.body.text("exchangeExpenseId"))
            }
            write(db, owner, edit.table, edit.id, value)
        }
    }

    fun replace(owner: String, bucket: String, rows: List<JSONObject>, beforePull: Long? = null) = transactionIfChanged { db ->
        // A paged snapshot started before a live import can omit the new transaction.
        if (beforePull != null && beforePull != smsRevision) return@transactionIfChanged false
        val localIds = db.query("edits", arrayOf("id"), "owner=? AND bucket=?", arrayOf(owner, bucket),
            null, null, null).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        val ids = list(owner, "ids").filter { it.text("bucket") == bucket }
            .associate { it.text("remote") to it.text("local") }
        val previous = list(owner, bucket).filter { it.text("_id") !in localIds }
        val incoming = rows.mapNotNull { row ->
            val remoteId = row.text("_id")
            val id = ids[remoteId] ?: remoteId
            if (id.isEmpty() || id in localIds) return@mapNotNull null
            val value = row.copy().put("_id", id)
            if (bucket == "transactions") {
                ids[value.text("exchangeExpenseId")]?.let { value.put("exchangeExpenseId", it) }
            }
            value
        }
        if (previous.size == incoming.size && previous.indices.all { previous[it].toString() == incoming[it].toString() }) {
            return@transactionIfChanged false
        }
        if (bucket == "transactions") {
            // Consumers sort the ledger by date, so changing one row need not rewrite the entire snapshot.
            val existing = previous.associateBy { it.text("_id") }
            val retained = incoming.associateBy { it.text("_id") }
            var changed = false
            for (id in existing.keys - retained.keys) {
                erase(db, owner, bucket, id)
                changed = true
            }
            for ((id, value) in retained) {
                if (existing[id]?.toString() == value.toString()) continue
                write(db, owner, bucket, id, value)
                changed = true
            }
            return@transactionIfChanged changed
        }
        previous.forEach { erase(db, owner, bucket, it.text("_id")) }
        incoming.forEach { write(db, owner, bucket, it.text("_id"), it) }
        true
    }

    private fun transaction(action: (SQLiteDatabase) -> Unit) = transactionIfChanged { db ->
        action(db)
        true
    }

    @Synchronized
    private fun transactionIfChanged(action: (SQLiteDatabase) -> Boolean) {
        val db = writableDatabase
        val tx = TxMutations()
        activeTx.set(tx)
        db.beginTransactionNonExclusive()
        val changed: Boolean
        var committed = false
        try {
            changed = action(db)
            db.setTransactionSuccessful()
            committed = true
        } finally {
            db.endTransaction()
            activeTx.remove()
        }
        if (committed) applyMutations(tx)
        if (changed) revision.value++
    }
}

internal fun nowIso(): String = Instant.now().toString()
internal fun requestId(): String = UUID.randomUUID().toString()
internal fun ByteArray.urlBase64(): String =
    Base64.encodeToString(this, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
