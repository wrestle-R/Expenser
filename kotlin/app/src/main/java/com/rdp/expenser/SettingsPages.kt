@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rdp.expenser

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import java.time.Instant
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val tabOptions = linkedMapOf(
    "Transactions" to "card-outline", "Workflows" to "flash-outline",
    "Analysis" to "pie-chart-outline", "Empty" to "remove-circle-outline"
)

internal fun Ledger.tabSlots(): List<String> {
    val setting = setting("tabs")
    val slots = setting.optJSONArray("slots").strings().filter(tabOptions::containsKey)
    val legacy = setting.optJSONArray("items").strings().filter(tabOptions::containsKey)
    return (if (slots.isNotEmpty()) slots else if (setting.has("items")) legacy
        else listOf("Transactions", "Analysis")).take(3).let { it + List(3 - it.size) { "Empty" } }
}

@Composable
internal fun AppPaymentOption(method: String, selected: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val colors = appColors
    val tint = colors.payment(method)
    val background = tint.copy(alpha = colors.accentAlpha)
    val shape = RoundedCornerShape(if (compact) 10.dp else 12.dp)
    Row(Modifier.fillMaxWidth().clip(shape)
        .background(if (selected) background else if (compact) Color.Transparent else colors.card)
        .border(1.dp, if (selected) tint else colors.border, shape)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { this.selected = selected }
        .padding(if (compact) 10.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (compact) {
            Box(Modifier.background(background, RoundedCornerShape(8.dp)).padding(6.dp)) {
                AppIcon(paymentIcons.getValue(method), 18, tint)
            }
        } else AppIcon(paymentIcons[method] ?: "card", 24, if (selected) tint else colors.muted)
        AppText(paymentName(method), if (compact) 14 else 16, if (selected && !compact) tint else colors.text,
            FontWeight.Medium, modifier = Modifier.weight(1f))
        if (selected) AppIcon("checkmark-circle", 20, tint)
    }
}

@Composable
internal fun ProfilePage(ledger: Ledger, revision: Long, go: (String) -> Unit, isDark: Boolean,
    selectTheme: (String) -> Unit, signOut: () -> Unit, feedback: (String) -> Unit) {
    val profile = remember(ledger, revision) { ledger.profile }
    val selected = remember(ledger, revision) { ledger.methods }
    val slots = remember(ledger, revision) { ledger.tabSlots() }
    val colors = appColors
    val online = onlineStatus()
    var confirm by remember { mutableStateOf(false) }
    Column {
        AppHeader("Profile") {
            AppIconButton("refresh-outline", "Refresh", { if (ledger.cloud) SyncWorker.enqueue(ledger.app) })
            StatusDot(if (online) colors.success else colors.error, 12)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AppCard(radius = 14, padding = PaddingValues(14.dp), onClick = { go("Your profile") }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val name = profile.text("name").ifBlank { "User" }
                    Box(Modifier.size(48.dp).background(colors.primary, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center) {
                        AppText(name.take(1).uppercase(), 20, colors.foreground, FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        AppText(name, 17, weight = FontWeight.Bold)
                        val email = profile.text("email").ifBlank {
                            ledger.app.remote.session()?.optJSONObject("user")?.text("email").orEmpty()
                        }
                        if (email.isNotBlank()) AppText(email, 12, colors.muted, lines = 1)
                        AppText(when {
                            !ledger.cloud -> "Saved on this device"
                            online -> "Synced"
                            else -> "Offline · uploads automatically"
                        }, 11, if (online) colors.success else colors.warning, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            AppCard(radius = 14, padding = PaddingValues(14.dp)) {
                AppText("Payment methods", 16, weight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    paymentMethods.forEach { method ->
                        AppPaymentOption(method, method in selected, compact = true) {
                            val changed = if (method in selected) selected - method else selected + method
                            if (changed.isNotEmpty()) ledger.profile(json("paymentMethods" to JSONArray(changed)))
                        }
                    }
                }
                AppText("Keep at least one payment method enabled.", 12, colors.muted, modifier = Modifier.padding(top = 10.dp))
            }
            AppCard(padding = PaddingValues(20.dp)) {
                AppText("Appearance", 18, weight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.background(colors.secondary, RoundedCornerShape(8.dp)).padding(8.dp)) {
                        AppIcon(if (isDark) "moon" else "sunny", 18, colors.text)
                    }
                    AppText("Dark Mode", weight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    AppSwitch("Dark Mode", isDark) { selectTheme(if (it) "Dark" else "Light") }
                }
            }
            AppCard(padding = PaddingValues(20.dp)) {
                AppText("Bottom Bar", 18, weight = FontWeight.SemiBold)
                AppText("Home and Profile stay fixed. Choose the three middle slots.", color = colors.muted,
                    modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
                slots.forEachIndexed { index, value ->
                    AppText("Slot ${index + 1}", 12, colors.muted, FontWeight.SemiBold,
                        modifier = Modifier.padding(top = if (index == 0) 0.dp else 14.dp, bottom = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tabOptions.forEach { (option, icon) ->
                            val active = option == value
                            AppButton(option, {
                                val changed = slots.toMutableList().apply { set(index, option) }
                                ledger.setting("tabs", json("slots" to JSONArray(changed)))
                            }, icon = icon, radius = 99, size = 12, vertical = 8, horizontal = 12,
                                tint = if (active) colors.primary else colors.secondary,
                                foreground = if (active) colors.foreground else colors.text)
                        }
                    }
                }
            }
            ProfileSmsCard(ledger, revision, go, feedback)
            ProfileLink("Add recent transactions widget", icon = "grid-outline") {
                val manager = AppWidgetManager.getInstance(ledger.activity)
                if (!manager.isRequestPinAppWidgetSupported ||
                    !manager.requestPinAppWidget(ComponentName(ledger.activity, TransactionsWidget::class.java), null, null)) {
                    feedback("Add Recent transactions from your launcher’s widget picker.")
                }
            }
            AppCard(padding = PaddingValues(horizontal = 16.dp)) {
                val updateStatus = remember(revision) { ledger.app.updater.summary().ifBlank { "Version ${BuildConfig.VERSION_NAME}" } }
                ProfileLink("App updates", icon = "cloud-download-outline", detail = updateStatus) { go("App updates") }
                HorizontalDivider(color = colors.border)
                ProfileLink("Balances") { go("Balances") }
                HorizontalDivider(color = colors.border)
                ProfileLink("Categories") { go("Categories") }
            }
            if (ledger.cloud) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .border(1.dp, colors.error, RoundedCornerShape(12.dp)).clickable(role = Role.Button) { confirm = true }
                    .padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    AppIcon("log-out-outline", 20, colors.error)
                    AppText("Sign Out", 16, colors.error, FontWeight.SemiBold)
                }
            } else AppButton("Sign in to an account", { go("Sign in") }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(18.dp))
        }
    }
    if (confirm) Confirm("Sign Out", "Are you sure you want to sign out of Expenser?",
        "Sign Out", { confirm = false }, icon = "log-out-outline", destructive = true, apply = signOut)
}

@Composable
internal fun AppSwitch(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    val colors = appColors
    Switch(checked, change, modifier = Modifier.semantics { contentDescription = label }, enabled = enabled,
        colors = SwitchDefaults.colors(checkedThumbColor = colors.card, checkedTrackColor = colors.primary,
            uncheckedThumbColor = colors.card, uncheckedTrackColor = colors.border, uncheckedBorderColor = colors.border))
}

@Composable
private fun ProfileLink(label: String, count: Int = 0, icon: String? = null, detail: String? = null, action: () -> Unit) {
    val colors = appColors
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = action).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) AppIcon(icon, 17, colors.primary)
        Column(Modifier.weight(1f)) {
            AppText(label, weight = FontWeight.Medium)
            if (detail != null) AppText(detail, 12, colors.muted)
        }
        if (count > 0) AppText(count.toString(), color = colors.muted)
        AppIcon("chevron-forward", 15, colors.muted)
    }
}

@Composable
private fun ProfileSmsCard(ledger: Ledger, revision: Long, go: (String) -> Unit, feedback: (String) -> Unit) {
    val colors = appColors
    val scope = rememberCoroutineScope()
    val enabled = remember(ledger, revision) { smsEnabled(ledger.app, ledger.owner) }
    val reviews = remember(ledger, revision) { ledger.data.list(ledger.owner, "reviews").size }
    val queued = remember(ledger, revision) { ledger.data.list(ledger.owner, "sms").count { !it.optBoolean("done") } }
    val pending = remember(ledger, revision) { ledger.transactions.count { it.text("reviewStatus") == "needs_category" } }
    var scanning by remember { mutableStateOf(false) }
    var permissionRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(ledger.activity) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) permissionRevision++
        }
        ledger.activity.lifecycle.addObserver(observer)
        onDispose { ledger.activity.lifecycle.removeObserver(observer) }
    }
    val listenerAllowed = remember(permissionRevision) {
        ledger.activity.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(
            android.content.ComponentName(ledger.activity, SmsNotificationListener::class.java))
    }
    val reminders = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { SyncWorker.enqueue(ledger.app) }
    val incoming = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ledger.activity,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            reminders.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    fun scan() {
        scope.launch {
            scanning = true
            val result = runCatching { withContext(Dispatchers.IO) { importInbox(ledger.activity, 7) } }
            scanning = false
            feedback(result.fold({ "$it messages queued for checking" }, { "Could not scan SMS. Please try again." }))
        }
    }
    val inbox = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) scan() else feedback("Allow SMS access to scan recent messages.")
    }
    AppCard(padding = PaddingValues(horizontal = 16.dp)) {
        Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppText("Bank SMS import", 16, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            AppSwitch("SMS import", enabled, ledger.cloud) {
                setSmsEnabled(ledger.app, ledger.owner, it)
                if (it) incoming.launch(Manifest.permission.RECEIVE_SMS)
            }
        }
        if (!listenerAllowed) AppText("Notification access is off.", 13, colors.muted)
        if (queued > 0) AppText("$queued waiting", 13, colors.muted)
        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled && !scanning, role = Role.Button) {
            if (ContextCompat.checkSelfPermission(ledger.activity, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) scan()
            else inbox.launch(Manifest.permission.READ_SMS)
        }, contentAlignment = Alignment.CenterStart) {
            AppText(if (scanning) "Scanning…" else "Scan past 7 days",
                color = colors.primary.copy(alpha = if (enabled) 1f else .5f), weight = FontWeight.SemiBold)
        }
        HorizontalDivider(color = colors.border)
        ProfileLink("Review messages", reviews) { go("SMS review") }
        if (pending > 0) {
            HorizontalDivider(color = colors.border)
            ProfileLink("Categorize transactions", pending) { go("Needs category") }
        }
        if (!listenerAllowed) {
            HorizontalDivider(color = colors.border)
            ProfileLink("Notification access") { ledger.activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        if (enabled) {
            HorizontalDivider(color = colors.border)
            ProfileLink("SMS permissions and history") { go("Bank SMS import") }
        }
    }
}

