package com.rdp.expenser

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ExpenserApp : Application() {
    internal val data by lazy { LocalData(this) }
    internal val remote by lazy { Remote(data) }
    internal val updater by lazy { AppUpdater(this) }
    internal val syncLock = Mutex()

    override fun onCreate() {
        super.onCreate()
        if (!BuildConfig.EMULATOR_FIXTURE) runCatching { importLegacyStorage(this) }.onFailure {
            android.util.Log.w("Expenser", "Previous app data could not be read. The original database was preserved.")
        }
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("imports", "Imported transactions", NotificationManager.IMPORTANCE_DEFAULT))
        SyncWorker.periodic(this)
    }
}

internal val Context.expenser: ExpenserApp get() = applicationContext as ExpenserApp
private fun Context.allowed(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

private val ingest = Executors.newSingleThreadExecutor()

internal fun captureSms(context: Context, sender: String?, body: String, at: Long, source: String) {
    val app = context.expenser
    val owner = app.remote.owner() ?: return
    if (!smsEnabled(app, owner)) return
    val normalized = body.replace(Regex("\\s+"), " ").trim().take(4000)
    if (!FinancialSmsCandidateDetector.isCandidate(normalized)) return
    val signature = MessageDigest.getInstance("SHA-256")
        .digest("${sender.orEmpty().lowercase()}|$normalized".toByteArray()).urlBase64()
    val id = "sms-$signature-$at"
    app.data.capture(owner, id, json(
        "sourceKey" to id, "sender" to sender, "message" to normalized,
        "capturedAt" to Instant.ofEpochMilli(at).toString(), "sourcePackage" to source
    ))
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val segments = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val first = segments.firstOrNull() ?: return
        val pending = goAsync()
        ingest.execute {
            try {
                captureSms(context, first.originatingAddress, segments.joinToString("") { it.messageBody.orEmpty() },
                    first.timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis(), "android.sms")
                SyncWorker.enqueue(context)
            } finally {
                pending.finish()
            }
        }
    }
}

class SmsNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(notification: StatusBarNotification) {
        if (allowed(Manifest.permission.RECEIVE_SMS)) return
        if (notification.packageName != Telephony.Sms.getDefaultSmsPackage(this)) return
        if (notification.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.notification.extras
        val message = SmsNotificationTextSelector.select(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map(CharSequence::toString).orEmpty(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification.notification)
                ?.messages?.map { it.text.toString() }.orEmpty()
        ) ?: return
        ingest.execute {
            captureSms(this, extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(), message,
                notification.postTime, notification.packageName)
            SyncWorker.enqueue(this)
        }
    }
}

