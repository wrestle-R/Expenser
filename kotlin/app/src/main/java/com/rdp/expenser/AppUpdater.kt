package com.rdp.expenser

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal const val UPDATE_WORK = "expenser-update-download"
internal const val UPDATE_OWNER = "app"
internal const val UPDATE_BUCKET = "update"
private const val APK_LIMIT = 200L * 1024L * 1024L
private const val CHECK_INTERVAL = 6 * 60 * 60 * 1000L

private fun trustedTransport(url: HttpUrl): Boolean = url.isHttps ||
    BuildConfig.DEBUG && BuildConfig.EMULATOR_FIXTURE && url.host == "127.0.0.1"

internal data class NativeRelease(
    val version: String,
    val code: Int,
    val digest: String,
    val url: String,
    val bytes: Long,
    val notes: List<String>
) {
    fun toJson() = json("packageName" to BuildConfig.APPLICATION_ID, "version" to version,
        "versionCode" to code, "sha256" to digest, "apkUrl" to url, "size" to bytes,
        "notes" to JSONArray(notes))

    companion object {
        private val versionRegex = Regex("\\d+\\.\\d+\\.\\d+")
        private val digestRegex = Regex("[a-f0-9]{64}")

        fun read(row: JSONObject): NativeRelease {
            require(row.text("packageName") == BuildConfig.APPLICATION_ID)
            val version = row.getString("version")
            val code = row.getInt("versionCode")
            val digest = row.getString("sha256")
            val url = row.getString("apkUrl").toHttpUrl()
            val size = row.getLong("size")
            require(version.matches(versionRegex) && code > 0)
            require(digest.matches(digestRegex) && size in 1..APK_LIMIT)
            require(trustedTransport(url) && url.username.isEmpty() && url.password.isEmpty())
            require(url.host == BuildConfig.UPDATE_URL.toHttpUrl().host)
            return NativeRelease(version, code, digest, url.toString(), size,
                row.optJSONArray("notes").strings().take(20).map { it.take(500) })
        }
    }
}

internal class AppUpdater(private val app: ExpenserApp) {
    private val data get() = app.data
    private val files get() = File(app.filesDir, "updates").apply { mkdirs() }
    private val installed by lazy {
        app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    }

    fun release(): NativeRelease? = data.get(UPDATE_OWNER, UPDATE_BUCKET, "release")?.let(NativeRelease::read)
    fun installedCode(): Long = installed.longVersionCode
    fun status(): JSONObject? = data.get(UPDATE_OWNER, UPDATE_BUCKET, "status")
    fun lastChecked(): Long = data.get(UPDATE_OWNER, UPDATE_BUCKET, "last")?.optLong("at") ?: 0L
    fun summary(): String {
        val candidate = release()?.takeIf(::visible) ?: return ""
        val state = status()?.takeIf { it.optInt("code") == candidate.code }?.text("state")
        return when (state) {
            "ready" -> "Ready to install · ${candidate.version}"
            "downloading" -> "Download in progress"
            "retry" -> "Download interrupted"
            "paused" -> "Download paused"
            else -> "Version ${candidate.version} available"
        }
    }

    fun visible(candidate: NativeRelease): Boolean =
        candidate.code > installedCode() && data.get(UPDATE_OWNER, UPDATE_BUCKET, "skip")?.optInt("code") != candidate.code

    @Synchronized
    fun check(manual: Boolean): NativeRelease? {
        val before = release()
        val last = lastChecked()
        if (!manual && System.currentTimeMillis() - last in 0 until CHECK_INTERVAL) return before
        val candidate = http.newCall(Request.Builder().url(BuildConfig.UPDATE_URL).build()).execute().use { res ->
            if (res.code == 404) null
            else {
                if (!res.isSuccessful || !trustedTransport(res.request.url)) throw IOException("Update check could not finish")
                val source = res.body?.source() ?: throw IOException("Empty update manifest")
                if (source.request(64 * 1024 + 1L)) throw IOException("Update manifest was too large")
                NativeRelease.read(JSONObject(source.readUtf8()))
            }
        }
        if (candidate != null && candidate.code >= installedCode()) {
            data.put(UPDATE_OWNER, UPDATE_BUCKET, "release", candidate.toJson())
        } else if (before != null && before.code > installedCode()) {
            data.remove(UPDATE_OWNER, UPDATE_BUCKET, "release")
        }
        data.put(UPDATE_OWNER, UPDATE_BUCKET, "last", json("at" to System.currentTimeMillis()))
        return candidate?.takeIf { it.code > installedCode() }
    }

    fun work() = WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(UPDATE_WORK)

    fun remindLater(candidate: NativeRelease) {
        data.put(UPDATE_OWNER, UPDATE_BUCKET, "later", json("code" to candidate.code, "at" to System.currentTimeMillis()))
    }

    fun shouldPrompt(candidate: NativeRelease): Boolean {
        val later = data.get(UPDATE_OWNER, UPDATE_BUCKET, "later")
        return visible(candidate) && (later?.optInt("code") != candidate.code ||
            System.currentTimeMillis() - (later?.optLong("at") ?: 0L) !in 0 until CHECK_INTERVAL)
    }

