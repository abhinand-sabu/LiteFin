package dev.litefin.ui.screens

import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.semantics.*
import dev.litefin.data.download.Downloads
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel

import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.litefin.data.prefs.*
import dev.litefin.data.api.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(api: Jellyfin, open: (Item) -> Unit, back: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var firstEntry by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (firstEntry) {
            focus.requestFocus()
            keyboard?.show()
            firstEntry = false
        }
    }
    Column(safe) {
        Header("Search", back)
        OutlinedTextField(query, { query = it }, Modifier.focusRequester(focus).fillMaxWidth().padding(horizontal = 14.dp),
            singleLine = true, placeholder = { Text("Movies, series and episodes") },
            leadingIcon = { Icon(Icons.Default.Search, null) }, shape = RoundedCornerShape(16.dp))
        val term = query.trim()
        val model = viewModel<ContentModel<List<Item>>>(key = "search")
        fun search(force: Boolean = false) = model.load(term, force, retain = term.isNotBlank()) {
            if (term.isBlank()) emptyList() else {
                delay(300)
                api.search(term)
            }
        }
        LaunchedEffect(term) { search() }
        var showLoading by remember(term) { mutableStateOf(false) }
        LaunchedEffect(term, model.loading) {
            showLoading = false
            if (model.loading && term.isNotBlank()) {
                delay(450)
                showLoading = true
            }
        }
        Box(Modifier.height(4.dp).fillMaxWidth()) {
            androidx.compose.animation.AnimatedVisibility(showLoading,
                enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (term.isBlank()) {
            if (LocalPreferences.current.searchSuggestions) Load("discover", api.base, { api.latest() }) { items ->
                if (items.isNotEmpty()) {
                    Text("Recently added", Modifier.padding(start = 16.dp, top = 14.dp),
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Posters(api, items, open)
                }
            }
        } else {
            val results = model.value.orEmpty()
            val error = model.error
            when {
                error != null -> Notice(error) { search(true) }
                results.isNotEmpty() -> Posters(api, results, open)
                !model.loading && model.value != null -> Notice("No results")
            }
        }
    }
}

@Composable
fun LibraryScreen(api: Jellyfin, id: String, open: (Item) -> Unit, back: () -> Unit) {
    Column(safe) {
        Header("Library", back)
        LibraryGrid(api, id, open)
    }
}

@Composable
internal fun LibraryGrid(api: Jellyfin, id: String, open: (Item) -> Unit) {
    val model = viewModel<ContentModel<Page>>(key = "grid-$id")
    fun load() {
        val existing = model.value?.list.orEmpty()
        model.load(id, true) {
            val page = api.library(id, existing.size)
            Page((existing + page.list).distinctBy { it.Id }, page.more && page.list.any { row -> existing.none { it.Id == row.Id } })
        }
    }
    LaunchedEffect(id) { if (model.value == null && !model.loading) load() }
    Box(Modifier.fillMaxSize()) {
        val page = model.value
        Posters(api, page?.list.orEmpty(), open) {
            val error = model.error
            when {
                error != null -> Notice(error, ::load)
                model.loading -> Notice("Loading…")
                page?.more == true -> LaunchedEffect(page.list.size) { load() }
                page?.list?.isEmpty() == true -> Notice("This library is empty")
            }
        }
    }
}

@Composable
private fun Posters(api: Jellyfin, list: List<Item>, open: (Item) -> Unit, footer: @Composable () -> Unit = {}) {
    LazyVerticalGrid(GridCells.Fixed(LocalPreferences.current.columns), overscrollEffect = null, contentPadding = PaddingValues(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(list, key = { it.Id }) {
            Tile(api, it, false, open)
        }
        item(span = { GridItemSpan(maxLineSpan) }) { footer() }
    }
}

@Composable
fun DetailScreen(api: Jellyfin, id: String, kind: String, initialSeason: String?, initialEpisode: String?, revision: Int, play: (String) -> Unit, back: () -> Unit, details: (Item) -> Unit, download: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val states by remember(api) {
        val catalog = Downloads(context, api.account)
        combine(catalog.files, catalog.jobs, catalog.paused) { files, jobs, paused ->
            buildMap {
                jobs.forEach { (key, job) ->
                    put(key, if (job.state.isFinished) "Retry download" else "Downloading")
                }
                paused.forEach { put(it.id, "Paused") }
                files.forEach { put(it.item.Id, "Downloaded") }
            }
        }.distinctUntilChanged()
    }.collectAsState(emptyMap())
    Box(safe) {
        Load("detail", revision, { api.title(id) }, loading = { DetailSkeleton(kind) }) { title ->
            val item = title.item
            if (item.Type == "Series") {
                val seasonModel = viewModel<ContentModel<List<Item>>>(key = "seasons")
                val episodeModel = viewModel<ContentModel<List<Item>>>(key = "episodes")
                val seasons = seasonModel.value.orEmpty()
                var choice by rememberSaveable(id) { mutableStateOf<String?>(null) }
                val selected = choice ?: seasons.find { it.Id == initialSeason }?.Id ?: seasons.firstOrNull()?.Id
                fun loadSeasons() = seasonModel.load(id, true) { api.seasons(id) }
                fun loadEpisodes(force: Boolean = false) = episodeModel.load(selected to revision, force, retain = episodeModel.value?.firstOrNull()?.SeasonId == selected) {
                    if (selected == null) emptyList() else api.episodes(id, selected)
                }
                LaunchedEffect(id) { if (seasonModel.value == null) loadSeasons() }
                LaunchedEffect(selected, revision) { if (selected != null) loadEpisodes() }
                val episodes = episodeModel.value.orEmpty().takeIf { episodeModel.matches(selected to revision) }.orEmpty()
                LazyColumn(overscrollEffect = null) {
                    item { Hero(api, title) }
                    item {
                        val target = remember(episodes, initialEpisode) {
                            episodes.find { it.Id == initialEpisode && it.UserData?.Played != true }
                                ?: episodes.filter { it.position > 0 && it.UserData?.Played != true }
                                    .maxByOrNull { it.UserData?.LastPlayedDate.orEmpty() }
                                ?: episodes.firstOrNull { it.UserData?.Played != true } ?: episodes.firstOrNull()
                        }
                        if (target != null) PlayActions(target, states[target.Id], play, download)
                        else Spacer(Modifier.height(74.dp))
                        Text("Episodes", Modifier.padding(16.dp, 10.dp), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        val chips = rememberLazyListState()
                        LaunchedEffect(selected, seasons) {
                            val index = seasons.indexOfFirst { it.Id == selected }
                            if (index >= 0 && chips.layoutInfo.visibleItemsInfo.none { it.index == index }) chips.scrollToItem(index)
                        }
                        LazyRow(state = chips, contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(seasons) { season ->
                                FilterChip(selected == season.Id, { choice = season.Id }, { Text(season.Name) })
                            }
                        }
                    }
                    when {
                        seasonModel.error != null -> item { Notice(seasonModel.error.orEmpty(), ::loadSeasons) }
                        episodeModel.error != null -> item { Notice(episodeModel.error.orEmpty()) { loadEpisodes(true) } }
                        seasonModel.value == null || (selected != null && episodeModel.value == null) ->
                            item { EpisodeSkeleton() }
                        episodes.isEmpty() -> item { Notice("No episodes available") }
                    }
                    items(episodes, key = { it.Id }, contentType = { "episode" }) { ep ->
                        val active = ep.Id == initialEpisode
                        Row(Modifier.fillMaxWidth().background(if (active) accent.copy(.09f) else Color.Transparent)
                            .clickable { play(ep.Id) }.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Artwork(api, ep, Modifier.fillMaxWidth(.31f).aspectRatio(1.77f))
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("${ep.code}   ${ep.minutes}", color = accent, fontSize = 12.sp)
                                Text(ep.Name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Medium)
                            }
                            IconButton({ details(ep) }) {
                                Icon(Icons.Default.Info, "About ${ep.code}", tint = muted, modifier = Modifier.size(20.dp))
                            }
                            val status = states[ep.Id]
                            if (status == null) DownloadButton { download(ep.Id) }
                            else IconButton({ download(ep.Id) }) {
                                when (status) {
                                    "Downloaded" -> Icon(Icons.Default.Check, "Downloaded · Open downloads", tint = accent)
                                    "Downloading" -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    else -> Icon(Icons.Default.Refresh, status, tint = accent)
                                }
                            }
                        }
                    }
                    item { Credits(api, title, details) }
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Hero(api, title)
                    PlayActions(item, states[id], play, download)
                    Credits(api, title, details)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
        IconButton(back, Modifier.padding(10.dp).size(46.dp).background(Color.Black.copy(.55f), RoundedCornerShape(50))) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
        }
    }
}

@Composable
private fun PlayActions(item: Item, status: String?, play: (String) -> Unit, download: (String) -> Unit) {
    Row(Modifier.padding(16.dp, 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val shape = RoundedCornerShape(14.dp)
        Button({ play(item.Id) }, Modifier.weight(1f).heightIn(min = 50.dp), shape = shape, contentPadding = PaddingValues(6.dp)) {
            Icon(Icons.Default.PlayArrow, null)
            val action = if (item.position > 0) "Resume" else "Play"
            Text("$action ${item.code}".trim(), fontWeight = FontWeight.Bold)
        }
        OutlinedButton({ download(item.Id) }, Modifier.heightIn(min = 50.dp), shape = shape,
            contentPadding = PaddingValues(horizontal = 13.dp)) {
            Text(status ?: "Download", color = Color.White)
        }
    }
}

@Composable
private fun Hero(api: Jellyfin, title: TitleDetails) {
    val item = title.item
    Box(Modifier.fillMaxWidth().heightIn(max = 372.dp).aspectRatio(1.28f), contentAlignment = Alignment.BottomCenter) {
        CinemaArt(api, item, Modifier.matchParentSize())
        Wordmark(api, item)
    }
    Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (item.SeriesName != null) Text("${item.code}  ·  ${item.Name}", Modifier.padding(top = 10.dp),
            fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        TitleSummary(title)
    }
}
