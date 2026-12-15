package dev.litefin.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import coil.imageLoader
import dev.litefin.data.api.*
import dev.litefin.data.prefs.*
import kotlinx.coroutines.*

private enum class Group(val title: String, val icon: ImageVector) {
    Account("Server & account", Icons.Default.AccountCircle),
    Look("Appearance", Icons.Default.Edit),
    Browse("Home & libraries", Icons.Default.Home),
    Video("Playback", Icons.Default.PlayArrow),
    Gestures("Controls & gestures", Icons.Default.Phone),
    Online("Online subtitles", Icons.Default.Search),
    Audio("Audio", Icons.Default.Notifications),
    Text("Subtitles", Icons.Default.Create),
    Storage("Artwork & storage", Icons.Default.Settings)
}

private fun Group.matches(query: String): Boolean {
    val options = when (this) {
        Group.Account -> "logout log out sign in fallback primary address connection tailscale"
        Group.Look -> "theme accent color OLED charcoal dark rotation orientation browsing"
        Group.Browse -> "watched progress badges poster grid columns continue watching next up hide"
        Group.Video -> "heat temperature thermal battery stream quality transcoding fallback HEVC autoplay resume fit zoom fullscreen rotation orientation speed"
        Group.Gestures -> "hold press speed 2x 2× buttons swipe skip double tap seek brightness volume animation hide time sensitivity"
        Group.Audio -> "volume language sound"
        Group.Text -> "captions CC track language bold background outline size height yellow color"
        Group.Online -> "search provider automatic match language download translations captions"
        Group.Storage -> "downloads folder sd card resolution size image data saver cache thumbnail poster"
    }
    return query.trim().split(" ").all { "$title $options".contains(it, ignoreCase = true) }
}

@Composable
private fun GroupIcon(group: Group) {
    Box(Modifier.size(42.dp).background(accent.copy(alpha = .12f), RoundedCornerShape(14.dp)), Alignment.Center) {
        if (group == Group.Text) Text("CC", color = accent, fontWeight = FontWeight.Bold)
        else Icon(group.icon, null, tint = accent)
    }
}

@Composable
private fun Block(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer,
        RoundedCornerShape(20.dp)).padding(vertical = 4.dp), content = content)
}

@Composable
private fun Label(text: String) {
    Text(text, Modifier.padding(start = 4.dp, top = 18.dp, bottom = 9.dp),
        color = accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
}

@Composable
private fun RowText(title: String, subtitle: String) {
    Column {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (subtitle.isNotBlank()) Text(subtitle, color = muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
fun SettingsHome(api: Jellyfin, model: SessionModel, open: (String) -> Unit, back: () -> Unit) {
    val p = LocalPreferences.current
    var reset by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    Column(safe) {
        Header("Settings", back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) content@{
            @Composable fun Link(group: Group, subtitle: String) {
                Row(Modifier.fillMaxWidth().clickable { open(group.name) }.padding(14.dp, 13.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    GroupIcon(group)
                    Box(Modifier.weight(1f)) { RowText(group.title, subtitle) }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = muted)
                }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 14.dp),
                singleLine = true, shape = RoundedCornerShape(18.dp), placeholder = { Text("Search settings") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Clear, "Clear") }
                })
            if (query.isNotBlank()) {
                val matches = Group.entries.filter { it.matches(query) }
                if (matches.isEmpty()) Notice("No settings found")
                else Block { matches.forEach { Link(it, "") } }
                return@content
            }
            Block { Link(Group.Account, api.base) }
            Label("Your library")
            Block {
                Link(Group.Look, "${if (p.oled) "OLED black" else "Charcoal"} · ${p.accent.name}")
                Link(Group.Browse, "${p.columns} posters per row · ${p.browsing.label}")
            }
            Label("Player")
            Block {
                Link(Group.Video, "${p.playback.label} · ${p.quality.title} · ${p.speed}×")
                Link(Group.Gestures, "${p.step}s skip · ${p.timeout}s timeout")
                Link(Group.Audio, "${p.audio.label} · ${p.volume}% volume")
            }
            Label("Captions")
            Block {
                Link(Group.Text, "${p.captions.label} · ${p.subtitle.label}")
                Link(Group.Online, "${p.searchLanguage.label} · ${p.online.label}")
            }
            Label("Device")
            Block { Link(Group.Storage, "${p.artwork.label} · Downloads and cache") }
            TextButton({ reset = true }, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)) {
                Text("Restore default settings")
            }
            Text("LiteFin  v${dev.litefin.BuildConfig.VERSION_NAME}", Modifier.align(Alignment.CenterHorizontally).padding(bottom = 26.dp),
                fontSize = 12.sp, color = muted)
        }
    }
    if (reset) Confirm("Restore defaults?", "Your server and sign-in will stay connected.", "Restore",
        { reset = false }) { model.update(Preferences()) }
}

