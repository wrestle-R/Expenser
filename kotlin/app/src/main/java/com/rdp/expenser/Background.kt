package com.rdp.expenser

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OutOfQuotaPolicy
import androidx.work.workDataOf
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
import java.time.Instant
import java.util.concurrent.TimeUnit

class ExpenserApp : Application() {
    internal val data by lazy { LocalData(this) }
    internal val widgetRows by lazy { TransactionWidgetRows(data) }
    internal val remote by lazy { Remote(data) }
    internal val updater by lazy { AppUpdater(this) }
    internal val syncLock = Mutex()
    internal val smsLock = Mutex()
    @Volatile internal var smsListener: SmsNotificationListener? = null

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
internal fun Context.allowed(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.expenser
    private val data = app.data
    private val remote = app.remote

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val smsOnly = inputData.getBoolean("smsOnly", false)
        if (inputData.getBoolean("periodic", false)) {
            // The broadcast can be missed even though the bank SMS reached the inbox.
            // Finish the scan inside the worker lifetime, independently of ledger failures.
            app.checkRecentSms()
        }
        val retry = if (smsOnly) app.smsLock.withLock { importSms() } else syncLedger()
        when (syncRetry(retry, inputData.getBoolean("recovery", false), runAttemptCount)) {
            SyncRetry.NONE -> Result.success()
            SyncRetry.SCHEDULE -> {
                scheduleRecovery(app, smsOnly)
                Result.success()
            }
            SyncRetry.RETRY -> Result.retry()
        }
    }

    private suspend fun syncLedger(): Boolean =
        app.syncLock.withLock {
            val owner = remote.owner() ?: return@withLock false
            var retry = false
            val blocked = HashSet<Pair<String, String>>()
            for (edit in data.edits(owner)) {
                if (isStopped || remote.owner() != owner) break
                if (edit.table to edit.id in blocked) continue
                try {
                    push(owner, edit)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    reportFailure("push " + edit.table, e)
                    blocked += edit.table to edit.id
                    retry = true
                }
            }
            if (remote.owner() == owner) {
                deliverNotifications(owner)
                retry = !pull(owner) || retry
                refreshWidgets(app)
            }
            retry || data.edits(owner).isNotEmpty()
        }

