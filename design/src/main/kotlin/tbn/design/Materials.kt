package tbn.design

import androidx.compose.ui.graphics.Color
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.random.Random

enum class Level(val step: Int) { Card(1), Raised(2), Overlay(3) }

private val grain: ImageBitmap by lazy {
    val size = 96
    val rnd = Random(7)
    val pixels = IntArray(size * size) { (rnd.nextInt(0, 255) shl 24) or 0x808080 }
    android.graphics.Bitmap.createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
fun Modifier.layer(level: Level, shape: Shape = androidx.compose.material3.MaterialTheme.shapes.medium, border: Boolean = true): Modifier {
    val p = LocalPalette.current
    val surface = when (level) {
        Level.Card -> p.surface1
        Level.Raised -> p.surface2
        Level.Overlay -> p.surface3
    }
    return this
        .shadow(p.shadow * level.step, shape, clip = false, ambientColor = p.media.copy(alpha = 0.14f), spotColor = p.media.copy(alpha = 0.16f))
        .then(if (border) Modifier.border(1.dp, p.border, shape) else Modifier)
        .background(surface, shape)
        .clip(shape)
}

@Composable
fun Modifier.glass(shape: Shape = RectangleShape, hairlineTop: Boolean = false, hairlineBottom: Boolean = true): Modifier {
    val p = LocalPalette.current
    val effects = LocalEffects.current
    // Opaque: content never reads through a bar. AMOLED bars stay pure black (no grain), separated by the hairline.
    val black = p.background == Color.Black
    val base = if (black) p.background else p.surface2
    return this
        .clip(shape)
        .drawWithCache {
            val brush = ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated))
            val line = 1.dp.toPx()
            onDrawBehind {
                drawRect(base)
                if (effects && !black) drawRect(brush, alpha = if (p.dark) 0.05f else 0.035f)
                if (hairlineTop) drawLine(p.border, Offset(0f, 0f), Offset(size.width, 0f), line)
                if (hairlineBottom) drawLine(p.border, Offset(0f, size.height), Offset(size.width, size.height), line)
            }
        }
}

@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier {
    if (!LocalEffects.current) return this
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = 900f), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
fun Modifier.backdropBlur(active: Boolean): Modifier =
    if (active && LocalEffects.current && Build.VERSION.SDK_INT >= 31) graphicsLayer { renderEffect = BlurEffect(18f, 18f, TileMode.Clamp) } else this
