@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.rdp.expenser

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.time.*
import java.util.Locale

private val supportedTabs = listOf("Home", "Transactions", "Workflows", "Analysis", "Profile")
internal val paymentMethods = listOf("bank", "cash", "splitwise")
internal const val IGNORED_CATEGORY = "[ignore]"
private val defaultCategories = mapOf("expense" to listOf("Food", "Transport", "Shopping", "Other", IGNORED_CATEGORY),
    "income" to listOf("Salary", "Gift", "Exchange", "Other", IGNORED_CATEGORY))

internal fun paymentName(method: String) = when(method) {
    "bank" -> "Bank (UPI)"
    "cash" -> "Cash"
    "splitwise" -> "Splitwise"
    else -> method
}
private val moneyFormatter = ThreadLocal.withInitial {
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply {
        maximumFractionDigits = 2
        minimumFractionDigits = 0
    }
}

internal fun money(value: Double): String = moneyFormatter.get().format(if (value == 0.0) 0.0 else value)
internal fun JSONObject.label(): String = text("description").ifBlank { text("category") }.ifBlank { "Transaction" }
internal fun JSONObject.day(): LocalDate? =
    runCatching { Instant.parse(text("date")).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
internal fun String.titleCase() = replaceFirstChar { it.uppercase() }

private val light = lightColorScheme(
    background = Color(0xfff4f4f5), surface = Color(0xfffafafa), onBackground = Color(0xff434343),
    onSurface = Color(0xff434343), onSurfaceVariant = Color(0xff656565), primary = Color(0xff454545),
    onPrimary = Color.White, primaryContainer = Color(0xffe4e4e4), onPrimaryContainer = Color(0xff292929),
    surfaceVariant = Color(0xffececec), secondaryContainer = Color(0xffe7e7e7),
    onSecondaryContainer = Color(0xff434343), outline = Color(0xff8b8b8b), outlineVariant = Color(0xffdadada)
)
private val dark = darkColorScheme(
    background = Color(0xff202020), surface = Color(0xff2a2a2a), onBackground = Color(0xffebebeb),
    onSurface = Color(0xffebebeb), onSurfaceVariant = Color(0xffadadad), primary = Color(0xffd1d1d1),
    onPrimary = Color(0xff292929), primaryContainer = Color(0xff414141), onPrimaryContainer = Color(0xffebebeb),
    surfaceVariant = Color(0xff333333), secondaryContainer = Color(0xff3f3f3f),
    onSecondaryContainer = Color(0xffebebeb), outline = Color(0xff979797), outlineVariant = Color(0xff535353)
)

internal class Ledger(val activity: MainActivity, val owner: String) {
    val app = activity.expenser
    val data = app.data
    val cloud = owner != DEVICE_OWNER
    val profile get() = data.get(owner, "profile", PROFILE_ID) ?: JSONObject()
    private data class TransactionSnapshot(val revision: Long, val rows: List<JSONObject>)
    @Volatile private var transactionSnapshot: TransactionSnapshot? = null
    fun cachedTransactions(revision: Long = data.transactionRevision): List<JSONObject>? =
        transactionSnapshot?.takeIf { it.revision == data.transactionRevision }?.rows
    val transactions: List<JSONObject>
        get() {
            val currentRevision = data.transactionRevision
            transactionSnapshot?.takeIf { it.revision == currentRevision }?.let { return it.rows }
            val rows = data.list(owner, "transactions").sortedByDescending { it.text("date") }
            if (data.transactionRevision == currentRevision) transactionSnapshot = TransactionSnapshot(currentRevision, rows)
            return rows
        }
    val methods get() = profile.optJSONArray("paymentMethods").strings().ifEmpty { paymentMethods }
    fun categories(type: String, saved: List<JSONObject> = data.list(owner, "categories")) =
        ((defaultCategories[type] ?: emptyList()) + saved
            .filter { it.text("type") == type }.map { it.text("name") }).distinctBy { it.lowercase() }
    fun setting(key: String) = data.get(owner, "settings", key) ?: JSONObject()
    fun setting(key: String, value: JSONObject) {
        data.put(owner, "settings", key, value)
        if (key == "privacy") scheduleWidgetRefresh(app)
    }

    fun save(table: String, source: JSONObject, existing: JSONObject? = null,
        patch: JSONObject = source, reviewId: String? = null) {
        val id = existing?.text("_id")?.ifBlank { null } ?: requestId()
        val verb = if (existing == null) "POST" else "PUT"
        val body = patch.copy()
        if (existing == null && table in listOf("workflows", "transactions")) body.put("clientRequestId", id)
        data.edit(owner, table, id, verb, body, source, reviewId)
        changed()
    }

    fun delete(table: String, id: String) {
        data.edit(owner, table, id, "DELETE", JSONObject(), null)
        changed()
    }

    fun profile(patch: JSONObject) {
        val merged = profile.copy()
        patch.keys().forEachRemaining {
            if (it == "balances") {
                val balances = merged.optJSONObject(it) ?: JSONObject()
                val changedBalances = patch.getJSONObject(it)
                changedBalances.keys().forEachRemaining { method -> balances.put(method, changedBalances.get(method)) }
                merged.put(it, balances)
            } else merged.put(it, patch.get(it))
        }
        data.edit(owner, "profile", PROFILE_ID, "PUT", patch, merged)
        changed()
    }

    fun action(table: String, row: JSONObject, body: JSONObject) {
        data.edit(owner, table, row.text("_id"), "POST", body, row)
        changed()
    }

    private fun changed() {
        SyncWorker.enqueue(app)
        scheduleWidgetRefresh(app)
    }
}

@Composable
internal fun rememberLedgerTransactions(ledger: Ledger, revision: Long, enabled: Boolean = true): List<JSONObject>? =
    key(ledger, enabled) {
        val txRevision = ledger.data.transactionRevision
        produceState(if (enabled) ledger.cachedTransactions(txRevision) else null, txRevision) {
            if (enabled) value = withContext(Dispatchers.IO) { ledger.transactions }
        }.value
    }

@Composable
internal fun ExpenserRoot(activity: MainActivity, incoming: Intent?, clear: () -> Unit) {
    val app = activity.expenser
    val data = app.data
    val revision by data.revision.collectAsState()
    val owner = remember(revision) { app.remote.owner() ?: DEVICE_OWNER }
    val ledger = remember(owner) { Ledger(activity, owner) }
    var page by rememberSaveable {
        mutableStateOf(if (ledger.setting("start").optBoolean("local")) "Home" else "Sign in")
    }
    var history by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var reviewFilter by rememberSaveable { mutableStateOf(false) }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable(page, editor) { mutableStateOf(false) }
    var draftWorkflow by rememberSaveable { mutableStateOf<String?>(null) }
    var theme by remember(revision, owner) { mutableStateOf(ledger.setting("theme").text("mode")) }
    val isDark = when (theme) { "Light" -> false; "Dark" -> true; else -> isSystemInDarkTheme() }
    var message by remember { mutableStateOf("") }
    val snack = remember { SnackbarHostState() }

    fun open(route: String, item: JSONObject? = null, workflow: JSONObject? = null) {
        val next = if (route == "Needs category") "Transactions" else route
        if (page != next) history = ArrayList(history + page)
        if (next == "Transactions") reviewFilter = route == "Needs category"
        editor = item?.toString()
        draftWorkflow = workflow?.toString()
        page = next
    }

    fun back() {
        page = history.lastOrNull() ?: "Home"
        if (history.isNotEmpty()) history = ArrayList(history.dropLast(1))
    }

    fun selectTab(tab: String) {
        history = arrayListOf()
        reviewFilter = false
        editor = null
        draftWorkflow = null
        page = tab
    }

    DisposableEffect(activity, owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && owner != DEVICE_OWNER) app.catchUpSms()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    val smsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { app.catchUpSms() }
    LaunchedEffect(owner) {
        if (owner != DEVICE_OWNER) {
            if (page in listOf("Sign in", "Create account")) selectTab("Home")
            val permissionKey = when {
                !app.allowed(Manifest.permission.RECEIVE_SMS) -> "sms-permission-requested"
                !app.allowed(Manifest.permission.READ_SMS) -> "sms-inbox-requested"
                else -> null
            }
            if (permissionKey != null && smsEnabled(app, owner) && data.get(owner, "settings", permissionKey) == null) {
                data.put(owner, "settings", permissionKey, json("requested" to true))
                smsPermission.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS))
            }
            SyncWorker.enqueue(activity)
        }
        scheduleWidgetRefresh(activity)
    }
    LaunchedEffect(message) {
        if (message.isNotBlank()) {
            snack.showSnackbar(message)
            message = ""
        }
    }
    LaunchedEffect(incoming) {
        val intent = incoming ?: return@LaunchedEffect
        if (intent.getStringExtra("owner") == owner) {
            intent.getStringExtra("transaction")?.let { id ->
                data.get(owner, "transactions", id)?.let { open("Edit transaction", it) }
            }
        }
        intent.getStringExtra("route")?.takeIf { it in listOf("Transactions", "Add transaction") }?.let { open(it) }
        clear()
    }

    BackHandler(page !in supportedTabs && history.isNotEmpty()) { back() }

    SideEffect {
        androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
    MaterialTheme(colorScheme = if (isDark) dark else light) {
        val tabs = listOf("Home") + supportedTabs.subList(1, 4).filter(ledger.tabSlots()::contains) + "Profile"
        val transactionOverlay = page == "Edit transaction" && editor != null
        val displayPage = if (transactionOverlay) history.lastOrNull()?.takeIf { it in supportedTabs }
            ?: "Transactions" else page
        val rootPage = displayPage in supportedTabs
        Scaffold(
            topBar = {
                if (!rootPage && page !in listOf("Sign in", "Create account", "SMS review")) {
                    val title = when (page) {
                        "Add transaction" -> "Add Transaction"
                        "Add workflow", "Edit workflow" -> "Add Workflow"
                        else -> page
                    }
                    AppStackHeader(title, ::back, if (editor != null && page == "Edit workflow")
                        ({ confirmDelete = true }) else null)
                }
            },
            bottomBar = {
                if (rootPage) AppTabBar(tabs, displayPage, ::selectTab)
            },
            snackbarHost = { SnackbarHost(snack) }
        ) { inset ->
            Box(Modifier.fillMaxSize().padding(inset).imePadding()) {
                val go: (String) -> Unit = { open(it) }
                val original = remember(editor) { editor?.let { JSONObject(it) } }
                val workflow = remember(draftWorkflow) { draftWorkflow?.let { JSONObject(it) } }
                key(displayPage) {
                    when (displayPage) {
                        "Sign in", "Create account" -> AuthPage(page, ledger, go, {
                            ledger.setting("start", json("local" to true))
                            selectTab("Home")
                        }, { message = it }, { selectTab("Home") })
                        "Home" -> HomePage(ledger, revision, go, { open("Add transaction", workflow = it) })
                        "Transactions" -> TransactionPage(ledger, revision, reviewFilter, {
                            reviewFilter = false
                            open("Edit transaction", it)
                        },
                            onAdd = { open("Add transaction") })
                        "Workflows" -> WorkflowPage(ledger, revision, go, { open("Edit workflow", it) },
                            { open("Add transaction", workflow = it) })
                        "Analysis" -> AnalysisPage(ledger, revision)
                        "Profile" -> ProfilePage(ledger, revision, go, isDark, { mode ->
                            theme = mode
                            ledger.setting("theme", json("mode" to mode))
                        }, {
                            app.remote.signOut()
                            selectTab("Sign in")
                        }) { message = it }
                        "Bank SMS import" -> SmsPage(ledger, revision, go) { message = it }
                        "SMS review" -> ReviewPage(ledger, revision, ::back)
                        "Categories" -> CategoryPage(ledger, revision)
                        "Balances" -> BalancePage(ledger, revision)
                        "Your profile" -> AccountPage(ledger, revision)
                        "App updates" -> UpdatePage(activity, revision)
                        "Add transaction", "Add workflow", "Edit workflow" ->
                            EntryPage(ledger, revision, page.contains("workflow"), original, workflow, ::back)
                    }
                }
                if (transactionOverlay && original != null && !confirmDelete) {
                    key(original.text("_id")) {
                        TransactionEditor(ledger, revision, original, close = ::back, delete = { confirmDelete = true })
                    }
                }
                if (ledger.cloud) BalancePrompt(ledger, revision, visible = rootPage && !transactionOverlay)
                if (!transactionOverlay) UpdatePrompt(activity, revision, page == "App updates", { open("App updates") })
                if (confirmDelete && original != null) {
                    val table = if (page == "Edit workflow") "workflows" else "transactions"
                    val transaction = table == "transactions"
                    val label = if (transaction) "Transaction" else "Workflow"
                    val name = if (transaction) original.label() else original.text("name")
                    val body = "Are you sure you want to delete \"$name\"?" +
                        if (transaction) " This action cannot be undone." else ""
                    Confirm("Delete $label", body, "Delete",
                        { confirmDelete = false }, icon = "trash-outline", destructive = true) {
                        ledger.delete(table, original.text("_id"))
                        confirmDelete = false
                        back()
                    }
                }
            }
        }
    }
}