@Composable
private fun Confirm(title: String, body: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(body) },
        confirmButton = { TextButton({ dismiss(); confirm() }) { Text(action) } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable
private fun Toggle(title: String, value: Boolean, note: String = "", change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = change)
        .padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(end = 12.dp)) { RowText(title, note) }
        Switch(value, onCheckedChange = null)
    }
}

@Composable
private fun <T> Pick(title: String, value: T, choices: List<T>, label: (T) -> String, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { expanded = true }.padding(16.dp, 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { RowText(title, label(value)) }
        Icon(Icons.Default.ArrowDropDown, null, tint = accent)
    }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false }, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                choices.forEach { choice ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(choice == value,
                        role = Role.RadioButton, onClick = { expanded = false; change(choice) }),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(choice == value, null)
                        Text(label(choice), Modifier.padding(start = 12.dp))
                    }
                }
            }
        }, confirmButton = { TextButton({ expanded = false }) { Text("Cancel") } })
}

@Composable
fun SettingsPage(name: String, api: Jellyfin, model: SessionModel, back: () -> Unit, downloads: () -> Unit) {
    val group = Group.valueOf(name)
    val p = LocalPreferences.current
    fun save(value: Preferences) = model.update(value)
    Column(safe) {
        Header(group.title, back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            when (group) {
                Group.Account -> {
                    Label("Connected server")
                    Block {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            RowText("Current connection", api.base)
                            RowText("Primary", model.saved?.primary.orEmpty())
                            RowText("Fallback", model.saved?.fallback?.ifBlank { "Not configured" }.orEmpty())
                        }
                    }
                    var confirm by remember { mutableStateOf(false) }
                    OutlinedButton({ confirm = true }, Modifier.padding(top = 18.dp).fillMaxWidth()) {
                        Text("Log out or change server")
                    }
                    if (confirm) Confirm("Log out?", "You’ll need to sign in again. Preferences will stay on this device.",
                        "Log out", { confirm = false }, model::logout)
                }
                Group.Look -> {
                    Label("Theme")
                    Block {
                        Toggle("OLED black", p.oled, "Turn off for a charcoal background.") { save(p.copy(oled = it)) }
                        Text("Accent · ${p.accent.name}", Modifier.padding(horizontal = 16.dp))
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                            Accent.entries.forEach { color ->
                                Box(Modifier.size(48.dp).selectable(p.accent == color, role = Role.RadioButton,
                                    onClick = { save(p.copy(accent = color)) }).semantics { contentDescription = color.name },
                                    Alignment.Center) {
                                    Box(Modifier.size(34.dp).background(Color(color.color), CircleShape))
                                    if (p.accent == color) Icon(Icons.Default.Check, null, tint = Color.Black)
                                }
                            }
                        }
                    }
                    Label("Rotation")
                    Block { Pick("Browsing and after playback", p.browsing, Orientation.entries, { it.label }) {
                        save(p.copy(browsing = it)) } }
                }
                Group.Browse -> {
                    Label("Home rows")
                    Block {
                        Toggle("Continue Watching", p.resumeRow) { save(p.copy(resumeRow = it)) }
                        Toggle("Next Up", p.nextRow) { save(p.copy(nextRow = it)) }
                        Toggle("Libraries first", p.librariesFirst) { save(p.copy(librariesFirst = it)) }
                        Toggle("Hide Next Up when empty", p.hideEmpty) { save(p.copy(hideEmpty = it)) }
                    }
                    Label("Artwork badges")
                    Block {
                        Toggle("Watch progress", p.showProgress) { save(p.copy(showProgress = it)) }
                        Toggle("Watched checkmarks", p.showWatched) { save(p.copy(showWatched = it)) }
                    }
                    Label("Library and search")
                    Block { Pick("Posters per row", p.columns, (2..6).toList(), { "$it columns" }) {
                        save(p.copy(columns = it)) } }
                }
                Group.Video -> {
                    Label("Streaming")
                    Block {
                        Pick("Starting quality", p.quality, Quality.entries,
                            { if (it == Quality.Original) "Original · Direct play" else it.title }) { save(p.copy(quality = it)) }
                        if (p.quality == Quality.Original) Toggle("Convert HEVC before playback", p.convertHevc,
                            "Start H.265 videos at 4 Mb/s in H.264. Requires server transcoding.") {
                            save(p.copy(convertHevc = it)) }
                        Toggle("Reduce heat", p.thermalLimit,
                            "Use hardware video decoding. Jellyfin may convert unsupported video to H.264. Severe heat can lower quality to 720p.") {
                            save(p.copy(thermalLimit = it))
                        }
                        Toggle("Automatic fallback", p.autoFallback, "Use 720p at 4 Mb/s for unsupported formats. Restore a working stream if a quality change fails.") {
                            save(p.copy(autoFallback = it)) }
                        Toggle("Resume saved progress", p.resume) { save(p.copy(resume = it)) }
                        Toggle("Play next episode", p.autoplay) { save(p.copy(autoplay = it)) }
                    }
                    Label("Screen and speed")
                    Block {
                        Pick("Fullscreen orientation", p.playback, Orientation.entries, { it.label }) { save(p.copy(playback = it)) }
                        Toggle("Zoom to fill", p.zoom) { save(p.copy(zoom = it)) }

                        Pick("Playback speed", p.speed, listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f), { "$it×" }) { save(p.copy(speed = it)) }
                    }
                }
                Group.Gestures -> {
                    Label("Vertical swipes")
                    Block {
                        Toggle("Swipe to adjust", p.sliders, "Slide up to increase or down to decrease. The indicator fades after release.") {
                            save(p.copy(sliders = it))
                        }
                        if (p.sliders) {
                            Toggle("Swap sides", p.swapSides,
                                if (p.swapSides) "Left for volume, right for brightness." else "Left for brightness, right for volume.") {
                                save(p.copy(swapSides = it))
                            }
                            Pick("Swipe sensitivity", p.swipeRange, listOf(95,70,45),
                                { when (it) { 95 -> "Gentle"; 45 -> "Fast"; else -> "Balanced" } }) { save(p.copy(swipeRange = it)) }
                        }
                    }
                    Label("Playback gestures")
                    Block {
                        Toggle("Show skip buttons", p.showSkip) { save(p.copy(showSkip = it)) }
                        Toggle("Hold for fast speed", p.holdToSpeed, "Release to return to your selected speed.") {
                            save(p.copy(holdToSpeed = it))
                        }
                        if (p.holdToSpeed) {
                            Pick("Hold speed", p.holdSpeed, listOf(1.25f, 1.5f, 1.75f, 2f),
                                { if (it == 2f) "2×" else "$it×" }) { save(p.copy(holdSpeed = it)) }
                        }
                        Toggle("Double-tap to seek", p.doubleTap) { save(p.copy(doubleTap = it)) }
                        Pick("Skip interval", p.step, listOf(5,10,15,20,30,60), { "$it seconds" }) { save(p.copy(step = it)) }
                    }
                    Label("Overlay")
                    Block {
                        Toggle("Animate controls", p.animateControls, "Use a short fade when showing and hiding controls.") {
                            save(p.copy(animateControls = it))
                        }
                        Toggle("Show estimated finish time", p.endsAt) { save(p.copy(endsAt = it)) }
                        Pick("Hide controls after", p.timeout, listOf(2,3,4,5,8,10,15), { "$it seconds" }) { save(p.copy(timeout = it)) }
                    }
                }
                Group.Online -> {
                    DirectAccount(api)
                    Label("Subtitle providers")
                    Block {
                        Pick("Automatic search", p.online, OnlineMode.entries, { it.label }) { save(p.copy(online = it)) }
                        Pick("Search language", p.onlineLanguage, Language.entries,
                            { if (it == Language.Default) "Follow subtitles (${p.copy(onlineLanguage = Language.Default).searchLanguage.label})" else it.label }) {
                            save(p.copy(onlineLanguage = it))
                        }
                    }
                    if (p.captions == Captions.Off) Text("Automatic search is paused while subtitles are off.",
                        Modifier.padding(14.dp), color = accent)
                    if (p.online != OnlineMode.Manual) {
                        Label("Automatic selection")
                        Block {
                            Toggle("Exact matches only", p.exactOnly, "Require a matching video file hash.") { save(p.copy(exactOnly = it)) }
                            Toggle("Allow machine translations", p.allowTranslated) { save(p.copy(allowTranslated = it)) }
                        }
                    }
                    Label("How it works")
                    Text("Streaming search uses providers configured on your Jellyfin server and requires subtitle permissions. Providers may receive details about the video. Files are used only for the current playback.",
                        Modifier.padding(8.dp), color = muted)
                    Text("In the player, tap CC and choose Find online to replace a poor track or try another language.",
                        Modifier.padding(8.dp), color = muted)
                }
                Group.Audio -> {
                    Label("Playback defaults")
                    Block {
                        Pick("Preferred language", p.audio, Language.entries, { it.label }) { save(p.copy(audio = it)) }
                        Pick("Player volume", p.volume, (0..100 step 10).toList(), { "$it%" }) { save(p.copy(volume = it)) }
                    }
                    Text("Player volume leaves system volume unchanged.", Modifier.padding(12.dp), color = muted)
                }
                Group.Text -> {
                    Label("Preview")
                    Box(Modifier.fillMaxWidth().height(130.dp).background(Color(0xff393c50), RoundedCornerShape(18.dp)),
                        Alignment.BottomCenter) {
                        Text("One more episode.", Modifier.padding(bottom = (130 * p.bottom / 100).dp)
                            .background(if (p.background) Color.Black.copy(alpha = .65f) else Color.Transparent).padding(3.dp),
                            fontWeight = if (p.boldText) FontWeight.Bold else FontWeight.Normal,
                            style = androidx.compose.ui.text.TextStyle(shadow = if (p.subtitleOutline)
                                androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 4f) else null),
                            color = if (p.yellow) Color(0xffffe066) else Color.White, fontSize = (16 * p.size).sp)
                    }
                    Label("Tracks")
                    Block {
                        Pick("Show subtitles", p.captions, Captions.entries, { it.label }) { save(p.copy(captions = it)) }
                        Pick("Preferred language", p.subtitle, Language.entries, { it.label }) { save(p.copy(subtitle = it)) }
                    }
                    Label("Style")
                    Block {
                        Pick("Text size", p.size, listOf(.75f,1f,1.25f,1.5f,1.75f,2f), { "${(it*100).toInt()}%" }) { save(p.copy(size = it)) }
                        Pick("Height above bottom", p.bottom, listOf(5,10,15,20,25,30), { "$it%" }) { save(p.copy(bottom = it)) }
                        Toggle("Bold text", p.boldText) { save(p.copy(boldText = it)) }
                        Toggle("Text outline", p.subtitleOutline) { save(p.copy(subtitleOutline = it)) }
                        Toggle("Yellow text", p.yellow) { save(p.copy(yellow = it)) }
                        Toggle("Dark background", p.background) { save(p.copy(background = it)) }
                    }
                }
                Group.Storage -> {
                    Label("Offline video")
                    Block {
                        TextButton(downloads, Modifier.fillMaxWidth()) { Text("Downloads and save folder") }
                    }
                    Storage(p, ::save)
                }
            }
            model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(36.dp))
        }
    }
}

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable
private fun Storage(p: Preferences, save: (Preferences) -> Unit) {
    val loader = LocalContext.current.imageLoader
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf("Checking…") }
    var clear by remember { mutableStateOf(false) }
    LaunchedEffect(loader) {
        val bytes = withContext(Dispatchers.IO) { loader.diskCache?.size ?: 0L }
        size = "%.1f MB".format(bytes / 1048576.0)
    }
    Label("Data usage")
    Block {
        Pick("Artwork resolution", p.artwork, ArtworkSize.entries, { it.label }) { save(p.copy(artwork = it)) }
        Text("Data saver requests smaller images for faster browsing on slow connections.",
            Modifier.padding(16.dp), color = muted)
    }
    Label("Cached artwork")
    Block {
        Column(Modifier.padding(16.dp)) {
            RowText(size, "Up to 192 MB on this device")
            TextButton({ clear = true }) { Text("Clear artwork cache") }
        }
    }
    if (clear) Confirm("Clear artwork?", "Posters and thumbnails will download again as you browse.",
        "Clear cache", { clear = false }) {
        scope.launch {
            loader.memoryCache?.clear()
            size = withContext(Dispatchers.IO) {
                try { loader.diskCache?.clear(); "0 MB" }
                catch (_: java.io.IOException) { "Couldn’t clear cache" }
            }
        }
    }
}

