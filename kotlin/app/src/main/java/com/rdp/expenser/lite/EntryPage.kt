@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.rdp.expenser.lite

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
    change: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = change, label = { Text(label) },
        modifier = modifier.fillMaxWidth(), singleLine = true,
        prefix = if (currency) ({ Text("₹") }) else null,
        textStyle = if (currency) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(keyboardType = if (currency) KeyboardType.Decimal else KeyboardType.Number))
}

@Composable
internal fun EntryPage(ledger: Ledger, revision: Long, workflow: Boolean, original: JSONObject?,
    preset: JSONObject?, done: () -> Unit) {
    val source = original ?: preset ?: JSONObject()
    val schedule = source.optJSONObject("schedule")
    val limited = original?.text("reviewStatus") == "needs_category" && !workflow
    val title = if (workflow) "workflow" else "transaction"
    var type by rememberSaveable { mutableStateOf(source.text("type").ifBlank { "expense" }) }
    var name by rememberSaveable { mutableStateOf(source.text("name")) }
    var description by rememberSaveable { mutableStateOf(source.text("description").ifBlank { preset?.text("summary").orEmpty() }) }
    var amount by rememberSaveable { mutableStateOf(source.text("amount")) }
    var split by rememberSaveable { mutableStateOf(source.text("splitAmount").takeUnless { it == "0" }.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(source.text("category")) }
    var method by rememberSaveable { mutableStateOf(source.text("paymentMethod").ifBlank { ledger.methods.first() }) }
    var day by rememberSaveable { mutableStateOf(original?.day()?.toString() ?: LocalDate.now().toString()) }
    var exchange by rememberSaveable { mutableStateOf(source.text("exchangeExpenseId")) }
    var scheduleOn by rememberSaveable { mutableStateOf(schedule != null) }
    var days by rememberSaveable { mutableStateOf(schedule?.optJSONArray("days")?.strings()?.joinToString(",").orEmpty()) }
    var at by rememberSaveable { mutableStateOf(schedule?.text("time")?.ifBlank { null } ?: "09:00") }
    var error by rememberSaveable { mutableStateOf("") }
    var askDelete by remember { mutableStateOf(false) }
    val expenses = remember(ledger, revision) { ledger.transactions.filter { it.text("type") == "expense" } }
    val exchangeOptions = expenses.associate { "${it.label()} · ${it.day() ?: ""} · ${money(it.number("amount"))}" to it.text("_id") }
    val exchangeVisible = !limited && !workflow && type == "income" && category.equals("Exchange", true)
    val table = if (workflow) "workflows" else "transactions"
    val save: () -> Unit = {
            val total = amount.trim().toDoubleOrNull()
            val share = split.trim().ifBlank { "0" }.toDoubleOrNull()
            error = when {
                workflow && name.isBlank() -> "Enter a workflow name."
                !limited && (amount.isNotBlank() || !workflow) && (total == null || !total.isFinite() || total <= 0 || total > 100_000_000) ->
                    "Enter a positive amount up to ₹100,000,000."
                !limited && type == "expense" && (share == null || !share.isFinite() || share < 0 || share > 0 && (total == null || share >= total)) ->
                    "Enter a split amount smaller than the total."
                category.isBlank() -> "Choose a category."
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
                            LocalDate.now().toString() == day -> Instant.now().toString()
                            else -> LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
                        }
                        payload.put("date", date)
                        payload.put("exchangeExpenseId", if (exchangeVisible && exchange.isNotEmpty()) exchange else JSONObject.NULL)
                    }
                    ledger.save(table, payload, original)
                    val reviewId = preset?.takeIf { it.has("capturedAt") }?.text("_id")
                    if (reviewId != null) ledger.data.remove(ledger.owner, "reviews", reviewId)
                }
                done()
            }
        }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (!workflow && original == null && preset == null) {
            focus.requestFocus()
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
        if (workflow) Field("Workflow name", name) { name = it }
        if (!limited) NumericField(if (workflow && !scheduleOn) "Amount (optional)" else "Amount",
            amount, Modifier.focusRequester(focus), currency = true) { amount = it }
        val categories = ledger.categories(type)
        ChoiceChips("Category", category, (categories.take(6) + listOfNotNull(category.takeIf { it.isNotBlank() })).distinct()) {
            category = it
        }
        if (categories.size > 6) OptionField("All categories", category, categories) { category = it }
        if (preset?.text("message")?.isNotBlank() == true) {
            var showMessage by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { showMessage = !showMessage }) { Text(if (showMessage) "Hide original SMS" else "Show original SMS") }
            if (showMessage) Muted(preset.text("message"))
        }
        Field("Description (optional)", description) { description = it }
        if (!limited) {
            ChoiceChips("Payment method", paymentName(method), (ledger.methods + method).distinct().map(::paymentName)) {
                method = paymentMethods.first { value -> paymentName(value) == it }
            }
            if (type == "expense") NumericField("Split amount (optional)", split, currency = true) { split = it }
        }
        if (exchangeVisible) {
            OptionField("Offset an expense", exchangeOptions.entries.find { it.value == exchange }?.key ?: "No linked expense",
                listOf("No linked expense") + exchangeOptions.keys) { exchange = exchangeOptions[it].orEmpty() }
        }
        if (!workflow && !limited) {
            OutlinedButton(onClick = {
                val selected = LocalDate.parse(day)
                DatePickerDialog(ledger.activity, { _, y, m, d -> day = LocalDate.of(y, m + 1, d).toString() },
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
                    TimePickerDialog(ledger.activity, { _, hour, minute -> at = String.format(Locale.ROOT, "%02d:%02d", hour, minute) },
                        at.substringBefore(':').toInt(), at.substringAfter(':').toInt(),
                        android.text.format.DateFormat.is24HourFormat(ledger.activity)).show()
                }, modifier = Modifier.fillMaxWidth()) { Text("Time · $at") }
            }
        }
            }
        }
        Surface(color = MaterialTheme.colorScheme.background, tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Action(if (limited) "Save category" else "Save $title", onClick = save)
                if (original != null) TextButton(onClick = { askDelete = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete $title") }
            }
        }
    }
    if (askDelete && original != null) Confirm("Delete $title?", "This entry will be removed from your ledger.", "Delete",
        { askDelete = false }) {
        ledger.delete(table, original.text("_id"))
        done()
    }
}
