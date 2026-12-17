package dev.litefin.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.litefin.data.api.*
import dev.litefin.data.prefs.LocalPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(api: Jellyfin, revision: Int, open: (Item) -> Unit, play: (String) -> Unit,
               details: (Item) -> Unit, search: () -> Unit, settings: () -> Unit, downloads: () -> Unit) {
    val prefs = LocalPreferences.current
    val model = viewModel<ContentModel<Home>>(key = "home")
    val recent = viewModel<ContentModel<List<Item>>>(key = "recent")
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    val request = Triple(revision, prefs.resumeRow, prefs.nextRow)
    fun load(force: Boolean) {
        model.load(request, force, retain = true) { api.home(request.second, request.third) }
        if (prefs.showRecent) recent.load(revision, force, retain = true) { api.latest() }
    }
    LaunchedEffect(request, prefs.showRecent) { load(false) }
    fun refresh(): Boolean {
        if (pulling) return false
        pulling = true
        scope.launch {
            try {
                withTimeoutOrNull(12_000) {
                    api.reconnect()
                    load(true)
                    delay(280)
                    snapshotFlow { !model.loading && !recent.loading }.first { it }
                }
            } finally { pulling = false }
        }
        return true
    }
    val home = model.value
    val tabs = remember(home?.libraries) { home?.libraries.orEmpty().sortedBy { it.CollectionType != "movies" } }
    var current by rememberSaveable { mutableStateOf("") }
    val page = current.takeIf { id -> tabs.any { it.Id == id } }.orEmpty()
    BackHandler(page.isNotEmpty()) { current = "" }
    val rows = remember(home, recent.value, request, prefs.showRecent, prefs.heroCount) {
        homeRows(if (prefs.resumeRow) home?.resume.orEmpty() else emptyList(),
            if (prefs.nextRow) home?.next.orEmpty() else emptyList(), if (prefs.showRecent && home != null) recent.value.orEmpty() else emptyList(), prefs.heroCount)
    }
    val holder = rememberSaveableStateHolder()
    val scroll = rememberScrollState()
    val base = MaterialTheme.colorScheme.background
    val chrome = @Composable {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 16.dp, end = 6.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                Brand()
                Spacer(Modifier.weight(1f))
                DownloadButton(downloads)
                IconButton(search) { Icon(Icons.Default.Search, "Search") }
                IconButton(settings) { Icon(Icons.Default.Settings, "Settings") }
            }
            LibraryNav(tabs, page) { current = it }
        }
    }
    Box(safe) {
        AnimatedContent(page, transitionSpec = {
            if (prefs.reduceMotion) EnterTransition.None togetherWith ExitTransition.None
            else fadeIn(tween(160, delayMillis = 35)) togetherWith fadeOut(tween(120))
        }, label = "Library selection") { id ->
            holder.SaveableStateProvider("tab-$id") {
                if (id.isNotEmpty()) {
                    Box(Modifier.fillMaxSize().padding(top = 100.dp)) { LibraryGrid(api, id, open) }
                } else PullToRefreshBox(isRefreshing = pulling, onRefresh = { refresh() },
                    modifier = Modifier.fillMaxSize().semantics {
                        customActions = listOf(CustomAccessibilityAction("Refresh Home", ::refresh))
                    }) {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll, overscrollEffect = null).padding(bottom = 20.dp)) {
                        Box {
                            if (rows.hero.isNotEmpty()) {
                                key(rows.hero.first().Id) {
                                    Column {
                                        Spotlight(api, rows.hero, prefs.resumeRow && !home?.resume.isNullOrEmpty(), play, details)
                                    }
                                }
                            } else Spacer(Modifier.height(100.dp))
                            if (!prefs.librariesFirst) chrome()
                        }
                        model.error?.let { Notice(it) { refresh() } }
                        if (home == null && model.loading) {
                            Box(Modifier.fillMaxWidth().height(250.dp), Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                            }
                        }
                        Shelf(api, "Continue Watching", rows.continuing, true, open)
                        Shelf(api, "Next Up", rows.next, true, open)
                        Shelf(api, "Recently Added", rows.recent, false, open)
                    }
                }
            }
        }
        if (page.isNotEmpty() || prefs.librariesFirst) {
            Box(Modifier.drawBehind {
                val opacity = if (page.isEmpty()) (scroll.value / 84.dp.toPx()).coerceIn(0f, 1f) else 1f
                drawRect(base, alpha = opacity)
            }) { chrome() }
        }
    }
}

