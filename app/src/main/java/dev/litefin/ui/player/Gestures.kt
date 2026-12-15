package dev.litefin.ui.player

import android.view.Window
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import kotlinx.coroutines.*
import kotlin.math.abs

internal enum class LevelKind { Brightness, Volume }

internal fun gestureLevel(current: Float, dy: Float, height: Int, range: Int, brightness: Boolean): Float =
    (current - dy / (height.coerceAtLeast(1) * range / 100f)).coerceIn(if (brightness) .02f else 0f, 1f)

@Composable
internal fun Modifier.playerGestures(
    c: Controls, player: Player, window: Window, hide: () -> Unit, toggle: () -> Unit, skip: (Long) -> Unit
): Modifier {
    val view = androidx.compose.ui.platform.LocalView.current
    val currentToggle by rememberUpdatedState(toggle)
    val currentSkip by rememberUpdatedState(skip)
    LaunchedEffect(c.adjusting, c.indicator) {
        if (!c.adjusting && c.indicator != null) {
            delay(550)
            c.indicator = null
        }
    }
    return pointerInput(player) {
        coroutineScope {
            var tap: Job? = null
            var lastLeft = false
            awaitEachGesture {
                val down = awaitFirstDown()
                val left = down.position.x < size.width / 2
                val brightness = left != c.prefs.swapSides
                var moved = false
                var previousY = down.position.y
                // Accumulate sub-percent movement without dispatching every touch sample to Android.
                var rawLevel = if (brightness) c.brightness else c.volume
                var lastWrite = -32L
                val hold = if (c.prefs.holdToSpeed && player.isPlaying) launch {
                    delay(minOf(300L, viewConfiguration.longPressTimeoutMillis))
                    if (player.isPlaying && c.panel == null) {
                        tap?.cancel()
                        hide()
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS,
                            android.view.HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
                        c.speeding = true
                        player.setPlaybackParameters(PlaybackParameters(c.prefs.holdSpeed, 1f))
                    }
                } else null
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.size > 1) break
                        if (c.speeding) {
                            change.consume()
                            if (!change.pressed) break
                            continue
                        }
                        val delta = change.position - down.position
                        if (!moved && delta.getDistance() > viewConfiguration.touchSlop) {
                            hold?.cancel()
                            moved = true
                            if (!c.prefs.sliders || abs(delta.x) >= abs(delta.y)) break
                            tap?.cancel()
                            c.adjusting = true
                            c.indicator = if (brightness) LevelKind.Brightness else LevelKind.Volume
                        }
                        if (moved) {
                            rawLevel = gestureLevel(rawLevel, change.position.y - previousY,
                                size.height, c.prefs.swipeRange, brightness)
                            previousY = change.position.y
                            if (!change.pressed || change.uptimeMillis - lastWrite >= 32L) {
                                val level = (rawLevel * 100 + .5f).toInt() / 100f
                                if (brightness && c.brightness != level) {
                                    c.brightness = level
                                    window.attributes = window.attributes.apply { screenBrightness = level }
                                } else if (!brightness && c.volume != level) {
                                    c.volume = level
                                    player.volume = level
                                }
                                lastWrite = change.uptimeMillis
                            }
                            change.consume()
                        }
                        if (!change.pressed) {
                            if (!moved && change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                                if (tap?.isActive == true && lastLeft == left) {
                                    tap?.cancel()
                                    currentSkip((if (left) -1 else 1) * c.prefs.step * 1000L)
                                } else {
                                    tap?.cancel()
                                    lastLeft = left
                                    tap = launch {
                                        if (c.prefs.doubleTap) delay(185)
                                        currentToggle()
                                    }
                                }
                            }
                            break
                        }
                    }
                } finally {
                    hold?.cancel()
                    if (c.speeding) {
                        c.speeding = false
                        player.setPlaybackSpeed(c.speed)
                    }
                    c.adjusting = false
                }
            }
        }
    }
}
