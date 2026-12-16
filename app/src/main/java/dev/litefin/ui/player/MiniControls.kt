package dev.litefin.ui.player

import android.app.*
import android.content.*
import android.graphics.drawable.Icon
import android.util.Rational
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import dev.litefin.MainActivity

@Composable
internal fun MiniControls(activity: MainActivity, player: Player, playing: Boolean, seek: (Long) -> Unit) {
    if (!activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
    val jump by rememberUpdatedState(seek)
    val action = remember(player) { "dev.litefin.PIP." + java.util.UUID.randomUUID() }
    DisposableEffect(player) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!activity.isInPictureInPictureMode) return
                when (intent.getIntExtra("command", 0)) {
                    1 -> jump(player.currentPosition - 10000)
                    2 -> if (player.isPlaying) player.pause() else player.play()
                    3 -> jump(player.currentPosition + 10000)
                }
            }
        }
        ContextCompat.registerReceiver(activity, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { activity.unregisterReceiver(receiver) }
    }
    LaunchedEffect(player, playing) {
        fun button(code: Int, label: String, icon: Int): RemoteAction {
            val intent = Intent(action).setPackage(activity.packageName).putExtra("command", code)
            val pending = PendingIntent.getBroadcast(activity, code, intent, PendingIntent.FLAG_IMMUTABLE)
            return RemoteAction(Icon.createWithResource(activity, icon), label, label, pending)
        }
        activity.setPictureInPictureParams(PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9)).setActions(listOf(
                button(1, "Back 10 seconds", android.R.drawable.ic_media_rew),
                if (playing) button(2, "Pause", android.R.drawable.ic_media_pause)
                else button(2, "Play", android.R.drawable.ic_media_play),
                button(3, "Forward 10 seconds", android.R.drawable.ic_media_ff)
            )).build())
    }
}
