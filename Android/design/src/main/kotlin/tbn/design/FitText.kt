package tbn.design

import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Texts (their hashes) that have glided lately: shown again, scrolled back or on a tab revisited, they end in "…" at once. */
private val glided = LruCache<Int, Unit>(500)

/**
 * One line that may not fit its room. When it does not, it glides to its end once, after a moment to start reading, easing
 * in and out at reading pace (32 dp a second), rests, glides back, and from then on ends in "…". With [hold], pressing and
 * holding shows the whole text in a small flyout above it, while the finger stays down. With [again] it waits
 * until it is in sight and glides each time it comes into sight, as the few rows of a page may; a list's names do so once.
 */
@Composable
fun FitText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified, hold: Boolean = false, again: Boolean = false) {
    val offset = remember(text) { Animatable(0f) }
    // How much wider the text is than its room, in px; 0 when it fits.
    var over by remember(text) { mutableIntStateOf(0) }
    var done by remember(text) { mutableStateOf(!again && glided[text.hashCode()] != null) }
    var held by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(!again) }
    val density = LocalDensity.current
    val effects = LocalEffects.current
    val haptic = LocalHapticFeedback.current
    if (seen && over > 0 && !done) LaunchedEffect(text) {
        if (effects) {
            offset.snapTo(0f)
            delay(1_000)
            val glide = (over / with(density) { 32.dp.toPx() } * 1_000).roundToInt().coerceIn(700, 6_000)
            offset.animateTo(over.toFloat(), tween(glide, easing = FastOutSlowInEasing))
            delay(900)
            offset.animateTo(0f, tween(500, easing = FastOutSlowInEasing))
        }
        glided.put(text.hashCode(), Unit)
        done = true
    }
    Box(
        if (hold && over > 0) modifier.pointerInput(text) {
            detectTapGestures(
                onLongPress = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    held = true
                },
                onPress = {
                    tryAwaitRelease()
                    held = false
                },
            )
        } else if (again) modifier.onVisibilityChanged {
            seen = it
            if (!it) done = false
        } else modifier,
    ) {
        Text(
            text,
            Modifier.clipToBounds().layout { m, c ->
                // Gliding: measured whole and moved under the clip. Done: measured in its room, which ends it in "…".
                val p = m.measure(if (done) c else c.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                val w = p.width.coerceIn(c.minWidth, c.maxWidth)
                // Without bounds it is only asked how wide it would like to be.
                if (!done && c.hasBoundedWidth) over = p.width - w
                // A layer of its own only while it glides: a still name is drawn with its row, one render node fewer each.
                layout(w, p.height) { if (offset.value == 0f) p.place(0, 0) else p.placeWithLayer(-offset.value.roundToInt(), 0) }
            },
            style = style, color = color, maxLines = 1, softWrap = false,
            overflow = if (done) TextOverflow.Ellipsis else TextOverflow.Clip,
            // Done, only the flyout needs to know whether it was cut.
            onTextLayout = if (done && hold) { r -> over = if (r.hasVisualOverflow) 1 else 0 } else null,
        )
        if (held) {
            val gap = with(density) { Space.xs.roundToPx() }
            Popup(remember(gap) { Above(gap) }) {
                Text(
                    text,
                    Modifier.widthIn(max = 280.dp).layer(Level.Overlay, RoundedCornerShape(Radius.sm)).padding(horizontal = Space.sm, vertical = Space.xs),
                    style = MaterialTheme.typography.labelMedium, color = LocalPalette.current.text,
                )
            }
        }
    }
}

/** This style where there is no room to grow with the text size: up to [scale] times as large. */
@Composable
fun TextStyle.atMost(scale: Float): TextStyle {
    val set = LocalDensity.current.fontScale
    return if (set <= scale) this else copy(fontSize = fontSize * (scale / set), lineHeight = lineHeight * (scale / set))
}

/** Centred above the anchor, [gap] px apart, kept inside the window; below it when there is no room above. */
private class Above(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val above = anchorBounds.top - gap - popupContentSize.height
        return IntOffset(x, if (above >= 0) above else anchorBounds.bottom + gap)
    }
}
