package dev.litefin.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.extractor.text.Subtitle
import androidx.media3.extractor.text.webvtt.WebvttParser
import androidx.media3.ui.*
import dev.litefin.data.api.*
import dev.litefin.data.prefs.*
import dev.litefin.ui.screens.accent
import dev.litefin.ui.screens.muted
import kotlinx.coroutines.*

internal enum class Panel(val label: String) {
    Audio("Audio"), Text("Subtitles"), Quality("Quality"), Speed("Speed"), Timer("Sleep timer"),
    Online("Online subtitles"), Language("Search language"), Episodes("Episodes")
}

internal fun Item.textTracks() = streams.filter { it.Type == "Subtitle" &&
    (it.IsTextSubtitleStream == true || it.Codec in listOf("srt","subrip","ass","ssa","webvtt","mov_text")) }

internal class Controls(val prefs: Preferences, item: Item, val local: Boolean = false, val saved: List<dev.litefin.data.download.SavedText> = emptyList()) {
    var saveCaption: (Boolean, String?, Int?, String?) -> Unit = { _, _, _, _ -> }
    var message by mutableStateOf<String?>(null)
    var decoderName by mutableStateOf<String?>(null)
    var brightness by mutableFloatStateOf(.25f)
    var sleep by mutableIntStateOf(0)
    var sync by mutableIntStateOf(if (prefs.timingItem == item.Id) prefs.audioDelayMs else 0)
    var boost by mutableIntStateOf(0)
    var adjusting by mutableStateOf(false)
    var indicator by mutableStateOf<LevelKind?>(null)
    lateinit var online: OnlineCaptions
    var panel by mutableStateOf<Panel?>(null)
    var adaptive by mutableStateOf(!local && prefs.adaptive)
    var quality by mutableStateOf(prefs.startingQuality(item))
    var audio by mutableStateOf(item.streams.find { it.Type == "Audio" && prefs.audio.matches(it.Language) }?.Index)
    var volume by mutableFloatStateOf(1f)
    var castOpen by mutableStateOf(false)
    var remaining by mutableStateOf(false)
    var speeding by mutableStateOf(false)
    var speed by mutableFloatStateOf(prefs.speed)
    var zoom by mutableStateOf(prefs.zoom)
    var text by mutableStateOf(if (prefs.captions == Captions.On) {
        val tracks = if (local) saved.map { it.track } else item.textTracks()
        when {
            prefs.captionItem == item.Id && prefs.captionFormat != null && !local -> null
            else -> tracks.find { prefs.captionItem == item.Id && it.Index == prefs.captionTrack }
                ?: tracks.find { prefs.subtitle.matches(it.Language) || (it.Language != null && it.Language == prefs.captionLanguage) }
                ?: tracks.firstOrNull()
        }
    } else null)
    var textError by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var offset by mutableIntStateOf(if (prefs.timingItem == item.Id) prefs.textDelayMs else 0)
    var size by mutableFloatStateOf(prefs.size)
    var bottom by mutableFloatStateOf(prefs.bottom / 100f)
    var yellow by mutableStateOf(prefs.yellow)
    var background by mutableStateOf(prefs.background)

    fun style(view: SubtitleView, padding: Float) {
        view.setApplyEmbeddedStyles(false)
        view.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * size)
        view.setBottomPaddingFraction(padding)
        view.setStyle(CaptionStyleCompat(if (yellow) 0xffffe066.toInt() else -1,
            if (background) 0x99000000.toInt() else 0, 0,
            if (prefs.subtitleOutline) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE,
            android.graphics.Color.BLACK, if (prefs.boldText) android.graphics.Typeface.DEFAULT_BOLD else null))
    }
}

@Composable
internal fun ServerCaptions(api: Jellyfin, item: Item, player: Player, controls: Controls, padding: Float, lift: Int) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val stream = controls.text
    var subtitle by remember(stream) { mutableStateOf<Subtitle?>(null) }
    LaunchedEffect(stream) {
        if (stream == null) return@LaunchedEffect
        controls.textError = false
        controls.loading = true
        try {
            subtitle = withContext(Dispatchers.IO) {
                if (controls.local) {
                    val entry = controls.saved.first { it.track.Index == stream.Index }
                    parseRemote(RemoteSubtitle("file", Format = stream.Codec), app.openFileInput(entry.file).use { it.readBytes() })
                } else parseRemote(RemoteSubtitle("server", Format = "vtt"), api.subtitles(item, stream.Index))
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { controls.textError = true }
        finally { if (isActive) controls.loading = false }
    }
    val data = controls.online.data ?: subtitle ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = remember { SubtitleView(context) }
    AndroidView({ view }, Modifier.fillMaxSize().offset { IntOffset(0, -lift) }, update = { controls.style(it, padding) })
    // Sleep until the next cue, rescheduling on seeks, pause and speed changes.
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) revision++
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(data, controls.offset, revision) {
        while (isActive) {
            val time = (player.currentPosition - controls.offset) * 1000
            view.setCues(data.getCues(time))
            val index = data.getNextEventTimeIndex(time)
            if (!player.isPlaying || index < 0) break
            val until = (data.getEventTime(index) - time) / 1000
            delay((until / player.playbackParameters.speed).toLong().coerceAtLeast(16))
        }
    }
}

