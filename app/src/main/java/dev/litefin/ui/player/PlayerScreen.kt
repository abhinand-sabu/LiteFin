package dev.litefin.ui.player

import dev.litefin.MainActivity
import dev.litefin.data.prefs.*
import android.app.Activity
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import android.os.PowerManager
import android.media.audiofx.LoudnessEnhancer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.compose.foundation.*
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.*
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.media3.ui.PlayerView
import dev.litefin.data.api.*
import dev.litefin.ui.screens.*
import kotlinx.coroutines.*
import java.util.UUID
import kotlinx.coroutines.flow.first

@Composable
fun PlayerScreen(api: Jellyfin, id: String, back: () -> Unit, next: (String) -> Unit, changed: () -> Unit, local: Boolean = false) {
    androidx.activity.compose.BackHandler(onBack = back)
    val activity = LocalContext.current as Activity
    DisposableEffect(activity) {
        val window = activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val behavior = bars.systemBarsBehavior
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.systemBarsBehavior = behavior
            window.decorView.post {
                window.decorView.requestApplyInsets()
                (activity as? MainActivity)?.refreshPortraitTop()
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        if (local) Load("local", id, {
            val file = dev.litefin.data.download.Downloads(activity.applicationContext, api.account).find(id)
                ?: throw java.io.IOException()
            val ms = api.sync?.position(id) ?: file.item.position
            val ticks = if (ms * 10000 >= (file.item.RunTimeTicks ?: Long.MAX_VALUE)) 0L else ms * 10000
            file.copy(item = file.item.copy(UserData = UserData(ticks)))
        }) { file -> Video(api, file.item, back, next, changed, file.uri, file.subtitles) }
        else Load("video", id, { api.detail(id) }) { item ->
            if (item.Id == id) key(id) { Video(api, item, back, next, changed) }
        }
    }
}

@Composable
private fun Video(api: Jellyfin, item: Item, back: () -> Unit, next: (String) -> Unit, changed: () -> Unit, localUri: String? = null, saved: List<dev.litefin.data.download.SavedText> = emptyList()) {
    val context = LocalContext.current
    val activity = context as MainActivity
    val settings = LocalPreferences.current
    val prefs = if (localUri == null) settings else settings.copy(quality = Quality.Original,
        thermalLimit = false, convertHevc = false, autoFallback = false)
    val video = remember(item) { item.streams.firstOrNull { it.Type == "Video" } }
    val c = remember {
        Controls(prefs, item, localUri != null, saved).apply {
            if (prefs.thermalLimit && quality == Quality.Original && needsMain10(video)) {
                val supported = runCatching {
                    MediaCodecSelector.DEFAULT.getDecoderInfos(MimeTypes.VIDEO_H265, false, false).any { codec ->
                        codec.hardwareAccelerated && codec.profileLevels.any {
                            it.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                        }
                    }
                }.getOrDefault(false)
                if (!supported) {
                    quality = serverQuality(video?.Height ?: 1080)
                    message = "Using H.264 for hardware playback"
                }
            }
        }
    }
    val player = remember {
        val renderers = object : NextRenderersFactory(context) {
            // Keep FFmpeg audio support, but avoid sustained multi-core video decoding.
            override fun buildVideoRenderers(
                context: android.content.Context, extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
                eventHandler: android.os.Handler, eventListener: VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>
            ) {
                val selector = if (!prefs.thermalLimit) mediaCodecSelector else MediaCodecSelector { mime, secure, tunnel ->
                    mediaCodecSelector.getDecoderInfos(mime, secure, tunnel).filter { it.hardwareAccelerated }
                }
                super.buildVideoRenderers(context,
                    if (prefs.thermalLimit) EXTENSION_RENDERER_MODE_OFF else extensionRendererMode,
                    selector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
            }
            override fun buildAudioSink(ctx: android.content.Context, floatOutput: Boolean,
                                        playbackParams: Boolean): AudioSink? {
                val sink = super.buildAudioSink(ctx,floatOutput,playbackParams) ?: return null
                return object : ForwardingAudioSink(sink) {
                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        val time = super.getCurrentPositionUs(sourceEnded)
                        return if (time == AudioSink.CURRENT_POSITION_NOT_SET) time else time + c.sync * 1000L
                    }
                }
            }
        }
        renderers.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        renderers.setEnableDecoderFallback(true)
        // HLS child playlists and segments need their own authorization.
        val server = api.base.toHttpUrl()
        val source = ResolvingDataSource.Factory(DefaultHttpDataSource.Factory()) { spec ->
            val url = spec.uri.toString().toHttpUrlOrNull() ?: return@Factory spec
            if (url.scheme == server.scheme && url.host == server.host && url.port == server.port)
                spec.withAdditionalHeaders(mapOf("Authorization" to api.authorization))
            else spec
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(12_000, 24_000, 1_500, 2_500)
            .setBackBuffer(2_000, false)
            .build()
        ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(context, source)))
            .setLoadControl(loadControl)
            .build()
    }
    val scope = rememberCoroutineScope()
    val online = remember(player) { OnlineCaptions(scope, api, item, player, c, DirectSubs(context.applicationContext, api.account),
        CaptionCache(context.filesDir, api.account, item.Id)).also { c.online = it } }
    var episodes by remember { mutableStateOf(listOf(item)) }
    var audioSession by remember { mutableIntStateOf(player.audioSessionId) }
    DisposableEffect(audioSession, c.boost) {
        val effect = if (audioSession > 0 && c.boost > 0) runCatching {
            LoudnessEnhancer(audioSession).apply {
                setTargetGain(c.boost * 100)
                enabled = true
            }
        }.getOrNull() else null
        onDispose { effect?.release() }
    }
    LaunchedEffect(c.sleep) {
        if (c.sleep > 0) {
            delay(c.sleep * 60000L)
            player.pause()
            c.sleep = 0
        }
    }
    val owner = LocalLifecycleOwner.current
    var visible by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var waitingForFrame by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(true) }
    var seeking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }

    var following by remember { mutableStateOf<Item?>(null) }
    val start = if (prefs.resume) item.position else 0L
    var position by remember { mutableLongStateOf(start) }
    var duration by remember { mutableLongStateOf((item.RunTimeTicks ?: 0) / 10_000) }
    var dragging by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var playId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var errorCode by remember { mutableIntStateOf(0) }
    var resumeAfterError by remember { mutableStateOf(true) }
    var lastGood by remember { mutableStateOf<Quality?>(null) }
    var started by remember { mutableStateOf(false) }

    var remote by remember { mutableStateOf(false) }
    fun report(path: String) {
        if (!remote && started && !item.Id.startsWith("local-")) api.report(path, item.Id, playId, player.currentPosition, !player.playWhenReady,
            c.quality != Quality.Original, item.sourceId, localUri != null, item)
    }
    fun switch(quality: Quality, audio: Int?) {
        c.panel = null
        if (!failed && quality == c.quality && audio == c.audio) return
        val ms = player.currentPosition
        val resume = if (failed) resumeAfterError else player.playWhenReady
        report("/Stopped")
        started = false
        failed = false
        buffering = true
        waitingForFrame = true
        seeking = false
        c.quality = quality
        c.audio = if (quality == Quality.Original) null else audio
        playId = UUID.randomUUID().toString()
        val url = if (quality == Quality.Original) api.stream(item.Id, item.sourceId)
            else api.hls(item, quality, playId, audio)
        player.setMediaItem(MediaItem.fromUri(url), ms)
        player.playWhenReady = resume
        player.prepare()
    }
    fun seek(ms: Long) {
        interaction++
        val target = ms.coerceIn(0, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (target == player.currentPosition) return
        seeking = true
        player.seekTo(target)
        position = player.currentPosition
    }
    MiniControls(activity, player, playing, ::seek)
    DisposableEffect(player, owner) {
        val original = activity.window.attributes.screenBrightness
        c.brightness = if (original >= 0) original else runCatching {
            android.provider.Settings.System.getInt(context.contentResolver,
                android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
        }.getOrDefault(.25f).coerceIn(0f,1f)
        val listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) { audioSession = audioSessionId }
            override fun onRenderedFirstFrame() {
                waitingForFrame = false
                seeking = false
            }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    if (!player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) waitingForFrame = false
                    lastGood = c.quality
                    if (player.duration > 0) duration = player.duration
                    if (!started) {
                        started = true
                        report("")
                    }
                }
                if (state == Player.STATE_ENDED) {
                    if (prefs.autoplay) following?.let { next(it.Id); return }
                    player.pause()
                    visible = true
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                errorCode = error.errorCode
                resumeAfterError = player.playWhenReady
                failed = true
                visible = true
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying

            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) visible = true
                report("/Progress")
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) report("/Progress")
            }
            override fun onTracksChanged(newTracks: Tracks) { tracks = newTracks }
        }
        val lifecycle = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP ||
                (event == Lifecycle.Event.ON_PAUSE && !activity.isInPictureInPictureMode)) player.pause()
        }
        val analytics = object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String,
                initializedTimestampMs: Long, initializationDurationMs: Long
            ) {
                c.decoderName = decoderName
                if (localUri != null && softwareDecoder(decoderName))
                    c.message = "Software decoding · May increase battery use"
            }
        }
        owner.lifecycle.addObserver(lifecycle)
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        player.volume = c.volume
        player.setPlaybackSpeed(c.speed)
        val selection = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, prefs.captions == Captions.Off || c.text != null)
        prefs.audio.code?.let { selection.setPreferredAudioLanguage(it) }
        prefs.subtitle.code?.let { selection.setPreferredTextLanguage(it) }
        if (prefs.captions == Captions.On) selection.setSelectUndeterminedTextLanguage(true)
        player.trackSelectionParameters = selection.build()
        val url = localUri ?: if (c.quality == Quality.Original) api.stream(item.Id, item.sourceId)
            else api.hls(item, c.quality, playId, c.audio)
        player.setMediaItem(MediaItem.fromUri(url), start)
        player.playWhenReady = true
        player.prepare()
        onDispose {
            owner.lifecycle.removeObserver(lifecycle)
            player.removeListener(listener)
            player.removeAnalyticsListener(analytics)
            report("/Stopped")
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = original }
            c.speeding = false
            player.release()
            if (started) changed()
        }
    }

    LaunchedEffect(online) { online.restore() }
    LaunchedEffect(tracks, c.textError, started, online.restored) {
        if (online.restored && started && localUri == null) online.consider(tracks, c.textError)
    }
    var hot by remember { mutableStateOf(false) }
    var thermalAttempted by remember { mutableStateOf(false) }
    var restoreQuality by remember { mutableStateOf<Quality?>(null) }
    if (prefs.thermalLimit && android.os.Build.VERSION.SDK_INT >= 29) {
        DisposableEffect(context) {
            val power = context.getSystemService(PowerManager::class.java)
            val listener = PowerManager.OnThermalStatusChangedListener {
                hot = it >= PowerManager.THERMAL_STATUS_SEVERE
            }
            power.addThermalStatusListener(listener)
            onDispose { power.removeThermalStatusListener(listener) }
        }
    }
    LaunchedEffect(hot, playing, c.panel, c.decoderName, tracks) {
        if (hot && playing && !failed && !thermalAttempted && c.panel == null &&
            needsCooling(c.quality, player.videoFormat?.height ?: 0, c.decoderName)) {
            thermalAttempted = true
            restoreQuality = c.quality
            c.message = "Phone running hot · Switching to 720p"
            switch(Quality.HD, c.audio)
        }
    }
    LaunchedEffect(started, c.quality) {
        if (started && c.quality == Quality.HD) restoreQuality = null
    }
    LaunchedEffect(failed) {
        if (!failed) return@LaunchedEffect
        restoreQuality?.let {
            restoreQuality = null
            c.message = "720p unavailable · Restoring playback"
            switch(it, c.audio)
            return@LaunchedEffect
        }
        val fallback = if (prefs.thermalLimit && prefs.autoFallback &&
            c.quality == Quality.Original && errorCode in 4000..4999)
            serverQuality(video?.Height ?: 1080)
        else recoveryQuality(c.quality, prefs.autoFallback, errorCode)
            ?: lastGood?.takeIf { prefs.autoFallback && it != c.quality && it != Quality.Original }
        if (fallback != null) {
            lastGood = null
            val from = if (c.quality == Quality.Original) "Direct play" else "${c.quality.height}p"
            c.message = "$from failed · Trying ${fallback.height}p"
            switch(fallback, c.audio)
        }
    }
    LaunchedEffect(c.message, buffering) {
        if (c.message != null && !buffering) {
            delay(3500)
            c.message = null
        }
    }

    LaunchedEffect(item.Id) {
        try {
            if (localUri != null && item.SeriesId != null) {
                episodes = dev.litefin.data.download.Downloads(context.applicationContext, api.account)
                    .files.first().map { it.item }.filter { it.SeriesId == item.SeriesId && it.SeasonId == item.SeasonId }
                    .sortedBy { it.IndexNumber }
                following = episodes.firstOrNull { it.IndexNumber == item.IndexNumber?.plus(1) }
            } else if (item.SeriesId != null && item.SeasonId != null) {
                episodes = withContext(Dispatchers.Default) { api.episodes(item.SeriesId, item.SeasonId) }
                val index = episodes.indexOfFirst { it.Id == item.Id }
                following = if (index < 0) null else episodes.getOrNull(index+1)
                    ?: withContext(Dispatchers.Default) { api.next(item, episodes) }
            }
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Next episode is optional. */ }
    }
    LaunchedEffect(started, remote, playId) {
        while (started && !remote) {
            delay(10_000)
            report("/Progress")
        }
    }
    LaunchedEffect(visible, playing, interaction, c.panel, c.adjusting, dragging) {
        if (visible && playing && c.panel == null && !c.adjusting && !dragging) {
            delay(prefs.timeout * 1000L)
            visible = false
        }
    }
    // A no-op seek or a seek to the very end may never emit a first frame.
    LaunchedEffect(seeking, buffering, interaction, failed) {
        if (seeking && !buffering) {
            if (!failed && player.playbackState != Player.STATE_ENDED) delay(750)
            seeking = false
        }
    }
    LaunchedEffect(visible, playing, buffering) {
        if (visible) position = player.currentPosition
        while (visible && playing) {
            position = player.currentPosition
            delay(500)
        }
    }

    if (c.castOpen && localUri == null) {
        CastDialog(api, item, player, c, duration,
            connected = {
                report("/Stopped")
                remote = true
                started = false
                player.stop()
            },
            close = { resumeAt ->
                c.castOpen = false
                visible = true
                if (remote) {
                    playId = UUID.randomUUID().toString()
                    remote = false
                    val url = if (c.quality == Quality.Original) api.stream(item.Id, item.sourceId)
                        else api.hls(item, c.quality, playId, c.audio)
                    player.setMediaItem(MediaItem.fromUri(url), resumeAt)
                    player.prepare()
                    player.pause()
                    changed()
                }
            })
    }

    val previous = remember(episodes, item.Id) {
        episodes.getOrNull(episodes.indexOfFirst { it.Id == item.Id } - 1)
    }
    val loading = !failed && (waitingForFrame || buffering || seeking)
    val controlsVisible = !activity.pip && c.panel != Panel.Episodes && (visible || failed)
    val config = LocalConfiguration.current
    val minBottom = if (!controlsVisible) 0f else
        ((if (config.screenWidthDp >= 635) 90f else 113f) / config.screenHeightDp.coerceAtLeast(1)).coerceAtMost(.4f)
    val captionBottom = maxOf(c.bottom, minBottom)
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        val videoView = remember { PlayerView(context).also {
            it.useController = false
            it.isHapticFeedbackEnabled = false
            it.player = player
        } }
        DisposableEffect(videoView) { onDispose { videoView.player = null } }
        LaunchedEffect(c.size, captionBottom, c.yellow, c.background) {
            videoView.subtitleView?.let { c.style(it, captionBottom) }
        }
        AndroidView(factory = { videoView }, modifier = Modifier.fillMaxSize(), update = {
            it.keepScreenOn = playing
            it.resizeMode = if (c.zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            it.subtitleView?.let { view ->
                view.visibility = if (c.text == null) android.view.View.VISIBLE else android.view.View.GONE
            }
        })
        ServerCaptions(api, item, player, c, captionBottom)
        if (loading) Box(Modifier.fillMaxSize().background(Color.Black))
        if (!activity.pip) {
            Box(Modifier.fillMaxSize().playerGestures(c,player,activity.window,
                hide = { visible = false }, toggle = { visible = !visible },
                skip = { delta -> seek(player.currentPosition + delta); visible = true }))
        }
        val animate = prefs.animateControls
        if (!c.speeding) androidx.compose.animation.AnimatedVisibility(
            visible = controlsVisible,
            enter = if (animate) fadeIn(tween(135)) + slideInVertically(tween(135)) { it / 60 } else EnterTransition.None,
            exit = if (animate) fadeOut(tween(105)) else ExitTransition.None
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to Color.Black.copy(alpha = .80f), .35f to Color.Transparent,
                .68f to Color.Transparent, .87f to Color.Black.copy(alpha = .72f), 1f to Color.Black.copy(alpha = .90f)
            )).displayCutoutPadding().padding(horizontal = 9.dp)) {
                val compact = maxWidth < 530.dp
                val wide = maxWidth >= 635.dp
                val captionsActive = c.text != null || c.online.active != null ||
                    tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
                Box(Modifier.align(Alignment.TopCenter)) {
                    HeaderControls(item, c, compact, captionsActive, back)
                }
                when {
                    failed -> Box(Modifier.align(Alignment.Center)) {
                        if (localUri != null) Notice("Can’t play file. Check the SD card and folder access.")
                        else Notice("Playback failed. Try a different quality.") { switch(c.quality,c.audio) }
                    }
                    loading || dragging -> Unit
                    else -> Transport(c,player,playing,compact,
                        previous, following,next,::seek)
                }
                Column(Modifier.align(Alignment.BottomCenter)) {
                    Timeline(api, item, localUri, position, duration, c, wide, { dragging = it }, ::seek)
                }
            }
        }
        if (!activity.pip) {
            if (loading && c.panel == null) {
                CircularProgressIndicator(Modifier.size(38.dp), color = Color.White, strokeWidth = 3.dp)
            }
            SpeedNotice(c)
            GestureIndicator(c)
            if (c.panel == Panel.Episodes) EpisodePanel(api, item, episodes, following, position, duration, { c.panel = null }, next)
            else PlayerPanel(c,player,tracks,item,::switch)
        }
    }
}

@Composable
private fun BoxScope.SpeedNotice(c: Controls) {
    val speedLabel = if (c.prefs.holdSpeed == 2f) "2" else "${c.prefs.holdSpeed}"
    (if (c.speeding) "▶▶  ${speedLabel}×" else c.message)?.let {
        Text(it, Modifier.align(Alignment.TopCenter).displayCutoutPadding().padding(top = if (c.speeding) 6.dp else 66.dp)
            .background(Color.Black.copy(.85f), androidx.compose.foundation.shape.CircleShape)
            .padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp)
    }
}

internal fun time(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
        else "%d:%02d".format(s / 60, s % 60)
}

