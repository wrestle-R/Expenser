@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rdp.expenser.lite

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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun ProfilePage(ledger: Ledger, revision: Long, go: (String) -> Unit, mode: String,
    selectTheme: (String) -> Unit, signOut: () -> Unit) {
    val profile = remember(ledger, revision) { ledger.profile }
    var name by rememberSaveable { mutableStateOf<String?>(null) }
    var occupation by rememberSaveable { mutableStateOf<String?>(null) }
    var methods by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    PageBody {
        val updateStatus = remember(revision) { ledger.app.updater.summary().ifBlank { "Version ${BuildConfig.VERSION_NAME}" } }
        Panel { SettingsLink("App updates", go, updateStatus) }
        Panel {
            Heading("Your profile")
            val account = ledger.app.remote.session()?.optJSONObject("user")?.text("email").orEmpty()
            Muted(account.ifBlank { "Data saved on this device" })
            Field("Name", name ?: profile.text("name")) { name = it }
            Field("Occupation", occupation ?: profile.text("occupation")) { occupation = it }
            Action("Save profile", name != null || occupation != null) {
                ledger.profile(json("name" to (name ?: profile.text("name")).trim().take(120),
                    "occupation" to (occupation ?: profile.text("occupation")).trim().take(120),
                    "onboarded" to true))
                name = null
                occupation = null
            }
        }
        Panel {
            Heading("Payment methods")
            val selected = methods?.split(",") ?: ledger.methods
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                paymentMethods.forEach { key ->
                    FilterChip(key in selected, onClick = {
                        val changed = if (key in selected) selected - key else selected + key
                        if (changed.isNotEmpty()) methods = changed.joinToString(",")
                    }, label = { Text(paymentName(key)) }, leadingIcon = if (key in selected) ({
                        Icon(Icons.Outlined.Check, contentDescription = null, Modifier.size(16.dp))
                    }) else null)
                }
            }
            if (methods != null) Action("Save payment methods") {
                ledger.profile(json("paymentMethods" to JSONArray(selected)))
                methods = null
            }
        }
        ChoiceChips("Appearance", mode.ifBlank { "System" }, listOf("System", "Light", "Dark"), selectTheme)
        Panel {
            Heading("Ledger")
            SettingsLink("Balances", go)
            SettingsLink("Categories", go)
            SettingsLink("Bank SMS import", go)
            SettingsLink("Navigation", go)
        }
        Panel {
            Heading("Expenser on Android")
            TextButton(onClick = {
                val manager = AppWidgetManager.getInstance(ledger.activity)
                if (manager.isRequestPinAppWidgetSupported) {
                    manager.requestPinAppWidget(ComponentName(ledger.activity, TransactionsWidget::class.java), null, null)
                }
            }) { Text("Add recent transactions widget") }
        }
        if (ledger.cloud) TextButton(onClick = { confirm = true }) { Text("Sign out") }
        else Action("Sign in to an account") { go("Sign in") }
    }
    if (confirm) Confirm("Sign out?", "Your saved account data will be available when you sign in again.",
        "Sign out", { confirm = false }, signOut)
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
    val enabled = remember(ledger, revision) { ledger.setting("imports").optBoolean("enabled") }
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
        androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(ledger.activity).contains(ledger.activity.packageName)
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
internal fun ReviewPage(ledger: Ledger, revision: Long, add: (JSONObject) -> Unit) {
    val reviews = remember(ledger, revision) { ledger.data.list(ledger.owner, "reviews").asReversed() }
    var discard by remember { mutableStateOf<JSONObject?>(null) }
    PageBody {
        if (reviews.isEmpty()) Panel {
            Heading("No messages to review")
            Muted("Messages that need manual attention will appear here.")
        }
        for (row in reviews) Panel {
            val id = row.text("_id")
            val retrying = ledger.data.get(ledger.owner, "sms", id)?.optBoolean("done") == false
            Heading(row.text("summary").take(160).ifBlank { "Bank message" })
            Muted(row.text("message"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { add(row) }, enabled = !retrying) { Text("Add transaction") }
                if (row.has("envelope") && smsEnabled(ledger.app, ledger.owner)) {
                    TextButton(onClick = {
                        ledger.data.retryMessage(ledger.owner, id)
                        SyncWorker.enqueue(ledger.app)
                    }, enabled = !retrying) { Text(if (retrying) "Waiting to retry" else "Retry parsing") }
                }
                TextButton(onClick = { discard = row }, enabled = !retrying) { Text("Dismiss") }
            }
        }
    }
    discard?.let { row ->
        Confirm("Dismiss this message?", "Remove it from manual review.", "Dismiss", { discard = null }) {
            ledger.data.remove(ledger.owner, "reviews", row.text("_id"))
            discard = null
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
                if (label.length > 80 || ledger.categories(active).any { it.equals(label, true) }) {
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
            ledger.categories(active).forEach { label ->
                val row = custom.find { it.text("name") == label }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val tint = runCatching { Color(android.graphics.Color.parseColor(row?.text("color").orEmpty())) }
                        .getOrDefault(MaterialTheme.colorScheme.outline)
                    Box(Modifier.size(10.dp).background(tint, CircleShape))
                    Text(label, Modifier.weight(1f))
                    if (row != null) TextButton(onClick = { remove = row }) { Text("Remove") }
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
internal fun BalancePage(ledger: Ledger, revision: Long) {
    val rows = remember(ledger, revision) { ledger.transactions }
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
                    Text(money(ledger.balance(key, rows)))
                }
            }
        }
        Panel {
            Heading("Set current balance")
            OptionField("Payment method", paymentName(method), ledger.methods.map(::paymentName)) {
                method = ledger.methods.first { key -> paymentName(key) == it }
            }
            Muted("Current balance · ${money(ledger.balance(method, rows))}")
            NumericField("New balance", value, currency = true, imeAction = androidx.compose.ui.text.input.ImeAction.Done) { value = it }
            Action("Save balance", effective != null && effective.isFinite() && kotlin.math.abs(effective) <= 100_000_000) {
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

@Composable
internal fun TabPage(ledger: Ledger, revision: Long) {
    val options = listOf("Transactions", "Workflows", "Analysis")
    val selected = remember(ledger, revision) {
        ledger.setting("tabs").optJSONArray("items").strings().ifEmpty { listOf("Home") + options + "Profile" }
    }
    PageBody {
        Heading("Show in the bottom bar")
        Muted("Home and Profile stay in the bottom bar.")
        options.forEach { label ->
            val active = label in selected
            Panel {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(active, role = Role.Switch) {
                    val changed = if (it) selected + label else selected - label
                    ledger.setting("tabs", json("items" to JSONArray(listOf("Home") + options.filter(changed::contains) + "Profile")))
                }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (label == "Transactions") "Activity" else label)
                    Switch(active, onCheckedChange = null)
                }
            }
        }
    }
}
