package tbn.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val Red = Color(0xFFC8102E)
val Online = Color(0xFF2E9E4F)
val Recent = Color(0xFFE0A100)
val Offline = Color(0xFF8A8A8A)

private val Dark = darkColorScheme(
    primary = Red,
    onPrimary = Color.White,
    secondary = Red,
    onSecondary = Color.White,
    background = Color(0xFF121212),
    onBackground = Color.White,
    surface = Color(0xFF1E1E1E),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFFB3B3B3),
    surfaceContainer = Color(0xFF1E1E1E),
    secondaryContainer = Color(0xFF3A1016),
    onSecondaryContainer = Color.White,
    error = Color(0xFFFF6B6B),
)

private val Light = lightColorScheme(
    primary = Red,
    onPrimary = Color.White,
    secondary = Red,
    onSecondary = Color.White,
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF121212),
    surface = Color.White,
    onSurface = Color(0xFF121212),
    surfaceVariant = Color(0xFFEDEDED),
    onSurfaceVariant = Color(0xFF5C5C5C),
    surfaceContainer = Color.White,
    secondaryContainer = Color(0xFFF7D4DA),
    onSecondaryContainer = Color(0xFF121212),
)

private val TbnShapes = Shapes(
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(percent = 50),
)

@Composable
fun TbnTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        shapes = TbnShapes,
        content = content,
    )
}
