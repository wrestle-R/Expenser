@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rdp.expenser

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.format.DateTimeFormatter
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@Composable
internal fun NumericField(label: String, value: String, modifier: Modifier = Modifier, currency: Boolean = false,
    imeAction: ImeAction = ImeAction.Default, onDone: (() -> Unit)? = null, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(value = value, onValueChange = change, label = { Text(label) },
        modifier = modifier.fillMaxWidth(), singleLine = true,
        prefix = if (currency) ({ Text("₹") }) else null,
        textStyle = if (currency) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(keyboardType = if (currency) KeyboardType.Decimal else KeyboardType.Number,
            imeAction = imeAction),
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) },
            onDone = { if (onDone != null) onDone() else focus.clearFocus() }))
}

private val creditEventRegex = Regex("credit|refund|reversal|lien_removed", RegexOption.IGNORE_CASE)
private val scheduleTimeRegex = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
private val reviewTimestampFormat = DateTimeFormatter.ofPattern("d MMM · HH:mm")
private val entryDateFormat = DateTimeFormatter.ofPattern("d MMM yyyy")

@Composable
internal fun EntryPage(ledger: Ledger, revision: Long, workflow: Boolean, original: JSONObject?,
    preset: JSONObject?, done: () -> Unit, delete: (() -> Unit)? = null) {
    val source = original ?: preset ?: JSONObject()
    val schedule = source.optJSONObject("schedule")
    val limited = original?.text("reviewStatus") == "needs_category" && !workflow
    val modal = delete != null
    val eventType = preset?.text("eventType").orEmpty()
    val suggestedType = if (creditEventRegex.containsMatchIn(eventType)) "income" else "expense"
    var type by rememberSaveable { mutableStateOf(source.text("type").ifBlank { suggestedType }) }
    var name by rememberSaveable { mutableStateOf(source.text("name")) }
    var description by rememberSaveable { mutableStateOf(source.text("description").ifBlank { preset?.text("summary").orEmpty() }) }
    var amount by rememberSaveable { mutableStateOf(source.text("amount")) }
    var split by rememberSaveable { mutableStateOf(source.text("splitAmount").takeUnless { it == "0" }.orEmpty()) }
    var splitOn by rememberSaveable { mutableStateOf(split.isNotBlank()) }
    var category by rememberSaveable { mutableStateOf(source.text("category")) }
    var method by rememberSaveable { mutableStateOf(source.text("paymentMethod").ifBlank { ledger.methods.first() }) }
    val smsDate = preset?.text("occurredAt").orEmpty().ifBlank { preset?.text("capturedAt").orEmpty() }
    val smsDay = runCatching { Instant.parse(smsDate).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
    var day by rememberSaveable { mutableStateOf((original?.day() ?: smsDay ?: LocalDate.now()).toString()) }
    var exchange by rememberSaveable { mutableStateOf(source.text("exchangeExpenseId")) }
    var scheduleOn by rememberSaveable { mutableStateOf(schedule != null) }
    var days by rememberSaveable { mutableStateOf(schedule?.optJSONArray("days")?.strings()?.joinToString(",").orEmpty()) }
    var at by rememberSaveable { mutableStateOf(schedule?.text("time")?.ifBlank { null } ?: "10:00") }
    var zone by rememberSaveable { mutableStateOf(schedule?.text("timeZone")?.ifBlank { null } ?: ZoneId.systemDefault().id) }
    var error by rememberSaveable { mutableStateOf("") }
    val exchangeVisible = !limited && !workflow && type == "income" && category.equals("Exchange", true)
    val exchangeSnapshot = rememberLedgerTransactions(ledger, revision, exchangeVisible)
    val rows = exchangeSnapshot.orEmpty()
    val remainingExpenses = remember(rows, original) {
        val offsets = rows.filter { it.text("exchangeExpenseId").isNotBlank() && it.text("_id") != original?.text("_id") }
            .groupBy { it.text("exchangeExpenseId") }.mapValues { (_, entries) -> entries.sumOf { it.number("amount") } }
        rows.filter { it.text("type") == "expense" && it.text("_id") != original?.text("_id") }
            .associate { expense ->
                val id = expense.text("_id")
                id to (-expense.net() - (offsets[id] ?: 0.0)).coerceAtLeast(0.0)
            }
    }
    val exchangeOptions = remember(rows, remainingExpenses) {
        rows.filter { (remainingExpenses[it.text("_id")] ?: 0.0) > 0 }
            .mapIndexed { index, expense ->
                val id = expense.text("_id")
                "${index + 1}. ${expense.label()} · ${expense.day() ?: ""} · ${money(remainingExpenses.getValue(id))} left" to id
            }.toMap()
    }
    val table = if (workflow) "workflows" else "transactions"
    val save: () -> Unit = {
        val total = amount.trim().toDoubleOrNull()
        val share = if (splitOn) split.trim().ifBlank { "0" }.toDoubleOrNull() else 0.0
        error = when {
            workflow && name.isBlank() -> "Enter a workflow name."
            !limited && (amount.isNotBlank() || !workflow) && (total == null || !total.isFinite() || total <= 0 || total > 1e12) ->
                "Enter a positive amount."
            !limited && type == "expense" && (share == null || !share.isFinite() || share < 0 || share > 0 && (total == null || share >= total)) ->
                "Enter a split amount smaller than the total."
            category.isBlank() -> "Choose a category."
            exchangeVisible && exchangeSnapshot == null -> "Expenses are still loading."
            exchangeVisible && exchange.isBlank() -> "Choose the expense this income offsets."
            exchangeVisible && total != null && total > (remainingExpenses[exchange] ?: 0.0) ->
                "Enter no more than ${money(remainingExpenses[exchange] ?: 0.0)} for this expense."
            scheduleOn && (total == null || days.isBlank()) -> "Enter an amount and select at least one day."
            scheduleOn && !at.matches(scheduleTimeRegex) -> "Enter a 24-hour time as HH:mm."
            scheduleOn && runCatching { ZoneId.of(zone.trim()) }.isFailure -> "Enter a valid time zone."
            else -> ""
        }
        if (error.isEmpty()) {
            if (limited && original != null) {
                val patch = json("category" to category, "description" to description.trim().take(200))
                val display = original.copy().put("category", category).put("description", description.trim().take(200))
                    .put("reviewStatus", "active")
                ledger.save(table, display, original, patch)
            } else {
                val payload = json("type" to type, "description" to description.trim().take(200),
                    "category" to category, "paymentMethod" to method)
                if (total != null) payload.put("amount", total)
                payload.put("splitAmount", if (type == "expense") share ?: 0 else 0)
                if (workflow) {
                    payload.put("name", name.trim().take(100))
                    payload.put("schedule", if (scheduleOn) json(
                        "enabled" to (schedule?.optBoolean("enabled") ?: true),
                        "days" to JSONArray(days.split(",").map(String::toInt)), "time" to at,
                        "timeZone" to zone.trim()
                    ) else JSONObject.NULL)
                } else {
                    val date = when {
                        original != null && original.day()?.toString() == day -> original.text("date")
                        smsDay?.toString() == day -> smsDate
                        LocalDate.now().toString() == day -> Instant.now().toString()
                        else -> LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
                    }
                    payload.put("date", date)
                    payload.put("exchangeExpenseId", if (exchangeVisible) exchange else "")
                    if (preset?.has("capturedAt") == true) {
                        payload.put("importSource", "sms_notification")
                        payload.put("importSourceKey", preset.text("sourceKey").ifBlank { preset.text("_id") })
                        payload.put("importedAccountSuffix", preset.opt("accountSuffix"))
                        payload.put("importedBankConfidence", preset.opt("confidence"))
                    }
                }
                val reviewId = preset?.takeIf { it.has("capturedAt") }?.text("_id")
                ledger.save(table, payload, original, reviewId = reviewId)
            }
            done()
        }
    }
    val pickerTheme = if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) {
        android.R.style.Theme_Material_Light_Dialog_Alert
    } else android.R.style.Theme_Material_Dialog_Alert
    val colors = appColors
    val keyboardFocus = LocalFocusManager.current
    val nextField = KeyboardActions(onNext = { keyboardFocus.moveFocus(FocusDirection.Next) })
    val finishTyping = KeyboardActions(onDone = { keyboardFocus.clearFocus() })
    val savedCategories = remember(ledger, revision) { ledger.data.list(ledger.owner, "categories") }
    val categoryOptions = remember(ledger, savedCategories, type, category, limited, workflow, original) {
        (ledger.categories(type, savedCategories) + listOf(category)).filter(String::isNotBlank)
            .distinctBy { it.lowercase(Locale.ROOT) }.filterNot {
                it.equals("Exchange", true) && (limited || !workflow && original == null)
            }
    }
    val padding = if (modal) PaddingValues(bottom = 4.dp)
        else PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 48.dp)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding),
        verticalArrangement = Arrangement.spacedBy(if (modal) 14.dp else 20.dp)) {
        if (limited) {
            val shape = RoundedCornerShape(12.dp)
            Column(Modifier.fillMaxWidth().background(colors.warningBg, shape)
                .border(1.dp, colors.warning.copy(alpha = .2f), shape).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppText("Category needed", 13, colors.warning, FontWeight.Bold)
                AppText(source.label(), 16, weight = FontWeight.SemiBold)
                val account = source.text("importedAccountSuffix").takeIf(String::isNotBlank)?.let { " •••• $it" }.orEmpty()
                val timestamp = runCatching { Instant.parse(source.text("date")).atZone(ZoneId.systemDefault())
                    .format(reviewTimestampFormat) }.getOrDefault("")
                val details = listOf(money(source.number("amount")), paymentName(source.text("paymentMethod")) + account, timestamp)
                AppText(details.filter(String::isNotBlank).joinToString(" · "), 12, colors.muted)
            }
        }
        if (workflow) AppEntryGroup("Workflow Name") {
            AppInput(name, { name = it }, "e.g., Morning Coffee", label = "Workflow Name", background = colors.card,
                options = KeyboardOptions(imeAction = ImeAction.Next), actions = nextField)
        }
        if (!limited) {
            val setType: (String) -> Unit = {
                if (type != it) category = ""
                type = it
            }
            if (modal) AppEntryType(type, compact = true, onChange = setType)
            else AppEntryGroup("Transaction Type") { AppEntryType(type, onChange = setType) }
            val amountLabel = if (workflow) "Default Amount (Optional)" else "Amount"
            AppEntryGroup(amountLabel, compact = modal) {
                AppInput(amount, { amount = it }, "0", label = amountLabel, size = if (modal) 18 else 24,
                    background = if (modal) colors.background else colors.card,
                    padding = PaddingValues(if (modal) 12.dp else 16.dp),
                    options = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    actions = nextField, prefix = if (modal) null else "₹")
            }
        }
        if (preset?.text("message")?.isNotBlank() == true) {
            var showMessage by rememberSaveable { mutableStateOf(false) }
            AppButton(if (showMessage) "Hide original SMS" else "Show original SMS", { showMessage = !showMessage }, outlined = true)
            if (showMessage) AppText(preset.text("message"), color = colors.muted)
        }
        AppEntryGroup("Description (optional)", compact = modal) {
            AppInput(description, { description = it }, if (workflow) "What is this workflow for?" else "What was this for?",
                label = "Description (optional)", size = if (modal) 14 else 16,
                padding = if (modal) PaddingValues(12.dp) else PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                background = if (modal) colors.background else colors.card,
                options = KeyboardOptions(imeAction = ImeAction.Done), actions = finishTyping)
        }
        AppEntryGroup("Category") {
            AppCategoryOptions(categoryOptions, savedCategories, category, workflow) { category = it }
        }
        if (!limited) AppEntryGroup("Payment Method", compact = modal) {
            val methods = (ledger.methods + method).distinct()
            if (modal) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    methods.forEach { key ->
                        val active = key == method
                        val tint = colors.payment(key)
                        val shape = RoundedCornerShape(10.dp)
                        Row(Modifier.heightIn(min = 42.dp).clip(shape)
                            .background(if (active) tint.copy(alpha = colors.accentAlpha) else colors.background)
                            .border(1.dp, if (active) tint else colors.border, shape)
                            .selectable(active, role = Role.Button) { method = key }.padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(paymentIcons[key] ?: "card", 16, if (active) tint else colors.muted)
                            AppText(paymentName(key), 13)
                        }
                    }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                methods.forEach { key -> AppPaymentOption(key, key == method) { method = key } }
            }
        }
        if (!limited && type == "expense" && ("splitwise" in ledger.methods || splitOn)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!workflow) HorizontalDivider(color = colors.border)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!workflow) AppIcon("git-branch-outline", 20, colors.splitwise)
                    AppText("Split transaction?", 16, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    AppSwitch("Split transaction", splitOn) { splitOn = it }
                }
                if (splitOn) {
                    if (!workflow) AppText("You paid ₹${amount.ifBlank { "0" }} total. How much is owed back to you?", 13, colors.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            if (!workflow) AppText("Owed to you", 12, colors.muted, modifier = Modifier.padding(bottom = 4.dp))
                            AppInput(split, { split = it }, "0", label = "Owed to you", background = colors.card,
                                options = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                                actions = finishTyping, prefix = "₹", padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp))
                        }
                        if (!workflow) Column(Modifier.weight(1f)) {
                            AppText("Net expense", 12, colors.muted, modifier = Modifier.padding(bottom = 4.dp))
                            AppCard(radius = 8, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                                val net = (amount.toDoubleOrNull() ?: 0.0) - (split.toDoubleOrNull() ?: 0.0)
                                AppText("₹${String.format(Locale.ROOT, "%.2f", net)}", 16, weight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        if (exchangeVisible) {
            OptionField("Offset an expense", exchangeOptions.entries.find { it.value == exchange }?.key
                ?: if (exchangeSnapshot == null) "Loading expenses…" else "Choose an expense",
                exchangeOptions.keys.toList()) { exchange = exchangeOptions[it].orEmpty() }
        }
        if (!workflow && !limited && original != null) {
            val selected = LocalDate.parse(day)
            AppButton("Date · ${selected.format(entryDateFormat)}", {
                DatePickerDialog(ledger.activity, pickerTheme, { _, y, m, d -> day = LocalDate.of(y, m + 1, d).toString() },
                    selected.year, selected.monthValue - 1, selected.dayOfMonth).show()
            }, Modifier.fillMaxWidth(), icon = "calendar-outline", outlined = true)
        }
        if (workflow) AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(15.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(38.dp).background(colors.secondary, RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center) { AppIcon("repeat-outline", 21, colors.text) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AppText("Repeat automatically", 15, weight = FontWeight.SemiBold)
                        AppText(when {
                            !ledger.cloud -> "Sign in to run scheduled workflows."
                            scheduleOn -> "Your days. Your time."
                            else -> "Set a routine for this workflow."
                        }, 12, colors.muted)
                    }
                    AppSwitch("Repeat automatically", scheduleOn, ledger.cloud) {
                        scheduleOn = it
                        if (it && days.isBlank()) days = "1,2,3,4,5"
                    }
                }
                if (scheduleOn) {
                    HorizontalDivider(color = colors.border)
                    AppEntryGroup("REPEAT ON", compact = true) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").forEachIndexed { index, label ->
                                val selected = index.toString() in days.split(",")
                                Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) colors.primary else colors.background)
                                    .border(1.dp, colors.border, RoundedCornerShape(9.dp))
                                    .selectable(selected, role = Role.Button) {
                                        val next = days.split(",").filter(String::isNotBlank)
                                        days = (if (selected) next - index.toString() else next + index.toString()).sorted().joinToString(",")
                                    }.semantics { contentDescription = "Repeat on $label" }.padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    AppText(label, 11, if (selected) colors.foreground else colors.muted, FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    AppEntryGroup("At what time?", compact = true) {
                        AppInput(at, { at = it.take(5) }, "10:00", label = "Schedule time", size = 22, radius = 10,
                            options = KeyboardOptions(imeAction = ImeAction.Next), actions = nextField,
                            background = colors.background)
                        AppText("24-hour time · 10:00 is 10 AM", 11, colors.muted)
                    }
                    AppEntryGroup("Time zone", compact = true) {
                        AppInput(zone, { zone = it }, "Time zone", label = "Schedule time zone", radius = 10,
                            options = KeyboardOptions(imeAction = ImeAction.Done), actions = finishTyping,
                            background = colors.background)
                    }
                    AppText("Records the amount automatically after this schedule syncs. Use “Not today” on Home to skip or undo one day. Times stay in this time zone.", 12, colors.muted)
                }
            }
        }
        if (error.isNotBlank()) AppText(error, color = colors.error)
        val saveLabel = when {
            limited -> "Save Review"
            workflow && original != null -> "Save Workflow"
            workflow -> "Create Workflow"
            original != null -> "Save Changes"
            else -> "Add Transaction"
        }
        AppButton(saveLabel, save, Modifier.fillMaxWidth().padding(top = 8.dp), radius = 12, size = 16, vertical = 16)
        if (delete != null && !limited) Box(Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = delete), contentAlignment = Alignment.Center) {
            AppText("Delete transaction", 15, colors.error, FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun TransactionEditor(ledger: Ledger, revision: Long, original: JSONObject, close: () -> Unit, delete: () -> Unit) {
    val review = original.text("reviewStatus") == "needs_category"
    AppDialog(if (review) "Choose a Category" else "Edit Transaction",
        if (review) "Categorize this bank import. The description is optional." else "Update the transaction details.",
        close) {
        EntryPage(ledger, revision, false, original, null, close, delete)
    }
}

@Composable
internal fun AppDialog(title: String, subtitle: String, close: () -> Unit, maxWidth: Int = 520,
    showClose: Boolean = true, titleSize: Int = 18, content: @Composable ColumnScope.() -> Unit) {
    val colors = appColors
    AppModal(close, maxWidth) {
        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppText(title, titleSize, weight = FontWeight.Bold)
                if (subtitle.isNotBlank()) AppText(subtitle, 13, colors.muted)
            }
            if (showClose) AppIconButton("close", "Close", close, 24, colors.muted)
        }
        content()
    }
}

