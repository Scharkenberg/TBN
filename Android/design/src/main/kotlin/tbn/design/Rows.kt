package tbn.design

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import tbn.core.Presence

// Lists and menus: section headers, rows, choice lists, groups, dividers, the compact menu.

@Composable
fun CompactMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    DropdownMenu(
        expanded, onDismiss,
        shape = CardShape,
        containerColor = p.surface3,
        tonalElevation = 0.dp,
        shadowElevation = p.shadow * 3,
        border = BorderStroke(Hairline, p.border),
        content = content,
    )
}


/** selected: a trailing check marks the chosen option. */
@Composable
fun MenuItem(label: String, icon: ImageVector?, onClick: () -> Unit, destructive: Boolean = false, selected: Boolean = false) {
    val p = LocalPalette.current
    val color = if (destructive) p.error else p.text
    Row(
        Modifier.heightIn(min = RowHeight.list).fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.row),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(IconSize.sm), tint = color)
            Spacer(Modifier.width(Space.lg))
        }
        Text(label, Modifier.weight(1f, false), style = MaterialTheme.typography.bodyMedium, color = color)
        if (selected) {
            Spacer(Modifier.weight(1f).widthIn(min = Space.lg))
            Icon(Icons.Rounded.Check, "Selected", Modifier.size(IconSize.sm), tint = p.accentInk)
        }
    }
}


@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(start = Space.row, end = Space.row, top = Space.xl, bottom = Space.sm).semantics { heading() },
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Black),
        color = LocalPalette.current.accentInk,
    )
}

/** The mark at the start of a settings row: the icon in the accent, on a soft rounded tile of it. */
@Composable
fun RowIcon(icon: ImageVector, tint: Color = LocalPalette.current.accentInk) {
    Box(
        Modifier.padding(end = Space.lg).size(30.dp).background(tint.copy(alpha = 0.14f), RoundedCornerShape(Radius.sm)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(IconSize.sm + 2.dp), tint = tint) }
}


enum class RowEnd { None, Push, External }


/** stacked: value under the label (forms); otherwise on the same line, end-aligned. */
@Composable
fun ListRow(
    label: String,
    onClick: (() -> Unit)?,
    value: String? = null,
    stacked: Boolean = false,
    color: Color = Color.Unspecified,
    end: RowEnd = RowEnd.None,
    lines: Int = 1,
    trailing: (@Composable () -> Unit)? = null,
    icon: ImageVector? = null,
) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = RowHeight.list).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.row),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) RowIcon(icon, if (color == p.error) p.error else p.accentInk)
        if (stacked && value != null) Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            FitText(label, style = MaterialTheme.typography.bodyLarge, color = color, again = true)
            Text(value, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        } else if (lines > 1) Text(label, Modifier.weight(1f).padding(vertical = Space.sm), style = MaterialTheme.typography.bodyLarge, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)
        else Layout({
            FitText(label, style = MaterialTheme.typography.bodyLarge, color = color, again = true)
            if (value != null) FitText(value, Modifier.padding(start = Space.lg), MaterialTheme.typography.bodyMedium, p.textSecondary, again = true)
        }, Modifier.weight(1f)) { texts, c ->
            // Each as wide as it likes while both fit; then the label keeps its width and the value glides, in two fifths of the row at least.
            val wanted = texts.getOrNull(1)?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
            val name = texts[0].measure(Constraints(maxWidth = c.maxWidth - minOf(wanted, c.maxWidth * 2 / 5)))
            val end = texts.getOrNull(1)?.measure(Constraints(maxWidth = c.maxWidth - name.width))
            val h = maxOf(name.height, end?.height ?: 0)
            layout(c.maxWidth, h) {
                name.placeRelative(0, (h - name.height) / 2)
                end?.placeRelative(c.maxWidth - end.width, (h - end.height) / 2)
            }
        }
        trailing?.invoke()
        when (end) {
            RowEnd.Push -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.padding(start = Space.xs).size(IconSize.sm), tint = p.textSecondary)
            RowEnd.External -> Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.padding(start = Space.xs).size(IconSize.sm), tint = p.textSecondary)
            RowEnd.None -> {}
        }
    }
}


