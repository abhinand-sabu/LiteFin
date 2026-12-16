package dev.litefin.data.api

import dev.litefin.data.prefs.*
import dev.litefin.data.download.downloadRate
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@kotlinx.serialization.Serializable
internal data class EpisodeStart(val id: String, val series: String, val season: Int?, val number: Int?, val time: Long) {
    fun precedes(candidate: Item): Boolean {
        if (candidate.Id == id) return false
        val nextSeason = candidate.ParentIndexNumber
        if (season != null && nextSeason != null && season != nextSeason) return nextSeason > season
        return number == null || candidate.IndexNumber == null || candidate.IndexNumber > number
    }
}

class HttpError(val status: Int) : IOException()

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
private val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS)
    .followRedirects(false).build()
private val probe = http.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()

private suspend fun Call.read() = suspendCancellableCoroutine<String> { result ->
    result.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) {
            try {
                val text = response.use {
                    if (!it.isSuccessful) throw HttpError(it.code)
                    it.body?.string().orEmpty()
                }
                result.resume(text)
            } catch (e: IOException) {
                result.resumeWithException(e)
            }
        }
    })
}

fun normalize(input: String): String {
    val url = input.trim().toHttpUrl()
    require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
    return url.toString().trimEnd('/')
}

suspend fun connect(primary: String, fallback: String, device: String, session: Session? = null): Jellyfin {
    for (base in listOf(primary, fallback).filter { it.isNotBlank() }.distinct()) {
        try {
            val request = Request.Builder().url("$base/System/Info/Public").build()
            if (json.decodeFromString<PublicInfo>(probe.newCall(request).read()).Id.isNotBlank())
                return Jellyfin(base, device, session)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            continue
        } catch (_: IllegalArgumentException) {
            continue
        }
    }
    throw IOException()
}