@Composable
private fun Choice(title: String, selected: Boolean, enabled: Boolean = true, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = click)
        .heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = if (enabled) Color.White else muted, fontSize = 14.sp)
        if (selected) Text("  ✓", color = Color.White)
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(color = Color.White.copy(alpha = .14f))
    Text(title, Modifier.padding(12.dp, 8.dp), color = Color(0xffa6a5ad), fontWeight = FontWeight.Bold,
        fontSize = 13.sp)
}

@Composable
private fun NativeTracks(player: Player, tracks: Tracks, type: Int, controls: Controls) {
    val text = type == C.TRACK_TYPE_TEXT
    val groups = tracks.groups.filter { it.type == type }
    fun select(track: TrackSelectionOverride?) {
        if (text) {
            controls.online.useLocal()
            val selected = track?.let { it.mediaTrackGroup.getFormat(it.trackIndices.first()) }
            controls.saveCaption(track != null, selected?.language, null, selected?.id ?: if (track != null) "" else null)
            controls.text = null
            controls.textError = false
        }
        val builder = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            .setTrackTypeDisabled(type, text && track == null)
        if (track != null) builder.setOverrideForType(track)
        player.trackSelectionParameters = builder.build()
    }
    Choice(if (text) "Off" else "Automatic", if (text)
        controls.online.active == null && controls.text == null && groups.none { it.isSelected }
        else groups.none { it.mediaTrackGroup in player.trackSelectionParameters.overrides }) { select(null) }
    groups.forEachIndexed { n, group ->
        repeat(group.length) { i ->
            val f = group.getTrackFormat(i)
            val language = f.language?.let { java.util.Locale.forLanguageTag(it).displayLanguage }
            val title = listOfNotNull(if (text) f.label?.let { subtitleName(it) } else f.label, language, f.sampleMimeType?.substringAfter('/'),
                f.channelCount.takeIf { it > 0 }?.let { "$it ch" }).filter { it.isNotBlank() }.distinct()
            val label = title.joinToString(" · ").ifBlank { "Track ${n+1}.${i+1}" }
            Choice(label, group.isTrackSelected(i) && (!text || controls.text == null), group.isTrackSupported(i)) {
                select(TrackSelectionOverride(group.mediaTrackGroup, i))
            }
        }
    }
}

@Composable
private fun SyncOptions(title: String, value: Int, change: (Int) -> Unit) {
    Ruler(title, value, -5000..5000, 10, change)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton({ change((value - 10).coerceAtLeast(-5000)) }) { Text("−10 ms") }
        TextButton({ change(0) }) { Text("Reset") }
        TextButton({ change((value + 10).coerceAtMost(5000)) }) { Text("+10 ms") }
    }

}

