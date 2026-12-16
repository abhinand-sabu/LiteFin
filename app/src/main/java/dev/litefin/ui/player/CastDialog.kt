package dev.litefin.ui.player

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.*
import com.google.android.gms.cast.framework.*
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import dev.litefin.data.api.*
import kotlinx.coroutines.*
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class CastProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setResumeSavedSession(false)
        .setStopReceiverApplicationWhenEndingSession(true)
        .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider> = emptyList()
}

private suspend fun initialize(context: Context): CastContext = suspendCancellableCoroutine { result ->
    CastContext.getSharedInstance(context, Dispatchers.IO.asExecutor())
        .addOnSuccessListener { result.resume(it) }
        .addOnFailureListener { result.resumeWithException(it) }
}

internal fun castQuality(quality: Quality) = when (quality) {
    Quality.Original -> Quality.FullHD
    else -> quality
}

private fun castRequest(api: Jellyfin, item: Item, id: String, controls: Controls, start: Long): MediaLoadRequestData {
    val metadata = MediaMetadata(if (item.SeriesName == null) MediaMetadata.MEDIA_TYPE_MOVIE
        else MediaMetadata.MEDIA_TYPE_TV_SHOW).apply {
        putString(MediaMetadata.KEY_TITLE, item.Name)
        item.SeriesName?.let { putString(MediaMetadata.KEY_SUBTITLE, "$it · ${item.code}") }
    }
    // Only the receiver URL needs Jellyfin authentication. Keep the public media ID opaque.
    val info = MediaInfo.Builder(id)
        .setContentUrl(api.hls(item, castQuality(controls.quality), id, controls.audio))
        .setContentType("application/x-mpegURL")
        .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
        .setMetadata(metadata)
        .apply { item.RunTimeTicks?.takeIf { it > 0 }?.let { setStreamDuration(it / 10000) } }
        .build()
    return MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true)
        .setCurrentTime(start.coerceAtLeast(0)).build()
}

private suspend fun RemoteMediaClient.startMedia(request: MediaLoadRequestData) =
    suspendCancellableCoroutine<Boolean> { result ->
        load(request).setResultCallback { result.resume(it.status.isSuccess) }
    }

@Composable
private fun Routes(cast: CastContext, select: (MediaRouter.RouteInfo) -> Unit) {
    val context = LocalContext.current
    val router = remember { MediaRouter.getInstance(context.applicationContext) }
    var routes by remember { mutableStateOf(emptyList<MediaRouter.RouteInfo>()) }
    val selector = remember(cast) {
        androidx.mediarouter.media.MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
    }
    DisposableEffect(router, selector) {
        fun refresh() {
            routes = router.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) }
        }
        val callback = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
            override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        }
        router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        refresh()
        onDispose { router.removeCallback(callback) }
    }
    Text("Choose a trusted display. It receives a stream URL containing your Jellyfin access token.")
    if (routes.isEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
        Text("Looking for Cast devices on this Wi-Fi network…")
    }
    routes.forEach { route ->
        TextButton({ select(route) }, Modifier.fillMaxWidth()) { Text(route.name) }
    }
}

@Composable
internal fun CastDialog(api: Jellyfin, item: Item, player: Player, controls: Controls, duration: Long,
                        connected: () -> Unit, close: (Long) -> Unit) {
    val context = LocalContext.current.applicationContext
    val id = remember { UUID.randomUUID().toString() }
    var cast by remember { mutableStateOf<CastContext?>(null) }
    var selected by remember { mutableStateOf<MediaRouter.RouteInfo?>(null) }
    var client by remember { mutableStateOf<RemoteMediaClient?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var paused by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var handedOff by remember { mutableStateOf(false) }
    fun report(path: String) {
        api.report(path, item.Id, id, position, paused, true, item.sourceId, item = item)
    }
    fun dismiss() = close(position)
    LaunchedEffect(Unit) {
        player.pause()
        try { cast = withTimeout(12000) { initialize(context) } }
        catch (_: TimeoutCancellationException) { error = "Cast took too long to start. Try again." }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Cast requires Google Play services. Check that they’re installed and up to date." }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (handedOff) report("/Stopped")
            val route = selected
            if (route != null && route.isSelected) {
                val manager = cast?.sessionManager
                val current = manager?.currentCastSession?.remoteMediaClient?.mediaInfo?.contentId
                if (current == null || current == id) manager?.endCurrentSession(true)
            }
        }
    }
    LaunchedEffect(selected) {
        val route = selected ?: return@LaunchedEffect
        val manager = cast?.sessionManager ?: return@LaunchedEffect
        try {
            route.select()
            val remote = withTimeout(25000) {
                while (manager.currentCastSession?.isConnected != true || !route.isSelected ||
                    manager.currentCastSession?.remoteMediaClient == null) delay(250)
                requireNotNull(manager.currentCastSession?.remoteMediaClient)
            }
            position = player.currentPosition
            val success = withTimeout(30000) { remote.startMedia(castRequest(api, item, id, controls, position)) }
            if (!success) {
                error = "The display couldn’t start playback. Check server access and Jellyfin transcoding permissions."
                return@LaunchedEffect
            }
            connected()
            handedOff = true
            client = remote
            report("")
            var ticks = 0
            while (isActive) {
                delay(1000)
                if (!route.isSelected || manager.currentCastSession?.isConnected != true) {
                    error = "Cast disconnected."
                    break
                }
                val status = remote.mediaStatus ?: continue
                if (status.mediaInfo?.contentId != id) {
                    error = "Another video started on the display."
                    break
                }
                if (status.playerState == MediaStatus.PLAYER_STATE_IDLE) {
                    if (status.idleReason == MediaStatus.IDLE_REASON_FINISHED) {
                        if (duration > 0) position = duration
                        finished = true
                        paused = true
                        report("/Progress")
                    } else error = "Playback stopped on the display."
                    break
                }
                position = remote.approximateStreamPosition.coerceAtLeast(0)
                val changed = paused != remote.isPaused
                paused = remote.isPaused
                if (++ticks >= 10 || changed) {
                    report("/Progress")
                    ticks = 0
                }
            }
        } catch (_: TimeoutCancellationException) { error = "Cast timed out. Check that the display can reach Jellyfin." }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Couldn’t connect to the display. Check Wi-Fi and try again." }
    }
    AlertDialog(onDismissRequest = { if (!handedOff) dismiss() },
        title = { Text(selected?.name ?: "Cast to TV") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val remote = client
                when {
                    error != null -> Text(error.orEmpty())
                    finished -> Text("Playback finished")
                    remote != null -> {
                        Text(item.Name)
                        Text("${time(position)} / ${time(duration)}")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            fun jump(delta: Long) {
                                val ms = (position + delta).coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
                                remote.seek(MediaSeekOptions.Builder().setPosition(ms).build())
                            }
                            TextButton({ jump(-10000) }) { Text("−10 s") }
                            TextButton({ if (paused) remote.play() else remote.pause() }) { Text(if (paused) "Play" else "Pause") }
                            TextButton({ jump(10000) }) { Text("+10 s") }
                        }
                    }
                    selected != null -> Text("Connecting to display…")
                    cast == null -> CircularProgressIndicator()
                    else -> Routes(requireNotNull(cast)) { selected = it }
                }
            }
        },
        confirmButton = { TextButton(::dismiss) { Text(if (handedOff) "Stop casting" else "Close") } })
}
