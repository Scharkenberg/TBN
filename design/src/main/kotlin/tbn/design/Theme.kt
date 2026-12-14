package tbn.design

import android.app.Activity
import android.content.Context
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class Palette(
    val dark: Boolean,
    val background: Color,
    val surface1: Color,
    val surface2: Color,
    val surface3: Color,
    val border: Color,
    val text: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val online: Color,
    val recent: Color,
    val offline: Color,
    val error: Color,
    val bubbleSelf: Color,
    val bubbleOther: Color,
    val shadow: Dp,
    val media: Color = Color(0xFF000000),
    val onMedia: Color = Color(0xFFFFFFFF),
    val scrim: Color = Color(0x99000000),
)

enum class ThemeChoice(val label: String) {
    System("System"),
    LightPlain("Light (plain)"),
    LightColorful("Light (colorful)"),
    LightSolarized("Light (solarized)"),
    DarkSolarized("Dark (solarized)"),
    DarkColorful("Dark (colorful)"),
    DarkAmoled("Dark (AMOLED)"),
}

private val LightPlain = Palette(
    dark = false,
    background = Color(0xFFF2F2F2), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFFFFFFF), surface3 = Color(0xFFFFFFFF),
    border = Color(0xFFD6D6D6), text = Color(0xFF1A1A1A), textSecondary = Color(0xFF5E5E5E),
    accent = Color(0xFF3D3D3D), onAccent = Color.White,
    online = Color(0xFF2E7D45), recent = Color(0xFFB07800), offline = Color(0xFF7A7A7A), error = Color(0xFFB3261E),
    bubbleSelf = Color(0xFFE6E6E6), bubbleOther = Color(0xFFFFFFFF), shadow = 3.dp,
)

private val LightColorful = Palette(
    dark = false,
    background = Color(0xFFF6F4F4), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFFFFFFF), surface3 = Color(0xFFFFFFFF),
    border = Color(0xFFE0D6D7), text = Color(0xFF161616), textSecondary = Color(0xFF5A5556),
    accent = Color(0xFFC8102E), onAccent = Color.White,
    online = Color(0xFF2E9E4F), recent = Color(0xFFC98A00), offline = Color(0xFF8A8A8A), error = Color(0xFFB3261E),
    bubbleSelf = Color(0xFFF9DCE0), bubbleOther = Color(0xFFFFFFFF), shadow = 3.dp,
)

private val LightSolarized = Palette(
    dark = false,
    background = Color(0xFFEEE8D5), surface1 = Color(0xFFFDF6E3), surface2 = Color(0xFFFDF6E3), surface3 = Color(0xFFFDF6E3),
    border = Color(0xFFD9D2BF), text = Color(0xFF073642), textSecondary = Color(0xFF586E75),
    accent = Color(0xFFDC322F), onAccent = Color(0xFFFDF6E3),
    online = Color(0xFF859900), recent = Color(0xFFB58900), offline = Color(0xFF93A1A1), error = Color(0xFFDC322F),
    bubbleSelf = Color(0xFFF5E4C4), bubbleOther = Color(0xFFFDF6E3), shadow = 2.dp,
)

private val DarkSolarized = Palette(
    dark = true,
    background = Color(0xFF002B36), surface1 = Color(0xFF073642), surface2 = Color(0xFF0C3E4B), surface3 = Color(0xFF124855),
    border = Color(0xFF285662), text = Color(0xFFEEE8D5), textSecondary = Color(0xFF93A1A1),
    accent = Color(0xFFDC322F), onAccent = Color(0xFFFDF6E3),
    online = Color(0xFF859900), recent = Color(0xFFB58900), offline = Color(0xFF839496), error = Color(0xFFDC322F),
    bubbleSelf = Color(0xFF1F4E58), bubbleOther = Color(0xFF073642), shadow = 2.dp,
)

