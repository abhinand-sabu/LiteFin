package dev.litefin.ui.screens

import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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

@Composable
fun DownloadsScreen(api: Jellyfin, selected: String?, play: (String) -> Unit, back: () -> Unit,
                    offline: SessionModel? = null) {
    val context = LocalContext.current
    val catalog = remember(api) { Downloads(context.applicationContext, api.account) }
    val files by catalog.files.collectAsState(emptyList())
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) perform { catalog.choose(uri) }
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun enqueue(id: String, title: String, mode: DownloadMode) {
        val destination = folder ?: return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        catalog.enqueue(id, title, destination, mode)
    }
    Column(safe) {
        Header("Downloads", back)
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
            item {
                Panel {
                    Text("Save location", fontWeight = FontWeight.Bold)
                    Text(folder?.let(::folderName) ?: "Choose a folder on internal storage or your SD card.",
                        color = muted, fontSize = 14.sp)
                    OutlinedButton({ picker.launch(folder?.let(Uri::parse)) }) {
                        Text(if (folder == null) "Choose folder" else "Change folder")
                    }
                    Text("Files stay in the selected folder after sign-out. Changing folders affects new downloads.",
                        color = muted, fontSize = 12.sp, lineHeight = 17.sp)
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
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
                        Text(if (target == Quality.Original) "Original file · Keeps embedded audio and subtitles"
                            else "Jellyfin converts to H.264 up to ${target.height}p · One AAC audio track · No subtitle tracks",
                            color = muted, fontSize = 14.sp)
                        Button({ enqueue(video.Id, video.fileTitle(), mode) }, enabled = folder != null) { Text("Download") }
                    }
                }
            }
            val transfers = jobs.values.filter { job -> files.none { it.item.Id == job.tagValue("item:") } }
            items(transfers, key = { it.id.toString() }) { job ->
                Panel {
                    val title = job.tagValue("title:")
                    Text(title, fontWeight = FontWeight.Bold)
                    val mode = DownloadMode.entries.find { "mode:${it.name}" in job.tags } ?: DownloadMode.Original
                    Text(mode.label, color = muted, fontSize = 13.sp)
                    if (job.state == WorkInfo.State.FAILED) {
                        Text(job.outputData.getString("reason") ?: "Download interrupted", color = muted)
                        TextButton({ enqueue(job.tagValue("item:"), title, mode) }, enabled = folder != null) { Text("Retry") }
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
                if (files.isEmpty()) Text("Download a movie or episode from its details page.", color = muted)
            }
            items(files.sortedByDescending { it.item.Id == selected }, key = { it.item.Id }) { file ->
                Panel {
                    Text(file.item.fileTitle(), fontWeight = FontWeight.Bold)
                    Text(if (file.converted) "H.264 · AAC" else "Original", color = accent, fontSize = 13.sp)
                    Text("${Formatter.formatFileSize(context, file.bytes)} · ${folderName(file.folder)}",
                        fontSize = 13.sp, color = muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button({ play(file.item.Id) }) { Text("Play offline") }
                        Spacer(Modifier.weight(1f))
                        TextButton({ confirm = file }) { Text("Remove") }
                    }
                }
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
