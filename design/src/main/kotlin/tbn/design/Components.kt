package tbn.design

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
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

/**
 * The premium mark: a white diamond on an accent disc with a rim in the theme's background, like the presence dots.
 * The diamond's mass sits in its wide top, so it is set a little low to look centred.
 */
@Composable
fun PremiumBadge(size: Dp = IconSize.xs, modifier: Modifier = Modifier) = BadgeDisc(size, LocalPalette.current.accent, modifier) {
    Icon(Icons.Rounded.Diamond, "Premium", Modifier.offset(y = size * 0.05f).size(size * 0.74f), tint = Color.White)
}

/** A favourite: a white heart on the accent disc, beside the verified and premium marks. */
@Composable
fun FavoriteBadge(size: Dp = IconSize.xs, modifier: Modifier = Modifier) = BadgeDisc(size, LocalPalette.current.accent, modifier) {
    Icon(Icons.Rounded.Favorite, "Favorite", Modifier.size(size * 0.62f), tint = Color.White)
}

/** The verified seal on a photo: white on a dark disc, so it reads on light and dark images alike. */
@Composable
fun VerifiedBadge(size: Dp = IconSize.xs, modifier: Modifier = Modifier) = BadgeDisc(size, Color.Black.copy(alpha = 0.35f), modifier) {
    Icon(Icons.Rounded.Verified, "Verified", Modifier.size(size * 0.86f), tint = Color.White)
}

/** One disc for every badge: [fill] inside a 1 dp rim of the theme's background. */
@Composable
private fun BadgeDisc(size: Dp, fill: Color, modifier: Modifier, mark: @Composable () -> Unit) = Box(
    modifier.size(size).background(LocalPalette.current.background, CircleShape).padding(1.dp).background(fill, CircleShape),
    contentAlignment = Alignment.Center,
) { mark() }

/** Hidden when offline. */
@Composable
fun PresenceBadge(presence: Presence, modifier: Modifier = Modifier, size: Dp = 10.dp, ring: Color = LocalPalette.current.background) {
    if (presence == Presence.Offline) return
    StatusDot(presence, modifier.background(ring, CircleShape).padding(size / 5), size)
}

fun Presence.label() = when (this) {
    Presence.Online -> "Online"
    Presence.Recent -> "Active today"
    Presence.Offline -> "Offline"
}

@Composable
fun Avatar(url: String, presence: Presence?, size: Dp, modifier: Modifier = Modifier, uid: String? = null) {
    val p = LocalPalette.current
    // With a uid, a tap opens the member card, grown out of the picture.
    val card = LocalOpenCard.current
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val tap = if (uid == null || card == null) Modifier else Modifier.onPlaced { at[0] = it }.clip(CircleShape)
        .clickable(onClickLabel = "Profile card", role = Role.Button) { at[0]?.let { card(uid, it.boundsInRoot()) } }
    Box(modifier.size(size).then(tap)) {
        AsyncImage(url, null, Modifier.size(size).clip(CircleShape).background(p.surface3).discreet(LocalUiPrefs.current.discreet.on, p.surface3), contentScale = ContentScale.Crop)
        if (presence != null) PresenceBadge(presence, Modifier.align(Alignment.BottomEnd), if (size > 40.dp) 11.dp else 9.dp)
    }
}

@Composable
fun AgeBadge(age: String) {
    if (age.isEmpty()) return
    Chip(age, emphasis = true, compact = true)
}

/**
 * A fact as a chip (role, mobility, HIV status, age). A hairline rim keeps it visible in every theme, also where the
 * fill matches the page; [emphasis] (the age) takes the accent's tint and rim. Text is the theme's text colour.
 */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, emphasis: Boolean = false, compact: Boolean = false) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(if (compact) Radius.xs else Radius.sm)
    Text(
        text,
        modifier
            .background(if (emphasis) p.accentSoft else p.surface3, shape)
            .border(Hairline, if (emphasis) p.accent.copy(alpha = 0.45f) else p.border, shape)
            .padding(horizontal = if (compact) 5.dp else 7.dp, vertical = if (compact) 1.dp else 3.dp),
        style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
        color = p.text,
        maxLines = 1,
    )
}

