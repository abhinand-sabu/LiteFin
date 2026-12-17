package dev.litefin.ui.player

import android.app.PictureInPictureParams
import android.util.Rational
import androidx.compose.foundation.*
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import dev.litefin.ui.screens.accent
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.media3.common.*
import dev.litefin.MainActivity
import dev.litefin.data.prefs.LocalPreferences
import dev.litefin.data.api.*
import java.text.SimpleDateFormat
import java.util.*

private enum class Symbol(val label: String, val path: String, val fill: Boolean = false) {
    Close("Close","M6 6L18 18M6 18L18 6"),
    Cast("Cast to TV","M2 8V4H22V20H14M2 12A8 8 0 0 1 10 20M2 16A4 4 0 0 1 6 20M2 20H2.2"),
    Pip("Picture in picture","M2 4H22V20H2ZM12 8H19V13H12ZM12 10.5H19"),
    Fit("Zoom to fill","M2 4H22V20H2ZM6 12V16H10M14 8H18V12"),
    List("Episode queue","M3 6H4M8 6H21M3 12H4M8 12H21M3 18H4M8 18H21"),
    Speed("Playback speed","M3 18C-3 2 22 0 21 15L20 18H3M10 15L19 5"),
    Audio("Audio","M3 11V13M7.5 7V17M12 3V21M16.5 7V17M21 11V13"),
    CC("Subtitles",""),
    Timer("Sleep timer","M12 5A8 8 0 1 1 11.99 5M10 2H14M12 9V14L15 15"), 
    Quality("Quality","M2 5H22V19H2ZM6 10V14M6 12H9M9 10V14M13 10H16L18 12L16 14H13Z"),
    Play("Play","M6 3L21 12L6 21Z",true),
    Pause("Pause","M5 4H10V20H5ZM14 4H19V20H14Z",true),
    Next("Next episode","M5 5L15 12L5 19ZM16 5H19V19H16Z",true),
    Previous("Previous episode","M19 5L9 12L19 19ZM8 5H5V19H8Z",true),
    Back("Back 10 seconds","M12 5C24 5 24 22 12 22C7 22 4 19 4 14M12 1L8 5L12 9Z"),
    Forward("Forward 10 seconds","M12 5C0 5 0 22 12 22C17 22 20 19 20 14M12 1L16 5L12 9Z"),
    Sun("Brightness","M12 2L15 5H19V9L22 12L19 15V19H15L12 22L9 19H5V15L2 12L5 9V5H9Z"),
    Sound("Volume","M2 9H6L11 5V19L6 15H2ZM15 9Q18 12 15 15M18 5Q25 12 18 19")
}

