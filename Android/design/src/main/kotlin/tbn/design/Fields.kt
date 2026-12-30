package tbn.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// Inputs: the one text field and the slider.

/** The one text field; [label] shows above it in forms, otherwise the placeholder labels it. */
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
    // The field's own text, last handed up: when it comes back as [value] it is no news. Only a change from outside (a
    // clear, a draft) is written in; else a late echo would overwrite what was typed since, dropping letters.
    val sent = remember { arrayOf(value) }
    LaunchedEffect(value) {
        if (value != sent[0] && state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
        sent[0] = value
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect {
            if (it != current) {
                sent[0] = it
                change(it)
            }
        }
    }
    val fieldModifier = modifier.onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label ?: placeholder }
    // Every line exactly as high as the next, whatever fonts the phone, the hint, the text or an emoji bring: the box never changes size.
    val style = MaterialTheme.typography.bodyLarge.copy(color = p.text, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
    val line = with(LocalDensity.current) { style.lineHeight.roundToPx().toDp() }
    // The keyboard's action done (search, send): the keyboard goes with the focus.
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val action = onAction?.let { a ->
        KeyboardActionHandler {
            a()
            keyboard?.hide()
            focus.clearFocus(force = true)
        }
    }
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
                .background(sheen(p.surface3, p.text, 0.035f), CardShape)
                .border(if (focused) 1.5.dp else Hairline, if (focused) p.accentInk else p.border, CardShape)
                .padding(start = 10.dp, end = if (end != null) 0.dp else 10.dp)
            else Modifier.heightIn(min = RowHeight.list).padding(horizontal = Space.row),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                Icon(leading, null, Modifier.size(IconSize.sm), tint = p.textSecondary)
                Spacer(Modifier.width(Space.md))
            }
            Column(Modifier.weight(1f).padding(vertical = Space.md)) {
                if (label != null) Text(label, style = MaterialTheme.typography.labelSmall, color = if (!boxed && focused) p.accentInk else p.textSecondary)
                Box(if (state.text.isEmpty()) Modifier.height(line) else Modifier.heightIn(min = line), contentAlignment = Alignment.CenterStart) {
                    if (state.text.isEmpty()) Text(placeholder, style = style, color = p.textSecondary, maxLines = 1)
                    inner()
                }
            }
            // A fixed slot, so the field keeps its height whether or not the button shows.
            if (end != null) Box(Modifier.size(RowHeight.compact), contentAlignment = Alignment.Center) { end() }
        }
    }
    if (secret) BasicSecureTextField(
        state, fieldModifier, textStyle = style, cursorBrush = SolidColor(p.accentInk), onKeyboardAction = action, decorator = decorator,
        keyboardOptions = keyboardOptions.copy(keyboardType = KeyboardType.Password),
    ) else BasicTextField(
        state, fieldModifier, textStyle = style, cursorBrush = SolidColor(p.accentInk), keyboardOptions = keyboardOptions,
        onKeyboardAction = action, lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(1, maxLines),
        decorator = decorator,
    )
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
    active: Color = LocalPalette.current.accentInk,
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
            // A sideways drag moves the nearest thumb, a tap sets it; a vertical swipe is left to the scrolling around.
            awaitEachGesture {
                val down = awaitFirstDown()
                val i = current.indices.minBy { abs(pad + fraction(current[it]) * width - down.position.x) }
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                if (start == null) {
                    val up = currentEvent.changes.firstOrNull { it.id == down.id }
                    if (up != null && !up.pressed && !up.isConsumed) {
                        set(i, valueAt(up.position.x))
                        done()
                    }
                    return@awaitEachGesture
                }
                set(i, valueAt(start.position.x))
                horizontalDrag(start.id) {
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
