package tbn.design

import androidx.compose.ui.graphics.toArgb
import android.app.Activity
import android.content.Context
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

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
    val accentSoft: Color,
    val online: Color,
    val recent: Color,
    val offline: Color,
    val error: Color,
    val bubbleSelf: Color,
    val bubbleOther: Color,
    val shadow: Dp,
    val glassAlpha: Float,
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
    background = Color(0xFFF4F4F5), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFFAFAFA), surface3 = Color(0xFFFFFFFF),
    border = Color(0xFFD6D6DB), text = Color(0xFF18181B), textSecondary = Color(0xFF52525B),
    accent = Color(0xFF27272A), onAccent = Color.White, accentSoft = Color(0xFFE4E4E7),
    online = Color(0xFF15803D), recent = Color(0xFFA16207), offline = Color(0xFF71717A), error = Color(0xFFB91C1C),
    bubbleSelf = Color(0xFFE9E9EC), bubbleOther = Color(0xFFFFFFFF), shadow = 4.dp, glassAlpha = 0.97f,
)

private val LightColorful = Palette(
    dark = false,
    background = Color(0xFFF6F5F7), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFFBFAFC), surface3 = Color(0xFFFFFFFF),
    border = Color(0xFFD8D4DC), text = Color(0xFF17151A), textSecondary = Color(0xFF57525E),
    accent = Color(0xFFD1193E), onAccent = Color.White, accentSoft = Color(0xFFFCE4EA),
    online = Color(0xFF16A34A), recent = Color(0xFFA16207), offline = Color(0xFF8B8792), error = Color(0xFFB91C1C),
    bubbleSelf = Color(0xFFFBE1E7), bubbleOther = Color(0xFFFFFFFF), shadow = 4.dp, glassAlpha = 0.97f,
)

private val LightSolarized = Palette(
    dark = false,
    background = Color(0xFFEEE8D5), surface1 = Color(0xFFFDF6E3), surface2 = Color(0xFFF7F0DC), surface3 = Color(0xFFFDF6E3),
    border = Color(0xFFD3C9AE), text = Color(0xFF073642), textSecondary = Color(0xFF4F6369),
    accent = Color(0xFFB42825), onAccent = Color(0xFFFDF6E3), accentSoft = Color(0xFFF5DDD0),
    online = Color(0xFF5F6E00), recent = Color(0xFF8A6800), offline = Color(0xFF66736F), error = Color(0xFFB42825),
    bubbleSelf = Color(0xFFF3E3C3), bubbleOther = Color(0xFFFDF6E3), shadow = 3.dp, glassAlpha = 0.97f,
)

private val DarkSolarized = Palette(
    dark = true,
    background = Color(0xFF002B36), surface1 = Color(0xFF073642), surface2 = Color(0xFF0B3D4A), surface3 = Color(0xFF114552),
    border = Color(0xFF235664), text = Color(0xFFEEE8D5), textSecondary = Color(0xFFADB9B9),
    accent = Color(0xFFEF6A65), onAccent = Color(0xFF002B36), accentSoft = Color(0xFF3B2A2C),
    online = Color(0xFF859900), recent = Color(0xFFB58900), offline = Color(0xFF839496), error = Color(0xFFF47B76),
    bubbleSelf = Color(0xFF1C4A55), bubbleOther = Color(0xFF073642), shadow = 1.dp, glassAlpha = 0.97f,
)

private val DarkColorful = Palette(
    dark = true,
    background = Color(0xFF0F0F12), surface1 = Color(0xFF17171B), surface2 = Color(0xFF1D1D22), surface3 = Color(0xFF25252B),
    border = Color(0xFF33333B), text = Color(0xFFF4F4F5), textSecondary = Color(0xFFA1A1AA),
    accent = Color(0xFFE11D48), onAccent = Color.White, accentSoft = Color(0xFF3A1621),
    online = Color(0xFF34D399), recent = Color(0xFFFBBF24), offline = Color(0xFF8B8B94), error = Color(0xFFF87171),
    bubbleSelf = Color(0xFF3B1622), bubbleOther = Color(0xFF1D1D22), shadow = 1.dp, glassAlpha = 0.97f,
)

private val DarkAmoled = Palette(
    dark = true,
    background = Color(0xFF000000), surface1 = Color(0xFF0A0A0B), surface2 = Color(0xFF111113), surface3 = Color(0xFF18181B),
    border = Color(0xFF26262B), text = Color(0xFFFAFAFA), textSecondary = Color(0xFFA1A1AA),
    accent = Color(0xFFE11D48), onAccent = Color.White, accentSoft = Color(0xFF2A0D16),
    online = Color(0xFF34D399), recent = Color(0xFFFBBF24), offline = Color(0xFF8B8B94), error = Color(0xFFF87171),
    bubbleSelf = Color(0xFF2E0F19), bubbleOther = Color(0xFF111113), shadow = 0.dp, glassAlpha = 0.97f,
)

private fun paletteFor(choice: ThemeChoice, systemDark: Boolean, oled: Boolean) = when (choice) {
    ThemeChoice.System -> if (!systemDark) LightColorful else if (oled) DarkAmoled else DarkColorful
    ThemeChoice.LightPlain -> LightPlain
    ThemeChoice.LightColorful -> LightColorful
    ThemeChoice.LightSolarized -> LightSolarized
    ThemeChoice.DarkSolarized -> DarkSolarized
    ThemeChoice.DarkColorful -> DarkColorful
    ThemeChoice.DarkAmoled -> DarkAmoled
}

