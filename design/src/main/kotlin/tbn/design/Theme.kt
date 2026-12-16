package tbn.design

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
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
    // Greys with more bite on white: secondary text 9.6:1, borders and the offline grey a step darker.
    background = Color(0xFFF1F1F3), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFF8F8FA), surface3 = Color(0xFFFFFFFF),
    border = Color(0xFFC6C6CE), text = Color(0xFF111114), textSecondary = Color(0xFF45454D),
    accent = Color(0xFF27272A), onAccent = Color.White, accentSoft = Color(0xFFDDDDE3),
    online = Color(0xFF11743A), recent = Color(0xFFD97706), offline = Color(0xFF62626A), error = Color(0xFFA51B1B),
    bubbleSelf = Color(0xFFD5D5DD), bubbleOther = Color(0xFFFFFFFF), shadow = 4.dp,
)

private val LightColorful = Palette(
    dark = false,
    // Rose through the surfaces and borders too, not only the page: the same look, more colour (text 15:1, secondary 7.6:1).
    background = Color(0xFFF6ECF1), surface1 = Color(0xFFFFFAFC), surface2 = Color(0xFFFBF2F6), surface3 = Color(0xFFFFF8FB),
    border = Color(0xFFD9BFCB), text = Color(0xFF1A1117), textSecondary = Color(0xFF574351),
    accent = Color(0xFFC8103A), onAccent = Color.White, accentSoft = Color(0xFFFAD3DF),
    online = Color(0xFF0E8F47), recent = Color(0xFFE08600), offline = Color(0xFF837380), error = Color(0xFFB0152B),
    bubbleSelf = Color(0xFFF5C2D1), bubbleOther = Color(0xFFFFFAFC), shadow = 4.dp,
)

private val LightSolarized = Palette(
    dark = false,
    // Solarized base3/base2 with darker inks for contrast: secondary 6.3:1, status colours readable on the cream.
    background = Color(0xFFEEE8D5), surface1 = Color(0xFFFDF6E3), surface2 = Color(0xFFF6EFD9), surface3 = Color(0xFFFDF6E3),
    border = Color(0xFFC8BB97), text = Color(0xFF073642), textSecondary = Color(0xFF45575C),
    accent = Color(0xFFB42825), onAccent = Color(0xFFFDF6E3), accentSoft = Color(0xFFF1D7C9),
    online = Color(0xFF5A6900), recent = Color(0xFF8C6A00), offline = Color(0xFF5F6C68), error = Color(0xFFA82421),
    bubbleSelf = Color(0xFFE8CE9C), bubbleOther = Color(0xFFFDF6E3), shadow = 3.dp,
)

private val DarkSolarized = Palette(
    dark = true,
    // Solarized base03/base02 with clearer steps between surfaces and borders; the accent's soft tint warmer.
    background = Color(0xFF002B36), surface1 = Color(0xFF073642), surface2 = Color(0xFF0A3C49), surface3 = Color(0xFF104653),
    border = Color(0xFF2A6070), text = Color(0xFFEEE8D5), textSecondary = Color(0xFFB4C0C0),
    accent = Color(0xFFEF6A65), onAccent = Color(0xFF002B36), accentSoft = Color(0xFF4A2F33),
    online = Color(0xFF9AB000), recent = Color(0xFFCB9B00), offline = Color(0xFF93A3A5), error = Color(0xFFFF8F8A),
    bubbleSelf = Color(0xFF1F5866), bubbleOther = Color(0xFF0A3D4A), shadow = 0.dp,
)

private val DarkColorful = Palette(
    dark = true,
    // Plum through the surfaces and borders: more colour, the same look (text 17:1, secondary 8:1).
    background = Color(0xFF0E0A10), surface1 = Color(0xFF1A131D), surface2 = Color(0xFF221A27), surface3 = Color(0xFF2D2232),
    border = Color(0xFF4A3851), text = Color(0xFFF7F2F7), textSecondary = Color(0xFFB8ABBA),
    accent = Color(0xFFE5184E), onAccent = Color.White, accentSoft = Color(0xFF4A1729),
    online = Color(0xFF3DDC97), recent = Color(0xFFFFC23D), offline = Color(0xFF968A99), error = Color(0xFFFF7A7A),
    bubbleSelf = Color(0xFF5E1D38), bubbleOther = Color(0xFF2E2534), shadow = 0.dp,
)

