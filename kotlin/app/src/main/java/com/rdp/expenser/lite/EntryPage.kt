@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rdp.expenser.lite

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import java.time.format.DateTimeFormatter
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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

@Composable
internal fun EntryPage(ledger: Ledger, revision: Long, workflow: Boolean, original: JSONObject?,
    preset: JSONObject?, done: () -> Unit) {
    val source = original ?: preset ?: JSONObject()
    val schedule = source.optJSONObject("schedule")
    val limited = original?.text("reviewStatus") == "needs_category" && !workflow
    val title = if (workflow) "workflow" else "transaction"
    val eventType = preset?.text("eventType").orEmpty()
    val suggestedType = if (Regex("credit|refund|reversal|lien_removed", RegexOption.IGNORE_CASE).containsMatchIn(eventType)) "income" else "expense"
    var type by rememberSaveable { mutableStateOf(source.text("type").ifBlank { suggestedType }) }
    var name by rememberSaveable { mutableStateOf(source.text("name")) }
    var description by rememberSaveable { mutableStateOf(source.text("description").ifBlank { preset?.text("summary").orEmpty() }) }
    var amount by rememberSaveable { mutableStateOf(source.text("amount")) }
    var split by rememberSaveable { mutableStateOf(source.text("splitAmount").takeUnless { it == "0" }.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(source.text("category")) }
    var method by rememberSaveable { mutableStateOf(source.text("paymentMethod").ifBlank { ledger.methods.first() }) }
    val smsDate = preset?.text("occurredAt").orEmpty().ifBlank { preset?.text("capturedAt").orEmpty() }
    val smsDay = runCatching { Instant.parse(smsDate).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
    var day by rememberSaveable { mutableStateOf((original?.day() ?: smsDay ?: LocalDate.now()).toString()) }
    var exchange by rememberSaveable { mutableStateOf(source.text("exchangeExpenseId")) }
    var scheduleOn by rememberSaveable { mutableStateOf(schedule != null) }
    var days by rememberSaveable { mutableStateOf(schedule?.optJSONArray("days")?.strings()?.joinToString(",").orEmpty()) }
    var at by rememberSaveable { mutableStateOf(schedule?.text("time")?.ifBlank { null } ?: "09:00") }
    var error by rememberSaveable { mutableStateOf("") }
    val rows = remember(ledger, revision) { ledger.transactions }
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
    val exchangeVisible = !limited && !workflow && type == "income" && category.equals("Exchange", true)
    val table = if (workflow) "workflows" else "transactions"
    val save: () -> Unit = {
        val total = amount.trim().toDoubleOrNull()
        val share = split.trim().ifBlank { "0" }.toDoubleOrNull()
        error = when {
            workflow && name.isBlank() -> "Enter a workflow name."
            !limited && (amount.isNotBlank() || !workflow) && (total == null || !total.isFinite() || total <= 0 || total > 1e12) ->
                "Enter a positive amount."
            !limited && type == "expense" && (share == null || !share.isFinite() || share < 0 || share > 0 && (total == null || share >= total)) ->
                "Enter a split amount smaller than the total."
            category.isBlank() -> "Choose a category."
            exchangeVisible && exchange.isBlank() -> "Choose the expense this income offsets."
            exchangeVisible && total != null && total > (remainingExpenses[exchange] ?: 0.0) ->
                "Enter no more than ${money(remainingExpenses[exchange] ?: 0.0)} for this expense."
            scheduleOn && (total == null || days.isBlank()) -> "Enter an amount and select at least one day."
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
                        "timeZone" to (schedule?.text("timeZone")?.ifBlank { null } ?: ZoneId.systemDefault().id)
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
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (!workflow && original == null && preset == null) {
            focus.requestFocus()
            withFrameNanos { }
            keyboard?.show()
        }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            PageBody {
                if (limited) Panel {
                    Heading(source.label())
                    Text(money(source.number("amount")), style = MaterialTheme.typography.headlineSmall)
                    val account = source.text("importedAccountSuffix").takeIf { it.isNotBlank() }?.let { " •••• $it" }.orEmpty()
                    val timestamp = runCatching { Instant.parse(source.text("date")).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("d MMM · HH:mm")) }.getOrDefault("")
                    Muted(listOf(paymentName(source.text("paymentMethod")) + account, timestamp).filter(String::isNotBlank).joinToString(" · "))
                }
                if (!limited) ChoiceChips("Type", type.titleCase(), listOf("Expense", "Income")) {
                    type = it.lowercase()
                    category = ""
                }
                if (workflow) Field("Workflow name", name, imeAction = ImeAction.Next) { name = it }
                if (!limited) NumericField(if (workflow && !scheduleOn) "Amount (optional)" else "Amount",
                    amount, Modifier.focusRequester(focus), currency = true, imeAction = ImeAction.Next) { amount = it }
                val categories = ledger.categories(type).filterNot { limited && type == "income" && it.equals("Exchange", true) }
                ChoiceChips("Category", category, (categories.take(6) + listOfNotNull(category.takeIf { it.isNotBlank() })).distinct()) {
                    category = it
                }
                if (categories.size > 6) OptionField("All categories", category, categories) { category = it }
                if (preset?.text("message")?.isNotBlank() == true) {
                    var showMessage by rememberSaveable { mutableStateOf(false) }
                    TextButton(onClick = { showMessage = !showMessage }) { Text(if (showMessage) "Hide original SMS" else "Show original SMS") }
                    if (showMessage) Muted(preset.text("message"))
                }
                Field("Description (optional)", description, imeAction = ImeAction.Done) { description = it }
                if (!limited) {
                    ChoiceChips("Payment method", paymentName(method), (ledger.methods + method).distinct().map(::paymentName)) {
                        method = paymentMethods.first { value -> paymentName(value) == it }
                    }
                    if (type == "expense") NumericField("Split amount (optional)", split, currency = true, imeAction = ImeAction.Done) { split = it }
                }
                if (exchangeVisible) {
                    OptionField("Offset an expense", exchangeOptions.entries.find { it.value == exchange }?.key ?: "Choose an expense",
                        exchangeOptions.keys.toList()) { exchange = exchangeOptions[it].orEmpty() }
                }
                if (!workflow && !limited) {
                    OutlinedButton(onClick = {
                        val selected = LocalDate.parse(day)
                        DatePickerDialog(ledger.activity, pickerTheme, { _, y, m, d -> day = LocalDate.of(y, m + 1, d).toString() },
                            selected.year, selected.monthValue - 1, selected.dayOfMonth).show()
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        val selected = LocalDate.parse(day)
                        Text(if (selected == LocalDate.now()) "Date · Today" else "Date · ${selected.format(DateTimeFormatter.ofPattern("d MMM yyyy"))}")
                    }
                }
                if (workflow) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Heading("Schedule")
                        Switch(modifier = Modifier.semantics { contentDescription = "Schedule" }, checked = scheduleOn, onCheckedChange = { scheduleOn = it }, enabled = ledger.cloud)
                    }
                    if (!ledger.cloud) Muted("Sign in to run scheduled workflows.")
                    if (scheduleOn) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").forEachIndexed { index, label ->
                                val selected = index.toString() in days.split(",")
                                FilterChip(selected, onClick = {
                                    val next = days.split(",").filter { it.isNotBlank() }.toMutableSet()
                                    if (selected) next.remove(index.toString()) else next.add(index.toString())
                                    days = next.sorted().joinToString(",")
                                }, label = { Text(label) })
                            }
                        }
                        OutlinedButton(onClick = {
                            TimePickerDialog(ledger.activity, pickerTheme, { _, hour, minute -> at = String.format(Locale.ROOT, "%02d:%02d", hour, minute) },
                                at.substringBefore(':').toInt(), at.substringAfter(':').toInt(),
                                android.text.format.DateFormat.is24HourFormat(ledger.activity)).show()
                        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Time · $at") }
                    }
                }
            }
        }
        HorizontalDivider()
        Surface(color = MaterialTheme.colorScheme.background, tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Action(if (limited) "Save category" else "Save $title", onClick = save)
            }
        }
    }
}