/**
 * One accessibility node: the row is the switch. checked null = still loading. [premium] puts the diamond after the label;
 * with [enabled] false the row is dimmed and does not switch.
 */
@Composable
fun ToggleRow(label: String, checked: Boolean?, onChange: (Boolean) -> Unit, enabled: Boolean = true, premium: Boolean = false, icon: ImageVector? = null, note: String = "") {
    val haptic = LocalHapticFeedback.current
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = RowHeight.list)
            .toggleable(checked == true, enabled = enabled && checked != null, role = Role.Switch) {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onChange(it)
            }
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = Space.row),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).padding(end = Space.md), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) RowIcon(icon)
            Column(Modifier.weight(1f, fill = false)) {
                FitText(label, style = MaterialTheme.typography.bodyLarge, again = true)
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
            }
            if (premium) PremiumBadge(modifier = Modifier.padding(start = Space.sm))
        }
        Toggle(checked)
    }
}


/**
 * The one way to pick from a list, in dialogs too: a card of rows like Settings, a check on [selected].
 * [lines] lets long entries (quick replies) show more than one line.
 */
@Composable
fun <T> ChoiceList(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier, lines: Int = 1) =
    Choices(options, { it == selected }, onSelect, modifier, lines)


/** [ChoiceList] for several at once: a check on each of [selected]; a tap toggles. */
@Composable
fun <T> MultiChoiceList(options: List<Pair<T, String>>, selected: Set<T>, onToggle: (T) -> Unit, modifier: Modifier = Modifier) =
    Choices(options, { it in selected }, onToggle, modifier, 1)


@Composable
private fun <T> Choices(options: List<Pair<T, String>>, isSelected: (T) -> Boolean, onClick: (T) -> Unit, modifier: Modifier, lines: Int) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().layer(Level.Card)) {
        options.forEachIndexed { i, (v, label) ->
            if (i > 0) Divider()
            ListRow(label, { onClick(v) }, lines = lines, trailing = {
                androidx.compose.animation.AnimatedVisibility(isSelected(v), enter = PopIn, exit = PopOut) {
                    Icon(Icons.Rounded.Check, "Selected", Modifier.padding(start = Space.sm).size(IconSize.md), tint = p.accentInk)
                }
            })
        }
    }
}


@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().layer(Level.Card), content = content)
}

/** Between rows, in a card or a list: the same inset on both sides, everywhere. */
@Composable
fun Divider() = HorizontalDivider(Modifier.padding(horizontal = Space.row), thickness = Hairline, color = LocalPalette.current.border)

/**
 * The two-line row of the big lists (members, chats), one size for both: picture, [top] (name, marks, when) and [bottom]
 * (facts or the last message), with the separator under it.
 */
@Composable
fun PersonLines(avatar: String, presence: Presence?, modifier: Modifier = Modifier, uid: String? = null, top: @Composable RowScope.() -> Unit, bottom: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().padding(horizontal = Space.row, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Avatar(avatar, presence, AvatarSize.lg, uid = uid)
        Column(Modifier.weight(1f).padding(start = Space.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically, content = top)
            Row(Modifier.padding(top = Space.xxs), verticalAlignment = Alignment.CenterVertically, content = bottom)
        }
    }
    Divider()
}

/** A person in a list: avatar, name and age with [marks], [secondary] beneath, then [trailing]. */
@Composable
fun PersonRow(
    avatar: String,
    presence: Presence?,
    name: String,
    age: String,
    uid: String,
    modifier: Modifier = Modifier,
    secondary: String = "",
    avatarSize: Dp = AvatarSize.lg,
    onClick: (() -> Unit)? = null,
    marks: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalPalette.current
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.row, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(avatar, presence, avatarSize, uid = uid.ifEmpty { null })
        Column(Modifier.weight(1f).padding(start = Space.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(name, age, Modifier.weight(1f, false), uid = uid.ifEmpty { null })
                marks()
            }
            if (secondary.isNotEmpty()) Text(secondary, style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}
