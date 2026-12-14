package tbn.design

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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer

enum class Level(val step: Int) { Card(1), Overlay(3) }

@Composable
fun Modifier.layer(level: Level, shape: Shape = CardShape, border: Boolean = true): Modifier {
    val p = LocalPalette.current
    // Shadow colours are ignored below API 28, where the platform shadow is full black.
    val elevation = if (Build.VERSION.SDK_INT >= 28) p.shadow * level.step else p.shadow * level.step / 2
    return this
        .shadow(elevation, shape, clip = false, ambientColor = p.media.copy(alpha = 0.30f), spotColor = p.media.copy(alpha = 0.35f))
        .then(if (border) Modifier.border(Hairline, p.border, shape) else Modifier)
        .background(if (level == Level.Card) p.surface1 else p.surface3, shape)
        .clip(shape)
}

/** Top and bottom bars: opaque surface with hairlines; AMOLED: pure black. */
@Composable
fun Modifier.bar(shape: Shape = RectangleShape, hairlineTop: Boolean = false, hairlineBottom: Boolean = true): Modifier {
    val p = LocalPalette.current
    val base = if (p.background == Color.Black) p.background else p.surface2
    return this
        .background(base, shape)
        .drawBehind {
            val line = Hairline.toPx()
            if (hairlineTop) drawLine(p.border, Offset(0f, 0f), Offset(size.width, 0f), line)
            if (hairlineBottom) drawLine(p.border, Offset(0f, size.height), Offset(size.width, size.height), line)
        }
}

@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier {
    if (!LocalEffects.current) return this
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = 900f), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}