@Composable
private fun Shelf(api: Jellyfin, title: String, rows: List<Item>, wide: Boolean, open: (Item) -> Unit) {
    if (rows.isEmpty()) return
    val count = (if (wide) 2 else 3) + if (LocalPreferences.current.compactRows) 1 else 0
    val width = ((LocalConfiguration.current.screenWidthDp - 32 - 10 * (count - 1)) / count)
        .coerceIn(if (wide) 108 else 80, if (wide) 242 else 156)
    Text(title, Modifier.padding(16.dp, 12.dp, 16.dp, 9.dp), fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp, letterSpacing = (-.4).sp)
    val tile: @Composable (Item) -> Unit = { item ->
        Column(Modifier.width(width.dp)) { Tile(api, item, wide, open) }
    }
    val spacing = Arrangement.spacedBy(10.dp)
    if (rows.size <= 5) {
        Row(Modifier.horizontalScroll(rememberScrollState(), overscrollEffect = null).padding(horizontal = 16.dp),
            horizontalArrangement = spacing) {
            rows.forEach { item -> key(item.Id) { tile(item) } }
        }
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = spacing,
            overscrollEffect = null) {
            items(rows, key = { it.Id }, contentType = { "tile" }) { tile(it) }
        }
    }
}

@Composable
internal fun CinemaArt(api: Jellyfin, item: Item, modifier: Modifier, home: Boolean = false) {
    val route by api.route.collectAsState()
    val width = (1080 * LocalPreferences.current.artwork.scale).toInt()
    val context = LocalContext.current
    val art = item.SeriesId ?: item.ParentBackdropItemId ?: item.Id
    val fade = if (LocalPreferences.current.reduceMotion) 0 else 165
    val request = remember(route, art, width, item, fade) {
        val tag = (if (art == item.Id) item.BackdropImageTags else item.ParentBackdropImageTags)?.firstOrNull()
        ImageRequest.Builder(context).data("$route/Items/$art/Images/Backdrop/0?maxWidth=$width&quality=88&tag=${tag.orEmpty()}")
            .addHeader("Authorization", api.authorization).crossfade(fade).build()
    }
    var failed by remember(request) { mutableStateOf(false) }
    val base = MaterialTheme.colorScheme.background
    val shade = remember(base, home) {
        if (home) Brush.verticalGradient(0f to base, .12f to base.copy(alpha = .88f),
            .24f to Color.Black.copy(alpha = .64f), .40f to Color.Transparent,
            .57f to Color.Black.copy(alpha = .16f), .76f to base.copy(alpha = .84f), 1f to base)
        else Brush.verticalGradient(0f to base.copy(.42f), .28f to Color.Transparent,
            .55f to Color.Black.copy(.10f), .84f to base.copy(.75f), 1f to base)
    }
    Box(modifier.background(base).padding(top = if (home) 42.dp else 0.dp, bottom = if (home) 72.dp else 0.dp)) {
        if (failed) Artwork(api, item, Modifier.matchParentSize(), 720, badges = false)
        else AsyncImage(request, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            alignment = if (item.Type == "Movie") BiasAlignment(.34f, 0f) else Alignment.Center, onError = { failed = true })
        Box(Modifier.matchParentSize().background(shade))
    }
}