@Composable
fun NameAge(name: String, age: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleSmall, uid: String? = null) {
    // With a uid the name is a link to that profile, everywhere names show.
    val open = LocalOpenProfile.current
    val link = if (uid != null && open != null) Modifier.clip(RoundedCornerShape(Radius.xs)).clickable(role = Role.Button, onClickLabel = "Profile") { open(uid) } else Modifier
    // The link covers the name and the age chip only, not the space the row is given around them.
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f, false).then(link), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(name, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
            AgeBadge(age)
        }
    }
}

/** Opens a member's profile on the app's page stack; the app provides it. */
val LocalOpenProfile = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** An unread count on an icon: [countLabel] digits, accent pill, popping in and out. */
@Composable
fun CountBadge(n: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    androidx.compose.animation.AnimatedVisibility(n > 0, modifier, enter = scaleIn(motion()) + fadeIn(motion()), exit = scaleOut(motion()) + fadeOut(motion())) {
        AnimatedContent(countLabel(n.toLong()), label = "badge", transitionSpec = { (slideInVertically(motion()) { it / 2 } + fadeIn(motion())) togetherWith fadeOut(motion(120)) }) { label ->
            Text(
                label, Modifier.background(p.accent, CircleShape).padding(horizontal = Space.xs), color = p.onAccent,
                style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
            )
        }
    }
}

/** Discreet mode: people's pictures are blurred (a veil below Android 12, which cannot blur). */
fun Modifier.discreet(on: Boolean, veil: Color): Modifier = when {
    !on -> this
    Build.VERSION.SDK_INT >= 31 -> blur(18.dp)
    else -> drawWithContent { drawRect(veil) }
}

@Composable
fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.text, enabled: Boolean = true) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(36.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(IconSize.lg), tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    loading: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Box(Modifier.fillMaxWidth().bar()) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).heightIn(min = 52.dp).padding(horizontal = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack) else Spacer(Modifier.width(Space.md))
            Row(
                Modifier.weight(1f).then(if (onTitleClick != null) Modifier.clip(CardShape).clickable(onClick = onTitleClick) else Modifier).padding(Space.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leading?.invoke()
                if (leading != null) Spacer(Modifier.width(Space.md))
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = LocalPalette.current.textSecondary, maxLines = 1)
                }
            }
            actions()
        }
        if (loading) LinearProgressIndicator(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp),
            color = LocalPalette.current.accent, trackColor = Color.Transparent,
        )
    }
}

/** label: shown above the input for form fields; otherwise the placeholder labels the field. */
/**
 * The one text field. [value]/[onValueChange] as usual; the field keeps its own editing state and follows outside changes
 * (a reset, a restored draft). [secret] masks the text; [onAction] runs on the keyboard's action key.
 * [boxed] false draws it as a row of a card (forms): no box of its own, label in the accent while focused.
 * [onClear] adds an × while there is text: it empties the field, then runs (a search field re-searches).
 */