@Composable
internal fun AccountPage(ledger: Ledger, revision: Long) {
    val profile = remember(ledger, revision) { ledger.profile }
    var name by rememberSaveable { mutableStateOf<String?>(null) }
    var occupation by rememberSaveable { mutableStateOf<String?>(null) }
    PageBody {
        Field("Name", name ?: profile.text("name")) { name = it }
        Field("Occupation", occupation ?: profile.text("occupation")) { occupation = it }
        Action("Save profile", name != null || occupation != null) {
            ledger.profile(json("name" to (name ?: profile.text("name")).trim().take(120),
                "occupation" to (occupation ?: profile.text("occupation")).trim().take(120), "onboarded" to true))
            name = null
            occupation = null
        }
    }
}

@Composable
internal fun SettingsLink(label: String, go: (String) -> Unit, status: String = "") {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
        .clickable(role = Role.Button) { go(label) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            if (status.isNotBlank()) Muted(status)
        }
        Icon(Icons.Outlined.ChevronRight, null)
    }
}

@Composable
internal fun SmsPage(ledger: Ledger, revision: Long, go: (String) -> Unit, feedback: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val enabled = remember(ledger, revision) { smsEnabled(ledger.app, ledger.owner) }
    val data = remember(ledger, revision) { ledger.data.list(ledger.owner, "sms") }
    val reviews = remember(ledger, revision) { ledger.data.list(ledger.owner, "reviews") }
    var scanning by remember { mutableStateOf(false) }
    var lookback by rememberSaveable { mutableStateOf("7 days") }
    fun scan() {
        scanning = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { importInbox(ledger.activity, lookback.substringBefore(' ').toInt()) } }
            scanning = false
            feedback(if (result.isSuccess) "Inbox scan complete. Saved messages will be processed when connected."
                else "The inbox could not be read. Check SMS permission.")
        }
    }
    var permissionRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(ledger.activity) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) permissionRevision++
        }
        ledger.activity.lifecycle.addObserver(observer)
        onDispose { ledger.activity.lifecycle.removeObserver(observer) }
    }
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(ledger.activity, permission) == PackageManager.PERMISSION_GRANTED
    val smsAllowed = remember(permissionRevision) { granted(Manifest.permission.RECEIVE_SMS) }
    val remindersAllowed = remember(permissionRevision) {
        Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
    }
    val listenerAllowed = remember(permissionRevision) {
        ledger.activity.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(
            android.content.ComponentName(ledger.activity, SmsNotificationListener::class.java))
    }
    val receiver = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionRevision++ }
    val reader = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) scan() else feedback("Allow SMS access to scan your inbox.")
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionRevision++; SyncWorker.enqueue(ledger.activity) }
    PageBody {
        Panel {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Heading("Automatic import")
                Switch(modifier = Modifier.semantics { contentDescription = "Automatic import" },
                    checked = enabled, enabled = ledger.cloud, onCheckedChange = {
                    setSmsEnabled(ledger.app, ledger.owner, it)
                    if (it) receiver.launch(Manifest.permission.RECEIVE_SMS)
                })
            }
            Muted(if (ledger.cloud) "Expenser sends matching bank messages for parsing and saves the resulting transactions."
                else "Sign in to parse bank messages using the Expenser server.")
            if (!ledger.cloud) TextButton(onClick = { go("Sign in") }) { Text("Sign in") }
            if (enabled) {
                SettingsLink("Incoming SMS", { receiver.launch(Manifest.permission.RECEIVE_SMS) },
                    if (smsAllowed) "Allowed" else "Permission needed")
                SettingsLink("SMS notification access", {
                    ledger.activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }, if (listenerAllowed) "Allowed" else "Optional fallback")
                if (Build.VERSION.SDK_INT >= 33) SettingsLink("Category reminders",
                    { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    if (remindersAllowed) "Allowed" else "Permission needed")
            }
        }
        if (enabled) {
            Panel {
                Heading("Import an existing message")
                OptionField("Inbox history", lookback, listOf("7 days", "30 days", "90 days")) { lookback = it }
                Action(if (scanning) "Scanning inbox" else "Scan inbox", !scanning) {
                    if (ContextCompat.checkSelfPermission(ledger.activity, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) scan()
                    else reader.launch(Manifest.permission.READ_SMS)
                }
                Muted("${data.count { !it.optBoolean("done") }} waiting to process")
            }
        }
        Panel {
            Heading("Manual review")
            Muted("${reviews.size} messages")
            SettingsLink("Review saved messages", { go("SMS review") })
            val pending = remember(ledger, revision) { ledger.transactions.count { it.text("reviewStatus") == "needs_category" } }
            if (pending > 0) SettingsLink("Categorize transactions ($pending)", { go("Needs category") })
        }
    }
}

