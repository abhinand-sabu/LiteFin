package dev.litefin.ui.player

import android.app.*
import android.content.*
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import dev.litefin.MainActivity
import dev.litefin.data.api.Item
import dev.litefin.data.download.fileTitle

// The screen owns the player, including in PiP. Cast manages its own session.
@Composable
internal fun SystemControls(player: Player, item: Item, seek: (Long) -> Unit,
                            previous: Item?, following: Item?, open: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val jump by rememberUpdatedState(seek)
    val navigate by rememberUpdatedState(open)
    val before by rememberUpdatedState(previous)
    val after by rememberUpdatedState(following)
    DisposableEffect(player, item.Id) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = "playback"
        manager.createNotificationChannel(NotificationChannel(channel, "Playback", NotificationManager.IMPORTANCE_LOW))
        val session = MediaSession(context, "LiteFin")
        val activity = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        session.setSessionActivity(activity)
        val callback = object : MediaSession.Callback() {
            override fun onPlay() {
                if (player.playbackState == Player.STATE_ENDED) jump(0)
                player.play()
            }
            override fun onPause() = player.pause()
            override fun onStop() = player.pause()
            override fun onSeekTo(pos: Long) = jump(pos)
            override fun onRewind() = jump(player.currentPosition - 10_000)
            override fun onFastForward() = jump(player.currentPosition + 10_000)
            override fun onSkipToNext() { after?.let { navigate(it.Id) } ?: onFastForward() }
            override fun onSkipToPrevious() { before?.let { navigate(it.Id) } ?: onRewind() }
        }
        session.setCallback(callback)
        val action = "${context.packageName}.TRANSPORT"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.getIntExtra("key", 0)) {
                    1 -> callback.onRewind()
                    2 -> callback.onPlay()
                    3 -> callback.onPause()
                    4 -> callback.onFastForward()
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        fun button(key: Int, icon: Int, label: String): Notification.Action {
            val intent = Intent(action).setPackage(context.packageName).putExtra("key", key)
            return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(context, icon),
                label, PendingIntent.getBroadcast(context, key, intent, PendingIntent.FLAG_IMMUTABLE)).build()
        }
        var lastPlaying: Boolean? = null
        var lastDuration = -1L
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = publish()
            fun publish() {
                val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                val state = when {
                    !playing -> PlaybackState.STATE_PAUSED
                    player.isPlaying -> PlaybackState.STATE_PLAYING
                    else -> PlaybackState.STATE_BUFFERING
                }
                val duration = player.duration.takeIf { it > 0 } ?: ((item.RunTimeTicks ?: 0L) / 10000)
                if (duration != lastDuration) {
                    lastDuration = duration
                    session.setMetadata(MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, item.Name)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, item.SeriesName?.let { "$it · ${item.code}" } ?: "LiteFin")
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, duration).build())
                }
                session.setPlaybackState(PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                    .setState(state, player.currentPosition, if (player.isPlaying) player.playbackParameters.speed else 0f)
                    .setBufferedPosition(player.bufferedPosition).build())
                if (lastPlaying == playing) return
                lastPlaying = playing
                val notification = Notification.Builder(context, channel)
                    .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
                    .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(item.fileTitle())
                    .setContentIntent(activity).setShowWhen(false).setOngoing(playing).setOnlyAlertOnce(true)
                    .addAction(button(1, android.R.drawable.ic_media_rew, "Back 10 seconds"))
                    .addAction(if (playing) button(3, android.R.drawable.ic_media_pause, "Pause")
                        else button(2, android.R.drawable.ic_media_play, "Play"))
                    .addAction(button(4, android.R.drawable.ic_media_ff, "Forward 10 seconds")).build()
                manager.notify("player", 1, notification)
            }
        }
        session.isActive = true
        player.addListener(listener)
        listener.publish()
        onDispose {
            player.removeListener(listener)
            context.unregisterReceiver(receiver)
            manager.cancel("player", 1)
            session.release()
        }
    }
}
