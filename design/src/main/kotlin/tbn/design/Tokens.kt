package tbn.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Corner radii: refined and small; one value per role. */
object Radius {
    val xs = 4.dp      // badges, ticks
    val sm = 6.dp      // chips inside cards, thumbnails
    val md = 10.dp     // cards, fields, groups, menus, bubbles
    val lg = 14.dp     // dialogs, sheets, floating panels
}

/** Spacing steps; layouts use these, literals only for true one-offs. */
object Space {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 6.dp
    val md = 8.dp
    val lg = 12.dp
    val xl = 16.dp
    val xxl = 24.dp
}

object IconSize {
    val sm = 16.dp
    val md = 20.dp
    val lg = 24.dp
}

object RowHeight {
    val compact = 40.dp   // menu items, fields
    val list = 48.dp      // settings rows, list rows with a control
}

/** The one border width for cards, fields and overlays. */
val Hairline = 1.dp

val CardShape = RoundedCornerShape(Radius.md)
val PanelShape = RoundedCornerShape(Radius.lg)

/** Dialog in the app's family: overlay surface, hairline border, panel radius, no tonal tint. */
@Composable
fun TbnDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    val p = LocalPalette.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        title = title,
        text = text,
        modifier = Modifier.border(Hairline, p.border, PanelShape),
        shape = PanelShape,
        containerColor = p.surface3,
        titleContentColor = p.text,
        textContentColor = p.text,
        tonalElevation = 0.dp,
    )
}

/** Text action for dialogs and panels: accent label, compact padding. */
@Composable
fun TbnTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val p = LocalPalette.current
    TextButton(
        onClick, modifier, enabled = enabled, shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.textButtonColors(contentColor = p.accent, disabledContentColor = p.textSecondary),
        content = content,
    )
}

/** Indeterminate progress in the accent; one size for screens, one for inline. */
@Composable
fun Progress(modifier: Modifier = Modifier.size(28.dp), strokeWidth: Dp = 2.5.dp, color: Color = LocalPalette.current.accent) =
    CircularProgressIndicator(modifier, color = color, strokeWidth = strokeWidth, trackColor = Color.Transparent)

@Composable
fun Progress(progress: () -> Float, modifier: Modifier = Modifier.size(20.dp), strokeWidth: Dp = 2.dp, color: Color = LocalPalette.current.accent) =
    CircularProgressIndicator(progress, modifier, color = color, strokeWidth = strokeWidth, trackColor = LocalPalette.current.border)

/** Bottom sheet: background surface, panel radius on top, hairline, no drag handle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TbnSheet(onDismissRequest: () -> Unit, sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(topStart = Radius.lg, topEnd = Radius.lg)
    ModalBottomSheet(
        onDismissRequest, sheetState = sheetState, shape = shape, containerColor = p.background, contentColor = p.text,
        tonalElevation = 0.dp, dragHandle = null, modifier = Modifier.border(Hairline, p.border, shape),
    ) { content() }
}

/**
 * Compact switch (36 × 22 dp drawn, 48 dp touch target via the row): same height as other row controls.
 * Haptic tick on change.
 */
@Composable
fun Toggle(checked: Boolean?, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    val pos by animateFloatAsState(if (checked == true) 1f else 0f, motion(160), label = "toggle")
    Box(
        Modifier
            .size(48.dp)
            .clickable(enabled = checked != null, role = Role.Switch) {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onChange(checked != true)
            }
            .semantics { stateDescription = if (checked == true) "on" else "off" },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Canvas(Modifier.size(36.dp, 22.dp)) {
            val on = p.accent
            val off = p.border
            val track = Color(
                red = off.red + (on.red - off.red) * pos, green = off.green + (on.green - off.green) * pos,
                blue = off.blue + (on.blue - off.blue) * pos, alpha = if (checked == null) 0.4f else 1f,
            )
            drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
            val r = size.height / 2 - 2.5.dp.toPx()
            drawCircle(if (pos > 0.5f) p.onAccent else p.surface1, r, Offset(size.height / 2 + (size.width - size.height) * pos, size.height / 2))
        }
    }
}

/** Range slider with a thin track and round thumbs, replacing the deprecated chunky Material default. Drags the nearer thumb. */
@Composable
fun TbnRangeSlider(value: ClosedFloatingPointRange<Float>, onValueChange: (ClosedFloatingPointRange<Float>) -> Unit, valueRange: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    val span = valueRange.endInclusive - valueRange.start
    Canvas(
        modifier.fillMaxWidth().height(40.dp).pointerInput(valueRange) {
            var thumb = 0
            fun at(x: Float) = valueRange.start + ((x - 10.dp.toPx()) / (size.width - 20.dp.toPx())).coerceIn(0f, 1f) * span
            detectHorizontalDragGestures(
                onDragStart = { o ->
                    val v = at(o.x)
                    thumb = if (kotlin.math.abs(v - current.start) <= kotlin.math.abs(v - current.endInclusive)) 0 else 1
                },
            ) { c, _ ->
                val v = at(c.position.x)
                change(if (thumb == 0) v.coerceAtMost(current.endInclusive)..current.endInclusive else current.start..v.coerceAtLeast(current.start))
            }
        },
    ) {
        val pad = 10.dp.toPx()
        val w = size.width - 2 * pad
        val y = size.height / 2
        val x0 = pad + (value.start - valueRange.start) / span * w
        val x1 = pad + (value.endInclusive - valueRange.start) / span * w
        drawLine(p.border, Offset(pad, y), Offset(pad + w, y), 3.dp.toPx(), cap = StrokeCap.Round)
        drawLine(p.accent, Offset(x0, y), Offset(x1, y), 3.dp.toPx(), cap = StrokeCap.Round)
        for (x in listOf(x0, x1)) {
            drawCircle(p.surface1, 9.dp.toPx(), Offset(x, y))
            drawCircle(p.accent, 9.dp.toPx(), Offset(x, y), style = Stroke(2.dp.toPx()))
        }
    }
}