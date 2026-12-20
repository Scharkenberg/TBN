package tbn.design

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

// Screen furniture: the top bar, states (loading, empty, error), notices, dialogs, sheets, progress.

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
                    // Every page's title one size, a step above section heads and rows: the same ladder on every screen.
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = LocalPalette.current.textSecondary, maxLines = 1)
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


/** Nothing to show: a soft round mark with [icon] over the line, centred where it is placed. */
@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.Inbox) {
    val p = LocalPalette.current
    Column(modifier.padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Box(Modifier.size(64.dp).background(p.accent.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = p.accent)
        }
        Text(text, style = MaterialTheme.typography.bodyLarge, color = p.textSecondary)
    }
}


/**
 * Status line pinned under a top bar. With [onDone], a notice clears itself after 3 s. An error stays until tapped, on
 * every screen: hidden here until its text changes, and [onDone] told where given.
 */
@Composable
fun Notice(text: String?, error: Boolean = false, onDone: (() -> Unit)? = null) {
    if (text != null && !error && onDone != null) LaunchedEffect(text) {
        delay(3_000)
        onDone()
    }
    var hidden by remember(text) { mutableStateOf(false) }
    val p = LocalPalette.current
    // Unfolds in and folds away, keeping its last text while it leaves.
    val last = remember { arrayOf(text) }
    if (text != null) last[0] = text
    // Written out: inside a Row or Column the scoped AnimatedVisibility would be picked (also in Rows.kt, Badges.kt).
    androidx.compose.animation.AnimatedVisibility(text != null && !hidden, enter = expandVertically(motion()) + fadeIn(motion()), exit = shrinkVertically(motion()) + fadeOut(motion())) {
        Text(
            last[0].orEmpty(),
            Modifier.fillMaxWidth().then(if (error) Modifier.clickable(onClickLabel = "Dismiss") { hidden = true; onDone?.invoke() } else Modifier)
                // A tinted strip with an edge in its colour: it reads as a message, not as stray text.
                .background(if (error) p.error.copy(alpha = 0.12f) else p.accentSoft.copy(alpha = 0.7f))
                .drawBehind { drawRect(if (error) p.error else p.accent, size = Size(3.dp.toPx(), size.height)) }
                .padding(horizontal = Space.xl, vertical = Space.sm).semantics { liveRegion = LiveRegionMode.Polite },
            color = if (error) p.error else p.text,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}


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
        contentColor = p.text, tonalElevation = 0.dp, dragHandle = null, contentWindowInsets = { WindowInsets.ime },
    ) {
        // The rim on the content, which moves with the sheet; the content pads the navigation bar itself.
        Box(Modifier.holdFocus().border(Hairline, p.border, shape)) { content() }
    }
}

/** The side inset of everything in a [HeaderBar]; rows of pills take it as content padding, so they scroll to the edge. */
val HeaderInset = Space.lg

/** The head of a tab's list (search, filters, pills): one bar under the status bar, one rhythm on every tab. */
@Composable
fun HeaderBar(modifier: Modifier = Modifier, inset: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().bar().windowInsetsPadding(WindowInsets.statusBars).padding(vertical = Space.md, horizontal = if (inset) HeaderInset else 0.dp),
    verticalArrangement = Arrangement.spacedBy(Space.sm),
    content = content,
)

/** Shows a short line ("Flash sent") in the app-wide notice bar; for actions taken where no screen has its own. */
val LocalNotify = staticCompositionLocalOf<(String) -> Unit> { {} }

/** The app-wide notice bar, at the top over [content], gone after a few seconds: the same [Notice] as on every screen. */
@Composable
fun NoticeHost(content: @Composable () -> Unit) {
    var text by remember { mutableStateOf<String?>(null) }
    val notify = remember { { t: String -> text = t } }
    CompositionLocalProvider(LocalNotify provides notify) {
        Box(Modifier.fillMaxSize()) {
            content()
            Box(Modifier.align(Alignment.TopCenter).statusBarsPadding()) { Notice(text) { text = null } }
        }
    }
}