private val DarkAmoled = Palette(
    dark = true,
    // Greys with more light on black: secondary text 10:1, borders and the offline grey a step brighter.
    background = Color(0xFF000000), surface1 = Color(0xFF000000), surface2 = Color(0xFF141417), surface3 = Color(0xFF1C1C20),
    border = Color(0xFF3B3B43), text = Color(0xFFFAFAFA), textSecondary = Color(0xFFB4B4BC),
    accent = Color(0xFFE11D48), onAccent = Color.White, accentSoft = Color(0xFF33101C),
    online = Color(0xFF34D399), recent = Color(0xFFFBBF24), offline = Color(0xFF9A9AA3), error = Color(0xFFF87171),
    bubbleSelf = Color(0xFF451526), bubbleOther = Color(0xFF1E1E23), shadow = 0.dp,
)

private const val UI_PREFS = "ui"
private const val THEME = "theme"

/** System follows the device, with the black palette on OLED panels. */
private fun concrete(choice: ThemeChoice, systemDark: Boolean, oled: Boolean) = when (choice) {
    ThemeChoice.System -> if (!systemDark) ThemeChoice.LightColorful else if (oled) ThemeChoice.DarkAmoled else ThemeChoice.DarkColorful
    else -> choice
}

private fun palette(choice: ThemeChoice) = when (choice) {
    ThemeChoice.System, ThemeChoice.LightColorful -> LightColorful
    ThemeChoice.LightPlain -> LightPlain
    ThemeChoice.LightSolarized -> LightSolarized
    ThemeChoice.DarkSolarized -> DarkSolarized
    ThemeChoice.DarkColorful -> DarkColorful
    ThemeChoice.DarkAmoled -> DarkAmoled
}

/**
 * Whether the screen is self-emissive (OLED), for System's dark choice. Android has no direct answer; two signs count:
 * a near-zero minimum luminance, which some panels report, or HDR support, which phone screens practically only have
 * as OLED (the minimum alone missed panels such as the Xiaomi 15's).
 */
fun isOledPanel(context: Context): Boolean {
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return false
    val caps = display.hdrCapabilities
    val min = caps?.desiredMinLuminance ?: 0f
    val hdr = (Build.VERSION.SDK_INT >= 26 && display.isHdr) || caps?.supportedHdrTypes?.isNotEmpty() == true
    return (min > 0f && min <= 0.01f) || hdr
}

/** The concrete theme the window shows before Compose draws. */
fun launchTheme(prefs: UiPrefs, context: Context): ThemeChoice {
    val choice = prefs.choice
    val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    return concrete(choice, dark, isOledPanel(context))
}

fun windowBackground(prefs: UiPrefs, context: Context): Int = palette(launchTheme(prefs, context)).background.toArgb()

/** The launch theme's accent, for views outside Compose (notifications). */
fun launchAccent(prefs: UiPrefs, context: Context): Int = palette(launchTheme(prefs, context)).accent.toArgb()

