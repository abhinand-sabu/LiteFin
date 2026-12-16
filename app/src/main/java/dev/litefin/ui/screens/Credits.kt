package dev.litefin.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.litefin.data.api.*
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.time.format.*

private fun String?.dateLabel(): String? = this?.take(10)?.let {
    runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.getOrNull()
}

@Composable
private fun Synopsis(text: String, lines: Int) {
    var expanded by rememberSaveable(text.take(32)) { mutableStateOf(false) }
    var clipped by remember { mutableStateOf(false) }
    Column(Modifier.animateContentSize().padding(vertical = 10.dp)) {
        Text(text, color = muted, lineHeight = 21.sp, fontSize = 14.sp,
            maxLines = if (expanded) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow })
        if (clipped || expanded) Text(if (expanded) "Show less" else "Read more",
            Modifier.clickable { expanded = !expanded }.padding(vertical = 6.dp),
            color = accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

@Composable
internal fun TitleSummary(title: TitleDetails) {
    val (item, info) = title
    val facts = listOfNotNull(item.ProductionYear?.toString(), item.minutes.ifBlank { null },
        info.OfficialRating, info.Status?.takeIf { item.Type == "Series" }).filter { it.isNotBlank() }
    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        info.CommunityRating?.takeIf { it > 0 }?.let {
            Text("★ %.1f".format(it), color = Color(0xFFFFCD73), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = muted, fontSize = 13.sp)
    }
    if (!info.Genres.isNullOrEmpty()) Text(info.Genres.joinToString("  ·  "),
        Modifier.padding(top = 4.dp), color = accent, fontSize = 14.sp)
    item.Overview?.takeIf { it.isNotBlank() }?.let { Synopsis(it, 3) }
}

@Composable
private fun Portrait(api: Jellyfin, credit: Credit, size: Dp) {
    val context = LocalContext.current
    Box(Modifier.size(size).clip(CircleShape).background(accent.copy(.13f)), Alignment.Center) {
        Text(credit.Name.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) },
            color = accent, fontWeight = FontWeight.Bold)
        if (!credit.Id.isNullOrBlank() && !credit.PrimaryImageTag.isNullOrBlank()) {
            val request = remember(api, credit, size) {
                val person = Item(Id = credit.Id, ImageTags = mapOf("Primary" to credit.PrimaryImageTag))
                ImageRequest.Builder(context).data(api.image(person, if (size > 80.dp) 320 else 180, false))
                    .addHeader("Authorization", api.authorization).build()
            }
            AsyncImage(request, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun Facts(title: TitleDetails) {
    val (item, info) = title
    val facts = listOf(
        "Original title" to info.OriginalTitle?.takeUnless { it == item.Name },
        "Tagline" to info.Taglines?.firstOrNull(),
        "Released" to info.PremiereDate.dateLabel(),
        "Critics" to info.CriticRating?.let { "${it.toInt()}%" },
        "Studios" to info.Studios?.joinToString { it.Name },
        "Made in" to info.ProductionLocations?.joinToString(),
        "Video" to item.streams.firstOrNull { it.Type == "Video" }?.label,
        "Audio" to item.streams.filter { it.Type == "Audio" }.joinToString { it.label },
        "Subtitles" to item.streams.filter { it.Type == "Subtitle" }.joinToString { it.label }
    ).filterNot { it.second.isNullOrBlank() }
    if (facts.isEmpty()) return
    var more by rememberSaveable(item.Id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize().padding(vertical = 6.dp)) {
        TextButton({ more = !more }, contentPadding = PaddingValues(horizontal = 2.dp)) {
            Text(if (more) "Hide details  ▴" else "More details  ▾")
        }
        if (more) facts.forEach { (key, value) ->
            Row(Modifier.padding(bottom = 8.dp)) {
                Text(key, Modifier.width(106.dp), color = muted, fontSize = 13.sp)
                Text(value.orEmpty(), fontSize = 14.sp)
            }
        }
    }
}

@Composable
internal fun Credits(api: Jellyfin, title: TitleDetails, details: (Item) -> Unit) {
    val people = remember(title) { title.info.credits }
    var selected by remember { mutableStateOf<Credit?>(null) }
    if (people.isNotEmpty()) {
        Text("Cast & crew", Modifier.padding(16.dp, 12.dp),
            fontWeight = FontWeight.Bold, fontSize = 18.sp)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(people) { credit ->
                Column(Modifier.width(94.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !credit.Id.isNullOrBlank()) { selected = credit },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Portrait(api, credit, 70.dp)
                    Text(credit.Name, Modifier.padding(top = 7.dp), fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        fontSize = 13.sp, lineHeight = 16.sp)
                    Text(credit.description, color = muted, fontSize = 12.sp, lineHeight = 15.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp)) { Facts(title) }
    selected?.let { person ->
        val close = { selected = null }
        // Keep the window geometry independent of both asynchronous responses.
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.widthIn(max = 500.dp).fillMaxWidth(.92f).fillMaxHeight(.64f),
                shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp, 6.dp, 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Portrait(api, person, 72.dp)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(person.Name, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(person.description, color = accent, fontSize = 14.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = close) { Icon(Icons.Default.Close, "Close profile") }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .09f))
                    PersonProfile(api, person, title.item.Id) { close(); details(it) }
                }
            }
        }
    }
}

@Composable
private fun PersonProfile(api: Jellyfin, person: Credit, current: String, open: (Item) -> Unit) {
    val id = person.Id ?: return
    val profileModel = viewModel<ContentModel<TitleDetails>>(key = "bio-$id")
    val films = viewModel<ContentModel<List<Item>>>(key = "films-$id")
    LaunchedEffect(id) {
        profileModel.load(id, force = profileModel.error != null) { api.title(id) }
        films.load(id) { api.filmography(id).filterNot { it.Id == current } }
    }
    val bio = profileModel.value
    val titles = films.value
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 20.dp)) {
        item {
            if (profileModel.error != null) Text("Profile unavailable", Modifier.padding(top = 16.dp), color = muted)
            else if (bio == null) {
                Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Placeholder(Modifier.fillMaxWidth(.52f).height(16.dp))
                    Placeholder(Modifier.fillMaxWidth(.38f).height(14.dp))
                    Spacer(Modifier.height(4.dp))
                    repeat(6) { Placeholder(Modifier.fillMaxWidth(if (it == 5) .62f else 1f).height(13.dp)) }
                }
            }
            bio?.let { profile ->
                val dates = listOfNotNull(profile.info.PremiereDate.dateLabel(), profile.info.EndDate.dateLabel())
                if (dates.isNotEmpty()) Text("Born " + dates.joinToString(" – "), Modifier.padding(top = 12.dp))
                profile.info.ProductionLocations?.firstOrNull()?.let { Text(it, color = muted, fontSize = 14.sp) }
                val overview = profile.item.Overview?.trim().orEmpty()
                Text(overview.ifEmpty { "No biography available." }, Modifier.padding(vertical = 12.dp),
                    color = muted, fontSize = 14.sp, lineHeight = 21.sp)
            }
        }
        if (!titles.isNullOrEmpty()) item {
            Text("Also in your library", Modifier.padding(vertical = 12.dp), fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(titles, key = { it.Id }) { film ->
                    Column(Modifier.width(112.dp)) { Tile(api, film, false) { open(it) } }
                }
            }
        }
    }
}

