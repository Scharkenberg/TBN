package tbn.design

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import tbn.core.MemberFilter
import tbn.core.MemberMode
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

// Screen furniture: the top bar, states (loading, empty, error), notices, dialogs, sheets, progress.

/** [place]: ends the [subtitle], fading in where it comes later. */
@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    place: String? = null,
    subtitleColor: Color = LocalPalette.current.textSecondary,
    leading: (@Composable () -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    loading: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Box(Modifier.fillMaxWidth().bar()) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).heightIn(min = 56.dp).padding(horizontal = Space.xs),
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
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Row {
                        val style = MaterialTheme.typography.labelMedium
                        FitText(subtitle, style = style, color = subtitleColor)
                        val arriving = Modifier.arriving(place != null)
                        if (place != null) FitText(" · $place", Modifier.weight(1f, false).then(arriving), style, subtitleColor)
                    }
                }
            }
            actions()
        }
        if (loading) LinearProgressIndicator(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp),
            color = LocalPalette.current.accentInk, trackColor = Color.Transparent,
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

/** Only the offline → online edge, never the first composition: a server-side error must not loop. */
@Composable
internal fun OnBackOnline(action: () -> Unit) {
    val online = LocalOnline.current
    OnChange(online) { if (online) action() }
}

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    OnBackOnline(onRetry)
    Row(modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f, false), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.textSecondary)
        TbnTextButton(onRetry, Modifier.padding(start = Space.md)) { Text("Retry") }
    }
}

/** A page still loading: one centred spinner, the only one on screen; a wait too short to see shows none. */
@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    val late by produceState(false) {
        delay(200)
        value = true
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (late) Progress() }
}

/** Nothing to show: a soft round mark with [icon] over the line, centred where it is placed. */
@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.Inbox) {
    val p = LocalPalette.current
    Column(modifier.padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Box(Modifier.size(64.dp).background(p.accent.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = p.accentInk)
        }
        Text(text, style = MaterialTheme.typography.bodyLarge, color = p.textSecondary, textAlign = TextAlign.Center)
    }
}

/**
 * Status line pinned under a top bar. With [onDone], a notice clears itself after 3 s. An error stays until tapped, on
 * every screen: hidden here until its text changes, and [onDone] told where given. [action]: a button at its end.
 */
@Composable
fun Notice(text: String?, error: Boolean = false, minHeight: Dp = 0.dp, action: Pair<String, () -> Unit>? = null, progress: (() -> Float)? = null, onDone: (() -> Unit)? = null) {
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
    androidx.compose.animation.AnimatedVisibility(text != null && !hidden, enter = RevealIn, exit = RevealOut) {
        Row(
            Modifier.fillMaxWidth().then(if (error) Modifier.clickable(onClickLabel = "Dismiss") { hidden = true; onDone?.invoke() } else Modifier)
                // A tinted strip with an edge in its colour: it reads as a message, not as stray text.
                .background(if (error) p.error.copy(alpha = 0.12f) else p.accentSoft.copy(alpha = 0.7f))
                .drawBehind { drawRect(if (error) p.error else p.accent, size = Size(3.dp.toPx(), size.height)) }
                .heightIn(min = minHeight).padding(start = Space.xl, end = if (action == null) Space.xl else Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                last[0].orEmpty(), Modifier.weight(1f).padding(vertical = Space.sm).semantics { liveRegion = LiveRegionMode.Polite },
                color = if (error) p.error else p.text, style = MaterialTheme.typography.bodySmall,
            )
            action?.let { (label, act) -> TbnTextButton(act, color = p.error) { Text(label) } }
            progress?.let {
                val known by remember { derivedStateOf { it() >= 0 } }
                if (known) Progress(it) else Progress(small = true)
            }
        }
    }
}

