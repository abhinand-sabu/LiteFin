package dev.litefin.data.download

import android.app.*
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract as Docs
import android.webkit.MimeTypeMap
import androidx.datastore.preferences.core.*
import androidx.work.*
import androidx.datastore.preferences.preferencesDataStore
import dev.litefin.data.api.*
import dev.litefin.data.prefs.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import okhttp3.*
import java.io.IOException
import java.util.concurrent.TimeUnit

private val Context.downloadStore by preferencesDataStore("downloads")

@Serializable
data class Download(val item: Item, val uri: String, val bytes: Long, val folder: String, val converted: Boolean = false,
    val subtitles: List<SavedText> = emptyList(), val missing: Int = 0, val audioLabel: String? = null)

fun Item.fileTitle() = listOfNotNull(SeriesName, code.takeIf { it.isNotBlank() }, Name).joinToString(" · ")
internal fun fileName(title: String, extension: String) =
    title.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("")
        .trim(' ', '.').take(56).ifEmpty { "Video" } + "." + extension

@Serializable
data class PausedFile(val id: String, val title: String, val folder: String, val mode: DownloadMode,
                      val options: Options, val bytes: Long, val total: Long, val validator: String)

internal fun validRange(header: String?, offset: Long, total: Long): Boolean =
    offset in 1 until total && header == "bytes $offset-${total - 1}/$total"

