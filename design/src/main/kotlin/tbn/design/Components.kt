package tbn.design

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import tbn.core.Presence

@Composable
fun StatusDot(presence: Presence, modifier: Modifier = Modifier, size: Dp = 9.dp) {
    val p = LocalPalette.current
    Canvas(modifier.size(size).clearAndSetSemantics { contentDescription = presence.label() }) {
        drawCircle(presence.color(p))
    }
}

fun Presence.color(p: Palette) = when (this) {
    Presence.Online -> p.online
    Presence.Recent -> p.recent
    Presence.Offline -> p.offline
}

/** Badge on avatars and photos: shown only for online and active-today, like the map's coloured dots. */
@Composable
fun PresenceBadge(presence: Presence, modifier: Modifier = Modifier, size: Dp = 10.dp, ring: Color = LocalPalette.current.background) {
    if (presence == Presence.Offline) return
    StatusDot(presence, modifier.background(ring, CircleShape).padding(size / 5), size)
}

fun Presence.label() = when (this) {
    Presence.Online -> "online"
    Presence.Recent -> "active today"
    Presence.Offline -> "offline"
}

@Composable
fun Avatar(url: String, presence: Presence?, size: Dp, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.size(size)) {
        AsyncImage(url, null, Modifier.size(size).clip(CircleShape).background(p.surface3), contentScale = ContentScale.Crop)
        if (presence != null) PresenceBadge(presence, Modifier.align(Alignment.BottomEnd), if (size > 40.dp) 11.dp else 9.dp)
    }
}

@Composable
fun AgeBadge(age: String, modifier: Modifier = Modifier) {
    if (age.isEmpty()) return
    val p = LocalPalette.current
    Text(
        age,
        modifier
            .background(p.accentSoft, RoundedCornerShape(Radius.xs))
            .border(0.75.dp, p.accent.copy(alpha = 0.35f), RoundedCornerShape(Radius.xs))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall,
        color = p.text,
        maxLines = 1,
    )
}

@Composable
fun NameAge(name: String, age: String, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleSmall) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(name, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
        AgeBadge(age)
    }
}

@Composable
fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.text, enabled: Boolean = true) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(36.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(22.dp), tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().glass().windowInsetsPadding(WindowInsets.statusBars).heightIn(min = 52.dp).padding(horizontal = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack) else Spacer(Modifier.width(8.dp))
        Row(
            Modifier.weight(1f).then(if (onTitleClick != null) Modifier.clip(RoundedCornerShape(Radius.md)).clickable(onClick = onTitleClick) else Modifier).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            if (leading != null) Spacer(Modifier.width(8.dp))
            androidx.compose.foundation.layout.Column {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = LocalPalette.current.textSecondary, maxLines = 1)
            }
        }
        actions()
    }
}

@Composable
fun CompactField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 5,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    password: Boolean = false,
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(if (singleLine) Radius.md else Radius.lg)
    BasicTextField(
        value, onValueChange,
        modifier.onFocusChanged { focused = it.isFocused },
        singleLine = singleLine, maxLines = maxLines,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text),
        cursorBrush = SolidColor(p.accent),
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        decorationBox = { inner ->
            Row(
                Modifier
                    .heightIn(min = 40.dp)
                    .background(p.surface3, shape)
                    .border(1.dp, if (focused) p.accent.copy(alpha = 0.6f) else p.border, shape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) {
                    Icon(leading, null, Modifier.size(18.dp), tint = p.textSecondary)
                    Spacer(Modifier.width(8.dp))
                }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = p.textSecondary, maxLines = 1)
                    inner()
                }
                trailing?.invoke()
            }
        },
    )
}

@Composable
fun Pill(selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(interaction)
            .height(30.dp)
            .clip(CircleShape)
            .background(if (selected) p.accentSoft else p.surface3)
            .border(1.dp, if (selected) p.accent.copy(alpha = 0.5f) else p.border, CircleShape)
            .clickable(interaction, ripple(), role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(15.dp), tint = if (selected) p.accent else p.textSecondary)
            Spacer(Modifier.width(5.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) p.text else p.textSecondary, maxLines = 1)
    }
}