@Composable
private fun AppStackHeader(title: String, back: () -> Unit, deleteWorkflow: (() -> Unit)?) {
    val colors = appColors
    Column(Modifier.fillMaxWidth().background(colors.card)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIconButton("arrow-back", "Back", back, size = 24)
            AppText(title, 20, weight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (deleteWorkflow != null) AppIconButton("trash-outline", "Delete workflow", deleteWorkflow, tint = colors.error)
        }
        HorizontalDivider(color = colors.border)
    }
}

@Composable
private fun AppTabBar(tabs: List<String>, selected: String, go: (String) -> Unit) {
    val colors = appColors
    Column(Modifier.fillMaxWidth().background(colors.card)) {
        HorizontalDivider(color = colors.border)
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).selectableGroup()) {
            for (tab in tabs) {
                val active = tab == selected
                val icon = when (tab) {
                    "Home" -> "home"
                    "Transactions" -> "card"
                    "Workflows" -> "flash"
                    "Analysis" -> "pie-chart"
                    else -> "person"
                }
                val content = if (active) colors.tint else colors.muted
                Column(Modifier.weight(1f).align(Alignment.CenterVertically)
                    .selectable(selected = active, role = Role.Tab, onClick = { go(tab) })
                    .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AppIcon(if (active) icon else "$icon-outline", 24, content)
                    Spacer(Modifier.height(3.dp))
                    AppText(tab, 10, content, FontWeight.Medium)
                }
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

@Composable
internal fun PageBody(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content
        )
    }
}

