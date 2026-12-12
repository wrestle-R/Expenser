package com.rdp.expenser

import android.Manifest
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private val ingest = Executors.newSingleThreadExecutor()
private val scans = Executors.newSingleThreadExecutor()
private val whitespace = Regex("\\s+")

private fun envelope(sender: String?, body: String, at: Long, source: String): JSONObject? {
    val normalized = body.replace(whitespace, " ").trim().take(4000)
    if (!FinancialSmsCandidateDetector.isCandidate(normalized)) return null
    val signature = MessageDigest.getInstance("SHA-256")
        .digest("${sender.orEmpty().lowercase()}|$normalized".toByteArray()).urlBase64()
    val id = "sms-$signature-$at"
    return json("_id" to id, "sourceKey" to id, "sender" to sender, "message" to normalized,
        "capturedAt" to Instant.ofEpochMilli(at).toString(), "sourcePackage" to source)
}

private fun ExpenserApp.captureLive(messages: List<JSONObject>): androidx.work.Operation? {
    if (messages.isEmpty()) return null
    val owner = remote.owner() ?: return null
    if (!smsEnabled(this, owner) || data.capture(owner, messages).queued == 0) return null
    return SyncWorker.enqueueSms(this)
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val segments = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val first = segments.firstOrNull() ?: return
        val pending = goAsync()
        ingest.execute {
            try {
                val message = envelope(first.originatingAddress, segments.joinToString("") { it.messageBody.orEmpty() },
                    first.timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis(), "android.sms")
                if (message != null) {
                    // Keep the receiver alive until WorkManager persists the wake-up, never for the network.
                    val scheduled = context.expenser.captureLive(listOf(message))
                    if (scheduled != null) runCatching { scheduled.result.get(2, TimeUnit.SECONDS) }
                        .onFailure { android.util.Log.w("ExpenserSync", "SMS saved, scheduling not confirmed") }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

class SmsNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        expenser.smsListener = this
        replay()
    }

    override fun onListenerDisconnected() {
        expenser.smsListener = null
    }

    internal fun replay() {
        if (allowed(Manifest.permission.RECEIVE_SMS)) return
        runCatching { activeNotifications }.getOrNull()?.forEach(::onNotificationPosted)
    }

    override fun onNotificationPosted(notification: StatusBarNotification) {
        if (allowed(Manifest.permission.RECEIVE_SMS)) return
        if (notification.packageName != Telephony.Sms.getDefaultSmsPackage(this)) return
        if (notification.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.notification.extras
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val messages = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification.notification)
            ?.messages.orEmpty()
        ingest.execute {
            val candidates = if (messages.isNotEmpty()) {
                // A null sender in MessagingStyle denotes the user's own reply.
                messages.mapNotNull {
                    val person = it.person ?: return@mapNotNull null
                    envelope(person.name?.toString() ?: sender, it.text.toString(),
                        it.timestamp.takeIf { time -> time > 0 } ?: notification.postTime, notification.packageName)
                }
            } else {
                val text = SmsNotificationTextSelector.select(
                    extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
                    extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map(CharSequence::toString).orEmpty(),
                    extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(), emptyList()
                )
                listOfNotNull(text?.let { envelope(sender, it, notification.postTime, notification.packageName) })
            }
            val owner = expenser.remote.owner() ?: return@execute
            val enabledAt = expenser.data.get(owner, "settings", "imports")?.optLong("enabledAt") ?: 0L
            val since = automaticSmsStart(System.currentTimeMillis(), enabledAt, 0)
            expenser.captureLive(candidates.filter { Instant.parse(it.text("capturedAt")).toEpochMilli() >= since })
        }
    }
}

// Keep inbox I/O off the broadcast executor so an incoming SMS never waits behind a history scan.
internal fun ExpenserApp.catchUpSms() = scans.execute { checkRecentSms() }

@Synchronized
internal fun ExpenserApp.checkRecentSms() {
    val owner = remote.owner() ?: return
    data.prepareSms(owner)
    if (!smsEnabled(this, owner)) return
    smsListener?.replay()
    if (data.pendingSms(owner) > 0) SyncWorker.enqueueSms(this)
    if (allowed(Manifest.permission.READ_SMS)) {
        runCatching { importInbox(this, owner, 7, automatic = true) }
            .onFailure { android.util.Log.w("ExpenserSync", "Could not check recent bank messages") }
    }
}

internal data class InboxScan(val checked: Int, val added: Int, val retried: Int = 0) {
    fun summary() = when {
        checked == 0 -> "No messages in this period"
        retried > 0 -> "Checked $checked · $added new · $retried queued for retry"
        added == 0 -> "Checked $checked · No new bank messages"
        else -> "Checked $checked · $added new bank " + if (added == 1) "message" else "messages"
    }
}

// Overlap provider writes that may become visible just after the previous query.
internal fun automaticSmsStart(now: Long, enabledAt: Long, lastScan: Long) = maxOf(
    now - TimeUnit.DAYS.toMillis(7), enabledAt, lastScan.coerceAtMost(now) - TimeUnit.MINUTES.toMillis(10)
)

internal fun importInbox(app: ExpenserApp, owner: String, days: Int, automatic: Boolean = false): InboxScan {
    check(app.allowed(Manifest.permission.READ_SMS))
    val now = System.currentTimeMillis()
    val since = if (automatic) automaticSmsStart(now,
        app.data.get(owner, "settings", "imports")?.optLong("enabledAt") ?: 0L,
        app.data.get(owner, "settings", "sms-cursor")?.optLong("date") ?: 0L
    ) else now - TimeUnit.DAYS.toMillis(days.toLong())
    val columns = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.DATE_SENT)
    val batch = mutableListOf<JSONObject>()
    var added = 0
    var retried = 0
    fun flush() {
        check(app.remote.owner() == owner && smsEnabled(app, owner))
        if (batch.isEmpty()) return
        val captured = app.data.capture(owner, batch, retryUnparsed = !automatic)
        if (captured.queued > 0) SyncWorker.enqueueSms(app)
        added += captured.added
        retried += captured.retried
        batch.clear()
    }
    val cursor = checkNotNull(app.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, columns,
        "date>=?", arrayOf(since.toString()), "date DESC"))
    val checked = cursor.use {
        while (it.moveToNext()) {
            val sent = it.getLong(3).takeIf { time -> time > 0 } ?: it.getLong(2)
            envelope(it.getString(0), it.getString(1).orEmpty(), sent, "android.sms")?.let(batch::add)
            if (batch.size == 30) flush()
        }
        it.count
    }
    flush()
    if (automatic) app.data.put(owner, "settings", "sms-cursor", json("date" to now))
    if (!automatic && added + retried == 0 && app.data.pendingSms(owner) > 0) SyncWorker.enqueueSms(app)
    return InboxScan(checked, added, retried)
}

internal fun smsProgress(count: Int, online: Boolean): String {
    val messages = "$count bank " + if (count == 1) "message" else "messages"
    return if (online) "Checking $messages…" else "$messages waiting for a connection"
}