@Composable
fun CompactField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    leading: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 5,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    secret: Boolean = false,
    onAction: (() -> Unit)? = null,
    boxed: Boolean = true,
    onClear: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    var focused by remember { mutableStateOf(false) }
    val state = rememberTextFieldState(value)
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    LaunchedEffect(value) { if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value) }
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.collect { if (it != current) change(it) } }
    val fieldModifier = modifier.onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label ?: placeholder }
    val style = MaterialTheme.typography.bodyLarge.copy(color = p.text)
    val action = onAction?.let { a -> KeyboardActionHandler { a() } }
    val end = trailing ?: if (onClear != null && state.text.isNotEmpty()) {
        {
            IconAction(Icons.Rounded.Close, "Clear", {
                state.clearText()
                onClear()
            }, tint = p.textSecondary)
        }
    } else null
    val decorator = TextFieldDecorator { inner ->
        Row(
            if (boxed) Modifier
                .heightIn(min = RowHeight.compact)
                .background(p.surface3, CardShape)
                .border(Hairline, if (focused) p.accent else p.border, CardShape)
                .padding(start = 10.dp, end = if (end != null) 0.dp else 10.dp)
            else Modifier.heightIn(min = RowHeight.list).padding(horizontal = Space.row),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                Icon(leading, null, Modifier.size(IconSize.sm), tint = p.textSecondary)
                Spacer(Modifier.width(Space.md))
            }
            Column(Modifier.weight(1f).padding(vertical = Space.md)) {
                if (label != null) Text(label, style = MaterialTheme.typography.labelSmall, color = if (!boxed && focused) p.accent else p.textSecondary)
                Box {
                    if (state.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = p.textSecondary, maxLines = 1)
                    inner()
                }
            }
            // A fixed slot, so the field keeps its height whether or not the button shows.
            if (end != null) Box(Modifier.size(RowHeight.compact), contentAlignment = Alignment.Center) { end() }
        }
    }
    if (secret) BasicSecureTextField(
        state, fieldModifier, textStyle = style, cursorBrush = SolidColor(p.accent), onKeyboardAction = action, decorator = decorator,
        keyboardOptions = keyboardOptions.copy(keyboardType = KeyboardType.Password),
    ) else BasicTextField(
        state, fieldModifier, textStyle = style, cursorBrush = SolidColor(p.accent), keyboardOptions = keyboardOptions,
        onKeyboardAction = action, lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(1, maxLines),
        decorator = decorator,
    )
}
/**
 * The one control button for actions beside fields and chips, on bars and over the map: a circle with the chips' fill and
 * hairline rim; [active] takes the selected chip's accent tint. [small] for minor ones (the map's credits).
 */
@Composable
fun ControlButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, active: Boolean = false, small: Boolean = false) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val size = if (small) 28.dp else 36.dp
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction)
            .size(size)
            .clip(CircleShape)
            .background(animateColorAsState(if (active) p.accentSoft else p.surface3, motion(), label = "control").value)
            .border(Hairline, animateColorAsState(if (active) p.accent.copy(alpha = 0.5f) else p.border, motion(), label = "controlRim").value, CircleShape)
            .clickable(interaction, ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(if (small) 16.dp else IconSize.md), tint = if (active) p.accent else p.text) }
}

/** A chip over a photo: the media scrim and text, with a faint rim, so it reads on any picture. */
@Composable
fun MediaChip(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Text(
        text,
        modifier.background(p.scrim, RoundedCornerShape(Radius.xs)).border(Hairline, p.onMedia.copy(alpha = 0.35f), RoundedCornerShape(Radius.xs))
            .padding(horizontal = Space.xs),
        style = MaterialTheme.typography.labelSmall, color = p.onMedia, maxLines = 1,
    )
}

/** Multi-choice chip. */
@Composable
fun Pill(selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(interaction)
            .heightIn(min = 30.dp)
            .clip(CircleShape)
            .background(animateColorAsState(if (selected) p.accentSoft else p.surface3, motion(), label = "pill").value)
            .border(Hairline, animateColorAsState(if (selected) p.accent.copy(alpha = 0.5f) else p.border, motion(), label = "pillRim").value, CircleShape)
            .toggleable(selected, interaction, ripple(), role = Role.Checkbox) { onClick() }
            .padding(horizontal = 11.dp, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) p.text else p.textSecondary, maxLines = 1)
    }
}

