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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(api: Jellyfin, revision: Int, open: (Item) -> Unit, library: (String) -> Unit,
               search: () -> Unit, settings: () -> Unit, downloads: () -> Unit) {
    val prefs = LocalPreferences.current
    var manualRefresh by rememberSaveable { mutableIntStateOf(0) }
    val homeState = viewModel<ContentModel<Home>>(key = "home")
    val recent = viewModel<ContentModel<List<Item>>>(key = "recent")
    var pulling by remember { mutableStateOf(false) }
    fun refresh(): Boolean {
        if (pulling || homeState.loading) return false
        pulling = true
        manualRefresh++
        return true
    }
    LaunchedEffect(pulling) {
        if (pulling) {
            delay(350)
            snapshotFlow { !homeState.loading && !recent.loading }.first { it }
            pulling = false
        }
    }
    Column(safe) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp, 8.dp, 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Brand()
            Spacer(Modifier.weight(1f))
            DownloadButton(downloads)
            IconButton(search) { Icon(Icons.Default.Search, "Search") }
            IconButton(settings) { Icon(Icons.Default.Settings, "Settings") }
        }
        Load("home", Triple(revision + manualRefresh, prefs.resumeRow, prefs.nextRow),
            { api.home(prefs.resumeRow, prefs.nextRow) }) { home ->
            PullToRefreshBox(isRefreshing = pulling, onRefresh = { refresh() },
                modifier = Modifier.fillMaxSize().semantics {
                    customActions = listOf(CustomAccessibilityAction("Refresh Home", ::refresh))
                }) {
                LazyColumn(Modifier.fillMaxSize()) {
                    fun LazyListScope.libraries() = item("libraries") {
                        LibraryNav(home.libraries, library)
                    }
                    if (prefs.librariesFirst) libraries()
                    if (prefs.resumeRow && home.resume.isNotEmpty()) item("resume") {
                        Shelf(api, "Continue Watching", home.resume, continueRow = true, open = open)
                    }
                    if (prefs.nextRow && home.next.isNotEmpty())
                        item("next") { Shelf(api, "Next Up", home.next, open = open) }
                    if (!prefs.librariesFirst) libraries()
                    item("latest") {
                        Load("recent", revision to manualRefresh, { api.latest() }) { latest ->
                            if (latest.isEmpty()) return@Load
                            Text("Recently Added", Modifier.padding(16.dp, 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            LazyRow(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(latest, key = { it.Id }) { title ->
                                    Column(Modifier.width(116.dp)) { Tile(api, title, false, open) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Shelf(api: Jellyfin, title: String, list: List<Item>, continueRow: Boolean = false, open: (Item) -> Unit) {
    Text(title, Modifier.padding(16.dp, 8.dp), fontWeight = FontWeight.Bold, fontSize = 20.sp)
    val width = if (continueRow && list.size > 1)
        ((androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 44) / 2).coerceIn(132, 204)
    else 204
    LazyRow(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(list, key = { it.Id }) {
            Column(Modifier.width(width.dp)) {
                Tile(api, it, true, open)
            }
        }
    }
}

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
        if (term.isNotBlank()) {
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
    val model = viewModel<ContentModel<Page>>()
    fun load() {
        val existing = model.value?.list.orEmpty()
        model.load(id, true) {
            val page = api.library(id, existing.size)
            Page(existing + page.list, page.more)
        }
    }
    LaunchedEffect(id) { if (model.value == null && !model.loading) load() }
    Column(safe) {
        Header("Library", back)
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
    LazyVerticalGrid(GridCells.Fixed(LocalPreferences.current.columns), contentPadding = PaddingValues(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(list, key = { it.Id }) {
            Box(Modifier.animateItem(placementSpec = null)) { Tile(api, it, false, open) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { footer() }
    }
}

@Composable
fun DetailScreen(api: Jellyfin, id: String, kind: String, revision: Int, play: (String) -> Unit, back: () -> Unit, details: (Item) -> Unit, download: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val states by remember(api) {
        val catalog = Downloads(context, api.account)
        combine(catalog.files, catalog.jobs) { files, jobs ->
            buildMap {
                jobs.forEach { (key, job) ->
                    put(key, if (job.state.isFinished) "Retry download" else "Downloading")
                }
                files.forEach { put(it.item.Id, "Downloaded") }
            }
        }.distinctUntilChanged()
    }.collectAsState(emptyMap())
    Column(safe) {
        Header("", back)
        Load("detail", revision, { api.title(id) }, loading = { DetailSkeleton(kind) }) { title ->
            val item = title.item
            if (item.Type == "Series") {
                val seasonModel = viewModel<ContentModel<List<Item>>>(key = "seasons")
                val episodeModel = viewModel<ContentModel<List<Item>>>(key = "episodes")
                val seasons = seasonModel.value.orEmpty()
                var choice by rememberSaveable(id) { mutableStateOf<String?>(null) }
                val selected = choice ?: seasons.firstOrNull()?.Id
                fun loadSeasons() = seasonModel.load(id, true) { api.seasons(id) }
                fun loadEpisodes(force: Boolean = false) = episodeModel.load(selected to revision, force, retain = episodeModel.value?.firstOrNull()?.SeasonId == selected) {
                    if (selected == null) emptyList() else api.episodes(id, selected)
                }
                LaunchedEffect(id) { if (seasonModel.value == null) loadSeasons() }
                LaunchedEffect(selected, revision) { if (selected != null) loadEpisodes() }
                val episodes = episodeModel.value.orEmpty()
                LazyColumn {
                    item { Hero(api, title) }
                    item { Credits(api, title, details) }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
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
                    items(episodes, key = { it.Id }) { ep ->
                        Row(Modifier.fillMaxWidth().clickable { play(ep.Id) }.padding(16.dp, 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Artwork(api, ep, Modifier.width(124.dp).aspectRatio(1.77f))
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
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Hero(api, title)
                    Button({ play(id) }, Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(52.dp)) {
                        Icon(Icons.Default.PlayArrow, null)
                        Text(if (item.position > 0) "Resume" else "Play")
                    }
                    OutlinedButton({ download(id) }, Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 0.dp)) { Text(states[id] ?: "Download") }
                    Credits(api, title, details)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun Hero(api: Jellyfin, title: TitleDetails) {
    val item = title.item
    Artwork(api, item, Modifier.fillMaxWidth().aspectRatio(1.78f), 960, true)
    Column(Modifier.padding(horizontal = 16.dp)) {
        item.SeriesName?.let { Text("$it  ·  ${item.code}", Modifier.padding(top = 12.dp), color = accent) }
        Text(item.Name, Modifier.padding(top = 10.dp), fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp)
        TitleSummary(title)
    }
}