@Composable
private fun Glyph(symbol: Symbol, side: Dp = 23.dp, active: Boolean = true) {
    val path = remember(symbol) { if (symbol.path.isEmpty()) Path() else PathParser().parsePathString(symbol.path).toPath() }
    Box(Modifier.size(side), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 24, pivot = Offset.Zero) {
                when (symbol) {
                    Symbol.CC -> drawRoundRect(
                        Color.White, Offset(2f, 4f), Size(20f, 16f), CornerRadius(2.5f),
                        style = if (active) Fill else Stroke(1.8f)
                    )

                    else -> drawPath(path, Color.White, style = if (symbol.fill) Fill else
                        Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
        if (symbol == Symbol.CC) Text("CC", fontWeight = FontWeight.Black,
            color = if (active) Color.Black else Color.White, fontSize = 9.sp, lineHeight = 10.sp)
        if (symbol == Symbol.Back || symbol == Symbol.Forward)
            Text(LocalPreferences.current.step.toString(), Modifier.padding(top = 6.dp), fontWeight = FontWeight.Bold, fontSize = 9.sp, lineHeight = 10.sp)
    }
}

@Composable
private fun Tool(symbol: Symbol, size: Dp = 40.dp, circle: Boolean = false, active: Boolean = true, click: () -> Unit) {
    val interval = LocalPreferences.current.step.toString()
    val big = symbol == Symbol.Play || symbol == Symbol.Pause
    Box(Modifier.size(size).clip(CircleShape).background(if (circle) Color.Black.copy(alpha = .55f) else Color.Transparent)
        .semantics { contentDescription = symbol.label.replace("10", interval) }.clickable(onClick = click), Alignment.Center) {
        Glyph(symbol, if (big) 34.dp else if (symbol == Symbol.Back || symbol == Symbol.Forward) 26.dp else 23.dp, active)
    }
}

@Composable
internal fun BoxScope.GestureIndicator(c: Controls) {
    val kind = c.indicator
    val last = remember { mutableStateOf(LevelKind.Volume) }
    if (kind != null) SideEffect { last.value = kind }
    val brightness = (kind ?: last.value) == LevelKind.Brightness
    val color = if (brightness) Color(0xffffd685) else accent
    androidx.compose.animation.AnimatedVisibility(
        visible = kind != null,
        modifier = Modifier.align(Alignment.TopCenter).displayCutoutPadding().padding(top = 58.dp),
        enter = fadeIn(tween(if (c.prefs.animateControls) 75 else 0)),
        exit = fadeOut(tween(if (c.prefs.animateControls) 120 else 0))
    ) {
        Row(Modifier.background(Color(0xeb101016), CircleShape)
            .border(1.dp, Color.White.copy(alpha = .12f), CircleShape)
            .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Glyph(if (brightness) Symbol.Sun else Symbol.Sound, 19.dp)
            Text(if (brightness) "Brightness" else "Volume", fontSize = 14.sp, color = Color.White)
            // Read the level only during drawing so a swipe never remeasures the pill.
            val density = androidx.compose.ui.platform.LocalDensity.current
            val paint = remember(color, density) {
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color.toArgb()
                    textSize = with(density) { 15.sp.toPx() }
                    textAlign = android.graphics.Paint.Align.RIGHT
                    isFakeBoldText = true
                }
            }
            fun percentage() = "${((if (brightness) c.brightness else c.volume) * 100 + .5f).toInt()}%"
            Canvas(Modifier.size(with(density) { 56.sp.toDp() }, with(density) { 22.sp.toDp() })
                .semantics { stateDescription = percentage() }) {
                drawContext.canvas.nativeCanvas.drawText(percentage(), size.width,
                    (size.height - paint.ascent() - paint.descent()) / 2, paint)
            }
        }
    }
}

@Composable
internal fun HeaderControls(item: Item, c: Controls, compact: Boolean, captionsActive: Boolean, back: () -> Unit) {
    val activity = LocalContext.current as MainActivity
    Row(Modifier.fillMaxWidth().padding(top = if (compact) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Tool(Symbol.Close, click = back)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(item.Name, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = item.SeriesName?.let { "$it  ·  S${item.ParentIndexNumber}E${item.IndexNumber}" } ?: item.minutes
            Text(line, fontSize = 13.sp, lineHeight = 21.sp, color = Color.LightGray,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!c.local) Tool(Symbol.Cast) { c.castOpen = true }
        if (remember(activity) { activity.packageManager.hasSystemFeature("android.software.picture_in_picture") }) {
            Tool(Symbol.Pip) {
                val params = PictureInPictureParams.Builder().setAspectRatio(Rational(16,9)).build()
                activity.enterPictureInPictureMode(params)
            }
        }
        if (item.SeriesId != null) Tool(Symbol.List) { c.panel = Panel.Episodes }
        Tool(Symbol.Audio) { c.panel = Panel.Audio }
        Tool(Symbol.CC, active = captionsActive) { c.panel = Panel.Text }
    }
}

@Composable
internal fun PlayerPanel(c: Controls, player: Player, tracks: Tracks, item: Item, switch: (Quality,Int?) -> Unit) {
    val panel = c.panel ?: return
    if (panel == Panel.Episodes) return
    fun up() {
        c.panel = when (panel) {
            Panel.Language -> Panel.Online
            Panel.Online -> Panel.Text
            else -> null
        }
    }
    BackHandler { up() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.3f))
        .clickable(interactionSource = null, indication = null) { c.panel = null })
    Box(Modifier.fillMaxSize().displayCutoutPadding().padding(10.dp), contentAlignment = Alignment.CenterEnd) {
        Surface(Modifier.widthIn(max = 306.dp).fillMaxHeight(), shape = RoundedCornerShape(20.dp), color = Color(0xff19191f)) {
            Column {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (panel == Panel.Online || panel == Panel.Language) TextButton(::up) { Text("Back") }
                    Text(panel.label, Modifier.weight(1f).padding(start = 10.dp), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Tool(Symbol.Close) { c.panel = null }
                }
                HorizontalDivider(color = Color.White.copy(alpha = .13f))
                key(panel) { MenuContent(c,player,tracks,item,switch) }
            }
        }
    }
}

@Composable
private fun Action(symbol: Symbol, label: String, active: Boolean = false, run: () -> Unit) {
    Row(Modifier.clip(CircleShape).background(if (active) accent.copy(alpha = .24f) else Color.White.copy(alpha = .12f))
        .semantics { contentDescription = symbol.label }.clickable(onClick = run)
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 420 || symbol == Symbol.Timer) Glyph(symbol, 18.dp)
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
internal fun Shortcuts(c: Controls) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Action(Symbol.Quality, if (c.local) "Offline" else if (c.adaptive) "Auto" else if (c.quality == Quality.Original) "Original" else "${c.quality.height}p") {
                c.panel = Panel.Quality
            }
            Action(Symbol.Speed, "${c.speed}×") { c.panel = Panel.Speed }
            Action(Symbol.Fit, if (c.zoom) "Fill" else "Fit", c.zoom) { c.zoom = !c.zoom }
            Action(Symbol.Timer, if (c.sleep > 0) "${c.sleep} min" else "Sleep", c.sleep > 0) { c.panel = Panel.Timer }
        }
    }
}

