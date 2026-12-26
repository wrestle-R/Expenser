package com.rdp.expenser

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Pure-JVM regression suite validating LocalRecordCache against SQLite rowid and tx semantics. */
class LocalRecordCacheTest {
    private class FakeSqliteDb {
        private data class Key(val owner: String, val bucket: String, val id: String)
        private data class Entry(val rowId: Long, val value: String)

        private var nextRowId = 1L
        private val table = HashMap<Key, Entry>()
        private val edits = ArrayList<CachedEdit>()
        private var nextSeq = 1L
        private var snapshotTable: HashMap<Key, Entry>? = null
        private var snapshotEdits: ArrayList<CachedEdit>? = null
        private var snapshotNextRowId = 1L
        private var snapshotNextSeq = 1L

        val cache = LocalRecordCache()
        var dbReads = 0

        fun begin() {
            snapshotTable = HashMap(table)
            snapshotEdits = ArrayList(edits)
            snapshotNextRowId = nextRowId
            snapshotNextSeq = nextSeq
        }

        fun commit() {
            snapshotTable = null
            snapshotEdits = null
        }

        fun rollback() {
            table.clear()
            table.putAll(snapshotTable!!)
            edits.clear()
            edits.addAll(snapshotEdits!!)
            nextRowId = snapshotNextRowId
            nextSeq = snapshotNextSeq
            snapshotTable = null
            snapshotEdits = null
        }

        inline fun <T> tx(block: () -> T): T {
            cache.beginTx()
            begin()
            var committed = false
            return try {
                val result = block()
                committed = true
                result
            } finally {
                cache.endTx(committed) { if (committed) commit() else rollback() }
            }
        }

        fun write(owner: String, bucket: String, id: String, value: String) {
            val key = Key(owner, bucket, id)
            // SQLite INSERT OR REPLACE on a composite TEXT PK deletes any existing row
            // and assigns a fresh monotonic rowid greater than all surviving rows.
            table.remove(key)
            table[key] = Entry(nextRowId++, value)
            cache.recordWrite(owner, bucket, id, value)
        }

        fun erase(owner: String, bucket: String, id: String) {
            table.remove(Key(owner, bucket, id))
            cache.recordErase(owner, bucket, id)
        }

        fun queueEdit(table: String, id: String, verb: String, bodyJson: String): CachedEdit {
            val edit = CachedEdit(nextSeq++, table, id, verb, bodyJson)
            edits.add(edit)
            cache.recordEditsChanged()
            return edit
        }

        fun ackEdit(seq: Long) {
            edits.removeAll { it.seq == seq }
            cache.recordEditsChanged()
        }

        fun rawList(owner: String, bucket: String): LinkedHashMap<String, String> {
            dbReads++
            val ordered = table.entries
                .filter { it.key.owner == owner && it.key.bucket == bucket }
                .sortedBy { it.value.rowId }
            val result = LinkedHashMap<String, String>()
            for ((key, entry) in ordered) result[key.id] = entry.value
            return result
        }

        fun get(owner: String, bucket: String, id: String): String? =
            cache.getRow(owner, bucket, id) {
                dbReads++
                table[Key(owner, bucket, id)]?.value
            }

        fun list(owner: String, bucket: String): List<String> =
            cache.mapBucket(owner, bucket, { rawList(owner, bucket) }) { it }

        fun idSet(owner: String, bucket: String): Set<String> =
            cache.getIdSet(owner, bucket) {
                dbReads++
                table.keys.filter { it.owner == owner && it.bucket == bucket }.mapTo(HashSet()) { it.id }
            }

        fun count(owner: String, bucket: String): Int =
            cache.getCount(owner, bucket) {
                dbReads++
                table.keys.count { it.owner == owner && it.bucket == bucket }
            }

        fun edits(bucket: String? = null): List<CachedEdit> =
            cache.getEdits("u1", bucket) {
                dbReads++
                if (bucket == null) edits.toList() else edits.filter { it.table == bucket }
            }

        fun ids(owner: String, bucket: String): List<String> =
            list(owner, bucket).map { it.substringAfter("\"_id\":\"").substringBefore('"') }
    }