class Jellyfin(val base: String, private val device: String, private val session: Session?) {
    private val uid get() = requireNotNull(session).user
    val authorization = """MediaBrowser Client="LiteFin", Device="Android", DeviceId="$device", Version="${dev.litefin.BuildConfig.VERSION_NAME}"""" +
        (session?.let { """, Token="${it.token}"""" } ?: "")

    private suspend fun request(path: String, body: String? = null): String {
        val builder = Request.Builder().url("$base/$path").header("Authorization", authorization)
        if (body != null) builder.post(body.toRequestBody("application/json".toMediaType()))
        return http.newCall(builder.build()).read()
    }

    suspend fun login(primary: String, fallback: String, username: String, password: String): Session {
        val auth = json.decodeFromString<Auth>(request("Users/AuthenticateByName",
            json.encodeToString(Login(username, password))))
        return Session(primary, fallback, auth.User.Id, auth.AccessToken)
    }

    private suspend fun items(path: String) = json.decodeFromString<Items>(request(path)).Items

    private suspend fun optionalItems(path: String): List<Item> = withTimeoutOrNull(2000) {
        try { items(path) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyList() }
    }.orEmpty()

    suspend fun latest() = optionalItems("Users/$uid/Items?Recursive=true&IncludeItemTypes=Series,Movie&SortBy=DateCreated&SortOrder=Descending&Limit=12").distinctBy { it.Id }

    suspend fun home(showResume: Boolean = true, showNext: Boolean = true) = coroutineScope {
        withTimeoutOrNull(1500) { pendingStop?.await() }
        val resume = async { when {
            showResume -> items("Users/$uid/Items/Resume?Limit=12&MediaTypes=Video")
            showNext -> optionalItems("Users/$uid/Items/Resume?Limit=12&MediaTypes=Video")
            else -> emptyList()
        } }
        val next = async { if (!showNext) emptyList() else items("Shows/NextUp?UserId=$uid&Limit=12&EnableResumable=false") }
        val history = async {
            if (!showNext) emptyList() else optionalItems(
                "Users/$uid/Items?Recursive=true&IncludeItemTypes=Episode&SortBy=DatePlayed&SortOrder=Descending&Limit=24&EnableUserData=true"
            ).filter { it.UserData?.LastPlayedDate != null }
        }
        val libraries = async { items("Users/$uid/Views") }
        val marks = if (showResume) sync?.movies().orEmpty() else emptyList()
        val active = resume.await().distinctBy { it.Id }
            .map { row -> row.withBookmark(marks.find { it.id == row.Id }) }
            .filter { it.UserData == null || it.position > 0 }
            .map { if (it.UserData?.Played == true) it.copy(UserData = it.UserData.copy(Played = false)) else it }
        val missing = marks.filterNot { mark -> active.any { it.Id == mark.id } }
        val recovered = if (missing.isEmpty()) emptyList() else {
            val rows = optionalItems("Users/$uid/Items?Ids=${missing.joinToString(",") { it.id }}&EnableUserData=true")
            missing.mapNotNull { mark ->
                rows.find { it.Id == mark.id }?.withBookmark(mark)?.takeIf { it.position > 0 && it.UserData?.Played != true }
            }
        }
        val resumeList = (recovered + active).take(12)
        val resumeIds = resumeList.mapTo(hashSetOf()) { it.Id }
        val suggestions = next.await().distinctBy { it.Id }
        val starts = (active + history.await()).mapNotNull { item ->
            val series = item.SeriesId ?: return@mapNotNull null
            val time = item.UserData?.LastPlayedDate?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
            EpisodeStart(item.Id, series, item.ParentIndexNumber, item.IndexNumber, time ?: 0)
        }
        val local = if (showNext) sync?.episodes().orEmpty() else emptyList()
        val latest = (starts + local).sortedByDescending { it.time }.distinctBy { it.series }
        fun eligible(item: Item) = item.Id !in resumeIds && item.UserData?.Played != true &&
            latest.find { it.series == item.SeriesId }?.precedes(item) != false
        val valid = suggestions.filter(::eligible)
        // Bound extra requests, including when a server omits resumable shows altogether.
        val relevant = (active.map { it.SeriesId } + suggestions.map { it.SeriesId } + local.firstOrNull()?.series).toSet()
        val replacements = if (!showNext) emptyList() else latest.filter { start ->
            start.series in relevant && valid.none { it.SeriesId == start.series }
        }.take(3).map { start ->
            async {
                val rows = optionalItems("Shows/${start.series}/Episodes?UserId=$uid&StartItemId=${start.id}&Limit=6&EnableUserData=true")
                if (rows.firstOrNull()?.Id != start.id) null else rows.drop(1).firstOrNull {
                    (it.SeriesId == null || it.SeriesId == start.series) && start.precedes(it) && eligible(it)
                }
            }
        }.awaitAll().filterNotNull()
        Home(if (showResume) resumeList else emptyList(), (replacements + valid).distinctBy { it.Id }.take(12), libraries.await())
    }

    suspend fun library(id: String, start: Int): Page {
        val response = json.decodeFromString<Items>(request(
            "Users/$uid/Items?ParentId=$id&SortBy=SortName&StartIndex=$start&Limit=60"))
        return Page(response.Items, response.Items.isNotEmpty() &&
            (response.TotalRecordCount?.let { start + response.Items.size < it } ?: (response.Items.size == 60)))
    }

    suspend fun search(term: String): List<Item> {
        val query = "$base/Users/$uid/Items".toHttpUrl().newBuilder().addQueryParameter("SearchTerm", term)
            .build().encodedQuery
        return items("Users/$uid/Items?$query&Recursive=true&IncludeItemTypes=Series,Movie,Episode&Limit=24")
    }

    suspend fun detail(id: String): Item {
        withTimeoutOrNull(1500) { pendingStop?.await() }
        val item = json.decodeFromString<Item>(request("Users/$uid/Items/$id"))
        return item.withBookmark(sync?.movies()?.find { it.id == id })
    }
    suspend fun title(id: String): TitleDetails {
        withTimeoutOrNull(1500) { pendingStop?.await() }
        val data = json.parseToJsonElement(request("Users/$uid/Items/$id"))
        return TitleDetails(json.decodeFromJsonElement(Item.serializer(), data).withBookmark(sync?.movies()?.find { it.id == id }),
            json.decodeFromJsonElement(TitleInfo.serializer(), data))
    }

    suspend fun filmography(person: String): List<Item> {
        val query = "$base/Users/$uid/Items".toHttpUrl().newBuilder()
            .addQueryParameter("PersonIds", person).build().encodedQuery
        return optionalItems("Users/$uid/Items?$query&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=PremiereDate&SortOrder=Descending&Limit=24")
    }

    suspend fun seasons(id: String) = items("Shows/$id/Seasons?UserId=$uid")
    suspend fun episodes(id: String, season: String) =
        items("Shows/$id/Episodes?SeasonId=$season&UserId=$uid&EnableUserData=true")

    suspend fun next(item: Item, list: List<Item>): Item? {
        val series = item.SeriesId ?: return null
        val season = item.SeasonId ?: return null
        val index = list.indexOfFirst { it.Id == item.Id }
        if (index < 0) return null
        list.getOrNull(index + 1)?.let { return it }
        val seasons = seasons(series)
        val current = seasons.indexOfFirst { it.Id == season }
        if (current < 0) return null
        for (s in seasons.drop(current + 1)) {
            episodes(series, s.Id).firstOrNull()?.let { return it }
        }
        return null
    }

    fun image(item: Item, width: Int, backdrop: Boolean): String {
        val wide = backdrop && !item.BackdropImageTags.isNullOrEmpty()
        val type = if (wide) "Backdrop/0" else "Primary"
        val tag = if (wide) item.BackdropImageTags?.firstOrNull() else item.ImageTags?.get("Primary")
        return "$base/Items/${item.Id}/Images/$type?maxWidth=$width&quality=85&tag=${tag.orEmpty()}"
    }

    fun stream(id: String, source: String = id) = "$base/Videos/$id/stream?static=true".toHttpUrl()
        .newBuilder().addQueryParameter("MediaSourceId", source).build()
        .newBuilder().addQueryParameter("api_key", requireNotNull(session).token).build().toString()

    internal suspend fun canConvertDownload(): Boolean {
        val policy = json.decodeFromString<DownloadUser>(request("Users/Me")).Policy
        return policy.EnableContentDownloading && policy.EnableVideoPlaybackTranscoding
    }

    internal fun convertedUrl(item: Item, quality: Quality, playId: String, audio: Int? = null): String {
        require(quality != Quality.Original)
        val url = "$base/Videos/${item.Id}/stream.ts".toHttpUrl().newBuilder()
        mapOf("Static" to "false", "DeviceId" to device, "MediaSourceId" to item.sourceId,
            "PlaySessionId" to playId, "VideoCodec" to "h264", "AudioCodec" to "aac",
            "MaxAudioChannels" to "2", "MaxVideoBitDepth" to "8", "AllowVideoStreamCopy" to "false",
            "AllowAudioStreamCopy" to "false", "MaxHeight" to quality.height.toString(),
            "VideoBitRate" to item.downloadRate(quality).toString(), "AudioBitRate" to "128000"
        ).forEach { (key, value) -> url.addQueryParameter(key, value) }
        if (audio != null) url.addQueryParameter("AudioStreamIndex", audio.toString())
        return url.build().toString()
    }

    fun hls(item: Item, quality: Quality, playId: String, audio: Int?): String {
        val query = "$base/Videos/${item.Id}/master.m3u8".toHttpUrl().newBuilder()
        mapOf("MediaSourceId" to item.sourceId, "DeviceId" to device, "PlaySessionId" to playId,
            "VideoCodec" to "h264", "AudioCodec" to "aac", "MaxAudioChannels" to "2",
            "SegmentContainer" to "ts", "MinSegments" to "1", "EnableAdaptiveBitrateStreaming" to "false",
            "AllowVideoStreamCopy" to "false", "AllowAudioStreamCopy" to "false",
            "MaxHeight" to quality.height.toString(), "VideoBitRate" to quality.bitrate.toString(),
            "AudioBitRate" to "128000", "api_key" to requireNotNull(session).token
        ).forEach { (k,v) -> query.addQueryParameter(k,v) }
        if (audio != null) query.addQueryParameter("AudioStreamIndex", audio.toString())
        return query.build().toString()
    }

    suspend fun subtitles(item: Item, index: Int) =
        request("Videos/${item.Id}/${item.sourceId}/Subtitles/$index/Stream.vtt").toByteArray()

    suspend fun findSubtitles(itemId: String, language: String): List<RemoteSubtitle> =
        withContext(Dispatchers.Default) {
            require(language.matches(Regex("[a-z]{3}")))
            val response = request("Items/$itemId/RemoteSearch/Subtitles/$language")
            rankSubtitles(json.decodeFromString<List<RemoteSubtitle>>(response), language)
        }

    // GET previews the file in this player. POST would change the shared library.
    suspend fun subtitleFile(result: RemoteSubtitle): ByteArray = withContext(Dispatchers.IO) {
        require(result.supported && result.Id !in listOf("", ".", ".."))
        val url = "$base/Providers/Subtitles/Subtitles".toHttpUrl().newBuilder()
            .addPathSegment(result.Id).build()
        val call = http.newCall(Request.Builder().url(url).header("Authorization", authorization).build())
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val bytes = response.use {
                            if (!it.isSuccessful) throw HttpError(it.code)
                            val source = it.body?.source() ?: throw IOException()
                            if (source.request(4L * 1024 * 1024 + 1)) throw IOException("Subtitle too large")
                            source.readByteArray()
                        }
                        continuation.resume(bytes)
                    } catch (e: IOException) { continuation.resumeWithException(e) }
                }
            })
        }
    }

    // A single consumer preserves event order even after the player screen is disposed.
    private data class Event(val path: String, val report: Report, val done: CompletableDeferred<Unit>?, val local: Boolean, val item: Item?)
    @Volatile private var pendingStop: CompletableDeferred<Unit>? = null
    internal val account get() = requireNotNull(session).account
    internal var sync: ProgressSync? = null
    internal suspend fun sendReport(path: String, event: Report) {
        request("Sessions/Playing$path", json.encodeToString(event))
    }

    // Persist independently of slow or unavailable servers.
    private val reports by lazy {
        Channel<Event>(Channel.UNLIMITED).also { queue ->
            val outgoing = Channel<Event>(Channel.UNLIMITED)
            val scope = CoroutineScope(Dispatchers.IO)
            scope.launch {
                for (event in queue) {
                    try { sync?.checkpoint(event.report, event.path, event.item) }
                    catch (_: IOException) { /* Still try live reporting if storage is full. */ }
                    if (event.local) event.done?.complete(Unit) else outgoing.send(event)
                }
                outgoing.close()
            }
            scope.launch {
                for ((path, event, done) in outgoing) {
                    try {
                        ProgressSync.network.withLock { sendReport(path, event) }
                        if (done != null) sync?.acknowledge(event)
                    } catch (_: IOException) {
                        // The worker retries the last position.
                    } finally { done?.complete(Unit) }
                }
            }
        }
    }

    fun report(path: String, id: String, playId: String, ms: Long, paused: Boolean,
               transcode: Boolean = false, source: String = id, local: Boolean = false, item: Item? = null) {
        val done = if (path == "/Stopped") CompletableDeferred<Unit>() else null
        if (done != null) pendingStop = done
        val event = Event(path, Report(id, source, playId, ms.coerceAtLeast(0) * 10_000, paused,
            PlayMethod = if (transcode) "Transcode" else "DirectPlay"), done, local, item)
        if (reports.trySend(event).isFailure) done?.complete(Unit)
    }

    fun close() { reports.close() }
}
