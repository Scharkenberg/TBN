package tbn.design

import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp

// Buttons and switches: icon actions, control buttons, pills, segments, text buttons, the toggle.

/**
 * The icon button. [filled]: a circle with the chips' fill and rim, beside fields and over the map; [active] takes the
 * selected chip's accent; [small] for minor ones; [onHold]: what a long press does, by name.
 */
@Composable
fun IconAction(
    icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.text,
    enabled: Boolean = true, filled: Boolean = false, active: Boolean = false, small: Boolean = false, onHold: Pair<String, () -> Unit>? = null,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val ink = if (active) p.accentInk else tint
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction)
            .size(if (small) 28.dp else 36.dp)
            .clip(CircleShape)
            .then(if (filled) Modifier.switching(active) else Modifier)
            .combinedClickable(interaction, ripple(), enabled = enabled, role = Role.Button, onLongClickLabel = onHold?.first, onLongClick = onHold?.second, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, description, Modifier.size(if (small) 16.dp else if (filled) IconSize.md else IconSize.lg),
            tint = if (enabled) ink else ink.copy(alpha = 0.38f),
        )
    }
}

/** A chip's fill and rim, easing to the accent's when [on]: drawn from one fraction, nothing recomposed or built per frame. */
@Composable
private fun Modifier.switching(on: Boolean): Modifier {
    val p = LocalPalette.current
    val at = animateFloatAsState(if (on) 1f else 0f, motion(), label = "switching")
    val off = sheen(p.surface3, p.text, 0.06f)
    val lit = sheen(p.accentSoft, p.text, 0.06f)
    return drawBehind {
        val f = at.value
        if (f == 0f) drawRect(off) else if (f == 1f) drawRect(lit) else drawRect(lerp(p.surface3, p.accentSoft, f))
        val line = Hairline.toPx()
        drawRoundRect(
            lerp(p.border, p.accentInk.copy(alpha = 0.6f), f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line),
            CornerRadius((size.height - line) / 2), Stroke(line),
        )
    }
}

/** One of a row to choose from. */
@Composable
fun Pill(selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction)
            .heightIn(min = 30.dp)
            .clip(CircleShape)
            .switching(selected)
            .selectable(selected, interaction, ripple(), role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) p.text else p.textSecondary, maxLines = 1)
    }
}

/** Single choice: segments in one outline, each as wide as the widest label needs; where they do not fit side by side, one under the other. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(Radius.sm)
    val style = MaterialTheme.typography.labelLarge.copy(textAlign = TextAlign.Center)
    val measurer = rememberTextMeasurer()
    // By the heavier weight of a chosen one, so that choosing moves nothing.
    val widest = remember(options.map { it.second }, style, measurer) { options.maxOf { measurer.measure(it.second, style.copy(fontWeight = FontWeight.SemiBold)).size.width } }
    Layout({
        options.forEach { (value, label) ->
            val on = value == selected
            // Eased like the pills, not snapped.
            val fill by animateColorAsState(if (on) p.accentSoft else p.accentSoft.copy(alpha = 0f), motion(), label = "segment")
            Box(
                Modifier.background(fill).selectable(on, role = Role.RadioButton) { onSelect(value) }.padding(horizontal = Space.sm, vertical = Space.xs),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = style, color = if (on) p.accentInk else p.text, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium) }
        }
        repeat(options.size - 1) { Box(Modifier.background(p.border)) }
    }, modifier.clip(shape).border(Hairline, p.border, shape)) { all, room ->
        val (cells, rules) = all.take(options.size) to all.drop(options.size)
        val rule = Hairline.roundToPx()
        val wanted = maxOf(widest + 2 * Space.sm.roundToPx(), 88.dp.roundToPx())
        val beside = wanted * cells.size + rule * rules.size <= room.maxWidth
        val w = if (beside) wanted else wanted.coerceAtMost(room.maxWidth)
        val h = maxOf(cells.maxOf { it.maxIntrinsicHeight(w) }, RowHeight.compact.roundToPx())
        val n = cells.size - 1
        val segments = cells.map { it.measure(Constraints.fixed(w, h)) }
        val lines = rules.map { it.measure(if (beside) Constraints.fixed(rule, h) else Constraints.fixed(w, rule)) }
        layout(if (beside) w * (n + 1) + rule * n else w, if (beside) h else h * (n + 1) + rule * n) {
            segments.forEachIndexed { i, s -> if (beside) s.placeRelative(i * (w + rule), 0) else s.place(0, i * (h + rule)) }
            lines.forEachIndexed { i, l -> if (beside) l.placeRelative(i * (w + rule) + w, 0) else l.place(0, i * (h + rule) + h) }
        }
    }
}

/** Drawn only; the row owns the click. */
@Composable
fun Toggle(checked: Boolean?) {
    val p = LocalPalette.current
    val pos by animateFloatAsState(if (checked == true) 1f else 0f, motion(), label = "toggle")
    Canvas(Modifier.size(36.dp, 22.dp)) {
        val alpha = if (checked == null) 0.4f else 1f
        val track = lerp(p.surface3, p.accent, pos).copy(alpha = alpha)
        drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
        if (pos < 1f) drawRoundRect(p.offline.copy(alpha = alpha * (1f - pos)), cornerRadius = CornerRadius(size.height / 2), style = Stroke(1.5.dp.toPx()))
        val r = size.height / 2 - 3.dp.toPx()
        drawCircle(lerp(p.offline, p.onAccent, pos).copy(alpha = alpha), r, Offset(size.height / 2 + (size.width - size.height) * pos, size.height / 2))
    }
}

@Composable
fun TbnTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = LocalPalette.current.text, content: @Composable RowScope.() -> Unit) {
    TextButton(
        onClick, modifier, enabled = enabled, shape = CardShape,
        colors = ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = LocalPalette.current.textSecondary.copy(alpha = 0.5f)),
        content = content,
    )
}

/** The pill button: filled accent for the main choice, outlined for others; a label, or an icon alone with [description]. */
@Composable
fun PillButton(
    icon: ImageVector?, label: String?, onClick: () -> Unit, filled: Boolean, modifier: Modifier = Modifier, tint: Color? = null,
    description: String? = null, enabled: Boolean = true, height: Dp = 38.dp,
) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction)
            .heightIn(min = height)
            .clip(CircleShape)
            // The main choice lit from the top like the surfaces, a touch brighter than the accent.
            .background(if (filled && enabled) sheen(p.accent, Color.White, 0.16f) else SolidColor(if (filled) p.surface3 else Color.Transparent))
            .border(Hairline, if (filled && enabled) p.accent else p.border, CircleShape)
            .clickable(interaction, ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            // Room inside the rim when the pill is as wide as its content (Write, More testimonials).
            .padding(horizontal = Space.md),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val content = if (!enabled) p.textSecondary else if (filled) p.onAccent else p.text
        if (icon != null) Icon(icon, description, Modifier.size(IconSize.sm), tint = tint ?: content)
        if (label != null) {
            if (icon != null) Spacer(Modifier.width(Space.xs))
            Text(label, style = MaterialTheme.typography.labelLarge, color = content)
        }
    }
}
