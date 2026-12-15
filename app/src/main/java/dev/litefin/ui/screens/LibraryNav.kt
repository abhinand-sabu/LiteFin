package dev.litefin.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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

private val cinema = lineIcon("Cinema", "M2 9 L21 5 L20 1 L1 5 Z M6 4 L9 7 M13 3 L16 6 M2 9 H22 V19 Q22 22 19 22 H5 Q2 22 2 19 Z M10 13 L15 15.5 L10 18 Z")
private val series = lineIcon("Series", "M7 2 H17 M4 5 H20 M5 8 H19 Q22 8 22 11 V18 Q22 21 19 21 H5 Q2 21 2 18 V11 Q2 8 5 8 Z M10 12 L15 14.5 L10 17 Z")

@Composable
internal fun LibraryNav(libraries: List<Item>, open: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(16.dp, 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        libraries.sortedBy { it.CollectionType == "movies" }.forEach { item ->
            val movie = (item.CollectionType ?: item.Name).contains("movie", true)
            val color = if (movie) Color(0xffffa083) else accent
            Row(Modifier.widthIn(min = ((androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 42) / 2).dp)
                .background(Brush.horizontalGradient(listOf(color.copy(.24f),color.copy(.07f))), RoundedCornerShape(17.dp))
                .clickable { open(item.Id) }.padding(14.dp, 15.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Icon(if (movie) cinema else series, null, tint = color, modifier = Modifier.size(27.dp))
                Spacer(Modifier.width(10.dp))
                Text(item.Name, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