    @Test
    fun multiRowWriteAndReplacePreserveSqliteRowIdOrder() {
        val db = FakeSqliteDb()
        db.tx {
            for (i in 0 until 20) db.write("u1", "workflows", "w$i", """{"_id":"w$i","n":$i}""")
        }
        // Warm bucket cache.
        val initialWarm = db.list("u1", "workflows")
        assertEquals(db.rawList("u1", "workflows").values.toList(), initialWarm)

        // Re-write earlier keys and interleave new + deleted keys in a single transaction.
        db.tx {
            db.write("u1", "workflows", "w0", """{"_id":"w0","n":100}""")
            db.write("u1", "workflows", "w5", """{"_id":"w5","n":105}""")
            db.erase("u1", "workflows", "w3")
            db.write("u1", "workflows", "w20", """{"_id":"w20","n":20}""")
            db.write("u1", "workflows", "w0", """{"_id":"w0","n":200}""")
            db.write("u1", "workflows", "w3", """{"_id":"w3","n":300}""")
        }
        val warmAfter = db.list("u1", "workflows")
        val coldAfter = db.rawList("u1", "workflows")
        assertEquals(coldAfter.values.toList(), warmAfter)
        assertEquals(
            listOf("w5", "w20", "w0", "w3"),
            warmAfter.takeLast(4).map { it.substringAfter("\"_id\":\"").substringBefore('"') }
        )

        assertEquals(coldAfter.values.toList(), db.list("u1", "workflows"))
    }

    @Test
    fun transactionInternalReadsBypassSharedCachesAndSeeOwnWrites() {
        val db = FakeSqliteDb()
        // Warm negative caches and empty bucket cache.
        assertNull(db.get(DEVICE_OWNER, "transactions", "dup-1"))
        assertTrue(db.list(DEVICE_OWNER, "transactions").isEmpty())
        assertEquals(0, db.count(DEVICE_OWNER, "transactions"))
        assertTrue(db.idSet(DEVICE_OWNER, "transactions").isEmpty())
        assertTrue(db.edits().isEmpty())

        // Mirror importLegacyDevice: duplicate IDs in one transaction must preserve the first write.
        val incoming = listOf(
            "dup-1" to """{"_id":"dup-1","v":"first"}""",
            "dup-1" to """{"_id":"dup-1","v":"second"}""",
            "unique-2" to """{"_id":"unique-2","v":"only"}""",
        )
        db.tx {
            for ((id, raw) in incoming) {
                if (db.get(DEVICE_OWNER, "transactions", id) == null) {
                    db.write(DEVICE_OWNER, "transactions", id, raw)
                }
            }
            assertEquals("""{"_id":"dup-1","v":"first"}""", db.get(DEVICE_OWNER, "transactions", "dup-1"))
            assertEquals(setOf("dup-1", "unique-2"), db.idSet(DEVICE_OWNER, "transactions"))
            assertEquals(2, db.count(DEVICE_OWNER, "transactions"))
            assertEquals(listOf("dup-1", "unique-2"), db.ids(DEVICE_OWNER, "transactions"))

            // Edits written inside tx must be visible inside tx without populating shared cache.
            db.queueEdit("transactions", "dup-1", "POST", """{"a":1}""")
            assertEquals(1, db.edits().size)
        }
        assertEquals("""{"_id":"dup-1","v":"first"}""", db.get(DEVICE_OWNER, "transactions", "dup-1"))
        assertEquals(listOf("dup-1", "unique-2"), db.ids(DEVICE_OWNER, "transactions"))
        assertEquals(1, db.edits().size)
    }

    @Test
    fun failedTransactionLeavesWarmCacheUntouchedAndDoesNotPolluteColdCache() {
        val db = FakeSqliteDb()
        db.tx {
            db.write("u1", "settings", "theme", """{"mode":"Light"}""")
            db.queueEdit("transactions", "t1", "POST", """{"amount":10}""")
        }
        // Warm caches.
        assertEquals("""{"mode":"Light"}""", db.get("u1", "settings", "theme"))
        assertEquals(1, db.list("u1", "settings").size)
        assertEquals(1, db.edits().size)
        val revBefore = db.cache.transactionRevision

        // Fail mid-transaction after reading and mutating records and edits.
        runCatching {
            db.tx {
                db.write("u1", "settings", "theme", """{"mode":"Dark"}""")
                db.write("u1", "settings", "cold-key", """{"v":1}""")
                db.write("u1", "transactions", "t2", """{"amount":99}""")
                db.queueEdit("transactions", "t2", "POST", """{"amount":99}""")
                assertEquals("""{"mode":"Dark"}""", db.get("u1", "settings", "theme"))
                assertEquals("""{"v":1}""", db.get("u1", "settings", "cold-key"))
                assertEquals(2, db.list("u1", "settings").size)
                assertEquals(2, db.edits().size)
                error("boom")
            }
        }

        // Warm and cold caches must reflect rolled-back SQLite state only.
        assertEquals("""{"mode":"Light"}""", db.get("u1", "settings", "theme"))
        assertNull(db.get("u1", "settings", "cold-key"))
        assertNull(db.get("u1", "transactions", "t2"))
        assertEquals(listOf("""{"mode":"Light"}"""), db.list("u1", "settings"))
        assertEquals(1, db.edits().size)
        assertEquals(revBefore, db.cache.transactionRevision)
    }