private fun ColorScheme.mapped(p: Palette) = copy(
    primary = p.accent, onPrimary = p.onAccent, secondary = p.accent, onSecondary = p.onAccent,
    primaryContainer = p.accentSoft, onPrimaryContainer = p.text,
    secondaryContainer = p.accentSoft, onSecondaryContainer = p.text,
    background = p.background, onBackground = p.text,
    surface = p.surface1, onSurface = p.text, surfaceVariant = p.surface2, onSurfaceVariant = p.textSecondary, surfaceTint = p.surface1,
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
val LocalBottomInset = compositionLocalOf { 0.dp }
val LocalNavHidden = staticCompositionLocalOf<MutableIntState> { error("no nav state") }

@Composable
fun HideNav() {
    val hidden = LocalNavHidden.current
    DisposableEffect(Unit) {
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

/** The one reader and writer of the UI preferences file: look, layout, Live and prompts. Every setter persists. */
class UiPrefs(context: Context) {
    private val prefs = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)

    /** A persisted switch that recomposes its readers. */
    inner class Flag(private val key: String, default: Boolean) {
        var on by mutableStateOf(prefs.getBoolean(key, default))
            private set

        fun set(value: Boolean) {
            on = value
            prefs.edit().putBoolean(key, value).apply()
        }
    }

    /** A persisted line of text (an encoded filter). */
    inner class Text(private val key: String) {
        var value by mutableStateOf(prefs.getString(key, "")!!)
            private set

        fun set(v: String) {
            value = v
            prefs.edit().putString(key, v).apply()
        }
    }

    var choice by mutableStateOf(prefs.getString(THEME, null).let { s -> ThemeChoice.entries.firstOrNull { it.name == s } ?: ThemeChoice.System })
        private set

    fun choose(c: ThemeChoice) {
        choice = c
        prefs.edit().putString(THEME, c.name).apply()
    }

    val effects = Flag("effects", true)
    val membersAsList = Flag("members_list", false)
    /** Where map avatars crowd, favorites win the space. */
    val mapFavoritesFirst = Flag("map_favorites_first", false)
    /** The site's "daltonien" setting: presence colours become blue/orange. */
    val colorblind = Flag("colorblind", false)
    /** The site's "Sound notifications" setting, mirrored: off makes the app's notifications silent too. */
    val chatSound = Flag("chat_sound", true)
    /** The site's discreet mode, mirrored here: pictures blurred, map avatars off, notifications silent and anonymous. */
    val discreet = Flag("discreet", false)
    /** Live messages kept running in the background. */
    val live = Flag("live", false)
    /** Members (and so map) filter, videos filter and the chats' unread-only switch, kept over restarts. */
    val memberFilter = Text("member_filter")
    val videoFilter = Text("video_filter")
    val unreadOnly = Flag("chats_unread_only", false)
    /** Chats pinned on this phone only (conversation uids): they head the list, newest first among them. */
    private val pinnedChats = Text("pinned_chats")
    // Parsed once per change, not per read: read in composition and keyed on.
    var pinned: Set<String> by mutableStateOf(pinnedChats.value.split(',').filterTo(HashSet()) { it.isNotEmpty() })
        private set
    fun pin(uid: String, on: Boolean) {
        pinned = if (on) pinned + uid else pinned - uid
        pinnedChats.set(pinned.joinToString(","))
    }
    /** The notification permission was asked for once. */
    val askedNotifications = Flag("asked_notifications", false)
}
val LocalUiPrefs = staticCompositionLocalOf<UiPrefs> { error("no ui prefs") }

@Composable
fun TbnTheme(prefs: UiPrefs, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val oled = remember { isOledPanel(context) }
    val animations = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    val base = palette(concrete(prefs.choice, systemDark, oled))
    val p = if (!prefs.colorblind.on) base else base.copy(
        online = if (base.dark) Color(0xFF60A5FA) else Color(0xFF1D4ED8),
        recent = if (base.dark) Color(0xFFFB923C) else Color(0xFFF97316),
    )
    val view = LocalView.current
    SideEffect {
        val window = (view.context as Activity).window
        window.setBackgroundDrawable(ColorDrawable(p.background.toArgb()))
        // Below API 29 the edge-to-edge scrim follows the system night mode, not the app theme. Dark nav icons exist only
        // from API 26, so a light theme there gets the text colour as the bar, keeping the white buttons visible.
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 29) window.navigationBarColor = (if (Build.VERSION.SDK_INT < 26 && !p.dark) p.text else p.background).toArgb()
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = !p.dark
            isAppearanceLightNavigationBars = !p.dark
        }
    }
    CompositionLocalProvider(LocalPalette provides p, LocalUiPrefs provides prefs, LocalEffects provides (prefs.effects.on && animations)) {
        MaterialTheme(
            colorScheme = (if (p.dark) darkColorScheme() else lightColorScheme()).mapped(p),
            shapes = TbnShapes,
            typography = TbnType,
        ) { CompositionLocalProvider(LocalContentColor provides p.text, content = content) }
    }
}
