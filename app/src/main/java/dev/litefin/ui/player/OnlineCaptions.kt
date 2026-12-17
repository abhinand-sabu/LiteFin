package dev.litefin.ui.player

import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.extractor.text.Subtitle
import androidx.media3.extractor.text.ssa.SsaParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import dev.litefin.data.api.*
import dev.litefin.data.prefs.*
import kotlinx.coroutines.*
import java.util.Locale

internal fun Preferences.shouldSearch(hasTrack: Boolean, failed: Boolean): Boolean =
    captions != Captions.Off && when (online) {
        OnlineMode.Manual -> false
        OnlineMode.Missing -> !hasTrack || failed
        OnlineMode.Prefer -> true
    }

internal fun Preferences.autoCandidates(results: List<RemoteSubtitle>) = results.filter {
    it.Forced != true && (!exactOnly || it.IsHashMatch == true) && (allowTranslated || !it.translated)
}.take(2)

internal fun parseRemote(track: RemoteSubtitle, bytes: ByteArray): Subtitle {
    val parser = when (track.normalizedFormat) {
        "subrip", "srt" -> SubripParser()
        "ssa", "ass" -> SsaParser()
        else -> WebvttParser()
    }
    return parser.parseToLegacySubtitle(bytes, 0, bytes.size).also { require(it.eventTimeCount > 0) }
}

internal class OnlineCaptions(
    private val scope: CoroutineScope,
    private val api: Jellyfin,
    private val item: Item,
    private val player: Player,
    private val controls: Controls,
    private val provider: DirectSubs,
    private val cache: CaptionCache
) {
    var language by mutableStateOf(controls.prefs.searchLanguage)
        private set
    var results by mutableStateOf<List<RemoteSubtitle>>(emptyList())
        private set
    var active by mutableStateOf<RemoteSubtitle?>(null)
        private set
    var data by mutableStateOf<Subtitle?>(null)
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var automatic = true
    private var direct = false

    var restored by mutableStateOf(false)
        private set

    suspend fun restore() {
        if (controls.prefs.captions != Captions.Off) {
            val saved = withContext(Dispatchers.IO) { cache.read() }
            if (saved != null && automatic) {
                automatic = false
                applyTrack(saved.first, saved.second)
            }
        }
        restored = true
    }

    fun useLocal() {
        scope.launch(Dispatchers.IO) { cache.forget() }
        automatic = false
        job?.cancel()
        busy = false
        data = null
        active = null
        status = null
    }

    fun consider(tracks: Tracks, failed: Boolean) {
        if (!automatic || (tracks.groups.isEmpty() && !failed)) return
        val unspecified = controls.prefs.onlineLanguage == Language.Default && controls.prefs.subtitle == Language.Default
        val local = item.textTracks().any { unspecified || language.matches(it.Language) } ||
            tracks.groups.any { group -> group.type == C.TRACK_TYPE_TEXT &&
                (0 until group.length).any { group.isTrackSupported(it) && (unspecified || language.matches(group.getTrackFormat(it).language)) } }
        if (controls.prefs.shouldSearch(local, failed)) search(language, auto = true)
    }

    private fun request(message: String, task: suspend () -> Unit) {
        automatic = false
        job?.cancel()
        busy = true
        status = message
        job = scope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (e: HttpError) {
                status = when (e.status) {
                    401, 403 -> if (direct) "Check OpenSubtitles sign-in and download quota." else "Jellyfin denied subtitle access. Check subtitle permissions."
                    429 -> "Provider limit reached. Try again later."
                    else -> "Subtitle request failed (HTTP ${e.status})."
                }
            } catch (_: Exception) { status = "Couldn’t load subtitles. Try another track or provider." }
            finally { if (isActive) busy = false }
        }
    }

    fun search(target: Language, auto: Boolean = false) {
        language = target
        results = emptyList()
        request("Searching for ${target.label} subtitles…") {
            val iso = Locale.forLanguageTag(requireNotNull(target.code)).isO3Language
            direct = controls.local && provider.enabled()
            results = if (direct) provider.search(item, requireNotNull(target.code))
            else api.findSubtitles(item.Id, iso)
            status = if (results.isEmpty()) "No matches. Check that a subtitle provider is enabled in Jellyfin." else null
            if (direct && results.isEmpty()) status = "No direct matches for this language."
            if (auto && results.isNotEmpty()) {
                val candidates = controls.prefs.autoCandidates(results)
                status = if (candidates.isEmpty()) "No automatic match. Choose a result below." else "Loading subtitles…"
                for (candidate in candidates) {
                    try {
                        activate(candidate)
                        break
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (candidate == candidates.last() || e is HttpError && e.status in listOf(401,403,429)) throw e
                    }
                }
            }
        }
    }

    fun select(track: RemoteSubtitle) = request("Loading subtitles…") {
        activate(track)
        controls.saveCaption(true, language.code, null, null)
    }

    private suspend fun activate(track: RemoteSubtitle) {
        val bytes = if (direct) provider.fetch(track) else api.subtitleFile(track)
        val parsed = withContext(Dispatchers.Default) { parseRemote(track, bytes) }
        currentCoroutineContext().ensureActive()
        val success = withContext(Dispatchers.IO) { runCatching { cache.save(track, bytes) }.isSuccess }
        applyTrack(track, parsed)
        if (!success) status = "Playing subtitles, but unable to save them."
    }

    private fun applyTrack(track: RemoteSubtitle, parsed: Subtitle) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        controls.text = null
        controls.offset = 0
        controls.textError = false
        data = parsed
        active = track
        status = null
    }
}
