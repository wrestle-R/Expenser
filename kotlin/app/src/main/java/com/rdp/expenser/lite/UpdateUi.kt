package com.rdp.expenser.lite

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    LaunchedEffect(Unit) {
        delay(2000)
        withContext(Dispatchers.IO) { runCatching { updater.check(false) } }
    }
    if (notes != null) {
        AlertDialog(onDismissRequest = { updater.markNotesRead(notes) },
            title = { Text("What’s new in ${notes.version}") },
            text = {
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    notes.notes.forEach { Muted("• $it") }
                    if (notes.notes.isEmpty()) Muted("Expenser is up to date.")
                }
            },
            confirmButton = { TextButton(onClick = { updater.markNotesRead(notes) }) { Text("Done") } })
    } else if (candidate != null && !onPage && candidate.code != notified) {
        val close = {
            notified = candidate.code
            updater.remindLater(candidate)
        }
        AlertDialog(onDismissRequest = close,
            icon = { Icon(Icons.Outlined.SystemUpdate, null) },
            title = { Text("Update available") },
            text = { Muted("Expenser ${candidate.version} is ready to download.") },
            confirmButton = { TextButton(onClick = { close(); see() }) { Text("View update") } },
            dismissButton = { TextButton(onClick = close) { Text("Later") } })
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
    var permission by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }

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
            }, modifier = Modifier.fillMaxWidth()) { Text(if (checking) "Checking for updates" else "Check for updates") }
            if (result.isNotBlank()) Muted(result)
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
                else -> "Update available"
            })
            Muted("Expenser ${release.version} · ${"%.1f".format(release.bytes / 1048576.0)} MB")
            if (state == "queued") {
                Muted("Download will start when a connection is available.")
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (state == "downloading") {
                Muted("$progress% downloaded. You can keep using Expenser.")
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            } else if (state == "ready") {
                Muted(if (permission) "Allow installs from Expenser in Android settings, then return here and tap Install."
                    else "Your download is verified. Android will ask you to confirm installation.")
                Action("Install update", !working) {
                    if (!updater.canInstall()) {
                        permission = true
                        runCatching { activity.startActivity(updater.permissionIntent()) }
                            .onFailure { result = "Android could not open installation settings." }
                    } else {
                        working = true
                        scope.launch {
                            runCatching {
                                val intent = withContext(Dispatchers.IO) { updater.installIntent(release) }
                                activity.startActivity(intent)
                                permission = false
                            }.onFailure { result = "Could not open the installer. Download the update again."
                                updater.updateStatus(release, "retry") }
                            working = false
                        }
                    }
                }
            } else {
                if (state == "retry") Muted(status?.text("message").orEmpty().ifBlank { "Download the update again when connected." })
                Action(if (state == "retry") "Retry download" else "Download update") {
                    updater.start(release)
                    result = ""
                }
                if (updater.visible(release)) TextButton(onClick = {
                    updater.skip(release)
                    result = "Automatic reminders are off for ${release.version}."
                }) { Text("Skip this version") }
            }
        }
        if (release != null && release.notes.isNotEmpty()) Panel {
            Heading("What’s new")
            release.notes.forEach { Muted("• $it") }
        }
    }
}
