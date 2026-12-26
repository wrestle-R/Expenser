@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rdp.expenser

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun JSONObject.net(): Double {
    val amount = number("amount")
    return if (text("type") == "income") amount else -amount + number("splitAmount")
}

private val shortDateFormatter = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
private val reminderTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
private val analysisMonthFormatter = java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy")

internal fun Ledger.balances(rows: List<JSONObject>): Map<String, Double> {
    val accounts = profile.optJSONArray("balanceAccounts").objects().associateBy { it.text("paymentMethod") }
    val localSettings = methods.associateWith { setting("opening-$it") }
    val pending = if (cloud && localSettings.values.any { it.has("value") }) data.edits(owner, "profile") else emptyList()
    val openings = methods.associateWith { method ->
        val account = accounts[method]
        val local = localSettings.getValue(method)
        val override = local.has("value") && (!cloud ||
            pending.any { it.body.optJSONObject("balances")?.has(method) == true })
        val value = if (override) local.number("value") else account?.number("openingBalance") ?: 0.0
        val date = if (override) local.text("date") else account?.text("openingAt").orEmpty()
        value to runCatching { java.time.Instant.parse(date) }.getOrNull()
    }
    val posted = openings.mapValues { 0.0 }.toMutableMap()
    val splitwise = openings["splitwise"]
    val splitwiseCutoff = splitwise?.second
    var receivables = 0.0
    for (row in rows) {
        if (row.text("deletedAt").isNotBlank()) continue
        val method = row.text("paymentMethod")
        val account = openings[method]
        val cutoff = account?.second
        val expense = row.text("type") == "expense"
        val date = if (cutoff != null || (expense && splitwiseCutoff != null)) {
            runCatching { java.time.Instant.parse(row.text("date")) }.getOrNull()
        } else null
        if (account != null && (cutoff == null || date != null && date > cutoff)) {
            val amount = if (row.text("type") == "income") row.number("amount") else -row.number("amount")
            posted[method] = posted.getValue(method) + amount
        }
        if (expense && splitwise != null && (splitwiseCutoff == null || date != null && date > splitwiseCutoff)) {
            receivables += row.number("splitAmount")
        }
    }
    return openings.mapValues { (method, opening) ->
        opening.first + posted.getValue(method) + if (method == "splitwise") receivables else 0.0
    }
}

