package dev.litefin

import android.app.Application
import android.app.Activity
import android.content.res.Configuration
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ViewCompat
import android.content.pm.ActivityInfo
import androidx.compose.ui.platform.LocalContext
import dev.litefin.data.prefs.*
import androidx.compose.ui.Alignment
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.*
import coil.*
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dev.litefin.data.api.*
import dev.litefin.ui.player.PlayerScreen
import dev.litefin.ui.screens.*
import dev.litefin.ui.theme.LiteTheme

class LiteFin : Application(), ImageLoaderFactory {
    override fun newImageLoader() = ImageLoader.Builder(this)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.18).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("art")).maxSizeBytes(192L * 1024 * 1024).build() }
        .respectCacheHeaders(false).crossfade(false).build()
}

class MainActivity : FragmentActivity() {
    // Some devices dispatch landscape insets to Compose as immersive mode ends.
    // Remember only a portrait measurement and take the maximum in the layout.
    var portraitTop by mutableIntStateOf(0)
        private set

    fun refreshPortraitTop() {
        val decor = window.decorView
        if (resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
            decor.width > decor.height) return
        val insets = if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsCompat.toWindowInsetsCompat(windowManager.currentWindowMetrics.windowInsets)
        } else ViewCompat.getRootWindowInsets(decor) ?: return
        val top = insets.getInsetsIgnoringVisibility(
            WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
        ).top
        if (top > 0) portraitTop = top
    }

    var pip by mutableStateOf(false)
        private set

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        window.decorView.post {
            window.decorView.requestApplyInsets()
            refreshPortraitTop()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
        window.decorView.isHapticFeedbackEnabled = false
        window.decorView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            refreshPortraitTop()
        }
        setContent {
            val session = viewModel<SessionModel>()
            CompositionLocalProvider(LocalPreferences provides session.preferences) {
                LiteTheme { App(session) }
            }
        }
    }
}

@Composable
private fun App(session: SessionModel) {
    if (session.restoring) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Brand() }
        return
    }
    val activity = LocalContext.current as Activity
    val api = session.api
    val nav = key(api) { rememberNavController() }
    val currentEntry by nav.currentBackStackEntryAsState()
    val fullscreen = api != null && currentEntry?.destination?.route in listOf("play/{id}", "offline/{id}")
    val orientation = if (fullscreen) session.preferences.playback else session.preferences.browsing
    LaunchedEffect(orientation) {
        activity.requestedOrientation = when (orientation) {
            Orientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Orientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Orientation.System -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    if (api == null) {
        LoginScreen(session)
        return
    }
    key(api) {
        var revision by remember { mutableIntStateOf(0) }
        val play: (String) -> Unit = { nav.navigate("play/$it") }
        val local: (String) -> Unit = { nav.navigate("offline/$it") }
        val open: (Item) -> Unit = {
            when (it.Type) {
                "CollectionFolder", "Folder", "UserView", "BoxSet" -> nav.navigate("library/${it.Id}")
                "Episode" -> play(it.Id)
                "Season" -> nav.navigate("detail/${it.SeriesId ?: it.Id}/Series")
                else -> nav.navigate("detail/${it.Id}/${it.Type.ifBlank { "Movie" }}")
            }
        }
        val back: () -> Unit = { nav.popBackStack() }
        val exitPlayer: () -> Unit = {
            if (nav.currentDestination?.route in listOf("play/{id}", "offline/{id}")) {
                if (!nav.popBackStack("home", inclusive = false)) {
                    nav.navigate("home") { launchSingleTop = true }
                }
            }
        }
        // Keep the underlying screen painted until the page above it is opaque.
        // Player navigation owns the orientation switch and must not overlap another screen.
        fun browsing(from: String?, to: String?) =
            from != null && to != null && listOf(from, to).none {
                it.startsWith("play/") || it.startsWith("offline/")
            }
        NavHost(nav, "home", Modifier.fillMaxSize(),
            enterTransition = {
                if (browsing(initialState.destination.route, targetState.destination.route))
                    fadeIn(tween(220)) + slideInHorizontally(tween(265)) { it / 10 }
                else EnterTransition.None
            },
            exitTransition = {
                if (browsing(initialState.destination.route, targetState.destination.route))
                    slideOutHorizontally(tween(265)) { -it / 18 }
                else ExitTransition.None
            },
            popEnterTransition = {
                if (browsing(initialState.destination.route, targetState.destination.route))
                    slideInHorizontally(tween(235)) { -it / 18 }
                else EnterTransition.None
            },
            popExitTransition = {
                if (browsing(initialState.destination.route, targetState.destination.route))
                    fadeOut(tween(205)) + slideOutHorizontally(tween(235)) { it / 10 }
                else ExitTransition.None
            }) {
            composable("home") {
                if (session.offline) DownloadsScreen(api, null, local, { activity.finish() }, session)
                else HomeScreen(api, revision, open, { nav.navigate("library/$it") },
                    { nav.navigate("search") }, { nav.navigate("settings") }, { nav.navigate("downloads") })
            }
            composable("downloads") { DownloadsScreen(api, null, local, back) }
            composable("save/{id}") { DownloadsScreen(api, it.arguments!!.getString("id"), local, back) }
            composable("offline/{id}") {
                var current by rememberSaveable { mutableStateOf(it.arguments!!.getString("id")!!) }
                key(current) { PlayerScreen(api, current, exitPlayer, { current = it }, { revision++ }, true) }
            }
            composable("settings") {
                SettingsHome(api, session, { nav.navigate("settings/$it") }, back)
            }
            composable("settings/{group}") {
                SettingsPage(it.arguments!!.getString("group")!!, api, session, back) { nav.navigate("downloads") }
            }
            composable("search") { SearchScreen(api, open, back) }
            composable("library/{id}") { LibraryScreen(api, it.arguments!!.getString("id")!!, open, back) }
            composable("detail/{id}/{kind}") { entry ->
                val args = requireNotNull(entry.arguments)
                DetailScreen(api, args.getString("id")!!, args.getString("kind")!!, revision, play, back,
                    { item -> nav.navigate("detail/${item.Id}/${item.Type}") }) { nav.navigate("save/$it") }
            }
            composable("play/{id}") {
                var current by rememberSaveable { mutableStateOf(it.arguments!!.getString("id")!!) }
                PlayerScreen(api, current, exitPlayer, { next -> current = next }, { revision++ })
            }
        }
    }
}
