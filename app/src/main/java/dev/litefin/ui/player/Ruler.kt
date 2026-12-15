package dev.litefin.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.litefin.ui.screens.accent
import dev.litefin.ui.screens.muted
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Ruler(label: String, value: Int, range: IntRange, step: Int = 1, commit: (Int) -> Unit) {
    val ink = accent
    val dim = muted.copy(alpha = .48f)
    var draft by remember { mutableStateOf<Int?>(null) }
    val current = draft ?: value
    val text = if (step == 1) "$current%" else "$current ms"
    Column(Modifier.padding(horizontal = 14.dp)) {
        Row {
            Text(label, Modifier.weight(1f))
            Text(text, color = ink)
        }
        Slider(value = current.toFloat(), onValueChange = {
            draft = ((it / step).roundToInt() * step).coerceIn(range)
        }, valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.semantics { contentDescription = label; stateDescription = text },
            onValueChangeFinished = { draft?.let(commit); draft = null },
            thumb = { Box(Modifier.width(5.dp).height(32.dp).background(ink, CircleShape)) },
            track = {
                Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                    val fraction = (current - range.first).toFloat() / (range.last - range.first)
                    for (i in 0..40) {
                        val x = size.width * i / 40
                        val h = (if (i % 5 == 0) 9 else 4).dp.toPx()
                        drawLine(if (i <= 40 * fraction) ink else dim, Offset(x, center.y-h),
                            Offset(x, center.y+h), 2.dp.toPx(), StrokeCap.Round)
                    }
                }
            })
    }
}