@Composable
private fun DirectAccount(api: Jellyfin) {
    val context = LocalContext.current.applicationContext
    val provider = remember(api) { DirectSubs(context, api.account) }
    var enabled by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(provider) { enabled = provider.enabled() }
    Label("Direct OpenSubtitles")
    Block {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Search directly from downloaded videos with internet, even when Jellyfin is offline. OpenSubtitles receives the title and episode details. Your API key and login are encrypted on this device.", color = muted)
            if (enabled) TextButton({ scope.launch { provider.clear(); enabled = false; status = "" } }) { Text("Disconnect OpenSubtitles") }
            else if (!edit) TextButton({ edit = true }) { Text("Connect account") }
            else {
                val mask = androidx.compose.ui.text.input.PasswordVisualTransformation()
                OutlinedTextField(key, { key = it }, label = { Text("Consumer API key") }, singleLine = true, visualTransformation = mask)
                OutlinedTextField(user, { user = it }, label = { Text("OpenSubtitles username") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = mask)
                Button({
                    busy = true
                    scope.launch {
                        try {
                            provider.configure(ProviderLogin(key.trim(), user.trim(), password))
                            password = ""; key = ""; user = ""; status = ""; enabled = true; edit = false
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = "Couldn’t connect. Check your API key, account and network." }
                        finally { busy = false }
                    }
                }, enabled = !busy && key.isNotBlank() && user.isNotBlank() && password.isNotEmpty()) {
                    Text(if (busy) "Checking…" else "Verify and save")
                }
            }
            if (status.isNotEmpty()) Text(status)
        }
    }
}