private val DarkColorful = Palette(
    dark = true,
    background = Color(0xFF121212), surface1 = Color(0xFF1C1C1C), surface2 = Color(0xFF242424), surface3 = Color(0xFF2C2C2C),
    border = Color(0xFF363636), text = Color(0xFFFFFFFF), textSecondary = Color(0xFFB3B3B3),
    accent = Color(0xFFC8102E), onAccent = Color.White,
    online = Color(0xFF3DBE63), recent = Color(0xFFE0A100), offline = Color(0xFF8A8A8A), error = Color(0xFFFF6B6B),
    bubbleSelf = Color(0xFF4A1820), bubbleOther = Color(0xFF242424), shadow = 2.dp,
)

private val DarkAmoled = Palette(
    dark = true,
    background = Color(0xFF000000), surface1 = Color(0xFF0B0B0B), surface2 = Color(0xFF131313), surface3 = Color(0xFF1B1B1B),
    border = Color(0xFF2E2E2E), text = Color(0xFFFFFFFF), textSecondary = Color(0xFFADADAD),
    accent = Color(0xFFD11737), onAccent = Color.White,
    online = Color(0xFF3DBE63), recent = Color(0xFFE0A100), offline = Color(0xFF8A8A8A), error = Color(0xFFFF6B6B),
    bubbleSelf = Color(0xFF3A0E16), bubbleOther = Color(0xFF161616), shadow = 0.dp,
)

fun isOledPanel(display: Display): Boolean = (display.hdrCapabilities?.desiredMinLuminance ?: 0f) in 0.0001f..0.01f

private fun ColorScheme.with(p: Palette) = copy(
    primary = p.accent, onPrimary = p.onAccent, secondary = p.accent, onSecondary = p.onAccent,
    primaryContainer = p.bubbleSelf, onPrimaryContainer = p.text,
    secondaryContainer = p.bubbleSelf, onSecondaryContainer = p.text,
    background = p.background, onBackground = p.text,
    surface = p.surface1, onSurface = p.text, surfaceVariant = p.surface2, onSurfaceVariant = p.textSecondary,
    surfaceContainerLowest = p.background, surfaceContainerLow = p.surface1, surfaceContainer = p.surface2,
    surfaceContainerHigh = p.surface3, surfaceContainerHighest = p.surface3, surfaceBright = p.surface3, surfaceDim = p.background,
    outline = p.textSecondary, outlineVariant = p.border, error = p.error,
    inverseSurface = p.text, inverseOnSurface = p.background,
)

val LocalPalette = staticCompositionLocalOf { LightColorful }

private val TbnShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

class ThemeState(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    var choice by mutableStateOf(ThemeChoice.valueOf(prefs.getString("theme", ThemeChoice.System.name)!!))
        private set

    fun set(c: ThemeChoice) {
        choice = c
        prefs.edit().putString("theme", c.name).apply()
    }
}

val LocalThemeState = staticCompositionLocalOf<ThemeState> { error("no theme state") }

@Composable
fun TbnTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val state = remember { ThemeState(context) }
    val systemDark = isSystemInDarkTheme()
    val oled = remember { isOledPanel(context.getSystemService(WindowManager::class.java).defaultDisplay) }
    val p = when (state.choice) {
        ThemeChoice.System -> if (!systemDark) LightColorful else if (oled) DarkAmoled else DarkColorful
        ThemeChoice.LightPlain -> LightPlain
        ThemeChoice.LightColorful -> LightColorful
        ThemeChoice.LightSolarized -> LightSolarized
        ThemeChoice.DarkSolarized -> DarkSolarized
        ThemeChoice.DarkColorful -> DarkColorful
        ThemeChoice.DarkAmoled -> DarkAmoled
    }
    val view = LocalView.current
    SideEffect {
        WindowCompat.getInsetsController((view.context as Activity).window, view).run {
            isAppearanceLightStatusBars = !p.dark
            isAppearanceLightNavigationBars = !p.dark
        }
    }
    CompositionLocalProvider(LocalPalette provides p, LocalThemeState provides state) {
        MaterialTheme(
            colorScheme = (if (p.dark) darkColorScheme() else lightColorScheme()).with(p),
            shapes = TbnShapes,
            content = content,
        )
    }
}