/** Single choice: one outlined row split into equal segments. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(Radius.sm)
    Row(modifier.fillMaxWidth().heightIn(min = 36.dp).clip(shape).border(Hairline, p.border, shape)) {
        options.forEachIndexed { i, (value, label) ->
            if (i > 0) Box(Modifier.width(Hairline).heightIn(min = 36.dp).background(p.border))
            val on = value == selected
            Box(
                Modifier.weight(1f).heightIn(min = 36.dp).background(if (on) p.accentSoft else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onSelect(value) }.padding(horizontal = Space.sm),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, style = MaterialTheme.typography.labelMedium, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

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
        Modifier.heightIn(min = RowHeight.compact).fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.row),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(IconSize.sm), tint = color)
            Spacer(Modifier.width(Space.lg))
        }
        Text(label, Modifier.weight(1f, false), style = MaterialTheme.typography.bodyMedium, color = color)
        if (selected) {
            Spacer(Modifier.weight(1f).widthIn(min = Space.lg))
            Icon(Icons.Rounded.Check, "selected", Modifier.size(IconSize.sm), tint = p.accent)
        }
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(start = Space.row, end = Space.row, top = Space.xl, bottom = Space.sm),
        style = MaterialTheme.typography.labelMedium,
        color = LocalPalette.current.textSecondary,
    )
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
) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = RowHeight.list).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.row, vertical = if (lines > 1) Space.sm else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (stacked && value != null) Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
            Text(value, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        } else {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)
            if (value != null) Text(
                value, Modifier.padding(start = Space.lg).widthIn(max = 200.dp), style = MaterialTheme.typography.bodyMedium, color = p.textSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
            )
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
fun ToggleRow(label: String, checked: Boolean?, onChange: (Boolean) -> Unit, enabled: Boolean = true, premium: Boolean = false) {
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
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (premium) PremiumBadge(IconSize.sm, Modifier.padding(start = Space.sm))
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
                androidx.compose.animation.AnimatedVisibility(isSelected(v), enter = scaleIn(motion()) + fadeIn(motion()), exit = scaleOut(motion()) + fadeOut(motion())) {
                    Icon(Icons.Rounded.Check, "Selected", Modifier.padding(start = Space.sm).size(IconSize.md), tint = p.accent)
                }
            })
        }
    }
}

/** Drawn only; the row owns the click. */
@Composable
fun Toggle(checked: Boolean?) {
    val p = LocalPalette.current
    val pos by animateFloatAsState(if (checked == true) 1f else 0f, if (LocalEffects.current) motion() else snap(), label = "toggle")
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
fun TypingDots() {
    val effects = LocalEffects.current
    val color = LocalPalette.current.textSecondary
    val phase = if (effects) rememberInfiniteTransition(label = "typing").animateFloat(0f, 3f, infiniteRepeatable(tween(1050), RepeatMode.Restart), label = "dots") else null
    Canvas(Modifier.size(22.dp, 8.dp).clearAndSetSemantics { contentDescription = "Typing" }) {
        val t = phase?.value ?: 0f
        val r = size.height / 2.6f
        for (i in 0..2) {
            val d = (t - i + 3f) % 3f
            val lift = if (phase != null && d < 1f) sin(d * PI).toFloat() else 0f
            drawCircle(color.copy(alpha = 0.45f + 0.55f * lift), r, Offset(r + i * (size.width - 2 * r) / 2, size.height / 2 - lift * r * 0.8f))
        }
    }
}

/** One check for sent, two for read; the marks are centred in whatever size the caller gives. */
@Composable
fun Ticks(read: Boolean, modifier: Modifier = Modifier.size(14.dp, 9.dp)) {
    val color = if (read) LocalPalette.current.accent else LocalPalette.current.textSecondary
    Canvas(modifier.clearAndSetSemantics { contentDescription = if (read) "Read" else "Sent" }) {
        val w = 1.4.dp.toPx()
        val h = minOf(size.height, 9.dp.toPx())
        val glyph = h * 0.95f
        val gap = h * 0.5f
        val total = if (read) glyph + gap else glyph
        val x0 = (size.width - total) / 2
        val y0 = (size.height - h) / 2
        fun check(dx: Float) {
            drawLine(color, Offset(x0 + dx, y0 + h * 0.55f), Offset(x0 + dx + h * 0.35f, y0 + h * 0.9f), w, StrokeCap.Round)
            drawLine(color, Offset(x0 + dx + h * 0.35f, y0 + h * 0.9f), Offset(x0 + dx + glyph, y0 + h * 0.1f), w, StrokeCap.Round)
        }
        check(0f)
        if (read) check(gap)
    }
}

/**
 * A sheet or dialog is its own window, and Android focuses its first focusable node, which shows the keyboard for a text field.
 * The window's frame takes that focus instead, so fields gain it only when tapped.
 */
@Composable
fun Modifier.holdFocus(): Modifier {
    val hold = remember { FocusRequester() }
    LaunchedEffect(Unit) { hold.requestFocus() }
    return focusRequester(hold).focusable()
}

/** Whether a network is up; an error with Retry retries once by itself when it comes back. */
val LocalOnline = staticCompositionLocalOf { true }

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val online = LocalOnline.current
    var was by remember { mutableStateOf(online) }
    val retry by rememberUpdatedState(onRetry)
    // Only the offline → online edge, never the first composition: a server-side error must not loop.
    LaunchedEffect(online) {
        if (online && !was) retry()
        was = online
    }
    Row(modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f, false), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.textSecondary)
        TbnTextButton(onRetry, Modifier.padding(start = Space.md)) { Text("Retry") }
    }
}