internal fun importInbox(context: Context, days: Int): Int {
    if (!context.allowed(Manifest.permission.READ_SMS)) return 0
    val since = (System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days.toLong())).toString()
    val columns = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.DATE_SENT)
    var count = 0
    context.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, columns, "date>=?",
        arrayOf(since), "date DESC")?.use { cursor ->
        while (cursor.moveToNext()) {
            val sent = cursor.getLong(3)
            captureSms(context, cursor.getString(0), cursor.getString(1).orEmpty(),
                sent.takeIf { it > 0 } ?: cursor.getLong(2), "android.sms")
            count++
        }
    }
    SyncWorker.enqueue(context)
    return count
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.expenser
    private val data = app.data
    private val remote = app.remote

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        app.syncLock.withLock {
            val owner = remote.owner() ?: return@withLock Result.success()
            var retry = false
            val blocked = HashSet<Pair<String, String>>()
            for (edit in data.edits(owner)) {
                if (isStopped || remote.owner() != owner) break
                if (edit.table to edit.id in blocked) continue
                try {
                    push(owner, edit)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    blocked += edit.table to edit.id
                    retry = true
                }
            }
            val queued = if (smsEnabled(app, owner)) data.list(owner, "sms").filterNot { it.optBoolean("done") }.take(30) else emptyList()
            for (message in queued) {
                if (isStopped || remote.owner() != owner || !smsEnabled(app, owner)) break
                try {
                    parse(owner, message)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    if (e is HttpFailure && e.status in listOf(400, 413, 422)) {
                        val review = json("message" to message.text("message"), "capturedAt" to message.text("capturedAt"),
                            "sourceKey" to message.text("sourceKey"), "envelope" to message,
                            "summary" to "Could not validate this bank message")
                        data.finishSms(owner, message.getString("_id"), review, null, false)
                        continue
                    }
                    retry = true
                    if (e is HttpFailure && (e.status == 401 || e.status == 429 || e.status >= 500)) break
                }
            }
            if (remote.owner() == owner) {
                deliverNotifications(owner)
                retry = !pull(owner) || retry
                refreshWidgets(app)
            }
            val remaining = smsEnabled(app, owner) && data.list(owner, "sms").any { !it.optBoolean("done") }
            if (retry || remaining || data.edits(owner).isNotEmpty()) Result.retry() else Result.success()
        }
    }

    private fun push(owner: String, edit: Edit) {
        val alias = data.remoteId(owner, edit.table, edit.id)
        val path = when {
            edit.table == "profile" -> "user/profile"
            edit.table == "events" -> "workflows/events"
            edit.table == "alerts" -> "bank-imports/reconcile"
            edit.verb == "POST" -> edit.table
            else -> "${edit.table}?id=${Uri.encode(alias)}"
        }
        val body = if (edit.verb == "DELETE") null else edit.body.copy()
        val linkedId = body?.text("exchangeExpenseId").orEmpty()
        if (linkedId.isNotEmpty()) {
            val remoteId = data.remoteId(owner, "transactions", linkedId)
            if (remoteId == linkedId && data.edits(owner).any { it.table == "transactions" && it.id == linkedId && it.verb == "POST" }) {
                throw java.io.IOException("The linked expense is still queued")
            }
            body?.put("exchangeExpenseId", remoteId)
        }
        val response = try {
            remote.api(owner, path, edit.verb, body)
        } catch (e: HttpFailure) {
            if (edit.verb == "DELETE" && e.status == 404) JSONObject() else throw e
        }
        val key = when (edit.table) {
            "categories" -> "category"
            "profile" -> "profile"
            "alerts" -> "alert"
            "events" -> "event"
            else -> edit.table.removeSuffix("s")
        }
        data.acknowledge(owner, edit, response.optJSONObject(key))
    }

    private fun pull(owner: String): Boolean {
        var complete = true
        fun retrieve(load: () -> Unit) {
            if (isStopped || remote.owner() != owner) return
            try {
                load()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                complete = false
            }
        }
        for ((bucket, path) in listOf(
            "categories" to "categories", "workflows" to "workflows",
            "events" to "workflows/events", "alerts" to "bank-imports/reconcile"
        )) {
            retrieve {
                val rows = remote.api(owner, path).getJSONArray(bucket).objects()
                if (bucket == "events") rows.forEach { it.put("_id", "${it.text("workflowId")}/${it.text("localDate")}") }
                data.replace(owner, bucket, rows)
            }
        }
        retrieve { data.replace(owner, "transactions", remote.transactions(owner)) }
        retrieve {
            val profile = remote.api(owner, "user/profile").getJSONObject("profile")
            data.replace(owner, "profile", listOf(profile.put("_id", PROFILE_ID)))
        }
        return complete
    }

    private fun parse(owner: String, message: JSONObject) {
        val id = message.getString("_id")
        val result = remote.api(owner, "bank-imports/parse", "POST", message)
        when (result.text("kind")) {
            "non_transaction" -> data.finishSms(owner, id, null, null, false)
            "transaction" -> {
                val parsed = result.getJSONObject("parsed")
                val payload = json(
                    "type" to parsed.text("type"), "amount" to parsed.getDouble("amount"),
                    "description" to parsed.text("payee").ifBlank { parsed.text("bankName") }.ifBlank { "Bank SMS" }.take(200),
                    "category" to "", "reviewStatus" to "needs_category",
                    "paymentMethod" to "bank", "date" to parsed.text("occurredAt"),
                    "importSource" to result.text("importSource"), "importSourceKey" to result.text("importSourceKey"),
                    "importedAccountSuffix" to parsed.opt("accountSuffix"), "importedBankBalance" to parsed.opt("availableBalance"),
                    "importedBankReference" to parsed.opt("referenceNumber"), "importedBankConfidence" to parsed.opt("confidence")
                )
                val saved = remote.api(owner, "transactions", "POST", payload).getJSONObject("transaction")
                data.finishSms(owner, id, null, saved, saved.text("type") == "expense")
            }
            "review_event", "unparsed" -> {
                val review = result.optJSONObject("event")?.copy() ?: json("summary" to result.text("reason"))
                review.put("message", message.text("message"))
                    .put("capturedAt", message.text("capturedAt"))
                    .put("sourceKey", message.text("sourceKey"))
                    .put("envelope", message)
                data.finishSms(owner, id, review, null, false)
            }
            else -> error("Unrecognized parser result")
        }
    }

    private fun deliverNotifications(owner: String) {
        if (Build.VERSION.SDK_INT >= 33 && !app.allowed(Manifest.permission.POST_NOTIFICATIONS)) return
        val manager = app.getSystemService(NotificationManager::class.java)
        for (row in data.list(owner, "notifications")) {
            if (remote.owner() != owner) return
            val id = row.text("_id")
            val intent = Intent(app, MainActivity::class.java).setData(Uri.parse("expenser://review/$id"))
                .putExtra("transaction", id).putExtra("owner", owner)
            val action = PendingIntent.getActivity(app, id.hashCode(), intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (data.get(owner, "transactions", id)?.text("reviewStatus") != "needs_category") {
                data.markNotified(owner, id)
                continue
            }
            val hidden = data.get(owner, "settings", "privacy")?.optBoolean("hidden") == true
            val suffix = row.text("importedAccountSuffix").takeIf { it.isNotBlank() }?.let { " · Bank •••• $it" }.orEmpty()
            val occurred = runCatching { Instant.parse(row.text("date")).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
            val notification = NotificationCompat.Builder(app, "imports")
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle("Expense added")
                .setContentText(if (hidden) "Add a category to finish reviewing it." else
                    "${money(row.number("amount"))} · ${row.label()}$suffix")
                .setWhen(occurred).setShowWhen(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setOnlyAlertOnce(true)
                .setContentIntent(action).addAction(0, "Add a category", action).build()
            manager.notify(id, 10, notification)
            data.markNotified(owner, id)
        }
    }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        internal fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("expenser-sync", ExistingWorkPolicy.KEEP, request)
        }

        internal fun periodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("expenser-periodic", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

internal fun smsEnabled(app: ExpenserApp, owner: String): Boolean =
    app.data.get(owner, "settings", "imports")?.optBoolean("enabled", true) ?: (owner != DEVICE_OWNER)

internal fun setSmsEnabled(app: ExpenserApp, owner: String, enabled: Boolean) {
    app.data.put(owner, "settings", "imports", json("enabled" to enabled))
    TileService.requestListeningState(app, android.content.ComponentName(app, SmsImportTile::class.java))
    if (enabled) SyncWorker.enqueue(app)
}

class SmsImportTile : TileService() {
    override fun onStartListening() {
        val owner = expenser.remote.owner()
        qsTile?.apply {
            label = "Expenser SMS import"
            state = when {
                owner == null -> Tile.STATE_UNAVAILABLE
                smsEnabled(expenser, owner) -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
            updateTile()
        }
    }

    override fun onClick() {
        val toggle = Runnable {
            val owner = expenser.remote.owner() ?: return@Runnable
            setSmsEnabled(expenser, owner, !smsEnabled(expenser, owner))
            onStartListening()
        }
        if (isLocked) unlockAndRun(toggle) else toggle.run()
    }
}
