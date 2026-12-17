package dev.litefin.data.prefs

import androidx.compose.runtime.compositionLocalOf
import dev.litefin.data.api.Quality
import dev.litefin.data.api.Item
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Orientation(val label: String) {
    Portrait("Portrait"), Landscape("Landscape"), System("System")
}

enum class Accent(val color: Long) {
    Iris(0xFFB9A6FF), Lagoon(0xFF63E1D1), Sky(0xFF80C8FF), Peach(0xFFFFB28D), Rose(0xFFFF9EBD)
}

enum class ArtworkSize(val label: String, val scale: Float) {
    Compact("Data saver", .65f), Standard("Balanced", 1f), Sharp("High detail", 1.5f)
}

enum class OnlineMode(val label: String) {
    Manual("Manual search only"), Missing("When a track is missing or fails"), Prefer("Prefer online tracks")
}

enum class Captions(val label: String) { Auto("Automatic"), Off("Off"), On("On") }

enum class Language(val label: String, val code: String?) {
    Default("Server default", null), English("English", "en"), Malayalam("Malayalam", "ml"),
    Hindi("Hindi", "hi"), Tamil("Tamil", "ta"), Telugu("Telugu", "te"),
    Spanish("Spanish", "es"), French("French", "fr"), Japanese("Japanese", "ja"), Korean("Korean", "ko")
}

@Serializable
data class Preferences(
    val browsing: Orientation = Orientation.Portrait,
    val playback: Orientation = Orientation.Landscape,
    val accent: Accent = Accent.Iris,
    val oled: Boolean = true,
    val columns: Int = 3,
    val resumeRow: Boolean = true,
    val nextRow: Boolean = true,
    val showProgress: Boolean = true,
    val showWatched: Boolean = true,
    val librariesFirst: Boolean = true,
    val heroCount: Int = 3,
    val heroCompact: Boolean = false,
    val showLogos: Boolean = true,
    val showRecent: Boolean = true,
    val compactRows: Boolean = false,
    val posterLabels: Boolean = true,
    val searchSuggestions: Boolean = true,
    val groupDownloads: Boolean = true,
    val localFrames: Boolean = true,
    val reduceMotion: Boolean = false,
    val pausedBuffer: Int = 150,
    val gestureInset: Int = 44,
    val holdFeedback: Boolean = true,
    val artwork: ArtworkSize = ArtworkSize.Standard,
    val quality: Quality = Quality.Original,
    val adaptive: Boolean = quality == Quality.Original,
    val convertHevc: Boolean = false,
    val thermalLimit: Boolean = true,
    val autoFallback: Boolean = true,
    val autoplay: Boolean = false,
    val resume: Boolean = true,
    val zoom: Boolean = false,
    val speed: Float = 1f,
    val step: Int = 10,
    val holdToSpeed: Boolean = true,
    val holdSpeed: Float = 2f,
    val doubleTap: Boolean = true,
    val timeout: Int = 4,
    val sliders: Boolean = true,
    val swapSides: Boolean = false,
    val swipeRange: Int = 70,
    val animateControls: Boolean = true,
    val endsAt: Boolean = true,
    val showSkip: Boolean = true,
    val online: OnlineMode = OnlineMode.Missing,
    val onlineLanguage: Language = Language.Default,
    val exactOnly: Boolean = false,
    val allowTranslated: Boolean = false,
    val subtitleOutline: Boolean = true,
    val boldText: Boolean = false,
    val audio: Language = Language.Default,
    val volume: Int = 100,
    val subtitle: Language = Language.Default,
    val timingItem: String? = null,
    val audioDelayMs: Int = 0,
    val textDelayMs: Int = 0,
    val captionItem: String? = null,
    val captionTrack: Int? = null,
    val captionFormat: String? = null,
    val captionLanguage: String? = null,
    val captions: Captions = Captions.Auto,
    val size: Float = 1f,
    val yellow: Boolean = false,
    val background: Boolean = false,
    val bottom: Int = 10
)

val LocalPreferences = compositionLocalOf { Preferences() }
private val codec = Json { ignoreUnknownKeys = true; coerceInputValues = true }

internal fun readPreferences(raw: String?, browsing: String?, playback: String?): Preferences {
    val legacy = Preferences(
        browsing = Orientation.entries.find { it.name == browsing } ?: Orientation.Portrait,
        playback = Orientation.entries.find { it.name == playback } ?: Orientation.Landscape
    )
    val p = raw?.let { runCatching { codec.decodeFromString<Preferences>(it) }.getOrNull() } ?: legacy
    return p.copy(heroCount = p.heroCount.coerceIn(0, 3), gestureInset = p.gestureInset.coerceIn(24, 80),
        pausedBuffer = p.pausedBuffer.coerceIn(55, 180), swipeRange = p.swipeRange.coerceIn(30,100), columns = p.columns.coerceIn(2, 6), volume = p.volume.coerceIn(0,100),
        step = p.step.coerceIn(5,60), timeout = p.timeout.coerceIn(2,15),
        speed = p.speed.coerceIn(.5f,2f), holdSpeed = p.holdSpeed.coerceIn(1.25f,2f), size = p.size.coerceIn(.5f,2f), bottom = p.bottom.coerceIn(0,45))
}

fun Language.matches(tag: String?): Boolean {
    if (code == null || tag.isNullOrBlank()) return false
    val lang = tag.substringBefore('-').lowercase()
    return lang == code || lang == java.util.Locale.forLanguageTag(code).isO3Language
}

fun Preferences.startingQuality(item: Item): Quality {
    if (quality != Quality.Original || !convertHevc) return quality
    val video = item.streams.firstOrNull { it.Type == "Video" }
    return if (video?.Codec?.lowercase() in setOf("hevc", "h265", "h.265")) Quality.HD else quality
}

val Preferences.searchLanguage: Language get() = when {
    onlineLanguage != Language.Default -> onlineLanguage
    subtitle != Language.Default -> subtitle
    else -> Language.English
}

internal fun Preferences.withCaptions(item: String, enabled: Boolean, language: String?,
                                     index: Int? = null, formatId: String? = null): Preferences {
    val known = Language.entries.firstOrNull { it.matches(language) }
    return copy(captions = if (enabled) Captions.On else Captions.Off,
        subtitle = known ?: subtitle, captionLanguage = language, captionItem = item,
        captionTrack = index, captionFormat = formatId)
}
