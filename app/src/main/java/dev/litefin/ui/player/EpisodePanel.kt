package dev.litefin.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.litefin.data.api.*
import dev.litefin.ui.screens.Artwork
import dev.litefin.ui.screens.accent
import dev.litefin.ui.screens.muted

internal enum class WatchFilter(val label: String) {
    All("All"), Unwatched("Unwatched"), Watched("Watched");

    fun includes(ep: Item): Boolean = this == All || (ep.UserData?.Played == true) == (this == Watched)
}

@Composable
internal fun EpisodePanel(api: Jellyfin, item: Item, episodes: List<Item>, following: Item?, position: Long,
                          duration: Long, close: () -> Unit, next: (String) -> Unit) {
    BackHandler(onBack = close)
    var filter by remember { mutableStateOf(WatchFilter.All) }
    val watched = remember(episodes) { episodes.count { it.UserData?.Played == true } }
    val rows = remember(filter, episodes) { episodes.filter(filter::includes) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .22f))
        .clickable(interactionSource = null, indication = null, onClickLabel = "Dismiss episodes", onClick = close))
    BoxWithConstraints(Modifier.fillMaxSize().displayCutoutPadding().padding(10.dp), Alignment.CenterEnd) {
        val wide = maxWidth > maxHeight
        val width = if (wide) minOf(354.dp, maxWidth * .54f) else minOf(380.dp, maxWidth)
        Surface(Modifier.width(width).heightIn(max = 496.dp).fillMaxHeight(),
            shape = RoundedCornerShape(18.dp), color = Color(0xff16161c)) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(item.ParentIndexNumber?.let { "Season $it" } ?: "Episodes",
                        fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("$watched of ${episodes.size} watched", color = muted, fontSize = 12.sp)
                    IconButton(close) { Icon(Icons.Default.Close, "Close episodes", Modifier.size(20.dp)) }
                }
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp)) {
                    Text("Now · ${item.code}  ${item.Name}", color = accent, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                    Text("${time((duration - position).coerceAtLeast(0))} left · ${episodes.size} episodes",
                        color = muted, fontSize = 12.sp)
                    following?.let { ep ->
                        Text("Next · ${ep.code}  ${ep.Name}  ${ep.minutes}", Modifier.fillMaxWidth()
                            .clickable(onClickLabel = "Play next") { close(); next(ep.Id) }.padding(vertical = 5.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                    }
                }
                Row(Modifier.padding(horizontal = 10.dp).fillMaxWidth().background(Color.Black.copy(alpha = .38f),
                    CircleShape).padding(3.dp)) {
                    WatchFilter.entries.forEach { choice ->
                        val selected = choice == filter
                        Box(Modifier.weight(if (choice == WatchFilter.All) .65f else 1.15f)
                            .clip(CircleShape).background(if (selected) accent.copy(alpha = .19f) else Color.Transparent)
                            .clickable { filter = choice }.semantics { this.selected = selected }.heightIn(min = 32.dp),
                            Alignment.Center) {
                            Text(choice.label, color = if (selected) accent else muted,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
                if (rows.isEmpty()) {
                    Text(if (filter == WatchFilter.Watched) "No episodes watched yet" else "All episodes watched",
                        Modifier.padding(20.dp), color = muted)
                }
                key(filter, episodes) {
                    val start = if (filter == WatchFilter.All) rows.indexOfFirst { it.Id == item.Id }.coerceAtLeast(0) else 0
                    LazyColumn(Modifier.fillMaxWidth(), state = rememberLazyListState(start),
                        contentPadding = PaddingValues(8.dp, 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(rows, key = { it.Id }) { ep ->
                            val current = ep.Id == item.Id
                            val progress = if (current && duration > 0)
                                (position.toFloat() / duration).coerceIn(0f,1f) else ep.progress
                            EpisodeRow(api, ep, current, progress) {
                                close()
                                if (!current) next(ep.Id)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(api: Jellyfin, ep: Item, current: Boolean, progress: Float, open: () -> Unit) {
    val watched = ep.UserData?.Played == true
    val status = when {
        watched -> "Watched"
        progress > 0 -> "${(progress * 100).toInt().coerceIn(1,99)}% played"
        else -> "Unwatched"
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (current) accent.copy(alpha = .11f) else Color.Transparent)
        .clickable(onClick = open).padding(7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(84.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(8.dp))) {
            Artwork(api, ep, Modifier.matchParentSize(), width = 240, badges = false)
            if (current) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(.45f)), Alignment.Center) {
                    Icon(Icons.Default.PlayArrow, "Current episode", tint = Color.White)
                }
            }
            if (progress > 0 && (!watched || current)) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(Color.Black.copy(.6f))) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(ep.IndexNumber?.let { "E$it" }, ep.minutes.takeIf { it.isNotEmpty() },
                status.takeUnless { watched }).joinToString(" · "), color = if (current) accent else muted,
                fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ep.Name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (watched) Icon(Icons.Default.CheckCircle, status, Modifier.size(18.dp), tint = accent)
    }
}