    fun start(candidate: NativeRelease) {
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("build.${candidate.code}")
            .setInputData(workDataOf("release" to candidate.toJson().apply { remove("notes") }.toString()))
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(UPDATE_WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun pause(candidate: NativeRelease) {
        val savedProgress = status()?.takeIf { it.optInt("code") == candidate.code }?.optInt("progress") ?: 0
        updateStatus(candidate, if (savedProgress > 0 || hasPartial(candidate)) "paused" else "available", savedProgress)
        WorkManager.getInstance(app).cancelUniqueWork(UPDATE_WORK)
    }

    fun hasPartial(candidate: NativeRelease): Boolean = partial(candidate).length() in 1 until candidate.bytes

    fun skip(candidate: NativeRelease) {
        data.put(UPDATE_OWNER, UPDATE_BUCKET, "skip", json("code" to candidate.code))
    }

    fun notes(): NativeRelease? {
        val candidate = release() ?: return null
        val pending = data.get(UPDATE_OWNER, UPDATE_BUCKET, "installed")?.optInt("code")
        val read = data.get(UPDATE_OWNER, UPDATE_BUCKET, "read")?.optInt("code")
        return candidate.takeIf { it.code.toLong() == installedCode() && it.code == pending && it.code != read }
    }

    fun markNotesRead(candidate: NativeRelease) {
        data.put(UPDATE_OWNER, UPDATE_BUCKET, "read", json("code" to candidate.code))
        file(candidate).delete()
    }

    private fun file(candidate: NativeRelease) = File(files, "expenser-${candidate.code}.apk")
    private fun partial(candidate: NativeRelease) = File(files, "expenser-${candidate.code}-${candidate.digest}.partial.apk")
    private fun matchingSigners(info: PackageInfo): Set<String> =
        info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()

    private fun verify(file: File, candidate: NativeRelease) {
        if (file.length() != candidate.bytes) throw IOException("The download is incomplete")
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val size = stream.read(buffer)
                if (size < 0) break
                sha.update(buffer, 0, size)
            }
        }
        if (sha.digest().joinToString("") { "%02x".format(it) } != candidate.digest) {
            throw IOException("The download failed verification")
        }
        val archive = app.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IOException("Android could not read this update")
        val current = installed
        if (archive.packageName != current.packageName || archive.longVersionCode != candidate.code.toLong() ||
            archive.versionName != candidate.version || archive.longVersionCode <= current.longVersionCode ||
            matchingSigners(current).isEmpty() || matchingSigners(archive) != matchingSigners(current)) {
            throw IOException("This update does not match the installed app")
        }
    }

    fun download(candidate: NativeRelease, progress: (Int) -> Unit, stopped: () -> Boolean) {
        val target = file(candidate)
        if (target.isFile && runCatching { verify(target, candidate) }.isSuccess) return
        val partial = partial(candidate)
        if (partial.length() > candidate.bytes) partial.delete()
        if (partial.length() != candidate.bytes) {
            transfer(candidate, partial, progress, stopped)
        }
        if (stopped()) throw IOException("Download paused")
        if (partial.length() != candidate.bytes) throw IOException("The download was interrupted")
        try {
            verify(partial, candidate)
        } catch (error: IOException) {
            partial.delete()
            throw error
        }
        if (!partial.renameTo(target)) throw IOException("Could not save the verified update")
    }

    private fun transfer(candidate: NativeRelease, partial: File, progress: (Int) -> Unit, stopped: () -> Boolean) {
        val offset = partial.length()
        val request = Request.Builder().url(candidate.url).header("Accept-Encoding", "identity")
        if (offset > 0) request.header("Range", "bytes=$offset-")
        http.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful || !trustedTransport(response.request.url)) throw IOException("Download unavailable")
            val append = offset > 0 && response.code == 206
            if (response.code == 206 &&
                (!append || response.header("Content-Range") != "bytes $offset-${candidate.bytes - 1}/${candidate.bytes}")) {
                partial.delete()
                throw IOException("The server could not resume this download")
            }
            val body = response.body ?: throw IOException("Empty download")
            body.byteStream().use { input ->
                java.io.FileOutputStream(partial, append).buffered().use { output ->
                    var completed = if (append) offset else 0L
                    var lastProgress = -1
                    val buffer = ByteArray(64 * 1024)
                    while (!stopped()) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        completed += count
                        if (completed > candidate.bytes) throw IOException("Download exceeds the expected size")
                        output.write(buffer, 0, count)
                        val current = (completed * 100 / candidate.bytes).toInt().coerceAtMost(99)
                        if (current != lastProgress) {
                            lastProgress = current
                            progress(current)
                        }
                    }
                }
            }
        }
    }

    fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    fun permissionIntent() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${app.packageName}"))

    fun installIntent(candidate: NativeRelease): Intent {
        val target = file(candidate)
        verify(target, candidate)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", target)
        data.put(UPDATE_OWNER, UPDATE_BUCKET, "installed", json("code" to candidate.code))
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun updateStatus(candidate: NativeRelease, state: String, progress: Int = 0, message: String = "") =
        data.put(UPDATE_OWNER, UPDATE_BUCKET, "status",
            json("code" to candidate.code, "state" to state, "progress" to progress, "message" to message))
}

class UpdateDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val updater = applicationContext.expenser.updater
        val value = inputData.getString("release") ?: return@withContext Result.failure()
        val candidate = NativeRelease.read(JSONObject(value))
        try {
            updater.updateStatus(candidate, "downloading")
            updater.download(candidate, { progress ->
                if (!isStopped) updater.updateStatus(candidate, "downloading", progress)
            }, { isStopped })
            if (!isStopped) updater.updateStatus(candidate, "ready", 100)
            Result.success()
        } catch (e: IOException) {
            if (!isStopped) updater.updateStatus(candidate, "retry", message = e.message.orEmpty())
            Result.failure()
        }
    }
}
