package dev.litefin.ui.screens

import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.work.WorkInfo
import dev.litefin.data.api.*
import dev.litefin.data.download.*
import dev.litefin.data.prefs.*
import dev.litefin.ui.player.textTracks
import kotlinx.coroutines.*

@Composable
fun DownloadButton(open: () -> Unit) {
    val ink = accent
    IconButton(open, Modifier.semantics { contentDescription = "Downloads" }) {
        androidx.compose.foundation.Canvas(Modifier.size(23.dp)) {
            val u = size.width / 24
            fun line(x: Int, y: Int, a: Int, b: Int) = drawLine(ink,
                androidx.compose.ui.geometry.Offset(x*u,y*u), androidx.compose.ui.geometry.Offset(a*u,b*u),
                2*u, StrokeCap.Round)
            line(12,3,12,15)
            line(6,10,12,16)
            line(18,10,12,16)
            line(4,21,20,21)
        }
    }
}

private fun folderName(raw: String): String {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(raw))
    val volume = id.substringBefore(':').let { if (it == "primary") "Internal storage" else it }
    return "$volume  /  ${id.substringAfter(':', "")}"
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)
        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))
        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(api: Jellyfin, selected: String?, play: (String) -> Unit, back: () -> Unit,
                    offline: SessionModel? = null) {
    val context = LocalContext.current
    val catalog = remember(api) { Downloads(context.applicationContext, api.account) }
    val saved by catalog.files.collectAsState(initial = null)
    val files = saved.orEmpty()
    var settings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val jobs by catalog.jobs.collectAsState(emptyMap())
    val folder by catalog.folder.collectAsState(null)
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Download?>(null) }
    val scope = rememberCoroutineScope()
    fun perform(action: suspend () -> Unit) {
        scope.launch {
            message = null
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Can’t access this folder. Check the card and folder permissions." }
        }
    }
    var scanning by remember { mutableStateOf(false) }
    fun scan(uri: Uri, choose: Boolean) = perform {
        scanning = true
        try {
            if (choose) catalog.choose(uri)
            val count = catalog.scan(uri, api)
            message = when (count) { 0 -> "Folder up to date"; 1 -> "Added 1 video"; else -> "Added $count videos" }
        } finally { scanning = false }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scan(uri, true)
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun enqueue(id: String, title: String, mode: DownloadMode, options: Options = Options()) {
        val destination = folder ?: return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        catalog.enqueue(id, title, destination, mode, options)
    }
    Column(safe) {
        Header("Downloads", back) {
            IconButton({ settings = true }) { Icon(Icons.Default.Settings, "Download settings") }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp)) {
            if (offline != null) item {
                Panel {
                    Text("Offline", color = accent)
                    Text("Your saved videos are available on this device.")
                    Row {
                        TextButton({ offline.restore() }) { Text("Reconnect") }
                        TextButton({ offline.logout() }) { Text("Sign out") }
                    }
                }
            }
            if (folder == null && saved != null) item {
                OutlinedButton({ settings = true }) { Text("Choose download folder") }
            }
            if (!settings && message != null) item {
                Text(message.orEmpty(), Modifier.padding(vertical = 8.dp), color = muted)
            }
            if (selected != null && selected !in jobs && files.none { it.item.Id == selected }) item {
                Panel {
                    Load("download-detail", selected, { api.detail(selected) }) { video ->
                        Text(video.fileTitle(), fontWeight = FontWeight.Bold)
                        var mode by androidx.compose.runtime.saveable.rememberSaveable(video.Id) {
                            mutableStateOf(DownloadMode.Smart)
                        }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton({ menu = true }) { Text("Quality · ${mode.label}  ▾") }
                            DropdownMenu(menu, { menu = false }) {
                                DownloadMode.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                        mode = option
                                        menu = false
                                    })
                                }
                            }
                        }
                        val target = mode.quality(video)
                        val prefs = LocalPreferences.current
                        val converted = target != Quality.Original
                        val audio = video.streams.filter { it.Type == "Audio" }
                        val tracks = video.textTracks().filter { converted || it.IsExternal == true }
                        var selectedAudio by remember(video) { mutableStateOf(audio.find { prefs.audio.matches(it.Language) }?.Index ?: audio.firstOrNull()?.Index) }
                        var selectedTexts by remember(video, converted) { mutableStateOf(
                            listOfNotNull(tracks.firstOrNull { prefs.searchLanguage.matches(it.Language) }?.Index)) }
                        var languages by remember(video) { mutableStateOf(emptyList<String>()) }
                        var showLanguages by remember { mutableStateOf(false) }
                        val size = video.estimate(target)?.let { Formatter.formatFileSize(context, it) }
                        Text(if (converted) "Up to ${target.height}p · H.264 · %.1f Mbps".format(video.downloadRate(target)/1000000f)
                            else "Original · All embedded tracks", color = muted, fontSize = 14.sp)
                        Text(if (size == null) "Size unavailable" else if (converted) "Estimated size · $size" else "File size · $size", color = accent)
                        if (converted && audio.isNotEmpty()) {
                            Text("Audio", fontWeight = FontWeight.Bold)
                            audio.forEach { track ->
                                TextButton({ selectedAudio = track.Index }) {
                                    RadioButton(selectedAudio == track.Index, null)
                                    Text("  ${track.label}")
                                }
                            }
                        }
                        Text("Save subtitles", fontWeight = FontWeight.Bold)
                        tracks.forEach { track ->
                            TextButton({
                                selectedTexts = if (track.Index in selectedTexts) selectedTexts - track.Index else selectedTexts + track.Index
                            }) {
                                Checkbox(track.Index in selectedTexts, null)
                                Text("  ${track.label}")
                            }
                        }
                        TextButton({ showLanguages = !showLanguages }) { Text("Online languages · ${languages.size} selected") }
                        if (showLanguages) Language.entries.filter { it.code != null }.forEach { lang ->
                            val code = requireNotNull(lang.code)
                            TextButton({ languages = if (code in languages) languages - code else languages + code }) {
                                Checkbox(code in languages, null)
                                Text("  ${lang.label}")
                            }
                        }
                        Text("Selected subtitles are saved separately in LiteFin. Online matches depend on provider availability.",
                            color = muted, fontSize = 12.sp, lineHeight = 16.sp)
                        Button({ enqueue(video.Id, video.fileTitle(), mode,
                            Options(if (converted) selectedAudio else null, selectedTexts, languages)) }, enabled = folder != null) { Text("Download") }
                    }
                }
            }
            val transfers = jobs.values.filter { job -> files.none { it.item.Id == job.tagValue("item:") } }
                .sortedByDescending { it.tagValue("item:") == selected }
            items(transfers, key = { it.id.toString() }) { job ->
                Panel {
                    val title = job.tagValue("title:")
                    Text(title, fontWeight = FontWeight.Bold)
                    val mode = DownloadMode.entries.find { "mode:${it.name}" in job.tags } ?: DownloadMode.Original
                    Text(mode.label, color = muted, fontSize = 13.sp)
                    if (job.state == WorkInfo.State.FAILED) {
                        Text(job.outputData.getString("reason") ?: "Download interrupted", color = muted)
                        TextButton({ enqueue(job.tagValue("item:"), title, mode,
                            job.outputData.getString("options")?.let { kotlinx.serialization.json.Json.decodeFromString<Options>(it) } ?: Options()) }, enabled = folder != null) { Text("Retry") }
                    } else {
                        val percent = job.progress.getInt("percent", -1)
                        val size = Formatter.formatFileSize(context, job.progress.getLong("bytes", 0))
                        if (percent >= 0) LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(when {
                                job.state != WorkInfo.State.RUNNING -> "Queued"
                                percent >= 0 -> "$percent%  ·  $size"
                                else -> size
                            }, Modifier.weight(1f), color = muted)
                            TextButton({ catalog.cancel(job) }) { Text("Cancel") }
                        }
                    }
                }
            }
            item {
                Text("On this device", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 12.dp))
                if (saved != null && files.isEmpty()) Text("Download a movie or episode from its details page.", color = muted)
            }
            items(files.sortedByDescending { it.item.Id == selected }, key = { it.item.Id }) { file ->
                DownloadCard(api, file, { play(file.item.Id) }, { confirm = file })
            }
        }
    }
    if (settings) {
        ModalBottomSheet(onDismissRequest = { settings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Download settings", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 18.dp))
                Panel {
                    Text("Save location", fontWeight = FontWeight.Bold)
                    Text(folder?.let(::folderName) ?: "Choose a folder on internal storage or your SD card.",
                        color = muted, fontSize = 14.sp)
                    Row {
                        TextButton({ picker.launch(folder?.let(Uri::parse)) }, enabled = !scanning) {
                            Text(if (folder == null) "Choose folder" else "Change folder")
                        }
                        folder?.let { path ->
                            TextButton({ scan(Uri.parse(path), false) }, enabled = !scanning) { Text("Rescan") }
                        }
                    }
                    if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(message ?: "Selecting a folder imports its videos. Files remain after sign-out.", color = muted, fontSize = 12.sp)
                }
                if (files.isNotEmpty()) Text(
                    "Saved videos · ${Formatter.formatFileSize(context, files.sumOf { it.bytes })}",
                    color = muted, modifier = Modifier.padding(bottom = 16.dp))
            }
        }
    }
    confirm?.let { file ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Remove download?") },
            text = { Text("Delete ${file.item.fileTitle()} from storage, or just remove it from this list. The Jellyfin original stays on the server.") },
            confirmButton = { TextButton({ confirm = null; perform { catalog.remove(file) } }) { Text("Delete file") } },
            dismissButton = { TextButton({ confirm = null; perform { catalog.forget(file) } }) { Text("Remove from list") } })
    }
}