/** A page still loading: one centred spinner, the only one on screen. */
@Composable
fun LoadingState(modifier: Modifier = Modifier) = Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Progress() }

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(Space.xxl), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.textSecondary)
}

/** Status line pinned under a top bar; a non-error notice clears itself after 3 s. */
@Composable
fun Notice(text: String?, error: Boolean = false, onTimeout: (() -> Unit)? = null) {
    if (text != null && !error && onTimeout != null) LaunchedEffect(text) {
        delay(3_000)
        onTimeout()
    }
    val p = LocalPalette.current
    // Unfolds in and folds away, keeping its last text while it leaves.
    val last = remember { arrayOf(text) }
    if (text != null) last[0] = text
    androidx.compose.animation.AnimatedVisibility(text != null, enter = expandVertically(motion()) + fadeIn(motion()), exit = shrinkVertically(motion()) + fadeOut(motion())) {
        Text(
            last[0].orEmpty(),
            Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.xs).semantics { liveRegion = LiveRegionMode.Polite },
            color = if (error) p.error else p.text,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().layer(Level.Card), content = content)
}

@Composable
/** Between rows of a card: [inset] from the start (the text, or past an avatar), always [Space.row] from the end. */
fun Divider(inset: Dp = Space.row) = HorizontalDivider(Modifier.padding(start = inset, end = Space.row), thickness = Hairline, color = LocalPalette.current.border)

/** Title, optional text, optional content, then Cancel and the action at the end; without a body the buttons sit 12 dp under the title. */
@Composable
fun TbnDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: String? = null,
    onConfirm: () -> Unit = {},
    text: String? = null,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    dismiss: String = "Cancel",
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val p = LocalPalette.current
    DialogFrame(onDismiss, PaddingValues(start = 20.dp, end = Space.lg, top = Space.xl, bottom = Space.md)) {
        Text(title, Modifier.padding(end = Space.md), style = MaterialTheme.typography.titleMedium)
        if (text != null) Text(text, Modifier.padding(top = Space.sm, end = Space.md), style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
        // The body scrolls inside the dialog, so long lists and fields never push the buttons off screen.
        if (content != null) Column(Modifier.padding(top = Space.lg, end = Space.md).heightIn(max = 460.dp).verticalScroll(rememberScrollState()), content = content)
        Row(Modifier.fillMaxWidth().padding(top = if (text == null && content == null) Space.md else Space.lg), horizontalArrangement = Arrangement.End) {
            TbnTextButton(onDismiss, color = p.textSecondary) { Text(dismiss) }
            if (confirm != null) TbnTextButton(onConfirm, enabled = confirmEnabled, color = if (destructive) p.error else p.text) {
                Text(confirm, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** The one dialog window: initial focus on the frame, overlay surface, panel shape, width. */
@Composable
private fun DialogFrame(onDismiss: () -> Unit, padding: PaddingValues, content: @Composable ColumnScope.() -> Unit) = Dialog(onDismiss) {
    // Settles in from slightly smaller, with the window's own fade.
    val effects = LocalEffects.current
    val scale = remember { Animatable(if (effects) 0.92f else 1f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 500f)) }
    Column(
        Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }.holdFocus().widthIn(280.dp, 360.dp).layer(Level.Overlay, PanelShape).padding(padding),
        content = content,
    )
}

@Composable
fun TbnTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = LocalPalette.current.text, content: @Composable RowScope.() -> Unit) {
    TextButton(
        onClick, modifier, enabled = enabled, shape = CardShape,
        colors = ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = LocalPalette.current.textSecondary.copy(alpha = 0.5f)),
        content = content,
    )
}

@Composable
fun Progress(modifier: Modifier = Modifier, small: Boolean = false, color: Color = LocalPalette.current.accent) =
    CircularProgressIndicator(modifier.size(if (small) 20.dp else 28.dp), color = color, strokeWidth = if (small) 2.dp else 2.5.dp, trackColor = Color.Transparent)

@Composable
fun Progress(progress: () -> Float, modifier: Modifier = Modifier) =
    CircularProgressIndicator(progress, modifier.size(20.dp), color = LocalPalette.current.accent, strokeWidth = 2.dp, trackColor = LocalPalette.current.border)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TbnSheet(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(topStart = Radius.lg, topEnd = Radius.lg)
    ModalBottomSheet(
        onDismissRequest, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)), shape = shape, containerColor = p.background,
        contentColor = p.text, tonalElevation = 0.dp, dragHandle = null, contentWindowInsets = { WindowInsets(0) },
    ) {
        // The rim goes on the content, which moves with the sheet: on the sheet's modifier it was drawn where the sheet
        // started, a faint frame over the screen behind it. The content pads the navigation bar itself.
        Box(Modifier.holdFocus().border(Hairline, p.border, shape)) { content() }
    }
}