@Composable
internal fun AppModal(close: () -> Unit, maxWidth: Int = 520, padding: Int = 20,
    content: @Composable ColumnScope.() -> Unit) {
    val colors = appColors
    val isDark = colors.background.luminance() < .5f
    val cardWidth = maxWidth.dp
    Dialog(onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect {
            if (window != null) {
                window.setDimAmount(0f)
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !isDark
                    isAppearanceLightNavigationBars = !isDark
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val gutter = if (this.maxWidth < 380.dp) 12.dp else 20.dp
            Box(Modifier.fillMaxSize().background(if (isDark) Color.Black.copy(alpha = .74f) else Color(0x700f172a))
                .clickable(role = Role.Button, onClick = close).semantics { contentDescription = "Close modal" })
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = gutter, vertical = 12.dp),
                contentAlignment = Alignment.Center) {
                AppCard(Modifier.widthIn(max = cardWidth), radius = 20, padding = PaddingValues(padding.dp),
                    content = content)
            }
        }
    }
}

@Composable
private fun AppEntryGroup(label: String, compact: Boolean = false, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
        AppText(label, if (compact) 13 else 14, appColors.muted, FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun AppEntryType(value: String, compact: Boolean = false, onChange: (String) -> Unit) {
    val colors = appColors
    Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        for (type in listOf("expense", "income")) {
            val active = type == value
            val expense = type == "expense"
            val accent = if (expense) colors.error else colors.success
            val ink = if (active) accent else colors.muted
            val shape = RoundedCornerShape(if (compact) 10.dp else 12.dp)
            Column(Modifier.weight(1f).clip(shape)
                .background(if (!active) colors.card else if (expense) colors.errorBg else colors.successBg)
                .border(2.dp, if (active) accent else colors.border, shape)
                .selectable(active, role = Role.Button) { onChange(type) }.padding(if (compact) 12.dp else 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
                AppIcon(if (expense) "arrow-down" else "arrow-up", if (compact) 18 else 24, ink)
                AppText(type.titleCase(), if (compact) 12 else 14, ink, FontWeight.SemiBold)
            }
        }
    }
}

private val expenseCategories = mapOf(
    "food" to ("restaurant-outline" to Color(0xfff97316)),
    "transport" to ("car-outline" to Color(0xff3b82f6)),
    "shopping" to ("bag-handle-outline" to Color(0xffec4899)),
    "other" to ("ellipsis-horizontal-circle-outline" to Color(0xff6b7280)),
    "salary" to ("briefcase-outline" to Color(0xff10b981)),
    "gift" to ("gift-outline" to Color(0xffa855f7)),
    "exchange" to ("swap-horizontal-outline" to Color(0xff0ea5e9))
)
private val customCategoryIcons = mapOf("bills" to "receipt-outline", "college" to "school-outline",
    "family" to "people-outline", "fitness" to "barbell-outline", "travel" to "airplane-outline")

@Composable
private fun AppCategoryOptions(options: List<String>, saved: List<JSONObject>, value: String,
    workflow: Boolean, onChange: (String) -> Unit) {
    val colors = appColors
    @Composable
    fun category(label: String, modifier: Modifier = Modifier) {
        val key = label.lowercase(Locale.ROOT)
        val active = label.equals(value, true)
        val (icon, tint) = expenseCategories[key] ?: run {
            val row = saved.firstOrNull { it.text("name").equals(label, true) }
            val tint = runCatching { Color(android.graphics.Color.parseColor(row?.text("color"))) }.getOrDefault(Color(0xff6b7280))
            (customCategoryIcons[key] ?: "pricetag-outline") to tint
        }
        val shape = RoundedCornerShape(if (workflow) 20.dp else 8.dp)
        Row(modifier.heightIn(min = 44.dp).clip(shape).background(if (active) tint.copy(alpha = .10f) else colors.card)
            .border(1.dp, if (active) tint else colors.border, shape).selectable(active, role = Role.Button) { onChange(label) }
            .padding(horizontal = if (workflow) 16.dp else 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!workflow) AppIcon(icon, 17, tint)
            AppText(label.titleCase(), color = if (workflow) (if (active) tint else colors.muted) else colors.text)
        }
    }
    if (workflow) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { category(it) }
        }
    } else BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 308.dp || LocalDensity.current.fontScale >= 1.5f) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { category(it, Modifier.weight(1f)) }
                }
            }
        }
    }
}
