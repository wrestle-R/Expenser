package com.rdp.expenser

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal fun importLegacyStorage(app: ExpenserApp) {
    val stores = listOf("AsyncStorage" to "Storage", "RKStorage" to "catalystLocalStorage")
    val store = stores.firstOrNull { (file, _) -> app.getDatabasePath(file).isFile } ?: return
    val (file, table) = store
    SQLiteDatabase.openDatabase(app.getDatabasePath(file).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
        val project = BuildConfig.SUPABASE_URL.toHttpUrl().host.substringBefore('.')
        val sessionKey = "sb-$project-auth-token"
        fun removeMigratedToken() {
            old.execSQL("PRAGMA secure_delete=ON")
            old.delete(table, "key=?", arrayOf(sessionKey))
        }
        if (app.data.get("app", "settings", "lite-migrated") != null) {
            removeMigratedToken()
            return
        }
        if (app.remote.session() != null) return
        fun read(key: String): String? = old.query(table, arrayOf("value"), "key=?", arrayOf(key),
            null, null, null).use { if (it.moveToFirst()) it.getString(0) else null }

        fun objectAt(key: String): JSONObject? = read(key)?.takeUnless { it == "null" }?.let(::JSONObject)
        fun arrayAt(key: String): List<JSONObject> = when (val value = read(key)?.let { JSONTokener(it).nextValue() }) {
            is JSONArray -> value.objects()
            is JSONObject -> {
                val parts = value.optInt("parts", -1)
                require(value.optInt("version") == 3 && parts in 0..10000)
                (0 until parts).flatMap { JSONArray(requireNotNull(read("$key:part:$it"))).objects() }
                    .also { require(it.size == value.optInt("count")) }
            }
            else -> emptyList()
        }
        val profile = objectAt("@expenser_profile")
        val oldImport = app.getSharedPreferences("expenser_bank_notifications", Context.MODE_PRIVATE)
        val hidden = (read("@expenser_stealth_mode") ?: "true") == "true"
        val session = objectAt(sessionKey)
        if (session == null) {
            if (app.data.get(DEVICE_OWNER, "settings", "lite-local-migrated") != null) return
            if (profile?.text("userId").isNullOrBlank() && oldImport.getString("bank_import_owner", null).isNullOrBlank()) {
                val local = listOf("transactions", "workflows").associateWith { bucket ->
                    arrayAt("@expenser_$bucket").filter { it.text("userId").isBlank() && it.text("deletedAt").isBlank() }
                }
                app.data.importLegacyDevice(local, read("@expenser_theme"), hidden)
            }
            return
        }
        val owner = session.optJSONObject("user")?.text("id")?.ifBlank { null } ?: return
        if (session.text("access_token").isBlank() || session.text("refresh_token").isBlank()) return

        val settings = listOf(
            json("_id" to "imports", "enabled" to (oldImport.getString("bank_import_owner", null) == owner &&
                oldImport.getBoolean("import_enabled", true))),
            json("_id" to "theme", "mode" to read("@expenser_theme")?.titleCase()),
            json("_id" to "privacy", "hidden" to hidden)
        )
        val validProfile = profile?.takeIf { it.text("userId") == owner }
        val records = mutableMapOf("settings" to settings)
        val aliases = objectAt("@expenser_outbox_aliases") ?: JSONObject()
        val kind = mapOf("transaction" to "transactions", "workflow" to "workflows", "profile" to "profile",
            "workflowOccurrence" to "events")
        val ownedCache = if (profile != null) profile.text("userId") == owner
            else oldImport.getString("bank_import_owner", null) == owner
        val edits = arrayAt("@expenser_outbox_v2").mapNotNull { item ->
            val entity = item.text("entity")
            val bucket = kind[entity] ?: return@mapNotNull null
            val rawId = item.text("entityId")
            val id = if (entity == "profile") PROFILE_ID else aliases.text("$entity:$rawId").ifBlank { rawId }
            val payload = item.optJSONObject("payload")?.copy() ?: JSONObject()
            if (id.isBlank() || payload.text("userId").let { it.isNotBlank() && it != owner }) return@mapNotNull null
            if (entity == "workflowOccurrence") return@mapNotNull Edit(0, bucket, id, "POST", payload.put("action", "skip"))
            when (item.text("action")) {
                "create" -> Edit(0, bucket, id, "POST", payload)
                "update" -> Edit(0, bucket, id, "PUT", payload)
                "delete" -> Edit(0, bucket, id, "DELETE", JSONObject())
                else -> null
            }
        }
        for (bucket in listOf("transactions", "workflows")) {
            records[bucket] = arrayAt("@expenser_$bucket").filter { row ->
                row.text("userId") == owner || ownedCache && row.text("userId").isBlank()
            }
        }
        if (validProfile != null) records["profile"] = listOf(validProfile.put("_id", PROFILE_ID))
        val messages = JSONArray(oldImport.getString("raw_bank_candidates", "[]")).objects()
            .filter { it.text("owner") == owner && it.text("sourceKey").isNotBlank() }
            .map { it.put("_id", it.text("sourceKey")) }
        records["sms"] = messages
        if (ownedCache) {
            records["reviews"] = arrayAt("@expenser_bank_review_events")
                .map { it.put("_id", it.text("importSourceKey")).put("message", it.text("rawMessage")) }
        }
        app.data.importLegacy(owner, session, records, if (ownedCache) edits else emptyList())
        if (app.data.get("app", "settings", "lite-migrated") != null) removeMigratedToken()
    }
}