/**
 * A 3 dp track with small ring thumbs: one value for seeking, two for a range. A touch moves the nearer thumb and drags it;
 * each thumb is its own focusable node with progress semantics, so TalkBack and arrow keys can set it.
 */
@Composable
fun TbnSlider(
    values: List<Float>,
    onChange: (List<Float>) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    onDone: () -> Unit = {},
    active: Color = LocalPalette.current.accent,
    inactive: Color = LocalPalette.current.border,
    thumbFill: Color = LocalPalette.current.surface1,
) {
    val current by rememberUpdatedState(values)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val span = (range.endInclusive - range.start).coerceAtLeast(1e-6f)
    fun fraction(v: Float) = ((v - range.start) / span).coerceIn(0f, 1f)
    /** Moves thumb [i] to [v], keeping a range ordered. */
    fun set(i: Int, v: Float) {
        val next = current.toMutableList()
        next[i] = v.coerceIn(range)
        if (next.size == 2) next[i] = if (i == 0) minOf(next[0], next[1]) else maxOf(next[1], next[0])
        change(next)
    }
    val thumb = 14.dp
    BoxWithConstraints(
        modifier.fillMaxWidth().height(RowHeight.compact).pointerInput(range) {
            val pad = (thumb / 2).toPx()
            val width = size.width - 2 * pad
            fun valueAt(x: Float) = range.start + ((x - pad) / width).coerceIn(0f, 1f) * span
            awaitEachGesture {
                val down = awaitFirstDown()
                val i = current.indices.minBy { abs(pad + fraction(current[it]) * width - down.position.x) }
                set(i, valueAt(down.position.x))
                drag(down.id) {
                    set(i, valueAt(it.position.x))
                    it.consume()
                }
                done()
            }
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        val width = maxWidth - thumb
        Canvas(Modifier.fillMaxWidth().height(3.dp).padding(horizontal = thumb / 2)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(inactive, cornerRadius = r)
            val from = if (current.size == 2) fraction(current[0]) else 0f
            drawRoundRect(active, Offset(from * size.width, 0f), Size((fraction(current.last()) - from) * size.width, size.height), r)
        }
        current.forEachIndexed { i, v ->
            Box(
                Modifier.offset(x = width * fraction(v)).size(thumb).background(thumbFill, CircleShape).border(2.dp, active, CircleShape)
                    .progressSemantics(v, range)
                    .semantics {
                        setProgress { target ->
                            set(i, target)
                            done()
                            true
                        }
                    }
                    .focusable()
                    .onKeyEvent { e ->
                        val step = when (e.key) {
                            Key.DirectionRight, Key.DirectionUp -> span / 20
                            Key.DirectionLeft, Key.DirectionDown -> -span / 20
                            else -> return@onKeyEvent false
                        }
                        if (e.type == KeyEventType.KeyDown) {
                            set(i, v + step)
                            done()
                        }
                        true
                    },
            )
        }
    }
}