@Composable
private fun Placeholder(modifier: Modifier, radius: Dp = 6.dp) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(radius)))
}

@Composable
internal fun EpisodeSkeleton() {
    Column(Modifier.padding(horizontal = 16.dp)) {
        repeat(3) {
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Placeholder(Modifier.width(124.dp).aspectRatio(1.77f), 10.dp)
                Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Placeholder(Modifier.width(82.dp).height(12.dp))
                    Placeholder(Modifier.fillMaxWidth(.7f).height(16.dp))
                }
            }
        }
    }
}

@Composable
internal fun DetailSkeleton(kind: String) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Placeholder(Modifier.fillMaxWidth().aspectRatio(1.78f), 10.dp)
        Column(Modifier.padding(16.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (kind == "Episode") Placeholder(Modifier.fillMaxWidth(.45f).height(16.dp))
            Placeholder(Modifier.fillMaxWidth(.72f).height(32.dp))
            Placeholder(Modifier.fillMaxWidth(.58f).height(15.dp))
            Placeholder(Modifier.fillMaxWidth(.4f).height(15.dp))
            repeat(3) { Placeholder(Modifier.fillMaxWidth(if (it == 2) .65f else 1f).height(13.dp)) }
            if (kind != "Series") {
                Placeholder(Modifier.fillMaxWidth().height(52.dp), 26.dp)
                Placeholder(Modifier.fillMaxWidth().height(42.dp), 22.dp)
            }
        }
        Text("Cast & crew", Modifier.padding(16.dp, 12.dp), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(7) {
                Column(Modifier.width(94.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Placeholder(Modifier.size(70.dp), 35.dp)
                    Placeholder(Modifier.width(82.dp).height(13.dp))
                    Placeholder(Modifier.width(52.dp).height(11.dp))
                }
            }
        }
        if (kind == "Series") {
            Placeholder(Modifier.padding(16.dp).width(100.dp).height(36.dp))
            EpisodeSkeleton()
        }
    }
}