/** The chosen theme's background, for the window before Compose draws its first frame. */
fun windowBackground(context: Context): Int {
    val choice = ThemeChoice.valueOf(context.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("theme", ThemeChoice.System.name)!!)
    val dark = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    val oled = isOledPanel(context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
    return paletteFor(choice, dark, oled).background.toArgb()
}

fun isOledPanel(display: Display): Boolean = (display.hdrCapabilities?.desiredMinLuminance ?: 0f) in 0.0001f..0.01f

private fun ColorScheme.with(p: Palette) = copy(
    primary = p.accent, onPrimary = p.onAccent, secondary = p.accent, onSecondary = p.onAccent,
    primaryContainer = p.accentSoft, onPrimaryContainer = p.text,
    secondaryContainer = p.accentSoft, onSecondaryContainer = p.text,
    background = p.background, onBackground = p.text,
    surface = p.surface1, onSurface = p.text, surfaceVariant = p.surface2, onSurfaceVariant = p.textSecondary,
    surfaceContainerLowest = p.background, surfaceContainerLow = p.surface1, surfaceContainer = p.surface2,
    surfaceContainerHigh = p.surface3, surfaceContainerHighest = p.surface3, surfaceBright = p.surface3, surfaceDim = p.background,
    outline = p.textSecondary, outlineVariant = p.border, error = p.error,
    inverseSurface = p.text, inverseOnSurface = p.background,
)

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em)

val TbnType = Typography(
    displaySmall = style(28, 34, FontWeight.Bold, -0.02),
    headlineSmall = style(22, 28, FontWeight.Bold, -0.015),
    titleLarge = style(19, 24, FontWeight.SemiBold, -0.01),
    titleMedium = style(16, 21, FontWeight.SemiBold, -0.005),
    titleSmall = style(14, 19, FontWeight.SemiBold),
    bodyLarge = style(15, 20),
    bodyMedium = style(14, 19),
    bodySmall = style(13, 17),
    labelLarge = style(14, 18, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 13, FontWeight.Medium, 0.01),
)

val LocalPalette = staticCompositionLocalOf { LightColorful }
val LocalEffects = staticCompositionLocalOf { true }
val LocalBottomInset = androidx.compose.runtime.compositionLocalOf { 0.dp }
val LocalNavHidden = staticCompositionLocalOf<androidx.compose.runtime.MutableIntState> { error("no nav state") }

@Composable
fun HideNav() {
    val hidden = LocalNavHidden.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        hidden.intValue++
        onDispose { hidden.intValue-- }
    }
}

private val TbnShapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.xs),
    small = RoundedCornerShape(Radius.sm),
    medium = RoundedCornerShape(Radius.md),
    large = RoundedCornerShape(Radius.md),
    extraLarge = RoundedCornerShape(Radius.lg),
)

class ThemeState(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    var choice by mutableStateOf(ThemeChoice.valueOf(prefs.getString("theme", ThemeChoice.System.name)!!))
        private set
    var effects by mutableStateOf(prefs.getBoolean("effects", true))
        private set
    var membersAsList by mutableStateOf(prefs.getBoolean("members_list", false))
        private set
    var live by mutableStateOf(prefs.getBoolean("live", false))
        private set
    /** Mirrors the site's "daltonien" setting: presence colours become blue/orange. */
    var colorblind by mutableStateOf(prefs.getBoolean("colorblind", false))
        private set

    fun useColorblind(on: Boolean) {
        colorblind = on
        prefs.edit().putBoolean("colorblind", on).apply()
    }

    fun toggleLive(on: Boolean) {
        live = on
        prefs.edit().putBoolean("live", on).apply()
    }

    fun toggleMembersLayout() {
        membersAsList = !membersAsList
        prefs.edit().putBoolean("members_list", membersAsList).apply()
    }

    fun set(c: ThemeChoice) {
        choice = c
        prefs.edit().putString("theme", c.name).apply()
    }

    fun toggleEffects(on: Boolean) {
        effects = on
        prefs.edit().putBoolean("effects", on).apply()
    }
}

val LocalThemeState = staticCompositionLocalOf<ThemeState> { error("no theme state") }

@Composable
fun TbnTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val state = remember { ThemeState(context) }
    val systemDark = isSystemInDarkTheme()
    val oled = remember { isOledPanel(context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)) }
    val animations = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    val base = paletteFor(state.choice, systemDark, oled)
    val p = if (!state.colorblind) base else base.copy(
        online = if (base.dark) Color(0xFF60A5FA) else Color(0xFF1D4ED8),
        recent = if (base.dark) Color(0xFFFB923C) else Color(0xFFC2410C),
    )
    val view = LocalView.current
    SideEffect {
        (view.context as Activity).window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(p.background.toArgb()))
        WindowCompat.getInsetsController((view.context as Activity).window, view).run {
            isAppearanceLightStatusBars = !p.dark
            isAppearanceLightNavigationBars = !p.dark
        }
    }
    CompositionLocalProvider(LocalPalette provides p, LocalThemeState provides state, LocalEffects provides (state.effects && animations)) {
        MaterialTheme(
            colorScheme = (if (p.dark) darkColorScheme() else lightColorScheme()).with(p),
            shapes = TbnShapes,
            typography = TbnType,
        ) { CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides p.text, content = content) }
    }
}