@Composable
internal fun Wordmark(api: Jellyfin, item: Item) {
    val route by api.route.collectAsState()
    val name = item.SeriesName ?: item.Name
    val owner = item.ParentLogoItemId ?: item.SeriesId ?: item.Id
    val context = LocalContext.current
    val logo = remember(route, owner, item) {
        val tag = item.ParentLogoImageTag ?: item.ImageTags?.get("Logo").orEmpty()
        ImageRequest.Builder(context).data("$route/Items/$owner/Images/Logo?maxWidth=800&maxHeight=340&tag=$tag")
            .size(800, 340).transformations(TrimLogo)
            .addHeader("Authorization", api.authorization).build()
    }
    var loaded by remember(logo) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(.75f).height(58.dp), Alignment.BottomCenter) {
        if (!loaded || !LocalPreferences.current.showLogos) Text(name, fontWeight = FontWeight.Bold, fontSize = 29.sp, lineHeight = 31.sp,
            color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (LocalPreferences.current.showLogos) AsyncImage(logo, name, Modifier.matchParentSize(), alignment = Alignment.BottomCenter,
            contentScale = ContentScale.Fit, onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

@Composable
private fun Spotlight(api: Jellyfin, items: List<Item>, resume: Boolean, play: (String) -> Unit, details: (Item) -> Unit) {
    val pager = rememberPagerState { items.size }
    val height = if (LocalPreferences.current.heroCompact) 350.dp else (LocalConfiguration.current.screenWidthDp * 1.14f).coerceIn(390f, 490f).dp
    // At most three pages. Stage neighbors after first paint so drags reuse measured content.
    var prepared by remember { mutableIntStateOf(0) }
    LaunchedEffect(items.size) {
        for (distance in 1 until items.size) {
            delay(180)
            snapshotFlow { !pager.isScrollInProgress }.first { it }
            prepared = distance
        }
    }
    val fling = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(225,
        easing = androidx.compose.animation.core.LinearOutSlowInEasing))
    HorizontalPager(pager, modifier = Modifier.fillMaxWidth(), key = { items[it].Id },
        flingBehavior = fling, overscrollEffect = null,
        beyondViewportPageCount = prepared.coerceAtMost(items.lastIndex)) { index ->
        val item = items[index]
        // Reuse the composed artwork and gradients when scrolling the rows beneath it.
        // Avoid full-size backing textures on tablets and high-resolution displays.
        val cachePage = with(LocalDensity.current) {
            LocalConfiguration.current.screenWidthDp.dp.toPx() * height.toPx() <= 1_500_000f
        }
        val layer = if (cachePage) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen) else Modifier
        Box(Modifier.fillMaxWidth().heightIn(min = height).then(layer), contentAlignment = Alignment.BottomCenter) {
            CinemaArt(api, item, Modifier.matchParentSize(), home = true)
            Column(Modifier.fillMaxWidth().padding(top = 150.dp, bottom = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Wordmark(api, item)
                val remaining = ((item.RunTimeTicks ?: 0L) / 10000 - item.position + 59999) / 60000
                val meta = listOfNotNull(item.code.ifBlank { null }, item.Name.takeIf { item.SeriesId != null },
                    if (resume && remaining > 0) "$remaining min left" else item.ProductionYear?.toString())
                Text(meta.joinToString("  ·  "), Modifier.padding(16.dp, 8.dp), fontSize = 13.sp,
                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (resume && LocalPreferences.current.showProgress) {
                    Box(Modifier.fillMaxWidth(.72f).height(4.dp).clip(CircleShape).background(Color.White.copy(.2f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(item.progress).background(accent))
                    }
                }
                Row(Modifier.widthIn(max = 420.dp).fillMaxWidth(.78f).padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val shape = RoundedCornerShape(14.dp)
                    val button = Modifier.weight(1f).heightIn(min = 47.dp)
                    if (item.Type != "Series") Button({ play(item.Id) }, button, shape = shape, contentPadding = PaddingValues(6.dp)) {
                        Icon(Icons.Default.PlayArrow, null)
                        Text(if (resume) "Resume" else "Play", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton({ details(item) }, button, shape = shape, contentPadding = PaddingValues(6.dp),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White.copy(.09f), contentColor = Color.White)) {
                        Icon(Icons.Default.Info, null, Modifier.size(18.dp))
                        Text("Details", Modifier.padding(start = 6.dp), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    if (items.size > 1) Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.Center) {
        repeat(items.size) { i ->
            val color = accent
            Canvas(Modifier.size(14.dp, 8.dp)) {
                drawCircle(if (pager.currentPage == i) color else Color.White.copy(.35f), 3.dp.toPx())
            }
        }
    }
}

// Some library logos have large transparent margins. Crop once in Coil's worker and cache the result.
private object TrimLogo : coil.transform.Transformation {
    override val cacheKey = "litefin.trimLogo.1"
    override suspend fun transform(input: android.graphics.Bitmap, size: coil.size.Size): android.graphics.Bitmap {
        if (!input.hasAlpha()) return input
        val line = IntArray(input.width)
        var left = input.width
        var top = input.height
        var right = -1
        var bottom = -1
        for (y in 0 until input.height) {
            input.getPixels(line, 0, input.width, 0, y, input.width, 1)
            val start = line.indexOfFirst { it ushr 24 > 24 }
            if (start == -1) continue
            top = minOf(top, y)
            bottom = y
            left = minOf(left, start)
            right = maxOf(right, line.indexOfLast { it ushr 24 > 24 })
        }
        if (right < left) return input
        return android.graphics.Bitmap.createBitmap(input, left, top, right - left + 1, bottom - top + 1)
    }
}