@Composable
internal fun BoxScope.Transport(c: Controls, player: Player, playing: Boolean, compact: Boolean,
                                previous: Item?, following: Item?, next: (String)->Unit, seek: (Long)->Unit) {
    Box(Modifier.align(Alignment.Center).padding(bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 28.dp)) {
            if (!compact) Box(Modifier.size(48.dp)) {
                previous?.let { Tool(Symbol.Previous, 48.dp, true) { next(it.Id) } }
            }
            if (c.prefs.showSkip) Tool(Symbol.Back, 52.dp, true) { seek(player.currentPosition - c.prefs.step * 1000L) }
            Tool(if (playing) Symbol.Pause else Symbol.Play, 68.dp, true) {
                if (playing) player.pause() else {
                    if (player.playbackState == Player.STATE_ENDED) seek(0)
                    player.play()
                }
            }
            if (c.prefs.showSkip) Tool(Symbol.Forward, 52.dp, true) { seek(player.currentPosition + c.prefs.step * 1000L) }
            if (!compact) Box(Modifier.size(48.dp)) {
                following?.let { Tool(Symbol.Next, 48.dp, true) { next(it.Id) } }
            }
        }

    }
}

@Composable
internal fun Timeline(frames: PreviewFrames, current: Long, buffered: Long, duration: Long, c: Controls, wide: Boolean, drag: (Boolean) -> Unit, seek: (Long) -> Unit) {
    var preview by remember { mutableStateOf<Long?>(null) }
    val position = preview ?: current
    val performSeek by rememberUpdatedState(seek)
    val end = (System.currentTimeMillis() + ((duration-position)/c.speed).toLong()) / 60000
    val clock = remember(end) { SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(end*60000)) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 0.dp)) {
        preview?.let { ScrubPreview(frames, it, duration) }
        val trackColor = accent
        Canvas(Modifier.fillMaxWidth().height(36.dp).pointerInput(duration) {
            awaitEachGesture {
                val down = awaitFirstDown()
                var horizontal = false
                drag(true)
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val point = event.changes.singleOrNull() ?: break
                        if (point.id != down.id || point.isConsumed) break
                        val delta = point.position - down.position
                        if (!horizontal && delta.getDistance() > viewConfiguration.touchSlop) {
                            if (kotlin.math.abs(delta.y) > kotlin.math.abs(delta.x)) break
                            horizontal = true
                        }
                        val target = ((point.position.x / size.width).coerceIn(0f, 1f) * duration).toLong()
                        point.consume()
                        if (!point.pressed) {
                            if (duration > 0) performSeek(target)
                            break
                        }
                        if (horizontal) preview = target
                    }
                } finally {
                    preview = null
                    drag(false)
                }
            }
        }) {
            val x = size.width * (position.toFloat()/duration.coerceAtLeast(1)).coerceIn(0f,1f)
            drawLine(Color.White.copy(alpha = .27f),Offset(0f,center.y),Offset(size.width,center.y),3.dp.toPx(),StrokeCap.Round)
            val ahead = size.width * (buffered.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
            drawLine(Color.White.copy(alpha = .84f), Offset(0f, center.y), Offset(ahead, center.y), 3.dp.toPx(), StrokeCap.Round)
            drawLine(trackColor,Offset(0f,center.y),Offset(x,center.y),3.dp.toPx(),StrokeCap.Round)
            drawCircle(Color.White,5.dp.toPx(),Offset(x,center.y))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(time(position), fontSize = 13.sp)
            if (wide) Box(Modifier.weight(1f)) { Shortcuts(c) }
            else {
                Spacer(Modifier.weight(1f))
                if (c.prefs.endsAt) Text("Ends at $clock   ", color = Color.LightGray, fontSize = 11.sp)
            }
            Column(Modifier.widthIn(min = 64.dp).heightIn(min = 44.dp)
                .clickable(enabled = duration > 0, onClickLabel = if (c.remaining) "Show duration" else "Show remaining time") {
                    c.remaining = !c.remaining
                }, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Center) {
                Text(if (c.remaining) "−" + time(duration - position) else time(duration), fontSize = 13.sp)
                if (c.prefs.endsAt && wide) Text("Ends at $clock", color = Color.LightGray, fontSize = 11.sp)
            }
        }
        if (!wide) Shortcuts(c)
    }
}