/** [modal]: a tap beside it does nothing, for what would be lost by one. Title, optional text, optional content, then Cancel and the action at the end; without a body the buttons sit 12 dp under the title. */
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
    modal: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val p = LocalPalette.current
    DialogFrame(onDismiss, modal, PaddingValues(start = 20.dp, end = Space.lg, top = Space.xl, bottom = Space.md)) {
        Text(title, Modifier.padding(end = Space.md), style = MaterialTheme.typography.titleMedium)
        if (text != null) Text(text, Modifier.padding(top = Space.sm, end = Space.md), style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
        // The body scrolls inside the dialog, so long lists and fields never push the buttons off screen.
        if (content != null) Column(Modifier.weight(1f, false).padding(top = Space.lg, end = Space.md).heightIn(max = 460.dp).verticalScroll(rememberScrollState()), content = content)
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
private fun DialogFrame(onDismiss: () -> Unit, modal: Boolean, padding: PaddingValues, content: @Composable ColumnScope.() -> Unit) = Dialog(onDismiss, DialogProperties(dismissOnClickOutside = !modal)) {
    DialogWindowEffects()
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
fun Progress(modifier: Modifier = Modifier, small: Boolean = false, color: Color = LocalPalette.current.accentInk) =
    CircularProgressIndicator(modifier.size(if (small) 20.dp else 28.dp), color = color, strokeWidth = if (small) 2.dp else 2.5.dp, trackColor = Color.Transparent)

@Composable
fun Progress(progress: () -> Float, modifier: Modifier = Modifier) =
    CircularProgressIndicator(progress, modifier.size(20.dp), color = LocalPalette.current.accentInk, strokeWidth = 2.dp, trackColor = LocalPalette.current.border)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TbnSheet(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(topStart = Radius.lg, topEnd = Radius.lg)
    ModalBottomSheet(
        onDismissRequest, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)), shape = shape, containerColor = p.background,
        contentColor = p.text, tonalElevation = 0.dp, dragHandle = null, contentWindowInsets = { WindowInsets.ime },
    ) {
        // Never under the status bar, the keyboard up or not: at most the height between them, the content scrolling within.
        val density = LocalDensity.current
        val room = LocalWindowInfo.current.containerSize.height - WindowInsets.statusBars.getTop(density) - WindowInsets.ime.getBottom(density)
        // The rim on the content, which moves with the sheet; the content pads the navigation bar itself.
        Box(Modifier.heightIn(max = with(density) { room.toDp() }).holdFocus().border(Hairline, p.border, shape)) { content() }
    }
}

/** The side inset of everything in a [SearchHeader]; rows of pills take it as content padding, so they scroll to the edge. */
private val HeaderInset = Space.lg

/**
 * The head of every searchable tab (Members, Map, Chats, Videos): the search field and its round actions on one line,
 * pills under it (between the two on a wide screen, where height is short), all at the same place, size and insets on each. [onSearch] searches on the keyboard's action; without
 * it the field filters as typed. [top] is a line above (Chats' "Send to").
 */
@Composable
fun SearchHeader(
    query: String,
    onQuery: (String) -> Unit,
    onClear: () -> Unit,
    onSearch: (() -> Unit)? = null,
    top: (@Composable () -> Unit)? = null,
    pills: (LazyListScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    val oneLine = pills != null && isWide()
    val inset = if (isWide()) Space.xs else Space.md
    // As high as a [TopBar] where the two stand side by side. The pills' touch size reaches past what they draw: that room is the gap above and below them.
    val below = pills != null && !oneLine
    Column(Modifier.fillMaxWidth().bar().windowInsetsPadding(WindowInsets.statusBars).padding(top = inset, bottom = if (below) 3.dp else inset)) {
        if (top != null) Box(Modifier.padding(start = HeaderInset, end = HeaderInset, bottom = Space.sm)) { top() }
        Row(Modifier.padding(start = HeaderInset, end = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
            CompactField(
                query, onQuery, "Search", (if (oneLine) Modifier.width(widthShare(0.26f, 240.dp)) else Modifier.weight(1f)).padding(end = Space.xs), leading = Icons.Rounded.Search,
                keyboardOptions = if (onSearch != null) KeyboardOptions(imeAction = ImeAction.Search) else KeyboardOptions.Default,
                onAction = onSearch, onClear = onClear,
            )
            if (oneLine) LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm), content = pills!!)
            actions()
        }
        if (below) LazyRow(contentPadding = PaddingValues(horizontal = HeaderInset), horizontalArrangement = Arrangement.spacedBy(Space.sm), content = pills!!)
    }
}

/** Members' and the map's head, one and the same: keyword, filters, visits, and the modes as pills. */
@Composable
fun MemberHeader(filter: MemberFilter, onApply: (MemberFilter) -> Unit, visitCount: () -> Int, onVisits: () -> Unit, onFilters: () -> Unit) {
    var keyword by remember(filter.keyword) { mutableStateOf(filter.keyword) }
    SearchHeader(
        keyword, { keyword = it }, { onApply(filter.copy(keyword = "")) }, { onApply(filter.copy(keyword = keyword.trim())) },
        pills = {
            items(MemberMode.entries) { mode -> Pill(filter.mode == mode, mode.label, { onApply(filter.copy(mode = mode)) }) }
            if (filter.mode == MemberMode.Favorites) {
                item { Spacer(Modifier.width(Space.xs)) }
                item { Pill(!filter.favoritesOf, "My favorites", { onApply(filter.copy(favoritesOf = false)) }) }
                item { Pill(filter.favoritesOf, "Favorited me", { onApply(filter.copy(favoritesOf = true)) }) }
            }
        },
    ) {
        IconAction(Icons.Rounded.Tune, if (filter.narrowed) "Filters, narrowed" else "Filters", onFilters, active = filter.narrowed, filled = true)
        // Visits, counted like the chats: the site updates them as they happen.
        val visits = visitCount()
        Box {
            IconAction(Icons.Rounded.Visibility, if (visits > 0) "Visits, $visits new" else "Visits", onVisits, filled = true)
            CountBadge(visits, Modifier.align(Alignment.TopEnd))
        }
    }
}

/** Shows a short line ("Flash sent") in the app-wide notice bar; for actions taken where no screen has its own. */
val LocalNotify = staticCompositionLocalOf<(String) -> Unit> { {} }

/** A failure in the same bar: red, and there until tapped. */
val LocalNotifyError = staticCompositionLocalOf<(String) -> Unit> { {} }

/** The app-wide notice bar and the toasts, at the top over [content]: the same [Notice] as on every screen. A failure goes with a tap, or with the [place] it happened in. */
@Composable
fun NoticeHost(place: Any, content: @Composable () -> Unit) {
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    val notify = remember { { t: String -> error = false; text = t } }
    val fail = remember { { t: String -> error = true; text = t } }
    LaunchedEffect(place) { if (error) text = null }
    var toast by remember { mutableStateOf<Toast?>(null) }
    val show = remember { { t: Toast -> toast = t } }
    CompositionLocalProvider(LocalNotify provides notify, LocalNotifyError provides fail, LocalToast provides show) {
        Box(Modifier.fillMaxSize()) {
            content()
            // All of the bar beneath, a page's or a tab's search row: never half a title.
            Box(Modifier.align(Alignment.TopCenter).statusBarsPadding().bar(hairlineBottom = false)) { Notice(text, error, minHeight = 56.dp) { text = null } }
            ToastArea(toast, Modifier.align(Alignment.TopCenter)) { toast = null }
        }
    }
}