@Composable
internal fun HomePage(ledger: Ledger, revision: Long, go: (String) -> Unit, log: (JSONObject) -> Unit) {
    val snapshot = rememberLedgerTransactions(ledger, revision)
    val waiting = remember(ledger, revision) {
        if (smsEnabled(ledger.app, ledger.owner)) ledger.data.pendingSms(ledger.owner) else 0
    }
    val rows = snapshot.orEmpty()
    val workflows = remember(revision, ledger) { ledger.data.list(ledger.owner, "workflows") }
    val balances = remember(revision, ledger, rows) { ledger.balances(rows) }
    val hidden = ledger.setting("privacy").optBoolean("hidden")
    val online = onlineStatus()
    val colors = appColors
    Column(Modifier.fillMaxSize()) {
        AppHeader("Expenser", small = true) {
            PrivacyAction(ledger, hidden)
            StatusDot(if (online) colors.success else colors.muted, 6)
            AppText(if (online) "Online" else "Offline", 12, colors.muted)
        }
        if (snapshot == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 28.dp)) {
            val firstName = ledger.profile.text("name").trim().substringBefore(' ')
            AppText(if (firstName.isEmpty()) "Hey." else "Hey, $firstName.", 24, weight = FontWeight.Bold)
            AppText(when {
                waiting > 0 -> smsProgress(waiting, online)
                online -> "Your money, at a glance."
                else -> "Saved on this device. Changes sync when you’re back online."
            },
                color = colors.muted, modifier = Modifier.padding(top = 4.dp, bottom = 24.dp))

            ScheduledReminders(ledger, revision)
            AppCard(padding = PaddingValues(20.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        AppText("Total Balance", color = colors.muted, weight = FontWeight.Medium)
                        AppText(ledgerAmount(balances.values.sum(), hidden), 36, weight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    AppButton("Add", { go("Add transaction") }, icon = "add")
                }
                AppText("Across ${balances.size} payment method" + if (balances.size == 1) "" else "s",
                    12, colors.muted, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(16.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= 292.dp && LocalDensity.current.fontScale < 1.5f) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (group in balances.entries.chunked(columns)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            for ((method, balance) in group) {
                                AppCard(Modifier.weight(1f), radius = 12, onClick = { go("Balances") }) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        PaymentGlyph(method, 18, 8)
                                        AppText(paymentName(method), weight = FontWeight.Medium)
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    AppText(ledgerAmount(balance, hidden), 20, weight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            if (workflows.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                HomeSectionLabel("Quick Actions") { go("Workflows") }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (workflow in workflows.take(5)) {
                        val ink = if (workflow.text("type") == "income") colors.success else colors.error
                        AppCard(Modifier.width(160.dp), radius = 12, onClick = { log(workflow) }) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon("flash", 16, ink)
                                AppText(workflow.text("name"), weight = FontWeight.SemiBold, lines = 1)
                            }
                            AppText(workflow.text("description"), 12, colors.muted, lines = 1,
                                modifier = Modifier.padding(top = 4.dp))
                            if (workflow.number("amount") > 0.0) AppText(signedAmount(workflow, hidden), 16, ink,
                                FontWeight.SemiBold, Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            HomeSectionLabel("Recent Transactions") { go("Transactions") }
            AppCard(padding = PaddingValues(0.dp)) {
                if (rows.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AppText("No transactions yet.", color = colors.muted)
                        Spacer(Modifier.height(12.dp))
                        AppButton("Add your first transaction", { go("Add transaction") })
                    }
                }
                rows.take(5).forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider(color = colors.border)
                    LedgerTransaction(row, hidden, compact = true, modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
}

internal fun ledgerAmount(value: Double, hidden: Boolean) = if (hidden) "₹••••••" else money(value)
private fun signedAmount(row: JSONObject, hidden: Boolean) =
    (if (row.text("type") == "income") "+" else "-") + ledgerAmount(row.number("amount"), hidden)

@Composable
internal fun PrivacyAction(ledger: Ledger, hidden: Boolean) {
    AppIconButton(if (hidden) "eye-off" else "eye", if (hidden) "Show balances" else "Hide balances",
        { ledger.setting("privacy", json("hidden" to !hidden)) })
}

@Composable
internal fun PaymentGlyph(method: String, size: Int, padding: Int) {
    val tint = appColors.payment(method)
    Box(Modifier.background(tint.copy(alpha = appColors.accentAlpha), RoundedCornerShape(8.dp)).padding(padding.dp)) {
        AppIcon(paymentIcons[method] ?: "card", size, tint)
    }
}

@Composable
private fun HomeSectionLabel(title: String, onViewAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        AppText(title, 18, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        AppText("View All", color = appColors.primary, modifier = Modifier.clickable(onClick = onViewAll))
    }
}

@Composable
private fun LedgerTransaction(row: JSONObject, hidden: Boolean, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = appColors
    val income = row.text("type") == "income"
    val ink = if (income) colors.success else colors.error
    val pending = row.text("reviewStatus") == "needs_category"
    val date = row.day()?.format(shortDateFormatter)
    val metadata = listOfNotNull(paymentName(row.text("paymentMethod")), date.takeUnless { it.isNullOrBlank() },
        "Choose category".takeIf { pending && compact }).joinToString(" · ")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.background(ink.copy(alpha = colors.accentAlpha), RoundedCornerShape(if (compact) 8.dp else 10.dp))
            .padding(if (compact) 8.dp else 10.dp)) {
            AppIcon(if (income) "trending-up" else "trending-down", if (compact) 16 else 20, ink)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            AppText(row.label(), if (compact) 14 else 15, weight = if (compact) FontWeight.Medium else FontWeight.SemiBold, lines = 1)
            AppText(metadata, 12, colors.muted)
            if (!compact && pending) AppText("Choose category", 11, colors.warning, FontWeight.SemiBold)
            if (!compact && row.text("exchangeExpenseId").isNotEmpty()) AppText("Offsets linked expense", 11, colors.bank)
        }
        Column(horizontalAlignment = Alignment.End) {
            AppText(signedAmount(row, hidden), if (compact) 14 else 16, ink,
                if (compact) FontWeight.SemiBold else FontWeight.Bold)
            if (!compact && row.number("splitAmount") > 0) {
                AppText("Split: ${ledgerAmount(row.number("splitAmount"), hidden)}", 11, colors.splitwise)
            }
        }
        if (!compact) {
            Spacer(Modifier.width(8.dp))
            AppIcon("chevron-forward", 18, colors.muted)
        }
    }
}

@Composable
private fun ScheduledReminders(ledger: Ledger, revision: Long) {
    val events = remember(ledger, revision) { ledger.data.list(ledger.owner, "events") }.filter { event ->
        runCatching { LocalDate.now(java.time.ZoneId.of(event.text("timeZone"))).toString() == event.text("localDate") }.getOrDefault(false)
    }
    if (events.isEmpty()) return
    AppCard(Modifier.padding(bottom = 16.dp)) {
        AppText("Today’s scheduled workflows", 16, weight = FontWeight.SemiBold)
        for (event in events) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = appColors.border)
            AppText(event.text("name") + " · " + ledgerAmount(event.number("amount"), ledger.setting("privacy").optBoolean("hidden")),
                weight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            val zone = event.text("timeZone")
            val time = runCatching { java.time.Instant.parse(event.text("scheduledAt")).atZone(java.time.ZoneId.of(zone))
                .format(reminderTimeFormatter) }.getOrDefault("")
            val status = when (event.text("status")) {
                "skipped" -> "Skipped today"
                "recorded" -> "Recorded"
                else -> "Will record automatically"
            }
            AppText(listOf(time, zone, status).filter(String::isNotBlank).joinToString(" · "), 12, appColors.muted)
            if (event.text("status") != "skipped") {
                AppText("Not today", color = appColors.primary, weight = FontWeight.SemiBold,
                    modifier = Modifier.clickable {
                        ledger.action("events", event.copy().put("status", "skipped"), json(
                            "workflowId" to event.text("workflowId"), "localDate" to event.text("localDate"), "action" to "skip"))
                    }.padding(vertical = 10.dp))
            }
        }
    }
}

@Composable
internal fun TransactionPage(ledger: Ledger, revision: Long, reviewFilter: Boolean, edit: (JSONObject) -> Unit, onAdd: () -> Unit) {
    val snapshot = rememberLedgerTransactions(ledger, revision)
    val waiting = remember(ledger, revision) {
        if (smsEnabled(ledger.app, ledger.owner)) ledger.data.pendingSms(ledger.owner) else 0
    }
    val rows = snapshot.orEmpty()
    val hidden = ledger.setting("privacy").optBoolean("hidden")
    val online = onlineStatus()
    val colors = appColors
    var query by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(40) }
    val pending = remember(rows) { rows.filter { it.text("reviewStatus") == "needs_category" } }
    val search = query.trim()
    val filtering = search.isNotEmpty()
    val searchable by produceState<SearchIndex?>(null, filtering, rows) {
        if (filtering) value = withContext(Dispatchers.Default) {
            SearchIndex(rows, rows.map { row ->
                ensureActive()
                row to searchText(searchFields.joinToString(" ") { row.text(it) })
            })
        }
    }
    val currentIndex = searchable?.takeIf { it.rows === rows }
    val matches by produceState<SearchMatches?>(null, currentIndex, search) {
        if (currentIndex != null && filtering) value = withContext(Dispatchers.Default) {
            val words = searchText(search).split(searchWhitespace)
            val results = currentIndex.values.mapNotNull { (row, text) ->
                ensureActive()
                row.takeIf { words.all(text::contains) }
            }
            SearchMatches(currentIndex, search, results)
        }
    }
    val result = matches?.takeIf { it.index === currentIndex && it.query == search }
    val filtered = if (filtering) result?.rows.orEmpty() else rows
    LaunchedEffect(reviewFilter, pending.firstOrNull()?.text("_id")) {
        if (reviewFilter) pending.firstOrNull()?.let(edit)
    }
    Column(Modifier.fillMaxSize()) {
        val subtitle = if (waiting > 0) smsProgress(waiting, online)
            else if (snapshot == null) "Loading transactions" else
            (if (filtering && result != null) "${filtered.size} matches · " else "") + "${rows.size} total transactions"
        AppHeader("Transactions", subtitle) {
            AppIconButton("refresh-outline", "Refresh transactions", { ledger.app.catchUpSms(); SyncWorker.enqueue(ledger.app) })
            PrivacyAction(ledger, hidden)
            AppButton("Add", onAdd, icon = "add")
        }
        if (snapshot == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        AppInput(query, { query = it; limit = 40 }, "Search description, category or amount",
            Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), label = "Search transactions",
            size = 14, radius = 10, padding = PaddingValues(12.dp), background = colors.card)
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!online) item {
                Notice("cloud-offline-outline", "Offline — changes stay on this phone and upload automatically.")
            }
            if (pending.isNotEmpty()) item {
                val count = pending.size
                Notice("pricetag-outline", "$count bank " + if (count == 1) "import needs a category" else "imports need a category") {
                    edit(pending.first())
                }
            }
            if (filtering && result == null) item {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (filtered.isEmpty()) item {
                EmptyLedger("receipt-outline", if (query.isBlank()) "No transactions yet" else "No matching transactions",
                    if (query.isBlank()) "Add your first transaction" else "Clear search",
                    { if (query.isBlank()) onAdd() else query = "" })
            }
            items(filtered.take(limit), key = { it.text("_id") }) { row ->
                AppCard(radius = 14, padding = PaddingValues(14.dp), onClick = { edit(row) }) {
                    LedgerTransaction(row, hidden, compact = false)
                }
            }
            if (filtered.size > limit) item {
                AppCard(radius = 12, onClick = { limit += 40 }) {
                    AppText("Load More (${filtered.size - limit} remaining)", color = colors.primary,
                        weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }
    }
}

private data class SearchIndex(val rows: List<JSONObject>, val values: List<Pair<JSONObject, String>>)
private data class SearchMatches(val index: SearchIndex, val query: String, val rows: List<JSONObject>)
private val searchWhitespace = Regex("\\s+")
private val searchFields = listOf("description", "category", "paymentMethod", "amount", "importedBankReference", "importedAccountSuffix")

private fun searchText(value: String) =
    java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC).lowercase(java.util.Locale.ROOT)

@Composable
private fun Notice(icon: String, text: String, click: (() -> Unit)? = null) {
    val colors = appColors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.warningBg)
        .then(if (click == null) Modifier else Modifier.clickable(onClick = click)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(icon, 18, colors.warning)
        AppText(text, if (click == null) 12 else 14, if (click == null) colors.warning else colors.text,
            if (click == null) FontWeight.Normal else FontWeight.SemiBold, Modifier.weight(1f))
        if (click != null) AppIcon("chevron-forward", 18, colors.warning)
    }
}

@Composable
private fun EmptyLedger(icon: String, title: String, action: String, onAction: () -> Unit, description: String? = null) {
    val colors = appColors
    AppCard(padding = PaddingValues(32.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            AppIcon(icon, 48, colors.muted)
            Spacer(Modifier.height(16.dp))
            AppText(title, 16, colors.muted, align = TextAlign.Center)
            if (description != null) AppText(description, color = colors.muted,
                modifier = Modifier.padding(top = 8.dp), align = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            AppButton(action, onAction, vertical = 12, horizontal = 20)
        }
    }
}

@Composable
internal fun WorkflowPage(ledger: Ledger, revision: Long, go: (String) -> Unit,
    edit: (JSONObject) -> Unit, log: (JSONObject) -> Unit) {
    val workflows = remember(revision, ledger) { ledger.data.list(ledger.owner, "workflows") }
    val hidden = ledger.setting("privacy").optBoolean("hidden")
    val online = onlineStatus()
    val colors = appColors
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    Column(Modifier.fillMaxSize()) {
        AppHeader("Workflows", "Quick actions for recurring transactions") {
            PrivacyAction(ledger, hidden)
            StatusDot(if (online) colors.success else colors.error, 10)
            Spacer(Modifier.width(4.dp))
            AppButton("Add", { go("Add workflow") }, icon = "add")
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (workflows.isEmpty()) {
                EmptyLedger("flash-outline", "No workflows yet", "Create your first workflow", { go("Add workflow") },
                    "Create workflows for quick recurring transactions")
            }
            for (item in workflows) {
                val schedule = item.optJSONObject("schedule")
                val income = item.text("type") == "income"
                val ink = if (income) colors.success else colors.error
                val method = item.text("paymentMethod")
                AppCard(onClick = { log(item) }) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.background(ink.copy(alpha = colors.accentAlpha), RoundedCornerShape(8.dp)).padding(8.dp)) {
                                    AppIcon("flash", 16, ink)
                                }
                                AppText(item.text("name"), 16, weight = FontWeight.SemiBold)
                            }
                            val scheduleText = schedule?.let {
                                val days = it.optJSONArray("days").strings().mapNotNull { day ->
                                    day.toIntOrNull()?.let(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")::getOrNull)
                                }.joinToString(", ")
                                (if (it.optBoolean("enabled", true)) "" else "Paused · ") +
                                    "$days at ${it.text("time")} (${it.text("timeZone")})"
                            }
                            AppText(listOfNotNull(item.text("description").ifBlank { null }, scheduleText).joinToString(" · "),
                                color = colors.muted, modifier = Modifier.padding(vertical = 8.dp), lines = 2)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                WorkflowTag(paymentName(method), colors.payment(method),
                                    colors.payment(method).copy(alpha = colors.accentAlpha), paymentIcons[method])
                                WorkflowTag(item.text("category"), colors.muted, colors.secondary)
                                if (item.number("splitAmount") > 0) WorkflowTag("Split: " + ledgerAmount(item.number("splitAmount"), hidden),
                                    colors.splitwise, colors.splitwise.copy(alpha = colors.accentAlpha))
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (item.number("amount") > 0) AppText(signedAmount(item, hidden), 18, ink, FontWeight.Bold)
                            AppIconButton("create-outline", "Edit workflow", { edit(item) }, tint = colors.muted)
                            if (schedule != null) {
                                val enabled = schedule.optBoolean("enabled", true)
                                AppIconButton(if (enabled) "pause-outline" else "play-outline",
                                    if (enabled) "Pause schedule" else "Resume schedule",
                                    {
                                        ledger.save("workflows", item.copy().put("schedule", schedule.copy().put("enabled", !enabled)), item)
                                    }, tint = colors.muted)
                            }
                            AppIconButton("trash-outline", "Delete workflow", { deleting = item }, 18, colors.error)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    deleting?.let { item ->
        Confirm("Delete Workflow", "Are you sure you want to delete \"${item.text("name")}\"?", "Delete", { deleting = null },
            icon = "trash-outline", destructive = true) {
            ledger.delete("workflows", item.text("_id"))
            deleting = null
        }
    }
}

@Composable
private fun WorkflowTag(label: String, ink: Color, background: Color, icon: String? = null) {
    Row(Modifier.background(background, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (icon != null) AppIcon(icon, 12, ink)
        AppText(label, 12, ink)
    }
}

@Composable
internal fun AnalysisPage(ledger: Ledger, revision: Long) {
    val snapshot = rememberLedgerTransactions(ledger, revision)
    val rows = remember(snapshot) {
        snapshot.orEmpty().filter {
            it.text("deletedAt").isBlank() && !it.text("category").trim().equals(IGNORED_CATEGORY, ignoreCase = true)
        }
    }
    val hidden = ledger.setting("privacy").optBoolean("hidden")
    val colors = appColors
    val month = YearMonth.now()
    val income = remember(rows) { rows.sumOf { if (it.text("type") == "income") it.number("amount") else 0.0 } }
    val expenses = remember(rows) { rows.filter { it.text("type") == "expense" } }
    val cost = remember(expenses) { expenses.sumOf { (-it.net()).coerceAtLeast(0.0) } }
    val methods = remember(expenses) {
        val totals = linkedMapOf<String, Double>()
        for (expense in expenses) {
            val method = paymentName(expense.text("paymentMethod"))
            totals[method] = (totals[method] ?: 0.0) + (-expense.net()).coerceAtLeast(0.0)
        }
        totals.toList().sortedByDescending { it.second }.take(5)
    }
    val recent = remember(expenses, month) { expenses.filter { it.day()?.let(YearMonth::from) == month } }
    val categories = remember(recent) {
        recent.groupBy { row ->
            row.text("category").takeUnless { it.isBlank() || it.equals("bank import", true) } ?: "Uncategorized"
        }.entries.mapIndexed { index, (name, group) ->
            ChartSlice(name, group.sumOf { (-it.net()).coerceAtLeast(0.0) }, chartColors[index % chartColors.size])
        }.sortedByDescending { it.amount }
    }
    val total = categories.sumOf { it.amount }
    val net = income - cost

    Column(Modifier.fillMaxSize()) {
        AppHeader("Analysis", "${rows.size} active transactions") {
            AppIconButton("refresh-outline", "Refresh analysis", { SyncWorker.enqueue(ledger.app) })
            PrivacyAction(ledger, hidden)
        }
        if (snapshot == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppCard(Modifier.weight(1f)) {
                    AppText("Income", 12, colors.muted)
                    AppText(ledgerAmount(income, hidden), 18, colors.success, FontWeight.Bold, Modifier.padding(top = 8.dp))
                }
                AppCard(Modifier.weight(1f)) {
                    AppText("Expense", 12, colors.muted)
                    AppText(ledgerAmount(cost, hidden), 18, colors.error, FontWeight.Bold, Modifier.padding(top = 8.dp))
                }
            }
            AppCard(padding = PaddingValues(18.dp)) {
                AppText("Net flow", 13, colors.muted)
                AppText(ledgerAmount(net, hidden), 28, if (net >= 0.0) colors.success else colors.error,
                    FontWeight.ExtraBold, Modifier.padding(top = 8.dp))
            }
            AppCard(padding = PaddingValues(18.dp)) {
                AppText("Top spending", 18, weight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
                if (methods.isEmpty()) AppText("No expense data yet.", color = colors.muted)
                for ((name, amount) in methods) {
                    HorizontalDivider(color = colors.border)
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        AppText(name, weight = FontWeight.SemiBold)
                        AppText(ledgerAmount(amount, hidden), color = colors.error, weight = FontWeight.Bold)
                    }
                }
            }
            AppCard(padding = PaddingValues(18.dp)) {
                AppText("This month by category", 18, weight = FontWeight.Bold)
                val monthLabel = month.format(analysisMonthFormatter)
                AppText("$monthLabel · ${recent.size} expense transactions", 13, colors.muted,
                    modifier = Modifier.padding(top = 4.dp))
                if (categories.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        AppIcon("pie-chart-outline", 34, colors.muted)
                        AppText("No current-month expense data yet.", color = colors.muted,
                            modifier = Modifier.padding(top = 10.dp), align = TextAlign.Center)
                    }
                } else {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 18.dp).size(164.dp),
                        contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize().padding(11.dp)) {
                            drawArc(colors.secondary, 0f, 360f, false, style = Stroke(22.dp.toPx()))
                            var start = -90f
                            for (slice in categories) {
                                val sweep = (slice.amount / total.coerceAtLeast(.01) * 360).toFloat()
                                drawArc(slice.color, start + 1.5f, (sweep - 3f).coerceAtLeast(0f), false, style = Stroke(22.dp.toPx()))
                                start += sweep
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AppText("Spent", 12, colors.muted)
                            AppText(ledgerAmount(total, hidden), 18, weight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (slice in categories) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(slice.color, 10)
                                Column(Modifier.weight(1f)) {
                                    AppText(slice.name, weight = FontWeight.SemiBold)
                                    val percentage = (100 * slice.amount / total.coerceAtLeast(.01)).roundToInt()
                                    AppText("$percentage%", 12, colors.muted)
                                }
                                AppText(ledgerAmount(slice.amount, hidden), weight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class ChartSlice(val name: String, val amount: Double, val color: Color)

private val chartColors = listOf(Color(0xffef4444), Color(0xfff97316), Color(0xffeab308), Color(0xff22c55e),
    Color(0xff06b6d4), Color(0xff3b82f6), Color(0xff8b5cf6), Color(0xffec4899))

@Composable
internal fun Confirm(title: String, body: String, action: String, dismiss: () -> Unit,
    icon: String? = null, destructive: Boolean = false, apply: () -> Unit) {
    val colors = appColors
    val accent = if (destructive) colors.error else colors.primary
    val foreground = if (destructive) Color(0xff202020) else colors.foreground
    AppModal(dismiss, maxWidth = 380, padding = 24) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) {
                Box(Modifier.size(64.dp).background(if (destructive) colors.errorBg else colors.secondary, CircleShape),
                    contentAlignment = Alignment.Center) { AppIcon(icon, 28, accent) }
                Spacer(Modifier.height(16.dp))
            }
            AppText(title, 20, weight = FontWeight.Bold, align = TextAlign.Center)
            AppText(body, 15, colors.muted, align = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
            if (LocalDensity.current.fontScale >= 1.5f) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton(action, apply, Modifier.fillMaxWidth(), radius = 12, size = 16, vertical = 14,
                        tint = accent, foreground = foreground)
                    AppButton("Cancel", dismiss, Modifier.fillMaxWidth(), radius = 12, size = 16, vertical = 14, outlined = true)
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppButton("Cancel", dismiss, Modifier.weight(1f), radius = 12, size = 16, vertical = 14, outlined = true)
                AppButton(action, apply, Modifier.weight(1f), radius = 12, size = 16, vertical = 14,
                    tint = accent, foreground = foreground)
            }
        }
    }
}
