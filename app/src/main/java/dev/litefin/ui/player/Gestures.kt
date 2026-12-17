package dev.litefin.ui.player

import android.view.Window
import android.media.AudioManager
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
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
    val audio = remember(view) { requireNotNull(view.context.getSystemService(AudioManager::class.java)) }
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
                if (down.position.y < c.prefs.gestureInset.dp.toPx()) return@awaitEachGesture
                val left = down.position.x < size.width / 2
                val brightness = left != c.prefs.swapSides
                var moved = false
                var previousY = down.position.y
                // Accumulate sub-percent movement without dispatching every touch sample to Android.
                var rawLevel = if (brightness) c.brightness else c.volume
                var maximum = 1
                var step = 0
                var lastWrite = -32L
                val hold = if (c.prefs.holdToSpeed && player.isPlaying) launch {
                    delay(minOf(300L, viewConfiguration.longPressTimeoutMillis))
                    if (player.isPlaying && c.panel == null) {
                        tap?.cancel()
                        hide()
                        if (c.prefs.holdFeedback) view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS,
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
                            if (!brightness) {
                                if (audio.isVolumeFixed) break
                                maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                step = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                rawLevel = step.toFloat() / maximum
                                c.volume = rawLevel
                            }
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
                                } else if (!brightness && (rawLevel * maximum).roundToInt() != step) {
                                    val target = (rawLevel * maximum).roundToInt()
                                    try {
                                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                    } catch (_: SecurityException) { break }
                                    step = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                    c.volume = step.toFloat() / maximum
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
