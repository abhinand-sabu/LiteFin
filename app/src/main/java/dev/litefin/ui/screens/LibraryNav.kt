package dev.litefin.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.litefin.data.api.Item

internal fun lineIcon(name: String, lines: String) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(addPathNodes(lines), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
    }.build()

@Composable
internal fun LibraryNav(libraries: List<Item>, current: String, select: (String) -> Unit) {
    val width = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / (libraries.size + 1)).coerceAtLeast(96)
    Row(Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState())) {
        @Composable fun tab(id: String, label: String) {
            val active = id == current
            val tint = androidx.compose.animation.animateColorAsState(
                if (active) Color.White else Color(0xFFBBB9C5), androidx.compose.animation.core.tween(155))
            val line = androidx.compose.animation.core.animateFloatAsState(if (active) 1f else 0f,
                androidx.compose.animation.core.tween(175))
            Box(Modifier.width(width.dp).fillMaxHeight().selectable(active, role = Role.Tab) { select(id) },
                contentAlignment = Alignment.Center) {
                Text(label, fontWeight = FontWeight.SemiBold, color = tint.value, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 5.dp))
                Box(Modifier.align(Alignment.BottomCenter).width(42.dp).height(3.dp)
                    .graphicsLayer { scaleX = line.value }.clip(CircleShape).background(accent))
            }
        }
        tab("", "Home")
        libraries.forEach { tab(it.Id, it.Name) }
    }
}
