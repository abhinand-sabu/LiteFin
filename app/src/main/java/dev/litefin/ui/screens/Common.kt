package dev.litefin.ui.screens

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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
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
import dev.litefin.R
import dev.litefin.data.prefs.LocalPreferences
import dev.litefin.data.api.*
import kotlinx.coroutines.delay

val accent @Composable get() = MaterialTheme.colorScheme.primary
val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
@OptIn(ExperimentalLayoutApi::class)
val safe: Modifier
    @Composable get() {
        // A landscape cutout can remain in the last inset dispatch during rotation.
        val portrait = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val bars = WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)
        val top = (LocalContext.current as? dev.litefin.MainActivity)?.portraitTop ?: 0
        val insets = if (portrait) bars.union(WindowInsets(top = top)) else bars
        return Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(
            if (portrait) insets.only(WindowInsetsSides.Vertical) else insets
        )
    }

@Composable
fun LoginScreen(model: SessionModel) {
    var primary by rememberSaveable(model.saved) { mutableStateOf(model.saved?.primary.orEmpty()) }
    var fallback by rememberSaveable(model.saved) { mutableStateOf(model.saved?.fallback.orEmpty()) }
    var name by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val ready = name.isNotBlank() && primary.isNotBlank() && !model.busy
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = {
        keyboard?.hide()
        if (ready) model.login(primary, fallback, name, password)
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
        listOf(Color(0xFF201839), Color.Black, Color.Black)))) {
        Column(safe.verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Column(Modifier.widthIn(max = 430.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Brand()
                Spacer(Modifier.height(6.dp))
                Text("Connect to Jellyfin", fontWeight = FontWeight.Bold, fontSize = 27.sp)
                val field = Modifier.fillMaxWidth()
                val corners = RoundedCornerShape(14.dp)
                val urlKeys = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                OutlinedTextField(primary, { primary = it }, field, singleLine = true, shape = corners,
                    label = { Text("Primary server URL") }, placeholder = { Text("http://192.168.1.7:8096") },
                    keyboardOptions = urlKeys)
                OutlinedTextField(fallback, { fallback = it }, field, singleLine = true, shape = corners,
                    label = { Text("Fallback URL (optional)") }, placeholder = { Text("Tailscale or remote URL") },
                    keyboardOptions = urlKeys)
                OutlinedTextField(name, { name = it }, field, singleLine = true, shape = corners,
                    label = { Text("Username") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                OutlinedTextField(password, { password = it }, field, singleLine = true, shape = corners,
                    label = { Text("Password") }, trailingIcon = {
                        TextButton({ show = !show }) { Text(if (show) "Hide" else "Show") }
                    }, visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }))
                model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(submit, field.height(52.dp), enabled = ready, shape = corners) {
                    if (model.busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else Text("Sign in", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                if (model.saved != null && !model.busy) TextButton(model::restore) { Text("Retry saved session") }
            }
        }
    }
}

@Composable
fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.cinema_mark), null, Modifier.size(26.dp))
        Text("LiteFin", Modifier.padding(start = 8.dp), fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-.5).sp)
    }
}

@Composable
fun Header(title: String, back: () -> Unit, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(title, Modifier.weight(1f), fontSize = 22.sp, letterSpacing = (-.6).sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        action()
    }
}

@Composable
fun Notice(message: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = muted)
        retry?.let { TextButton(it) { Text("Retry") } }
    }
}

@Composable
fun <T : Any> Load(name: String, key: Any, fetch: suspend () -> T, loading: (@Composable () -> Unit)? = null, content: @Composable (T) -> Unit) {
    val model = viewModel<ContentModel<T>>(key = name)
    LaunchedEffect(key) { model.load(key, retain = name == "home" || name == "detail" || name == "recent", fetch = fetch) }
    val error = model.error
    val value = model.value
    when {
        error != null && value != null && name in listOf("home", "recent") -> {
            Column {
                Notice(error) { model.load(key, true, retain = true, fetch = fetch) }
                content(value)
            }
        }
        error != null -> Notice(error) { model.load(key, true, fetch = fetch) }
        value == null && loading != null -> loading()
        value == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
        }
        else -> content(value)
    }
}

