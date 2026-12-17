package dev.litefin.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import dev.litefin.data.prefs.LocalPreferences
import androidx.compose.ui.hapticfeedback.*
import androidx.compose.ui.platform.LocalHapticFeedback

private val silent = object : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

@Composable
fun LiteTheme(content: @Composable () -> Unit) {
    val prefs = LocalPreferences.current
    val base = if (prefs.oled) Color.Black else Color(0xff12141b)
    val tint = Color(prefs.accent.color)
    CompositionLocalProvider(LocalHapticFeedback provides silent) {
        MaterialTheme(colorScheme = darkColorScheme(
            primary = tint, onPrimary = Color(0xFF201443),
            primaryContainer = tint.copy(alpha = .28f), onPrimaryContainer = Color.White,
            secondary = tint, onSecondary = Color(0xFF201443),
            surfaceContainerLow = Color(0xFF101016), surfaceContainerHigh = Color(0xFF22222B),
            surfaceContainerHighest = Color(0xFF2B2B36), outlineVariant = Color(0xFF393844),
            secondaryContainer = tint.copy(alpha = .19f), onSecondaryContainer = Color.White,
            surface = base, background = base, onSurface = Color(0xFFF5F4FB),
            surfaceContainer = Color(0xFF16151D), surfaceVariant = Color(0xFF1D1C25),
            onSurfaceVariant = Color(0xFFB7B5C4), outline = Color(0xFF565461)
        )) { Surface(content = content) }
    }
}