    @Test
    fun appSettingsSessionAndSmsNeverEnterSharedCaches() {
        val db = FakeSqliteDb()
        assertFalse(db.cache.isCacheable("app", "settings"))
        assertFalse(db.cache.isCacheable("u1", "sms"))
        assertTrue(db.cache.isCacheable("u1", "settings"))
        assertTrue(db.cache.isCacheable("app", "update"))

        db.tx {
            db.write("app", "settings", "session", """{"access_token":"secret","refresh_token":"rsecret"}""")
            db.write("u1", "sms", "sms-1", """{"_id":"sms-1","done":true}""")
            db.write("u1", "settings", "theme", """{"mode":"Dark"}""")
        }

        db.dbReads = 0
        db.get("app", "settings", "session")
        db.get("app", "settings", "session")
        assertEquals(2, db.dbReads)

        db.list("app", "settings")
        db.list("app", "settings")
        assertEquals(4, db.dbReads)

        db.get("u1", "sms", "sms-1")
        db.list("u1", "sms")
        db.get("u1", "sms", "sms-1")
        assertEquals(7, db.dbReads)

        // Regular per-user settings stay cached after warm-up.
        db.get("u1", "settings", "theme")
        val readsAfterWarm = db.dbReads
        db.get("u1", "settings", "theme")
        assertEquals(readsAfterWarm, db.dbReads)
    }

    @Test
    fun syncEditsInvalidateProperlyAndTransactionRevisionIgnoresNonTransactionBuckets() {
        val db = FakeSqliteDb()
        val startRev = db.cache.transactionRevision

        db.tx { db.write("u1", "settings", "privacy", """{"hidden":true}""") }
        assertEquals(startRev, db.cache.transactionRevision)

        lateinit var first: CachedEdit
        lateinit var second: CachedEdit
        db.tx {
            first = db.queueEdit("transactions", "t1", "POST", """{"amount":50}""")
            second = db.queueEdit("workflows", "w1", "PUT", """{"name":"Coffee"}""")
            db.write("u1", "transactions", "t1", """{"_id":"t1","amount":50}""")
        }
        assertEquals(startRev + 1, db.cache.transactionRevision)

        // Warm edits cache and verify reads reuse it.
        db.dbReads = 0
        assertEquals(listOf(first, second), db.edits())
        assertEquals(listOf(second), db.edits("workflows"))
        val readsAfterWarm = db.dbReads
        assertEquals(listOf(first, second), db.edits())
        assertEquals(readsAfterWarm, db.dbReads)

        // CachedEdit stores immutable String JSON so callers constructing JSONObject cannot alias cache state.
        assertEquals("""{"amount":50}""", db.edits().first().bodyJson)

        db.tx { db.ackEdit(first.seq) }
        assertEquals(listOf(second), db.edits())
        assertTrue(db.edits("transactions").isEmpty())
        assertTrue(db.dbReads > readsAfterWarm)
    }

    @Test
    fun databaseCommitFailureDoesNotPublishStagedCacheChanges() {
        val db = FakeSqliteDb()
        db.tx { db.write("u1", "settings", "theme", "old") }
        db.cache.beginTx()
        db.cache.recordWrite("u1", "settings", "theme", "new")
        val result = runCatching { db.cache.endTx(commit = true) { error("database commit failed") } }
        assertEquals("database commit failed", result.exceptionOrNull()?.message)
        assertEquals("old", db.get("u1", "settings", "theme"))
        db.tx { db.write("u1", "settings", "theme", "committed") }
        assertEquals("committed", db.get("u1", "settings", "theme"))
    }

