package tbn.design

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.ripple
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

enum class Level(val step: Int) { Card(1), Overlay(3) }

@Composable
fun Modifier.layer(level: Level, shape: Shape = CardShape, border: Boolean = true): Modifier {
    val p = LocalPalette.current
    // Shadow colours are ignored below API 28, where the platform shadow is full black.
    val elevation = if (Build.VERSION.SDK_INT >= 28) p.shadow * level.step else p.shadow * level.step / 2
    return this
        .shadow(elevation, shape, clip = false, ambientColor = p.media.copy(alpha = 0.30f), spotColor = p.media.copy(alpha = 0.35f))
        .then(if (border) Modifier.border(Hairline, p.border, shape) else Modifier)
        .background(sheen(if (level == Level.Card) p.surface1 else p.surface3, p.text, 0.045f), shape)
        .clip(shape)
}

/**
 * A surface lit faintly from its top edge, toward [light] by [amount]: depth from one gradient fill, no extra layer,
 * no blur. Pure black (AMOLED) stays pure black.
 */
@Composable
fun sheen(base: Color, light: Color, amount: Float): Brush =
    remember(base, light, amount) { if (base == Color.Black) SolidColor(base) else Brush.verticalGradient(listOf(lerp(base, light, amount), base)) }

/** Top and bottom bars: opaque surface with hairlines; AMOLED: pure black. Opaque to touches too, between and below its buttons. */
@Composable
fun Modifier.bar(shape: Shape = RectangleShape, hairlineTop: Boolean = false, hairlineBottom: Boolean = true, hairlineEnd: Boolean = false): Modifier {
    val p = LocalPalette.current
    val base = if (p.background == Color.Black) p.background else p.surface2
    return pointerInput(Unit) {}
        // A breath of the accent from the top: the bars carry the theme's colour without a coloured block.
        .background(sheen(base, p.accent, 0.08f), shape)
        .drawBehind {
            val line = Hairline.toPx()
            if (hairlineTop) drawLine(p.border, Offset(0f, 0f), Offset(size.width, 0f), line)
            if (hairlineBottom) drawLine(p.border, Offset(0f, size.height), Offset(size.width, size.height), line)
            if (hairlineEnd) drawLine(p.border, Offset(size.width, 0f), Offset(size.width, size.height), line)
        }
}

/** The one tap of a button-like thing: it gives a little under the finger and ripples. */
@Composable
fun Modifier.tap(enabled: Boolean = true, label: String? = null, role: Role? = Role.Button, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return pressScale(interaction).clickable(interaction, ripple(), enabled, label, role, onClick)
}

@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier {
    if (!LocalEffects.current) return this
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, if (pressed) spring(stiffness = 1500f) else pop(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * The one mark of a chosen tile or row (a member whose card is open): an accent rim and a light accent tint over the
 * content, eased in and out. Pressing is shown apart from it: buttons and tiles scale ([pressScale]) and ripple; rows ripple.
 */
@Composable
fun Modifier.chosen(on: Boolean, shape: Shape): Modifier {
    val p = LocalPalette.current
    val f by animateFloatAsState(if (on) 1f else 0f, motion(), label = "chosen")
    return drawWithContent {
        drawContent()
        if (f > 0f) {
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(outline, p.accentSoft.copy(alpha = p.accentSoft.alpha * 0.6f * f))
            drawOutline(outline, p.accent.copy(alpha = f), style = Stroke(2.dp.toPx()))
        }
    }
}
