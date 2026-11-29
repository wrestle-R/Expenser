package com.rdp.expenser.lite

import android.net.Uri
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.TimeUnit

internal val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS).build()

internal class HttpFailure(val status: Int, message: String) : IOException(message)
private val jsonType = "application/json".toMediaType()

internal class Remote(private val data: LocalData) {
    private val sessionKey = "session"
    fun session(): JSONObject? = data.get("app", "settings", sessionKey)
    fun owner(): String? = session()?.optJSONObject("user")?.text("id")?.ifBlank { null }

    private fun request(url: String, method: String, payload: JSONObject?, token: String?, auth: Boolean): JSONObject {
        val builder = Request.Builder().url(url)
            .method(method, payload?.toString()?.toRequestBody(jsonType))
        if (auth) builder.header("apikey", BuildConfig.SUPABASE_KEY)
        if (token != null) builder.header("Authorization", "Bearer $token")
        return http.newCall(builder.build()).execute().use { res ->
            val value = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val failure = runCatching { JSONObject(value) }.getOrNull()
                throw HttpFailure(res.code, listOf("msg", "message", "error_description", "error")
                    .firstNotNullOfOrNull { failure?.text(it)?.ifBlank { null } } ?: "Request unavailable")
            }
            if (value.isBlank()) JSONObject() else JSONObject(value)
        }
    }

    private fun auth(path: String, payload: JSONObject) =
        request("${BuildConfig.SUPABASE_URL.trimEnd('/')}/auth/v1/$path", "POST", payload, null, true)

    @Synchronized
    fun password(email: String, password: String, name: String?): Boolean {
        val payload = json("email" to email, "password" to password)
        val result = if (name == null) auth("token?grant_type=password", payload)
        else auth("signup", payload.put("data", json("name" to name, "full_name" to name)))
        return saveSession(result)
    }

    fun googleUrl(): Uri {
        val verifier = ByteArray(32).also(SecureRandom()::nextBytes).urlBase64()
        val challenge = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()).urlBase64()
        data.put("app", "settings", "oauth", json("verifier" to verifier))
        return Uri.parse("${BuildConfig.SUPABASE_URL.trimEnd('/')}/auth/v1/authorize").buildUpon()
            .appendQueryParameter("provider", "google")
            .appendQueryParameter("redirect_to", "expenser-lite://sign-in")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "s256").build()
    }

    @Synchronized
    fun finishGoogle(uri: Uri): Boolean {
        if (uri.scheme != "expenser-lite" || uri.authority != "sign-in" || !uri.path.isNullOrEmpty() ||
            uri.fragment != null || uri.getQueryParameter("error") != null) return false
        val code = uri.getQueryParameters("code").singleOrNull()?.takeIf { it.isNotBlank() } ?: return false
        val verifier = data.get("app", "settings", "oauth")?.text("verifier") ?: return false
        val result = auth("token?grant_type=pkce", json("auth_code" to code, "code_verifier" to verifier))
        data.remove("app", "settings", "oauth")
        return saveSession(result)
    }

    @Synchronized
    fun signOut() = data.remove("app", "settings", sessionKey)

    private fun saveSession(value: JSONObject): Boolean {
        if (value.text("access_token").isBlank() || value.text("refresh_token").isBlank() ||
            value.optJSONObject("user")?.text("id").isNullOrBlank()) return false
        data.put("app", "settings", sessionKey, value)
        return true
    }

    @Synchronized
    private fun token(owner: String, rejected: String? = null): String {
        val current = session()?.takeIf { it.optJSONObject("user")?.text("id") == owner }
            ?: throw IOException("Sign in to connect this account")
        val access = current.text("access_token")
        val exp = runCatching {
            val decoded = Base64.decode(access.split(".")[1], Base64.URL_SAFE)
            JSONObject(decoded.decodeToString()).getLong("exp")
        }.getOrDefault(0)
        if (access != rejected && exp > Instant.now().epochSecond + 60) return access
        val fresh = auth("token?grant_type=refresh_token", json("refresh_token" to current.text("refresh_token")))
        if (fresh.optJSONObject("user")?.text("id") != owner || !saveSession(fresh)) throw IOException("Invalid session")
        return fresh.getString("access_token")
    }

    fun api(owner: String, path: String, method: String = "GET", payload: JSONObject? = null): JSONObject {
        val url = "${BuildConfig.API_URL.trimEnd('/')}/api/$path"
        val access = token(owner)
        try {
            return request(url, method, payload, access, false)
        } catch (e: HttpFailure) {
            if (e.status != 401) throw e
            return request(url, method, payload, token(owner, access), false)
        }
    }

    fun transactions(owner: String): List<JSONObject> = buildList {
        val cursors = HashSet<String>()
        var cursor = ""
        do {
            val response = api(owner, "transactions?limit=250" +
                if (cursor.isEmpty()) "" else "&cursor=${Uri.encode(cursor)}")
            addAll(response.getJSONArray("transactions").objects())
            cursor = response.text("nextCursor")
            if (cursor.isNotBlank() && !cursors.add(cursor)) throw IOException("Repeated history page")
        } while (cursor.isNotBlank())
    }
}