@Composable
private fun LibraryThumb(item: Item) {
    val kind = (item.CollectionType ?: item.Name).lowercase()
    val isMovies = kind.contains("movie")
    val isShows = kind.contains("tv") || kind.contains("show") || kind.contains("series")
    val colors = when {
        isMovies -> listOf(Color(0xFF3A1838), Color(0xFF1D132B), Color(0xFF101016))
        isShows -> listOf(Color(0xFF132E42), Color(0xFF1A1F38), Color(0xFF101016))
        else -> listOf(Color(0xFF26203A), Color(0xFF181624), Color(0xFF101016))
    }
    val tint = when {
        isMovies -> Color(0xFFFF8BA7)
        isShows -> Color(0xFF7AD7F0)
        else -> accent
    }
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(colors)), Alignment.Center) {
        Canvas(Modifier.size(44.dp)) {
            val s = size.width / 24f
            if (isMovies) {
                // Film strip / clapperboard glyph
                drawRoundRect(tint, Offset(2f * s, 4f * s), Size(20f * s, 16f * s),
                    CornerRadius(2.5f * s), style = Stroke(1.8f * s))
                drawLine(tint, Offset(2f * s, 9f * s), Offset(22f * s, 9f * s), 1.6f * s)
                for (x in listOf(7f, 12f, 17f)) {
                    drawLine(tint, Offset(x * s, 4f * s), Offset((x - 1.5f) * s, 9f * s), 1.5f * s)
                }
            } else if (isShows) {
                // TV screen with stand glyph
                drawRoundRect(tint, Offset(2f * s, 4f * s), Size(20f * s, 13f * s),
                    CornerRadius(2.5f * s), style = Stroke(1.8f * s))
                drawLine(tint, Offset(8f * s, 20f * s), Offset(16f * s, 20f * s), 1.8f * s, cap = StrokeCap.Round)
                drawLine(tint, Offset(12f * s, 17f * s), Offset(12f * s, 20f * s), 1.8f * s)
            } else {
                // Media folder glyph
                drawRoundRect(tint, Offset(2f * s, 6f * s), Size(20f * s, 14f * s),
                    CornerRadius(2.5f * s), style = Stroke(1.8f * s))
                drawLine(tint, Offset(2f * s, 10f * s), Offset(22f * s, 10f * s), 1.6f * s)
            }
        }
        val tag = when {
            isMovies -> "MOVIES"
            isShows -> "TV SHOWS"
            else -> "LIBRARY"
        }
        Text(tag, Modifier.align(Alignment.BottomStart).padding(10.dp),
            color = tint.copy(alpha = 0.85f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
fun Artwork(api: Jellyfin, item: Item, modifier: Modifier, width: Int = 320, backdrop: Boolean = false, badges: Boolean = true) {
    val context = LocalContext.current
    val limit = (width * LocalPreferences.current.artwork.scale).toInt()
    val library = item.Type == "CollectionFolder" || item.Type == "UserView"
    val route by api.route.collectAsState()
    val primary = remember(api, route, item, limit, backdrop) { api.image(item, limit, backdrop) }
    if (library) {
        val cover = when ((item.CollectionType ?: item.Name).lowercase()) {
            "movies", "movie" -> R.drawable.library_movies
            "tvshows", "shows", "series", "tv shows" -> R.drawable.library_shows
            else -> null
        }
        if (cover != null) {
            Image(painterResource(cover), null, modifier.clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
            return
        }
    }
    val fallback = if (item.Type == "Movie") R.drawable.library_movies else null
    // Jellyfin can serve a generated image even when Views omits ImageTags.
    var useFallback by remember(primary) { mutableStateOf(false) }
    val url = if (useFallback) fallback else primary
    val request = remember(url, api, useFallback) {
        ImageRequest.Builder(context).data(url).apply {
            if (!useFallback) addHeader("Authorization", api.authorization)
        }.build()
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        var missing by remember(url) { mutableStateOf(false) }
        var loading by remember(url) { mutableStateOf(backdrop && width >= 960) }
        AsyncImage(request, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            onSuccess = { loading = false },
            onError = {
                if (!useFallback && fallback != null) useFallback = true
                else { loading = false; missing = true }
            })
        if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(26.dp), strokeWidth = 2.dp)
        if (missing) {
            if (library) LibraryThumb(item)
            else Image(painterResource(R.drawable.logo), null, Modifier.align(Alignment.Center).size(40.dp))
        }
        if (badges && LocalPreferences.current.showWatched && item.UserData?.Played == true) Icon(Icons.Default.CheckCircle, "Watched",
            Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.Black, RoundedCornerShape(50)), tint = accent)
        if (badges && LocalPreferences.current.showProgress && item.progress > 0) LinearProgressIndicator({ item.progress },
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp))
    }
}

@Composable
fun Tile(api: Jellyfin, item: Item, wide: Boolean, open: (Item) -> Unit) {
    Column(Modifier.clickable { open(item) }) {
        Artwork(api, item, Modifier.fillMaxWidth().aspectRatio(if (wide) 1.77f else 0.67f),
            if (wide) 480 else 320, wide)
        if (!wide && !LocalPreferences.current.posterLabels) return@Column
        Text(item.SeriesName ?: item.Name, Modifier.padding(top = 6.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        val subtitle = if (item.code.isNotBlank()) "${item.code}  ${item.Name}" else item.ProductionYear?.toString()
        if (subtitle != null) Text(subtitle, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
    }
}