    private fun importSms(): Boolean {
        val owner = remote.owner() ?: return false
        if (!smsEnabled(app, owner)) return false
        data.prepareSms(owner)
        if (data.pendingSms(owner) == 0) return false
        var retry = false
        do {
            val queued = data.list(owner, "sms_pending").sortedByDescending { it.text("capturedAt") }.take(30)
            for (message in queued) {
                if (isStopped || remote.owner() != owner || !smsEnabled(app, owner)) return false
                try {
                    parse(owner, message)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    reportFailure("SMS", e)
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
                scheduleWidgetRefresh(app)
            }
            // A healthy backlog should drain immediately. Back off only after a real failure.
        } while (!retry && data.pendingSms(owner) > 0)
        if (!retry) enqueue(app)
        return retry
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
            if (obsoleteBalanceChoice(edit.table, edit.verb, e.status)) {
                // Retire just this edit. The regular pull below fetches the current
                // alert and profile, leaving the latest balance decision to the user.
                data.acknowledge(owner, edit, null)
                android.util.Log.i("ExpenserSync", "Obsolete balance choice cleared")
                return
            }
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

    private fun reportFailure(operation: String, error: Exception) {
        // Never log request bodies, message content, server error text or account identifiers.
        val reason = if (error is HttpFailure) "HTTP " + error.status else error.javaClass.simpleName
        android.util.Log.w("ExpenserSync", "$operation failed ($reason)")
    }

    private fun pull(owner: String): Boolean {
        var complete = true
        fun retrieve(bucket: String, load: () -> Unit) {
            if (isStopped || remote.owner() != owner) return
            try {
                load()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                reportFailure("pull " + bucket, error)
                complete = false
            }
        }
        for ((bucket, path) in listOf(
            "categories" to "categories", "workflows" to "workflows",
            "events" to "workflows/events", "alerts" to "bank-imports/reconcile"
        )) {
            retrieve(bucket) {
                val rows = remote.api(owner, path).getJSONArray(bucket).objects()
                if (bucket == "events") rows.forEach { it.put("_id", "${it.text("workflowId")}/${it.text("localDate")}") }
                data.replace(owner, bucket, rows)
            }
        }
        retrieve("transactions") {
            val beforePull = data.smsRevision
            data.replace(owner, "transactions", remote.transactions(owner), beforePull)
            if (beforePull != data.smsRevision) complete = false
        }
        retrieve("profile") {
            val profile = remote.api(owner, "user/profile").getJSONObject("profile")
            data.replace(owner, "profile", listOf(profile.put("_id", PROFILE_ID)))
        }
        return complete
    }

    private fun parse(owner: String, message: JSONObject) {
        val id = message.getString("_id")
        val text = message.text("message")
        if (FinancialSmsCandidateDetector.isPromotion(text)) {
            data.finishSms(owner, id, null, null, false)
            return
        }
        val result = CompactBankSms.parse(text)?.let {
            json("kind" to "transaction", "importSource" to "sms_notification", "importSourceKey" to it.key,
                "parsed" to json("type" to it.type, "amount" to it.amount, "payee" to it.payee,
                    "occurredAt" to it.date, "accountSuffix" to it.suffix, "availableBalance" to it.balance,
                    "referenceNumber" to it.reference, "confidence" to "high"))
        } ?: remote.api(owner, "bank-imports/parse", "POST", message)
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

    private fun deliverNotifications(owner: String) = synchronized(app) {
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
                .setSmallIcon(R.drawable.ic_notification)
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
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniqueWork("ledger-refresh", ExistingWorkPolicy.KEEP, request)
        }

        // Independent wake-ups avoid losing a capture to KEEP while a worker is finishing.
        // smsLock serializes delivery. Extra wake-ups find an empty queue and do no network I/O.
        internal fun enqueueSms(context: Context): androidx.work.Operation {
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online)
                .setInputData(workDataOf("smsOnly" to true))
            if (Build.VERSION.SDK_INT >= 31) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            return WorkManager.getInstance(context).enqueue(request.build())
        }

        private fun scheduleRecovery(context: Context, smsOnly: Boolean) {
            val delay = if (smsOnly) 10L else 30L
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online)
                .setInputData(workDataOf("smsOnly" to smsOnly, "recovery" to true))
                .setInitialDelay(delay, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, delay, TimeUnit.SECONDS)
                .build()
            val name = if (smsOnly) "sms-recovery" else "ledger-recovery"
            WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
        }

        internal fun periodic(context: Context) {
            val manager = WorkManager.getInstance(context)
            // UPDATE retains an existing worker's retry clock, which can already be at five hours.
            // Old requests held no payload. Pending edits and SMS stay in encrypted storage.
            manager.cancelUniqueWork("expenser-sync")
            manager.cancelUniqueWork("expenser-periodic")
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online)
                .setInputData(workDataOf("periodic" to true)).build()
            manager.enqueueUniquePeriodicWork("ledger-maintenance", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

internal fun smsEnabled(app: ExpenserApp, owner: String): Boolean =
    app.data.get(owner, "settings", "imports")?.optBoolean("enabled", true) ?: (owner != DEVICE_OWNER)

internal fun setSmsEnabled(app: ExpenserApp, owner: String, enabled: Boolean) {
    app.data.put(owner, "settings", "imports", json("enabled" to enabled, "enabledAt" to System.currentTimeMillis()))
    TileService.requestListeningState(app, android.content.ComponentName(app, SmsImportTile::class.java))
    if (enabled) app.catchUpSms()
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
