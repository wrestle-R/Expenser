package com.rdp.expenser.lite

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.work.WorkInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun UpdatePrompt(activity: MainActivity, revision: Long, onPage: Boolean, see: () -> Unit) {
    val updater = activity.expenser.updater
    var notified by remember { mutableStateOf(0) }
    val candidate = remember(revision) { updater.release()?.takeIf(updater::shouldPrompt) }
    val notes = remember(revision) { updater.notes() }
    val work by remember(updater) { updater.work() }.collectAsState(initial = emptyList())
    val downloadActive = work.any { !it.state.isFinished }
    LaunchedEffect(Unit) {
        delay(2000)
        withContext(Dispatchers.IO) { runCatching { updater.check(false) } }
    }
    val colors = expoColors
    if (notes != null) {
        val close = { updater.markNotesRead(notes) }
        ExpoModal(close, maxWidth = 380, padding = 24) {
            ExpoText("What’s new in ${notes.version}", 20, weight = FontWeight.Bold)
            Column(Modifier.padding(vertical = 12.dp).heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                notes.notes.forEach { ReleaseNote(it) }
                if (notes.notes.isEmpty()) ExpoText("Expenser is up to date.", color = colors.muted)
            }
            ExpoButton("Done", close, Modifier.fillMaxWidth().heightIn(min = 48.dp), radius = 12, size = 15)
        }
    } else if (candidate != null && !onPage && !downloadActive && candidate.code != notified) {
        val state = updater.status()?.takeIf { it.optInt("code") == candidate.code }?.text("state")
        val ready = state == "ready"
        val needsPermission = ready && !updater.canInstall()
        val close = {
            notified = candidate.code
            updater.remindLater(candidate)
        }
        val title = when {
            needsPermission -> "Allow installation"
            ready -> "Ready to install"
            else -> "Update available"
        }
        val description = when {
            needsPermission -> "Allow installs from Expenser in Android settings, then return and tap Install."
            ready -> "Android will ask you to confirm the installation."
            else -> "Download in Expenser, then confirm the install in Android."
        }
        val action = when {
            needsPermission -> "Installation settings"
            ready -> "Install update"
            updater.hasPartial(candidate) -> "Resume download"
            state == "retry" -> "Retry download"
            else -> "Download update"
        }
        val proceed = {
            close()
            if (!ready) updater.start(candidate)
            see()
        }
        ExpoModal(close, maxWidth = 360) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                ExpoIcon(when {
                    needsPermission -> "shield-outline"
                    ready -> "checkmark-circle-outline"
                    else -> "download-outline"
                }, 23, when {
                    needsPermission -> colors.warning
                    ready -> colors.success
                    else -> colors.text
                })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ExpoText(title, 20, weight = FontWeight.Bold)
                    ExpoText("Expenser ${candidate.version}", 13, colors.muted)
                }
            }
            ExpoText(description, 15, modifier = Modifier.padding(vertical = 14.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 300.dp && LocalDensity.current.fontScale < 1.3f) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExpoButton("Later", close, Modifier.weight(1f).heightIn(min = 48.dp), size = 15,
                            tint = colors.secondary, foreground = colors.text)
                        ExpoButton(action, proceed, Modifier.weight(2f).heightIn(min = 48.dp), size = 15)
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpoButton(action, proceed, Modifier.fillMaxWidth().heightIn(min = 48.dp), size = 15)
                    ExpoButton("Later", close, Modifier.fillMaxWidth().heightIn(min = 48.dp), size = 15,
                        tint = colors.secondary, foreground = colors.text)
                }
            }
        }
    }
}