class Downloads(private val context: Context, val account: String) {
    private val wm = WorkManager.getInstance(context)
    private val limitKey = intPreferencesKey("limit.$account")
    val limit = context.downloadStore.data.map { (it[limitKey] ?: 2).coerceIn(1, 8) }.distinctUntilChanged()
    suspend fun setLimit(value: Int) { context.downloadStore.edit { it[limitKey] = value.coerceIn(1, 8) } }
    private val pausePrefix = "paused.$account."
    val paused = context.downloadStore.data.map { data ->
        data.asMap().filterKeys { it.name.startsWith(pausePrefix) }.values.map { Json.decodeFromString<PausedFile>(it as String) }
    }.distinctUntilChanged()
    suspend fun discard(file: PausedFile) = withContext(Dispatchers.IO) {
        val key = stringPreferencesKey("partial.$account.${file.id}")
        context.downloadStore.edit {
            it[key]?.let { uri -> check(Docs.deleteDocument(context.contentResolver, Uri.parse(uri))) }
            it.remove(key)
            it.remove(stringPreferencesKey(pausePrefix + file.id))
        }
    }
    fun pause(job: WorkInfo) { DownloadBudget.pauses.add(job.id) }
    private val folderKey = stringPreferencesKey("folder.$account")
    private val prefix = "file.$account."
    private fun key(id: String) = stringPreferencesKey(prefix + id)
    val folder = context.downloadStore.data.map { it[folderKey] }.distinctUntilChanged()
    val files = context.downloadStore.data.map { data ->
        data.asMap().filterKeys { it.name.startsWith(prefix) }.values.map {
            Json.decodeFromString<Download>(it as String)
        }
    }.distinctUntilChanged()
    val jobs = wm.getWorkInfosByTagFlow("files.$account").map { results ->
        results.filter { !it.state.isFinished || it.state == WorkInfo.State.FAILED }
            .associateBy { it.tagValue("item:") }
    }
    suspend fun choose(uri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.takePersistableUriPermission(uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        context.downloadStore.edit { it[folderKey] = uri.toString() }
    }
    suspend fun scan(tree: Uri, api: Jellyfin): Int = withContext(Dispatchers.IO) {
        val children = Docs.buildChildDocumentsUriUsingTree(tree, Docs.getTreeDocumentId(tree))
        val columns = arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME,
            Docs.Document.COLUMN_SIZE)
        val snapshot = context.downloadStore.data.first().asMap()
        val partial = snapshot.filterKeys { it.name.startsWith("partial.") }.values.toSet()
        val previous = snapshot.filterKeys { it.name.startsWith("file.") }.values.mapNotNull {
            runCatching { Json.decodeFromString<Download>(it as String) }.getOrNull()
        }.associateBy { it.uri }
        val existing = files.first().mapTo(hashSetOf()) { it.uri }
        val pending = mutableListOf<Download>()
        val cursor = context.contentResolver.query(children, columns, null, null, null) ?: throw IOException()
        cursor.use {
            while (it.moveToNext()) {
                ensureActive()
                val uri = Docs.buildDocumentUriUsingTree(tree, it.getString(0)).toString()
                val name = it.getString(1) ?: continue
                val bytes = it.getLong(2)
                val ext = name.substringAfterLast('.').lowercase()
                if (uri in partial || uri in existing || bytes <= 0 ||
                    ext !in setOf("mkv","mp4","m4v","ts","webm","avi","mov","mpeg","mpg","m2ts")) continue
                val old = previous[uri]?.takeIf { entry -> entry.bytes == bytes }
                val item = recoveredItem(name, uri)
                pending += Download(item, uri, bytes, tree.toString(), ext == "ts" && old?.converted == true)
            }
        }
        var added = 0
        for (file in pending) {
            ensureActive()
            val old = previous[file.uri]?.takeIf { it.bytes == file.bytes }
            // A different URL can point to the same server. Check access before linking progress.
            val match = if (old == null || old.item.Id.startsWith("local-")) null else try {
                withTimeoutOrNull(1800) { api.detail(old.item.Id) }?.takeIf {
                    it.Id == old.item.Id && it.fileTitle() == old.item.fileTitle()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val entry = if (match != null && old != null) old.copy(item = old.item.copy(UserData = match.UserData),
                subtitles = emptyList(), missing = 0) else file
            context.downloadStore.edit { data ->
                if (data[key(entry.item.Id)] == null && data.asMap().none { (k,v) ->
                    k.name.startsWith("partial.") && v == entry.uri
                }) {
                    data[key(entry.item.Id)] = Json.encodeToString(entry)
                    added++
                }
            }
        }
        added
    }

    suspend fun find(id: String) = context.downloadStore.data.first()[key(id)]?.let { Json.decodeFromString<Download>(it) }
    suspend fun save(file: Download, partial: androidx.datastore.preferences.core.Preferences.Key<String>) {
        context.downloadStore.edit {
            it[key(file.item.Id)] = Json.encodeToString(file)
            it.remove(partial)
        }
    }
    suspend fun remove(file: Download) = withContext(Dispatchers.IO) {
        check(Docs.deleteDocument(context.contentResolver, Uri.parse(file.uri)))
        forget(file)
    }
    suspend fun forget(file: Download) = withContext(Dispatchers.IO) {
        context.downloadStore.edit { it.remove(key(file.item.Id)) }
        file.subtitles.forEach { context.deleteFile(it.file) }
    }

    fun enqueue(id: String, title: String, folder: String, mode: DownloadMode, options: Options) {
        val work = OneTimeWorkRequestBuilder<DownloadWorker>()
            .addTag("mode:${mode.name}").addTag("files.$account").addTag("item:$id").addTag("title:${title.take(120)}")
            .setInputData(workDataOf("account" to account, "item" to id, "folder" to folder, "mode" to mode.name, "options" to Json.encodeToString(options)))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        wm.enqueueUniqueWork("file.$account.$id", ExistingWorkPolicy.KEEP, work)
    }
    fun cancel(job: WorkInfo) { wm.cancelWorkById(job.id) }
}

fun WorkInfo.tagValue(prefix: String) = tags.first { it.startsWith(prefix) }.removePrefix(prefix)

private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .readTimeout(45, TimeUnit.SECONDS).build()

class DownloadWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val manager = ctx.getSystemService(NotificationManager::class.java)
    private val number = id.hashCode() or 1
    private fun notification(label: String, percent: Int): ForegroundInfo {
        val channel = "offline"
        manager.createNotificationChannel(NotificationChannel(channel,"Downloads", NotificationManager.IMPORTANCE_LOW))
        val stop = WorkManager.getInstance(ctx).createCancelPendingIntent(id)
        val notification = Notification.Builder(ctx, channel)
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(label)
            .setContentText(if (percent < 0) "Preparing download" else "$percent% downloaded")
            .setProgress(100, percent.coerceAtLeast(0), percent < 0).setOnlyAlertOnce(true)
            .setOngoing(true).addAction(Notification.Action.Builder(null, "Cancel", stop).build()).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(number, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else ForegroundInfo(number, notification)
    }

    private fun failure(message: String) = Result.failure(workDataOf("reason" to message, "options" to inputData.getString("options")))
    override suspend fun doWork(): Result = DownloadBudget.queue.withPermit {
        try { transfer() } finally { DownloadBudget.pauses.remove(id) }
    }

    private suspend fun transfer(): Result = withContext(Dispatchers.IO) {
        val account = inputData.getString("account")!!
        val media = inputData.getString("item")!!
        val tree = Uri.parse(inputData.getString("folder"))
        val catalog = Downloads(ctx, account)
        val store = SessionStore(ctx)
        val resolver = ctx.contentResolver
        val partialKey = stringPreferencesKey("partial.$account.$media")
        val pauseKey = stringPreferencesKey("paused.$account.$media")
        var output: Uri? = null
        var complete = false
        val captions = mutableListOf<SavedText>()
        try {
            val session = store.read()?.takeIf { it.account == account } ?: return@withContext failure("Sign in again")
            if (catalog.find(media) != null) return@withContext Result.success()
            setForeground(notification("LiteFin", -1))
            val api = connect(session.primary, session.fallback, store.deviceId(), session)
            val item = api.detail(media)
            val mode = inputData.getString("mode")?.let(DownloadMode::valueOf) ?: DownloadMode.Original
            val quality = mode.quality(item)
            val options = inputData.getString("options")?.let { Json.decodeFromString<Options>(it) } ?: Options()
            val audio = item.streams.find { it.Type == "Audio" && it.Index == options.audio }
            val convert = quality != Quality.Original
            if (convert && !api.canConvertDownload()) return@withContext failure("Jellyfin must allow downloads and video conversion")
            val progress = if (convert) TransportProgress((item.RunTimeTicks ?: 0) / 10_000) else null
            val url = if (convert) api.convertedUrl(item, quality, java.util.UUID.randomUUID().toString(), audio?.Index)
                else "${api.base}/Items/$media/Download"
            val state = ctx.downloadStore.data.first()
            val partial = state[partialKey]?.let(Uri::parse)
            val resume = state[pauseKey]?.let { Json.decodeFromString<PausedFile>(it) }?.takeIf {
                !convert && partial != null && it.folder == tree.toString() &&
                    runCatching { resolver.openFileDescriptor(partial, "r")?.use { fd -> fd.statSize } }.getOrNull() == it.bytes
            }
            val request = Request.Builder().url(url)
                .header("Authorization", api.authorization).apply {
                    if (resume != null) {
                        header("Range", "bytes=${resume.bytes}-")
                        header("If-Range", resume.validator)
                    }
                }.build()
            client.newCall(request).execute().use { response ->
                if (response.code == 403) return@withContext failure("Jellyfin denied download access")
                val append = resume != null && response.code == 206 &&
                    validRange(response.header("Content-Range"), resume.bytes, resume.total)
                if (!append && response.code != 200) throw HttpError(response.code)
                val body = response.body ?: throw IOException()
                if (body.contentType()?.subtype in listOf("html", "json", "xml")) throw IOException()
                val ext = if (convert) "ts" else item.Container?.substringBefore(',')?.lowercase()?.takeIf { it.matches(Regex("[a-z0-9]{2,6}")) }
                    ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(body.contentType()?.toString()) ?: "mkv"
                val mime = if (convert) "video/mp2t" else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/x-matroska"
                val name = fileName(item.fileTitle(), ext)
                val parent = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))
                val uri = if (append) requireNotNull(partial) else {
                    partial?.let { runCatching { Docs.deleteDocument(resolver, it) } }
                    Docs.createDocument(resolver, parent, mime, name) ?: throw IOException()
                }
                output = uri
                ctx.downloadStore.edit { it[partialKey] = uri.toString(); it.remove(pauseKey) }
                val total = if (append) requireNotNull(resume).total else body.contentLength()
                var written = if (append) requireNotNull(resume).bytes else 0L
                val validator = response.header("ETag")?.takeUnless { it.startsWith("W/") } ?: response.header("Last-Modified")
                val resumable = !convert && total > 0 && validator != null &&
                    (append || response.header("Accept-Ranges").equals("bytes", true))
                val start = android.os.SystemClock.elapsedRealtime()
                val initial = written
                var limit = catalog.limit.first()
                var last = 0L
                val buffer = ByteArray(128 * 1024)
                val input = body.byteStream()
                (resolver.openOutputStream(uri, if (append) "wa" else "w") ?: throw IOException()).use { stream ->
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        if (!convert) DownloadBudget.pace(count, limit)
                        progress?.accept(buffer, count)
                        stream.write(buffer, 0, count)
                        written += count
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - last > 1000) {
                            last = now
                            val percent = progress?.percent ?: if (total > 0) (written * 100 / total).toInt() else -1
                            limit = catalog.limit.first()
                            val rate = if (now - start < 500) 0L else (written - initial) * 1000 / (now - start)
                            val eta = when {
                                rate <= 0 -> -1L
                                total > 0 -> (total - written) / rate
                                percent in 1..99 -> (now - start) * (100 - percent) / percent / 1000
                                else -> -1L
                            }
                            setProgress(workDataOf("bytes" to written, "percent" to percent, "resumable" to resumable,
                                "rate" to rate, "eta" to eta))
                            manager.notify(number, notification(item.fileTitle(), percent).notification)
                        }
                        if (resumable && written < total && id in DownloadBudget.pauses) break
                    }
                }
                if (resumable && written < total && id in DownloadBudget.pauses) {
                    withContext(NonCancellable) {
                        ctx.downloadStore.edit {
                            it[pauseKey] = Json.encodeToString(PausedFile(media, item.fileTitle(), tree.toString(),
                                mode, options, written, total, requireNotNull(validator)))
                        }
                        complete = true
                    }
                    return@withContext Result.success()
                }
                if (written == 0L || (total >= 0 && written != total)) throw IOException()
                if (progress?.complete == false) return@withContext failure("Conversion ended early. Check the Jellyfin server and retry.")
                val prefs = store.preferences()
                suspend fun saveText(track: Stream, fetch: suspend () -> Pair<String, ByteArray>) {
                    try {
                        val (format, bytes) = fetch()
                        require(bytes.size in 1..4194304)
                        dev.litefin.ui.player.parseRemote(RemoteSubtitle("file", Format = format), bytes)
                        val name = "caption-${java.util.UUID.randomUUID()}"
                        ctx.openFileOutput(name, Context.MODE_PRIVATE).use { it.write(bytes) }
                        captions += SavedText(track.copy(Codec = format, Index = -1 - captions.size), name)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Keep the video and tell the user which count failed. */ }
                }
                for (index in options.texts) {
                    val track = item.streams.find { it.Type == "Subtitle" && it.Index == index } ?: continue
                    saveText(track) { "vtt" to api.subtitles(item, index) }
                }
                for (code in options.languages) {
                    val locale = java.util.Locale.forLanguageTag(code)
                    saveText(Stream("Subtitle", 0, locale.displayLanguage + " · Online", code)) {
                        val matches = api.findSubtitles(media, locale.isO3Language)
                        val match = matches.first { it.Forced != true && (!prefs.exactOnly || it.IsHashMatch == true) &&
                            (prefs.allowTranslated || !it.translated) }
                        match.normalizedFormat to api.subtitleFile(match)
                    }
                }
                ensureActive()
                withContext(NonCancellable) {
                    val saved = if (convert) item.converted(quality) else item
                    catalog.save(Download(saved, uri.toString(), written, tree.toString(), convert, captions,
                        options.texts.size + options.languages.size - captions.size, if (convert) audio?.label else null), partialKey)
                    complete = true
                }
            }
            Result.success()
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { failure("Choose a writable folder again") }
        catch (e: HttpError) { failure("Jellyfin returned HTTP ${e.status}") }
        catch (_: IOException) {
            if (runAttemptCount < 2 && output == null) Result.retry()
            else failure("Check the connection, folder and free space")
        } catch (_: Exception) { failure("Download failed. Check storage and retry.") }
        finally {
            withContext(NonCancellable) {
                if (!complete) captions.forEach { ctx.deleteFile(it.file) }
                if (!complete) output?.let { uri ->
                    if (runCatching { Docs.deleteDocument(resolver, uri) }.getOrDefault(false)) {
                        ctx.downloadStore.edit { if (it[partialKey] == uri.toString()) it.remove(partialKey) }
                    }
                }
            }
        }
    }
}

internal fun recoveredItem(name: String, uri: String): Item {
    val id = "local-" + java.util.UUID.nameUUIDFromBytes(uri.toByteArray())
    val title = name.substringBeforeLast('.')
    val episode = Regex("""(.+?) · S(\d+)E(\d+) · (.+)""").matchEntire(title)
    val ext = name.substringAfterLast('.')
    if (episode == null) return Item(Id = id, Name = title, Type = "Movie", Container = ext)
    val (series, season, number, part) = episode.destructured
    return Item(Id = id, Name = part, Type = "Episode", SeriesName = series,
        SeriesId = "local-" + java.util.UUID.nameUUIDFromBytes(series.toByteArray()), SeasonId = season,
        ParentIndexNumber = season.toIntOrNull(), IndexNumber = number.toIntOrNull(), Container = ext)
}