@Composable
internal fun ReviewPage(ledger: Ledger, revision: Long, close: () -> Unit) {
    val reviews = remember(ledger, revision) { ledger.data.list(ledger.owner, "reviews").asReversed() }
    val colors = appColors
    var discard by remember { mutableStateOf<JSONObject?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val retryable = reviews.count { it.has("envelope") && it.text("sourceKey").isNotBlank() }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIconButton("close", "Close notification review", close, 24)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AppText("Notification Review", 22, weight = FontWeight.Bold)
                AppText("${reviews.size} to review · $retryable retryable", 12, colors.muted)
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (reviews.isEmpty()) item {
                AppCard(padding = PaddingValues(28.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        AppIcon("checkmark-circle-outline", 40, colors.success)
                        AppText("Nothing needs review", 17, weight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                        AppText("Uncertain transaction messages will appear here instead of being discarded.",
                            color = colors.muted, align = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            items(reviews, key = { it.text("_id") }) { row ->
                AppCard {
                    val id = row.text("_id")
                    val retrying = ledger.data.get(ledger.owner, "sms", id)?.optBoolean("done") == false
                    val sender = row.text("bankName").ifBlank { row.text("sender") }.ifBlank {
                        row.optJSONObject("envelope")?.text("sender").orEmpty().ifBlank { "Bank message" }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AppText(sender, 16, weight = FontWeight.Bold)
                            val kind = row.text("eventType").replace('_', ' ').ifBlank { "Needs review" }
                            AppText("$kind · ${row.text("parser").ifBlank { "local" }}", 12, colors.muted)
                        }
                        if (!row.isNull("amount")) AppText(money(row.number("amount")), weight = FontWeight.Bold)
                    }
                    AppText(row.text("summary").ifBlank { "Bank message" }, modifier = Modifier.padding(top = 12.dp))
                    if (row.text("failureReason").isNotBlank()) AppText(row.text("failureReason"), 12, colors.warning,
                        modifier = Modifier.padding(top = 8.dp))
                    if (row.text("message").isNotBlank()) AppText(row.text("message"), 12, colors.muted,
                        lines = 3, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton("Add transaction", { selected = id }, horizontal = 12, enabled = !retrying)
                        AppButton(if (retrying) "Waiting to retry" else "Retry", {
                            ledger.data.retryMessage(ledger.owner, id)
                            SyncWorker.enqueue(ledger.app)
                        }, horizontal = 12, outlined = true,
                            enabled = !retrying && row.has("envelope") && smsEnabled(ledger.app, ledger.owner))
                        TextButton(onClick = { discard = row }, enabled = !retrying) {
                            AppText("Dismiss", color = colors.error, weight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
    reviews.find { it.text("_id") == selected }?.let { row ->
        key(selected) { ConvertMessage(ledger, row) { selected = null } }
    }
    discard?.let { row ->
        Confirm("Dismiss this message?", "Remove it from manual review.", "Dismiss", { discard = null }) {
            ledger.data.remove(ledger.owner, "reviews", row.text("_id"))
            discard = null
        }
    }
}

@Composable
private fun ConvertMessage(ledger: Ledger, row: JSONObject, close: () -> Unit) {
    val colors = appColors
    val credit = Regex("credit|refund|reversal|lien_removed", RegexOption.IGNORE_CASE).containsMatchIn(row.text("eventType"))
    var type by rememberSaveable { mutableStateOf(if (credit) "income" else "expense") }
    var amount by rememberSaveable { mutableStateOf(row.text("amount")) }
    var description by rememberSaveable { mutableStateOf(row.text("summary")) }
    var category by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    AppDialog("Add transaction", "Check the details before saving.", close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in listOf("expense", "income")) {
                    val active = option == type
                    AppButton(option.titleCase(), { type = option }, Modifier.weight(1f),
                        tint = if (active) colors.primary else colors.secondary,
                        foreground = if (active) colors.foreground else colors.text)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppText("Amount", 13, colors.muted, FontWeight.SemiBold)
                AppInput(amount, { amount = it }, "0.00", label = "Amount", radius = 10, padding = PaddingValues(12.dp),
                    options = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppText("Description (optional)", 13, colors.muted, FontWeight.SemiBold)
                AppInput(description, { description = it }, "What was this for?",
                    label = "Description (optional)", radius = 10, padding = PaddingValues(12.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppText("Category", 13, colors.muted, FontWeight.SemiBold)
                AppInput(category, { category = it }, "e.g. Food", label = "Category", radius = 10, padding = PaddingValues(12.dp))
            }
            if (error.isNotBlank()) AppText(error, color = colors.error)
            AppButton("Save transaction", {
                val value = amount.trim().toDoubleOrNull()
                if (value == null || !value.isFinite() || value <= 0 || value > 1e12) error = "Enter a valid amount."
                else if (category.isBlank()) error = "Enter a category."
                else {
                    val date = sequenceOf(row.text("occurredAt"), row.text("capturedAt"))
                        .firstOrNull { runCatching { Instant.parse(it) }.isSuccess } ?: Instant.now().toString()
                    val payload = json("type" to type, "amount" to value, "description" to description.trim().take(200),
                        "category" to category.trim().take(80), "paymentMethod" to "bank", "splitAmount" to 0,
                        "date" to date, "importSource" to "sms_notification",
                        "importSourceKey" to row.text("sourceKey").ifBlank { row.text("_id") },
                        "importedAccountSuffix" to row.opt("accountSuffix"), "importedBankConfidence" to row.opt("confidence"))
                    ledger.save("transactions", payload, reviewId = row.text("_id"))
                    close()
                }
            }, Modifier.fillMaxWidth(), radius = 12, size = 16, vertical = 14)
        }
    }
}

@Composable
internal fun CategoryPage(ledger: Ledger, revision: Long) {
    val saved = remember(ledger, revision) { ledger.data.list(ledger.owner, "categories") }
    var type by rememberSaveable { mutableStateOf("Expense") }
    var name by rememberSaveable { mutableStateOf("") }
    var color by rememberSaveable { mutableStateOf("Gray") }
    var error by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf<JSONObject?>(null) }
    val colors = mapOf("Gray" to "#6b7280", "Green" to "#22c55e", "Blue" to "#3b82f6", "Orange" to "#f97316", "Pink" to "#ec4899")
    val active = type.lowercase()
    PageBody {
        ChoiceChips("Transaction type", type, listOf("Expense", "Income")) { type = it }
        Panel {
            Heading("Add a category")
            Field("Category name", name) { name = it }
            OptionField("Color", color, colors.keys.toList()) { color = it }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            Action("Add category", name.isNotBlank()) {
                val label = name.trim()
                if (label.length > 80 || ledger.categories(active, saved).any { it.equals(label, true) }) {
                    error = "Use a new category name with at most 80 characters."
                } else {
                    ledger.save("categories", json("name" to label, "type" to active, "color" to colors.getValue(color)))
                    name = ""
                    error = ""
                }
            }
        }
        val custom = saved.filter { it.text("type") == active }
        Panel {
            Heading("$type categories")
            ledger.categories(active, saved).forEach { label ->
                val row = custom.find { it.text("name") == label }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val tint = runCatching { Color(android.graphics.Color.parseColor(row?.text("color").orEmpty())) }
                        .getOrDefault(MaterialTheme.colorScheme.outline)
                    Box(Modifier.size(10.dp).background(tint, CircleShape))
                    Text(label, Modifier.weight(1f))
                    if (row != null && label != IGNORED_CATEGORY) TextButton(onClick = { remove = row }) { Text("Remove") }
                }
            }
        }
    }
    remove?.let { row ->
        Confirm("Remove ${row.text("name")}?", "Existing transactions keep their category names.", "Remove", { remove = null }) {
            ledger.delete("categories", row.text("_id"))
            remove = null
        }
    }
}

@Composable
internal fun BalancePrompt(ledger: Ledger, revision: Long, visible: Boolean) {
    val online = onlineStatus()
    val colors = appColors
    val hidden = remember(ledger, revision) { ledger.setting("privacy").optBoolean("hidden") }
    val queued = remember(ledger, revision) { ledger.data.list(ledger.owner, "sms").any { !it.optBoolean("done") } }
    val alerts = remember(ledger, revision) {
        ledger.data.list(ledger.owner, "alerts").filter { it.text("status") == "pending" }
            .sortedByDescending { it.text("createdAt") }
    }
    var active by rememberSaveable(ledger.owner) { mutableStateOf<String?>(null) }
    val latest = alerts.firstOrNull()
    LaunchedEffect(ledger, latest?.text("_id"), visible, online, hidden, queued) {
        val id = latest?.text("_id") ?: return@LaunchedEffect
        if (active == null && visible && online && !hidden && !queued &&
            ledger.setting("balance-prompt").text("last") != id) {
            active = id
            ledger.setting("balance-prompt", json("last" to id))
        }
    }
    val alert = alerts.firstOrNull { it.text("_id") == active } ?: return
    if (!visible || hidden) return
    fun resolve(action: String, result: String) {
        ledger.action("alerts", alert.copy().put("status", result), json("id" to active, "action" to action))
        active = null
    }
    AppDialog("Check your bank balance",
        "Your latest bank SMS shows a different balance. Choose which balance Expenser should use.",
        { active = null }, maxWidth = 400, showClose = false, titleSize = 21) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.fillMaxWidth().background(colors.secondary, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp)) {
                listOf("Latest bank SMS" to "bankBalance", "Expenser" to "expectedBalance").forEachIndexed { index, (label, key) ->
                    if (index > 0) HorizontalDivider(color = colors.border)
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppText(label, color = colors.muted, modifier = Modifier.weight(1f))
                        AppText(money(alert.number(key)), 17, weight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(1.dp))
            AppButton("Use bank balance", { resolve("apply", "applied") }, Modifier.fillMaxWidth(), size = 15, vertical = 13)
            AppButton("Keep Expenser balance", { resolve("keep", "kept") }, Modifier.fillMaxWidth(), size = 15, vertical = 13,
                tint = colors.secondary, foreground = colors.text)
            AppButton("Later", { active = null }, Modifier.fillMaxWidth(), size = 15, vertical = 12,
                tint = colors.card, foreground = colors.muted)
        }
    }
}

@Composable
internal fun BalancePage(ledger: Ledger, revision: Long) {
    val snapshot = rememberLedgerTransactions(ledger, revision)
    val balances = remember(ledger, revision, snapshot) { snapshot?.let(ledger::balances) }
    val alerts = remember(ledger, revision) { ledger.data.list(ledger.owner, "alerts").filter { it.text("status") == "pending" } }
    var method by rememberSaveable { mutableStateOf(ledger.methods.first()) }
    var value by rememberSaveable { mutableStateOf("") }
    val effective = value.trim().toDoubleOrNull()
    var correction by remember { mutableStateOf<JSONObject?>(null) }
    PageBody {
        for (alert in alerts) Panel {
            Heading("Reported bank balance")
            Muted("Expenser shows ${money(alert.number("expectedBalance"))}. Your bank reported ${money(alert.number("bankBalance"))}.")
            Button(onClick = { correction = alert }) { Text("Use bank balance") }
            TextButton(onClick = {
                ledger.action("alerts", alert.copy().put("status", "kept"), json("id" to alert.text("_id"), "action" to "keep"))
            }) { Text("Keep my balance") }
        }
        Panel {
            Heading("Current balances")
            for (key in ledger.methods) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(paymentName(key))
                    Text(money(balances?.get(key) ?: 0.0))
                }
            }
        }
        Panel {
            Heading("Set current balance")
            OptionField("Payment method", paymentName(method), ledger.methods.map(::paymentName)) {
                method = ledger.methods.first { key -> paymentName(key) == it }
            }
            Muted("Current balance · ${money(balances?.get(method) ?: 0.0)}")
            NumericField("New balance", value, currency = true, imeAction = androidx.compose.ui.text.input.ImeAction.Done) { value = it }
            Action("Save balance", balances != null && effective != null && effective.isFinite() && kotlin.math.abs(effective) <= 100_000_000) {
                if (effective != null) {
                    ledger.setting("opening-$method", json("date" to nowIso(), "value" to effective))
                    if (ledger.cloud) ledger.profile(json("balances" to json(method to effective)))
                    value = ""
                }
            }
        }
    }
    correction?.let { alert ->
        Confirm("Use bank balance?", "Set the bank balance to ${money(alert.number("bankBalance"))}.", "Apply", { correction = null }) {
            ledger.action("alerts", alert.copy().put("status", "applied"), json("id" to alert.text("_id"), "action" to "apply"))
            correction = null
        }
    }
}