    @Test
    fun staleRowLoadCannotOverwriteNewerCommit() {
        val db = FakeSqliteDb()
        var committed = false
        val loaded = db.cache.getRow("u1", "settings", "theme") {
            if (!committed) {
                committed = true
                db.tx { db.write("u1", "settings", "theme", """{"mode":"Dark"}""") }
            }
            """{"mode":"Stale"}"""
        }
        assertEquals("""{"mode":"Stale"}""", loaded)
        assertEquals("""{"mode":"Dark"}""", db.get("u1", "settings", "theme"))
    }

    @Test
    fun staleConcurrentBucketLoadCannotOverwriteNewerCommit() {
        val db = FakeSqliteDb()
        val loadStarted = java.util.concurrent.CountDownLatch(1)
        val releaseLoad = java.util.concurrent.CountDownLatch(1)
        val inFlightRead = FutureTask {
            db.cache.mapBucket("u1", "settings", {
                loadStarted.countDown()
                check(releaseLoad.await(5, TimeUnit.SECONDS))
                linkedMapOf("theme" to """{"mode":"Stale"}""")
            }) { it }
        }
        Thread(inFlightRead).start()
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS))
        db.tx { db.write("u1", "settings", "theme", """{"mode":"Dark"}""") }
        releaseLoad.countDown()
        assertEquals(listOf("""{"mode":"Stale"}"""), inFlightRead.get(5, TimeUnit.SECONDS))
        assertEquals("""{"mode":"Dark"}""", db.get("u1", "settings", "theme"))
    }

    @Test
    fun fullBucketAnswersMissingRowsAndTracksReplacementsWithoutMoreReads() {
        val db = FakeSqliteDb()
        assertNull(db.get("a", "transactions", "x"))
        db.tx {
            db.write("a", "transactions", "x", "one")
            db.write("b", "transactions", "x", "other owner")
        }
        assertEquals("one", db.get("a", "transactions", "x"))
        val snapshot = db.list("a", "transactions")
        val reads = db.dbReads
        assertNull(db.get("a", "transactions", "missing"))
        db.tx {
            db.erase("a", "transactions", "x")
            db.write("a", "transactions", "missing", "added")
        }
        assertNull(db.get("a", "transactions", "x"))
        assertEquals("added", db.get("a", "transactions", "missing"))
        assertEquals("other owner", db.get("b", "transactions", "x"))
        assertEquals(listOf("one"), snapshot)
        assertEquals(reads, db.dbReads)
    }

    @Test
    fun rowReadCannotRepublishPartialStateAfterBucketWasLoaded() {
        val cache = LocalRecordCache()
        cache.getRow("a", "transactions", "x") {
            cache.mapBucket("a", "transactions", { linkedMapOf("x" to "current") }) { it }
            "earlier"
        }
        assertEquals("current", cache.getRow("a", "transactions", "x") { error("unexpected read") })
    }

    @Test
    fun mappedBucketPreservesOrderAndDoesNotExposeCacheState() {
        val cache = LocalRecordCache()
        class MutableRow(var json: String)
        var loads = 0
        fun mapped() = cache.mapBucket("u1", "transactions", {
            loads++
            linkedMapOf("first" to """{"n":1}""", "second" to """{"n":2}""")
        }) { MutableRow(it) }

        val first = mapped()
        assertEquals(listOf("""{"n":1}""", """{"n":2}"""), first.map { it.json })
        first.first().json = """{"n":99}"""
        assertEquals(listOf("""{"n":1}""", """{"n":2}"""), mapped().map { it.json })
        assertEquals(1, loads)

        cache.beginTx()
        cache.recordWrite("u1", "transactions", "third", """{"n":3}""")
        cache.endTx(commit = true) {}
        assertEquals(listOf("""{"n":1}""", """{"n":2}""", """{"n":3}"""), mapped().map { it.json })
        assertEquals(listOf("""{"n":99}""", """{"n":2}"""), first.map { it.json })

        val beforeReplacement = mapped()
        cache.beginTx()
        cache.recordWrite("u1", "transactions", "first", """{"n":10}""")
        cache.recordErase("u1", "transactions", "second")
        cache.recordWrite("u1", "transactions", "second", """{"n":20}""")
        cache.endTx(commit = true) {}
        assertEquals(listOf("""{"n":3}""", """{"n":10}""", """{"n":20}"""), mapped().map { it.json })
        assertEquals(listOf("""{"n":1}""", """{"n":2}""", """{"n":3}"""), beforeReplacement.map { it.json })
        assertEquals(1, loads)
    }
}