@Composable
internal fun Panel(contentPadding: PaddingValues = PaddingValues(16.dp), content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(contentPadding), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun Heading(text: String) = Text(text, modifier = Modifier.semantics { heading() },
    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

@Composable
internal fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun Action(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(text) }

@Composable
internal fun OptionField(label: String, selected: String, options: List<String>, onChoose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selected, onValueChange = {}, label = { Text(label) }, readOnly = true, singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { value ->
                DropdownMenuItem(text = { Text(value) }, onClick = { expanded = false; onChoose(value) })
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ChoiceChips(label: String, selected: String, options: List<String>, choose: (String) -> Unit) {
    Column {
        if (label.isNotBlank()) Heading(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in options) {
                FilterChip(selected = selected == option, onClick = { choose(option) }, label = { Text(option) })
            }
        }
    }
}

@Composable
internal fun Field(label: String, value: String, imeAction: ImeAction = ImeAction.Default,
    onDone: (() -> Unit)? = null, changed: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(value = value, onValueChange = changed, label = { Text(label) },
        modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) },
            onDone = { if (onDone != null) onDone() else focus.clearFocus() }))
}

@Composable
private fun AuthPage(page: String, ledger: Ledger, go: (String) -> Unit, local: () -> Unit, feedback: (String) -> Unit, signedIn: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val creating = page == "Create account"
    val focus = LocalFocusManager.current
    fun submit() {
        if (busy) return
        if ('@' !in email || password.length < 6 || creating && name.isBlank()) {
            error = "Enter a valid email, a password of at least six characters, and your name if creating an account."
        } else {
            busy = true
            error = ""
            scope.launch {
                try {
                    val authenticated = withContext(Dispatchers.IO) {
                        ledger.app.remote.password(email.trim(), password, name.trim().takeIf { creating })
                    }
                    if (authenticated) signedIn() else {
                        feedback("Check your email to confirm your account.")
                        go("Sign in")
                    }
                } catch (e: HttpFailure) {
                    error = if (e.status >= 500) "Sign-in is temporarily unavailable." else e.message.orEmpty()
                } catch (_: java.io.IOException) {
                    error = "Connect to the internet to sign in."
                } finally {
                    busy = false
                }
            }
        }
    }
    val colors = appColors
    val online = onlineStatus()
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val height = maxHeight
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = height).padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(56.dp).background(colors.primary, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center) {
                    AppIcon("wallet-outline", 28, colors.foreground)
                }
                Spacer(Modifier.height(16.dp))
                AppText(if (creating) "Create account" else "Expenser", 30, weight = FontWeight.SemiBold,
                    letterSpacing = (-0.8).sp)
                Spacer(Modifier.height(8.dp))
                AppText(if (creating) "Start with email and password" else "Sign in to continue", 16, colors.muted)
            }
            if (error.isNotBlank()) {
                AppText(error, color = colors.error, modifier = Modifier.fillMaxWidth()
                    .background(colors.errorBg, RoundedCornerShape(12.dp)).padding(14.dp))
                Spacer(Modifier.height(16.dp))
            }
            val fieldPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp)
            Column(verticalArrangement = Arrangement.spacedBy(17.dp)) {
                if (creating) AuthField("Name") {
                    AppInput(name, { name = it }, "Your name", label = "Name", padding = fieldPadding,
                        options = KeyboardOptions(imeAction = ImeAction.Next),
                        actions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) }))
                }
                AuthField("Email") {
                    AppInput(email, { email = it }, "you@example.com", label = "Email", padding = fieldPadding,
                        options = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                        actions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Next) }))
                }
                AuthField("Password") {
                    AppInput(password, { password = it },
                        if (creating) "At least 6 characters" else "Enter your password", label = "Password", padding = fieldPadding,
                        options = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                        actions = KeyboardActions(onGo = { submit() }),
                        transformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailing = {
                            Box(Modifier.clickable { showPassword = !showPassword }) {
                                AppIcon(if (showPassword) "eye-off-outline" else "eye-outline", 20, colors.muted,
                                    if (showPassword) "Hide password" else "Show password")
                            }
                        })
                }
                AppButton(if (busy) "Please wait" else if (creating) "Create Account" else "Sign In", ::submit,
                    Modifier.fillMaxWidth().padding(top = 8.dp), radius = 12, size = 16, vertical = 16, enabled = !busy)
            }
            Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.Center) {
                AppText(if (creating) "Already have an account? " else "No account? ", color = colors.muted)
                AppText(if (creating) "Sign in" else "Create one", color = colors.primary, weight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { go(if (creating) "Sign in" else "Create account") })
            }
            if (!online && !creating) {
                TextButton(onClick = local, modifier = Modifier.fillMaxWidth()) { Text("Continue on this device") }
            }
        }
    }
}

@Composable
private fun AuthField(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppText(label, weight = FontWeight.Medium)
        content()
    }
}