@Composable
fun CompactMenu(expanded: Boolean, onDismiss: () -> Unit, offset: DpOffset = DpOffset(0.dp, 0.dp), content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    DropdownMenu(
        expanded, onDismiss, offset = offset,
        shape = RoundedCornerShape(Radius.md),
        containerColor = p.surface3,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
        content = content,
    )
}

@Composable
fun MenuItem(label: String, icon: ImageVector?, onClick: () -> Unit, destructive: Boolean = false, enabled: Boolean = true) {
    val p = LocalPalette.current
    val color = if (destructive) p.error else p.text
    Row(
        Modifier.heightIn(min = 40.dp).fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = if (enabled) color else p.textSecondary)
            Spacer(Modifier.width(12.dp))
        }
        Text(label, style = MaterialTheme.typography.bodyMedium, color = if (enabled) color else p.textSecondary)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelSmall,
        color = LocalPalette.current.textSecondary,
    )
}

@Composable
fun ListRow(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, value: String? = null, tint: Color = Color.Unspecified, trailing: (@Composable () -> Unit)? = null) {
    val p = LocalPalette.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp).clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (tint == Color.Unspecified) p.textSecondary else tint)
            Spacer(Modifier.width(12.dp))
        }
        if (value != null && value.length + label.length > 38) androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        } else {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (value != null) Text(value, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, color = p.textSecondary, maxLines = 1)
        }
        trailing?.invoke()
    }
}

@Composable
fun TypingDots(modifier: Modifier = Modifier, color: Color = LocalPalette.current.textSecondary) {
    val effects = LocalEffects.current
    val phase = if (effects) {
        val t = rememberInfiniteTransition(label = "typing")
        t.animateFloat(0f, 3f, infiniteRepeatable(tween(1050), RepeatMode.Restart), label = "dots").value
    } else 0f
    Canvas(modifier.size(22.dp, 8.dp).clearAndSetSemantics { contentDescription = "typing" }) {
        val r = size.height / 2.6f
        for (i in 0..2) {
            val d = ((phase - i + 3f) % 3f)
            val lift = if (effects && d < 1f) kotlin.math.sin(d * Math.PI).toFloat() else 0f
            drawCircle(color.copy(alpha = 0.45f + 0.55f * lift), r, Offset(r + i * (size.width - 2 * r) / 2, size.height / 2 - lift * r * 0.8f))
        }
    }
}

@Composable
fun Ticks(read: Boolean, modifier: Modifier = Modifier, color: Color = if (read) LocalPalette.current.accent else LocalPalette.current.textSecondary) {
    Canvas(modifier.size(14.dp, 9.dp).clearAndSetSemantics { contentDescription = if (read) "read" else "sent" }) {
        val w = 1.4.dp.toPx()
        fun check(dx: Float) {
            drawLine(color, Offset(dx, size.height * 0.55f), Offset(dx + size.height * 0.35f, size.height * 0.9f), w, StrokeCap.Round)
            drawLine(color, Offset(dx + size.height * 0.35f, size.height * 0.9f), Offset(dx + size.height * 0.95f, size.height * 0.1f), w, StrokeCap.Round)
        }
        check(0f)
        if (read) check(size.width * 0.32f)
    }
}

@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f, false), style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
        if (onRetry != null) Text(
            "Retry", Modifier.padding(start = 8.dp).clip(RoundedCornerShape(Radius.md)).clickable(onClick = onRetry).padding(horizontal = 8.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge, color = p.accent,
        )
    }
}

/** Empty list or screen: one muted icon and one short line, centred, the same everywhere. */
@Composable
fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    androidx.compose.foundation.layout.Column(modifier.padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(40.dp), tint = p.textSecondary.copy(alpha = 0.6f))
        Text(text, Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
    }
}