@Composable
internal fun MenuContent(c: Controls, player: Player, tracks: Tracks, item: Item,
                         switch: (Quality, Int?) -> Unit) {
    val online = c.online
    if (c.panel == Panel.Text) {
        TextButton({
            c.panel = Panel.Online
            if (online.results.isEmpty() && !online.busy) online.search(online.language)
        }, Modifier.fillMaxWidth()) {
            Text("Download subtitles · ${online.language.label}")
        }
        if (online.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        when (c.panel) {
            Panel.Audio -> {
                Section("Audio")
                val audio = item.streams.filter { it.Type == "Audio" }
                if (c.quality == Quality.Original || audio.isEmpty())
                    NativeTracks(player, tracks, C.TRACK_TYPE_AUDIO, c)
                else {
                    Choice("Automatic", c.audio == null) { switch(c.quality, null) }
                    audio.forEach { s -> Choice(s.label, c.audio == s.Index) { switch(c.quality, s.Index) } }
                }
                SyncOptions("Audio sync", c.sync) {
                    c.sync = it
                    player.seekTo(player.currentPosition)
                }
                Section("Volume boost")
                listOf(0, 3, 6, 9).forEach { db ->
                    Choice(if (db == 0) "None" else "+$db dB", c.boost == db) { c.boost = db }
                }
            }
            Panel.Text -> {
                online.active?.let { Choice(subtitleName(it.Name, "Online track"), true) { c.panel = Panel.Online } }
                Section("Tracks")
                NativeTracks(player, tracks, C.TRACK_TYPE_TEXT, c)
                val available = if (c.local) c.saved.map { it.track } else item.textTracks()
                available.forEach { s ->
                    Choice(subtitleName(s.label), c.text == s) {
                        online.useLocal()
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                        c.text = s
                        c.saveCaption(true, s.Language, s.Index, null)
                    }
                }
                if (c.text != null && (c.loading || c.textError))
                    Text(if (c.loading) "Loading…" else "Track unavailable", Modifier.padding(12.dp))
                Ruler("Subtitle size", (100 * c.size).toInt(), 75..200) { c.size = it / 100f }
                if (available.isNotEmpty() || online.active != null) {
                    SyncOptions("Subtitle sync", c.offset) { delay ->
                        if (c.text == null && online.active == null) {
                            val lang = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
                                ?.getTrackFormat(0)?.language
                            c.text = available.find { it.Language == lang } ?: available.first()
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                        }
                        c.offset = delay
                    }
                }
                Section("Appearance")
                Choice("Yellow text", c.yellow) { c.yellow = !c.yellow }
                Choice("Dark background", c.background) { c.background = !c.background }
                Ruler("Height", (100 * c.bottom).toInt(), 2..45) { c.bottom = it / 100f }
            }
            Panel.Online -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ c.panel = Panel.Language }) { Text("${online.language.label}  ▾") }
                    TextButton({ online.search(online.language) }, enabled = !online.busy) { Text("Search again") }
                }
                if (online.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                online.status?.let { Text(it, Modifier.padding(12.dp), color = muted, fontSize = 13.sp) }
                online.results.forEach { track ->
                    Column(Modifier.fillMaxWidth().clickable(enabled = !online.busy) {
                        online.select(track)
                    }.padding(12.dp)) {
                        Text(subtitleName(track.Name, track.ProviderName ?: "Subtitle"), maxLines = 3,
                            color = if (online.active == track) accent else Color.White, fontWeight = FontWeight.Medium)
                        Text(listOfNotNull(track.ProviderName, track.normalizedFormat.uppercase(),
                            "Exact match".takeIf { track.IsHashMatch == true },
                            "Forced".takeIf { track.Forced == true },
                            "Translated".takeIf { track.translated },
                            "SDH".takeIf { track.HearingImpaired == true },
                            "Playing".takeIf { online.active == track }).joinToString(" · "),
                            color = muted, fontSize = 12.sp)
                    }
                }
            }
            Panel.Language -> Language.entries.filter { it.code != null }.forEach { lang ->
                Choice(lang.label, online.language == lang) {
                    c.panel = Panel.Online
                    online.search(lang)
                }
            }
            Panel.Quality -> {
                val exo = player as? androidx.media3.exoplayer.ExoPlayer
                exo?.videoFormat?.let { format ->
                    val codec = format.sampleMimeType?.substringAfter('/')?.uppercase().orEmpty()
                    val dec = c.decoderName?.let { name ->
                        val sw = softwareDecoder(name)
                        if (sw) " · SW (CPU)" else " · HW"
                    }.orEmpty()
                    Section("${format.width} × ${format.height} · $codec$dec")
                    exo.videoDecoderCounters?.let { counters ->
                        Text("${counters.renderedOutputBufferCount} frames · ${counters.droppedBufferCount} dropped",
                            Modifier.padding(horizontal = 12.dp), color = muted, fontSize = 12.sp)
                    }
                }
                if (c.local) Section("Offline file")
                else {
                    Choice("Auto · Adapt to buffering", c.adaptive) {
                        c.adaptive = true
                        c.panel = null
                    }
                    Choice("Original · Direct play", !c.adaptive && c.quality == Quality.Original) {
                        c.adaptive = false
                        switch(Quality.Original,c.audio)
                    }
                    Section("Jellyfin transcoding")
                    Quality.entries.drop(1).forEach { q ->
                        Choice("${q.height}p   ·   ${q.title}", !c.adaptive && c.quality == q) { c.adaptive = false; switch(q,c.audio) }
                    }
                }
            }
            Panel.Timer -> {
                if (c.sleep > 0) Choice("Cancel timer", false) { c.sleep = 0; c.panel = null }
                listOf(15,30,45,60,90,120).forEach { minutes ->
                    Choice(if (minutes % 60 == 0) "${minutes/60} h" else "$minutes min", c.sleep == minutes) {
                        c.sleep = minutes
                        c.panel = null
                    }
                }
            }
            Panel.Speed -> {
                Section("Playback speed")
                listOf(0.5f,0.75f,1f,1.25f,1.5f,1.75f,2f).forEach { speed ->
                    Choice("$speed×", c.speed == speed) {
                        c.speed = speed
                        player.setPlaybackSpeed(speed)
                        c.panel = null
                    }
                }
            }
            else -> Unit
        }
    }
}