@Composable
internal fun UpdatePage(activity: MainActivity, revision: Long) {
    val updater = activity.expenser.updater
    val scope = rememberCoroutineScope()
    val release = remember(revision) { updater.release()?.takeIf { it.code > updater.installedCode() } }
    val status = remember(revision) { updater.status()?.takeIf { it.optInt("code") == release?.code } }
    val jobs by remember(updater) { updater.work() }.collectAsState(initial = emptyList())
    val activeJob = release?.let { candidate -> jobs.find { !it.state.isFinished && "build.${candidate.code}" in it.tags } }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var canInstall by remember { mutableStateOf(updater.canInstall()) }
    DisposableEffect(activity) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) canInstall = updater.canInstall()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    var working by remember { mutableStateOf(false) }
    var skip by remember { mutableStateOf(false) }

    PageBody {
        Panel {
            Heading("Installed version")
            Muted("${BuildConfig.VERSION_NAME} · Build ${updater.installedCode()}")
            OutlinedButton(enabled = !checking, onClick = {
                checking = true
                result = ""
                scope.launch {
                    result = try {
                        val update = withContext(Dispatchers.IO) { updater.check(true) }
                        if (update == null) "You're up to date." else ""
                    } catch (_: Exception) {
                        "Couldn't check for updates. Try again when connected."
                    } finally { checking = false }
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(if (checking) "Checking for updates" else "Check for updates")
            }
            val checked = remember(revision) { updater.lastChecked() }
            val lastChecked = if (checked > 0) java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
                java.text.DateFormat.SHORT).format(java.util.Date(checked)) else ""
            if (result.isNotBlank()) Text(result, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (lastChecked.isNotEmpty()) Muted("Last checked $lastChecked")
        }
        if (release != null) Panel {
            val state = when {
                activeJob?.state == WorkInfo.State.ENQUEUED || activeJob?.state == WorkInfo.State.BLOCKED -> "queued"
                activeJob?.state == WorkInfo.State.RUNNING -> "downloading"
                status?.text("state") == "downloading" -> "retry"
                else -> status?.text("state")
            }
            val progress = status?.optInt("progress") ?: 0
            Heading(when (state) {
                "queued" -> "Download queued"
                "downloading" -> "Downloading update"
                "ready" -> "Ready to install"
                "retry" -> "Download interrupted"
                "paused" -> "Download paused"
                else -> "Update available"
            })
            Muted("Expenser ${release.version} · ${"%.1f".format(release.bytes / 1048576.0)} MB")
            if (state == "queued") {
                Muted("Download will start when a connection is available.")
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { updater.pause(release) }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Cancel queued download") }
            } else if (state == "downloading") {
                Muted("$progress% downloaded. You can keep using Expenser.")
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
                TextButton(onClick = { updater.pause(release) }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Pause download") }
            } else if (state == "ready") {
                val needsPermission = !canInstall
                Muted(if (needsPermission) "Allow installs from Expenser in Android settings to continue."
                    else "Your download is verified. Android will ask you to confirm installation.")
                Action(if (needsPermission) "Open Android settings" else "Install update", !working) {
                    if (needsPermission) {
                        runCatching { activity.startActivity(updater.permissionIntent()) }
                            .onFailure { result = "Android could not open installation settings." }
                    } else {
                        working = true
                        scope.launch {
                            runCatching {
                                val intent = withContext(Dispatchers.IO) { updater.installIntent(release) }
                                activity.startActivity(intent)
                            }.onFailure { result = "Could not open the installer. Download the update again."
                                updater.updateStatus(release, "retry") }
                            working = false
                        }
                    }
                }
            } else {
                if (state == "paused" && progress > 0) Muted("$progress% saved on this device.")
                if (state == "retry") Text(status?.text("message").orEmpty().ifBlank { "Download the update again when connected." },
                    color = MaterialTheme.colorScheme.error)
                val label = when {
                    updater.hasPartial(release) -> "Resume download"
                    state == "retry" -> "Retry download"
                    else -> "Download update"
                }
                Action(label) {
                    updater.start(release)
                    result = ""
                }
                if (updater.visible(release)) TextButton(onClick = { skip = true }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Skip this version") }
            }
        }
        if (release != null && release.notes.isNotEmpty()) Panel {
            Heading("What’s new")
            release.notes.forEach { ReleaseNote(it) }
        }
    }
    if (skip && release != null) Confirm("Skip Expenser ${release.version}?",
        "You can still download it from App updates.", "Skip version", { skip = false }) {
        updater.skip(release)
        result = "Automatic reminders are off for ${release.version}."
        skip = false
    }
}

@Composable
private fun ReleaseNote(note: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpoText("•", 15)
        ExpoText(note, 15, modifier = Modifier.weight(1f))
    }
}
