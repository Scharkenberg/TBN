package tbn.feature.chat

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.location.Location
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tbn.core.Albums
import tbn.core.Chat
import tbn.core.Conversation
import tbn.core.Message
import tbn.core.Presence
import tbn.core.Profiles
import tbn.core.reactions
import tbn.design.*
import tbn.design.CloseOnLoadError

private val Tile = Grid.media

/** The member's block or report dialog ([report] false: block), provided by the app; [onBlocked] after a block. */
typealias MemberPrompt = @Composable (uid: String, name: String, report: Boolean, onDone: () -> Unit, onBlocked: () -> Unit) -> Unit

/** What the window around a thread offers: [bubble] opens the chat as one (null: not here), [toApp] leaves a bubble for the app. */
class ChatWindow(val bubble: ((conversation: String) -> Unit)? = null, val toApp: (() -> Unit)? = null)

val LocalChatWindow = staticCompositionLocalOf { ChatWindow() }

private sealed interface Prompt {
    data object Block : Prompt
    data object Report : Prompt
    data object Archive : Prompt
    class DeleteMessage(val m: Message) : Prompt
}

private class Viewing(val page: MediaPage, val once: Boolean, val m: Message)

@Composable
fun ThreadScreen(
    chat: Chat,
    albums: Albums,
    profiles: Profiles,
    mediaSources: (cached: Boolean) -> MediaSource.Factory,
    dao: ChatDao,
    uid: String,
    initialText: String,
    onOpenProfile: (String) -> Unit,
    memberPrompt: MemberPrompt,
    onBack: () -> Unit,
) {
    val vm = viewModel { ThreadViewModel(chat, albums, profiles, dao, uid) }
    ClearNotification(uid)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.live() } }
    val error by vm.error.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    var replyTo by remember { mutableStateOf<Message?>(null) }
    var viewing by remember { mutableStateOf<Viewing?>(null) }
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    var showMedia by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fetchOnce = LocalFetchOnce.current
    fun open(m: Message) {
        if (opening || m.deleted || m.mediaRef.isEmpty() || (m.expiring && m.viewed && m.senderUid != vm.myUid)) return
        opening = true
        scope.launch {
            try {
                attempt({ vm.error.value = it }) {
                    // View-once media is fetched once into a private file: shown and saved from there, deleted on close.
                    val url = vm.mediaUrl(m)
                    viewing = Viewing(MediaPage(if (m.expiring) fetchOnce(url) else url, m.video), m.expiring, m)
                }
            } finally {
                opening = false
            }
        }
    }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    // Derived: its height changes on every frame of its slide, whether it is up only twice.
    val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.union(ime))) {
        // On a phone on its side the keyboard leaves little: the messages get the bar's room while it is up.
        if (LocalConfiguration.current.screenHeightDp < 480 && typing) Spacer(Modifier.statusBarsPadding())
        else ThreadTopBar(vm, onBack, onOpenProfile, { showMedia = true }) { prompt = it }
        Notice(error, error = true) { vm.error.value = null }
        Notice(notice) { vm.notice.value = null }
        MessageList(vm, mediaSources, Modifier.weight(1f), ::open, { replyTo = it }) { prompt = Prompt.DeleteMessage(it) }
        Composer(vm, initialText, replyTo) { replyTo = null }
    }
    ThreadPrompts(vm, prompt, memberPrompt, onBack) { prompt = null }
    if (showMedia) MediaList(vm, { showMedia = false }) {
        showMedia = false
        open(it)
    }
    viewing?.let { v ->
        MediaViewer(listOf(v.page), 0, mediaSources, {
            if (v.once) File(Uri.parse(v.page.url).path!!).delete()
            viewing = null
        }, cache = !v.once, onShown = { vm.shown(v.m) })
    }
}

/** Under a chat's name: when last online, exact where the chat list told it ("Seen yesterday 23:10" rather than "Active today"), and where. */
internal fun whereabouts(c: Conversation?, presence: Presence, place: String?) = listOfNotNull(
    if (presence != Presence.Online && c != null && c.lastSeen > 0) "Seen " + seenTime(c.lastSeen) else presence.label(), place,
).joinToString(" · ")

@Composable
private fun ThreadTopBar(vm: ThreadViewModel, onBack: () -> Unit, onOpenProfile: (String) -> Unit, onMedia: () -> Unit, onPrompt: (Prompt) -> Unit) {
    val c by vm.conversation.collectAsStateWithLifecycle()
    val presence by vm.presence.collectAsStateWithLifecycle()
    val typing by vm.typing.collectAsStateWithLifecycle()
    val favorite by vm.favorite.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val conversation = c
    // Where the other member is: their city, else how far, as on the chat list.
    val placesOf = LocalPlaces.current
    val place by produceState<String?>(null, conversation?.userUid, presence) {
        val c = conversation ?: return@produceState
        value = placesOf(mapOf(c.userUid to if (presence == Presence.Online) System.currentTimeMillis() else c.lastSeen), true)[c.userUid]
    }
    fun pick(action: () -> Unit) = closing({ menu = false }, action)
    val window = LocalChatWindow.current
    TopBar(
        title = conversation?.name.orEmpty(),
        // A bubble has no page behind it; it offers the app instead.
        onBack = onBack.takeIf { window.toApp == null },
        subtitle = if (typing) null else whereabouts(conversation, presence, place),
        leading = { if (conversation != null) Avatar(conversation.avatar, presence, AvatarSize.sm, uid = conversation.userUid) },
        onTitleClick = { if (conversation != null) onOpenProfile(conversation.userUid) },
    ) {
        if (conversation != null) {
            // Pinned on this phone: the chat heads the list. Filled pin when on.
            val prefs = LocalUiPrefs.current
            val p = LocalPalette.current
            val pinned = conversation.uid in prefs.pinned
            IconAction(
                if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin, if (pinned) "Unpin" else "Pin", { prefs.pin(conversation.uid, !pinned) },
                Modifier.rotate(45f), tint = if (pinned) p.accentInk else p.text,
            )
        }
        window.toApp?.let { IconAction(Icons.Rounded.OpenInFull, "Open in app", it) }
        if (conversation != null) Box {
            IconAction(Icons.Rounded.MoreVert, "More", { menu = true })
            CompactMenu(menu, { menu = false }) {
                MenuItem("Media", null, pick(onMedia))
                window.bubble?.let { open -> MenuItem("Open as bubble", null, pick { open(conversation.uid) }) }
                MenuItem(if (favorite == true) "Remove from favorites" else "Add to favorites", null, pick(vm::toggleFavorite))
                MenuItem("Block", null, pick { onPrompt(Prompt.Block) }, destructive = true)
                MenuItem("Report", null, pick { onPrompt(Prompt.Report) })
                MenuItem("Delete chat", null, pick { onPrompt(Prompt.Archive) }, destructive = true)
            }
        }
    }
}

@Composable
private fun ThreadPrompts(vm: ThreadViewModel, prompt: Prompt?, memberPrompt: MemberPrompt, onBack: () -> Unit, onDone: () -> Unit) {
    val c by vm.conversation.collectAsStateWithLifecycle()
    val forget = LocalForgetChat.current
    when (prompt) {
        Prompt.Block, Prompt.Report -> memberPrompt(c!!.userUid, c!!.name, prompt == Prompt.Report, onDone) {
            c?.let { forget(it.uid) }
            onBack()
        }
        Prompt.Archive -> TbnDialog("Delete chat?", onDone, confirm = "Delete", destructive = true, onConfirm = {
            onDone()
            val uid = c!!.uid
            vm.archive {
                forget(uid)
                onBack()
            }
        })
        is Prompt.DeleteMessage -> TbnDialog("Delete message?", onDone, confirm = "Delete", destructive = true, onConfirm = {
            onDone()
            vm.delete(prompt.m)
        })
        null -> {}
    }
}

@Composable
private fun Modifier.listItem(scope: LazyItemScope): Modifier = with(scope) {
    if (LocalEffects.current) animateItem(fadeInSpec = spring(stiffness = 600f), placementSpec = spring(stiffness = 500f), fadeOutSpec = spring(stiffness = 600f))
    else this@listItem
}

@Composable
private fun MessageList(
    vm: ThreadViewModel,
    mediaSources: (Boolean) -> MediaSource.Factory,
    modifier: Modifier,
    onOpen: (Message) -> Unit,
    onReply: (Message) -> Unit,
    onDelete: (Message) -> Unit,
) {
    val cachedRows by vm.rows.collectAsStateWithLifecycle()
    // Until the cache answers, nothing: the first frame then holds every message, so none fades in as if new.
    val rows = cachedRows ?: return Box(modifier.fillMaxWidth())
    val writing by vm.typing.collectAsStateWithLifecycle()
    val translations by vm.translations.collectAsStateWithLifecycle()
    val name = vm.conversation.collectAsStateWithLifecycle().value?.name.orEmpty()
    // One saver for the list: a menu's own would go when the menu closes, mid-download.
    val save = rememberSaveMedia { vm.notice.value = it }
    val p = LocalPalette.current
    val list = rememberLazyListState()
    OnNearEnd(list, 5, vm::older)
    val newest = rows.firstOrNull() as? ChatRow.Msg
    // The dots end with the message they announced, in the same frame: it takes their place.
    val lastFromThem = remember(rows) { rows.firstNotNullOfOrNull { r -> (r as? ChatRow.Msg)?.takeIf { !it.self }?.key } }
    val typing = writing && lastFromThem == remember(writing) { lastFromThem }
    // The list keeps its place when a row comes in below, then glides to it: everything moves as one.
    val effects = LocalEffects.current
    val last = remember { arrayOf(newest?.key) }
    LaunchedEffect(typing, newest?.key) {
        // At the end until now, however many came in at once: the row that was the newest is the lowest (the next may peek into the padding).
        val atEnd = list.firstVisibleItemIndex <= 3 || list.layoutInfo.visibleItemsInfo.take(2).any { it.key == last[0] }
        if (!atEnd && newest?.pending == null) {
            last[0] = newest?.key
            return@LaunchedEffect
        }
        // Once the new rows are laid out: before, the list believes it is at the end already.
        withFrameNanos {}
        if (effects) list.animateScrollToItem(0) else list.scrollToItem(0)
        last[0] = newest?.key
    }
    LazyColumn(modifier.fillMaxWidth(), state = list, reverseLayout = true, contentPadding = PaddingValues(horizontal = Space.md, vertical = Space.sm)) {
        if (typing) item(key = "typing") {
            Box(Modifier.listItem(this).padding(top = Space.sm)) {
                Box(Modifier.bubble(CardShape, p.bubbleOther).padding(horizontal = Space.lg, vertical = 10.dp)) { TypingDots() }
            }
        }
        items(
            rows, key = { r -> if (r is ChatRow.Msg) r.key else "day${(r as ChatRow.Day).t}" },
            contentType = { r -> if (r is ChatRow.Msg) if (r.m.mediaRef.isNotEmpty()) 1 else 0 else 2 },
        ) { r ->
            when (r) {
                is ChatRow.Day -> DayRow(r.t)
                is ChatRow.Msg -> Bubble(vm, r, name, save, Modifier.listItem(this), translations[r.m.postId], mediaSources(true), { onOpen(r.m) }, { onReply(r.m) }) { onDelete(r.m) }
            }
        }
    }
}

@Composable
private fun DayRow(t: Long) = Box(Modifier.fillMaxWidth().padding(vertical = Space.md), contentAlignment = Alignment.Center) { DayLabel(t) }

/** The end of a chat, to look at only: the same rows as the thread's, the oldest running out under the top. */
@Composable
internal fun ThreadEnd(rows: List<ChatRow>, name: String, modifier: Modifier) =
    LazyColumn(modifier.fillMaxWidth(), reverseLayout = true, userScrollEnabled = false, contentPadding = PaddingValues(horizontal = Space.md, vertical = Space.sm)) {
        items(rows) { r ->
            when (r) {
                is ChatRow.Day -> DayRow(r.t)
                is ChatRow.Msg -> Column(Modifier.bubbleRow(r), horizontalAlignment = r.side) {
                    MessageBubble(r, name)
                    Reactions(r)
                }
            }
        }
    }

private val ChatRow.Msg.side get() = if (self) Alignment.End else Alignment.Start

/** A message's row: the messages of a group close together. */
private fun Modifier.bubbleRow(r: ChatRow.Msg) = fillMaxWidth().padding(top = if (r.firstOfGroup) Space.md else 2.dp)

/** One material for every bubble: fill, a soft sheen at the top and a rim that catches the light. */
@Composable
private fun Modifier.bubble(shape: Shape, fill: Color, clip: Boolean = false): Modifier {
    val dark = LocalPalette.current.dark
    // Outline and brushes are built once per size and inputs, then fill, sheen and rim are drawn in one pass.
    val draw: CacheDrawScope.() -> DrawResult = remember(shape, fill, dark) {
        {
            val outline = shape.createOutline(size, layoutDirection, this)
            val sheen = Brush.verticalGradient(0f to Color.White.copy(alpha = if (dark) 0.05f else 0.3f), 0.6f to Color.Transparent)
            val edge = if (dark) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.13f)
            val rimBrush = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.16f else 0.9f), edge))
            val stroke = Stroke(Hairline.toPx())
            onDrawBehind {
                drawOutline(outline, fill)
                drawOutline(outline, sheen)
                drawOutline(outline, rimBrush, style = stroke)
            }
        }
    }
    return (if (dark) this else shadow(1.dp, shape)).drawWithCache(draw).then(if (clip) Modifier.clip(shape) else Modifier)
}

private val ticksContent = mapOf(
    // Sized to the marks plus a small lead; the canvas fills the slot and centres them, so they sit on the time's centre line.
    "read" to InlineTextContent(Placeholder(19.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(true, Modifier.fillMaxSize().padding(start = 4.dp)) },
    "sent" to InlineTextContent(Placeholder(14.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(false, Modifier.fillMaxSize().padding(start = 4.dp)) },
    "sending" to InlineTextContent(Placeholder(14.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) {
        Icon(Icons.Rounded.Schedule, null, Modifier.fillMaxSize().padding(start = 4.dp), tint = LocalPalette.current.textSecondary)
    },
    "failed" to InlineTextContent(Placeholder(14.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) {
        Icon(Icons.Rounded.ErrorOutline, null, Modifier.fillMaxSize().padding(start = 4.dp), tint = LocalPalette.current.error)
    },
)

/** How far an own message got; also the id of its mark in [ticksContent]. */
private val ChatRow.Msg.progress get() = if (pending != null) if (pending.failed) "failed" else "sending" else if (m.read) "read" else "sent"

/** A bubble goes as far as 86 % of its row, short of a stripe too long to read on a wide screen. */
private val BubbleWidth = Modifier.layout { m, c ->
    val bubble = m.measure(c.copy(maxWidth = minOf((c.maxWidth * 0.86f).toInt(), 520.dp.roundToPx())))
    layout(bubble.width, bubble.height) { bubble.place(0, 0) }
}

/** A message as a chat shows it. [act]: what it does when touched; [audioSources] null: a voice message does not play. */
@Composable
private fun MessageBubble(
    r: ChatRow.Msg, name: String, modifier: Modifier = Modifier, act: Modifier = Modifier, translation: String? = null, audioSources: MediaSource.Factory? = null,
) {
    val p = LocalPalette.current
    val m = r.m
    val flash = m.type == "flash"
    val media = m.photoUrl.isNotEmpty() && !m.deleted
    // Inside a group the corners facing the neighbours are squared, so the run reads as one block.
    val joinTop = if (r.firstOfGroup) Radius.bubble else Radius.xs
    val joinBottom = if (r.lastOfGroup) Radius.bubble else Radius.xs
    val shape = if (r.self) RoundedCornerShape(Radius.bubble, joinTop, joinBottom, Radius.bubble)
    else RoundedCornerShape(joinTop, Radius.bubble, Radius.bubble, joinBottom)
    Column(
        modifier
            .then(BubbleWidth)
            .bubble(shape, if (r.self) p.bubbleSelf else p.bubbleOther, clip = media)
            .semantics(mergeDescendants = true) {
                contentDescription = listOf(
                    if (r.self) "You" else name, if (flash) "flash" else "", m.kind(), if (m.deleted) "" else m.text.smileysAsText(),
                    if (r.reacted.isEmpty()) "" else "reactions " + r.reacted.joinToString(" "), r.time,
                    if (r.self) r.progress else "",
                ).filter { it.isNotEmpty() }.joinToString(", ")
            }
            .then(act)
            .padding(horizontal = if (media) Space.xs else 10.dp, vertical = if (media) Space.xs else Space.sm),
    ) { BubbleContent(r, name, media, flash, translation, audioSources) }
}

/** The reactions to a message, under its bubble. */
@Composable
private fun Reactions(r: ChatRow.Msg) {
    if (r.reacted.isNotEmpty() && !r.m.deleted) Text(
        r.reacted.joinToString(" "),
        Modifier.padding(horizontal = Space.sm).bubble(CircleShape, LocalPalette.current.bubbleOther).padding(horizontal = Space.sm, vertical = 1.dp).clearAndSetSemantics {},
        style = MaterialTheme.typography.bodySmall,
    )
}

/** A [MessageBubble] in the thread: swiped to reply, tapped, held for its menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    vm: ThreadViewModel,
    r: ChatRow.Msg,
    name: String,
    save: (MediaKind, suspend () -> String) -> Unit,
    modifier: Modifier,
    translation: String?,
    audioSources: MediaSource.Factory,
    onOpen: () -> Unit,
    onReply: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val m = r.m
    val haptic = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    val opens = m.mediaRef.isNotEmpty() && !m.deleted
    // Swipe to reply: leftward on theirs, rightward on own, from anywhere in the 75 % of the row on the message's side.
    // The bubble follows the finger up to a stop; past the mark a tick of haptics, and letting go replies.
    // The finger moves a plain value (no coroutine per move); one animation brings the bubble back.
    var shift by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val mark = with(density) { 56.dp.toPx() }
    val stop = with(density) { 76.dp.toPx() }
    val dir = if (r.self) 1f else -1f
    val reply by rememberUpdatedState(onReply)
    Column(
        modifier.bubbleRow(r)
            .pointerInput(r.self, m.deleted, r.pending) {
                if (m.deleted || r.pending != null) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val zone = size.width * 0.75f
                    if (if (r.self) down.position.x < size.width - zone else down.position.x > zone) return@awaitEachGesture
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over -> if (over * dir > 0) change.consume() }
                        ?: return@awaitEachGesture
                    var x = 0f
                    var armed = false
                    horizontalDrag(start.id) { change ->
                        x = (x + change.positionChange().x * dir).coerceIn(0f, stop)
                        shift = x * dir
                        if (!armed && x >= mark) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        armed = x >= mark
                        change.consume()
                    }
                    if (armed) reply()
                    scope.launch { animate(shift, 0f, animationSpec = motion()) { v, _ -> shift = v } }
                }
            },
        horizontalAlignment = r.side,
    ) {
        Box {
            // The reply arrow in the space the bubble leaves, growing in as the swipe nears the mark.
            Icon(
                Icons.AutoMirrored.Rounded.Reply, null,
                Modifier.align(if (r.self) Alignment.CenterStart else Alignment.CenterEnd)
                    .offset(x = if (r.self) (-36).dp else 36.dp).size(IconSize.md)
                    .graphicsLayer { val f = (shift * dir / mark).coerceIn(0f, 1f); alpha = f; scaleX = 0.6f + 0.4f * f; scaleY = scaleX },
                tint = p.accentInk,
            )
            MessageBubble(
                r, name, Modifier.graphicsLayer { translationX = shift },
                Modifier.combinedClickable(
                    enabled = r.pending == null || r.pending.failed,
                    onClickLabel = if (r.pending != null) "Retry" else if (opens) "Open" else "Options",
                    onClick = { if (r.pending != null) vm.retry(r.pending) else if (opens) onOpen() else menu = true },
                    onLongClick = if (r.pending != null) null else ({
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    }),
                ),
                translation, audioSources,
            )
            BubbleMenu(vm, r, menu, translation, save, { menu = false }, onReply, onDelete)
        }
        if (r.pending?.failed == true) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Not sent · Retry", style = MaterialTheme.typography.labelSmall, color = p.error)
            IconAction(Icons.Rounded.Close, "Discard", { vm.discard(r.pending) }, tint = p.textSecondary)
        }
        Reactions(r)
    }
}

@Composable
private fun BubbleMedia(r: ChatRow.Msg) {
    val p = LocalPalette.current
    val m = r.m
    if (m.expiring && !r.self) Row(Modifier.padding(horizontal = Space.md, vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(IconSize.sm), tint = if (m.viewed) p.textSecondary else p.accentInk)
        Text(if (m.viewed) "Viewed" else "View once", Modifier.padding(start = Space.sm), style = MaterialTheme.typography.bodyMedium, color = if (m.viewed) p.textSecondary else p.text)
    }
    else Box {
        AsyncImage(peopleImage(m.photoUrl), null, Modifier.size(210.dp).clip(CardShape).background(p.media), contentScale = ContentScale.Crop)
        if (m.video) Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).size(40.dp).background(p.scrim, CircleShape).padding(Space.sm), tint = p.onMedia)
        if (m.expiring) Row(
            Modifier.align(Alignment.TopStart).padding(Space.sm).mediaTag(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(12.dp), tint = p.onMedia)
            Text(if (m.viewed) " Viewed" else " View once", style = MaterialTheme.typography.labelSmall, color = p.onMedia)
        }
    }
}

@Composable
private fun BubbleContent(r: ChatRow.Msg, name: String, media: Boolean, flash: Boolean, translation: String?, audioSources: MediaSource.Factory?) {
    val p = LocalPalette.current
    val m = r.m
    val context = LocalContext.current
    var noMaps by remember { mutableStateOf(false) }
    if (m.quote.isNotEmpty() && !m.deleted) QuoteBlock(r.quotesSelf?.let { if (it) "You" else name }, m.quote, Modifier.padding(bottom = Space.xs))
    if (m.mediaRef.isNotEmpty() && !m.deleted) BubbleMedia(r)
    if (m.audio.isNotEmpty() && !m.deleted) AudioClip(m.audio, audioSources)
    if (m.location.isNotEmpty() && !m.deleted) Row(
        Modifier.clip(RoundedCornerShape(Radius.sm)).tap {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${m.location}?q=${m.location}")))
            } catch (e: ActivityNotFoundException) {
                noMaps = true
            }
        }.padding(vertical = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.LocationOn, null, Modifier.size(IconSize.sm), tint = p.accentInk)
        Text(if (noMaps) "No maps app" else "Location", Modifier.padding(start = Space.xs), style = MaterialTheme.typography.bodyMedium, color = p.accentInk)
    }
    // A flash says so, also once deleted: a tag of its own, the bubble keeps its sender's colour.
    if (flash) Row(
        Modifier.padding(bottom = Space.xs).background(p.accent, CircleShape).padding(start = Space.xs, end = Space.sm, top = Space.xxs, bottom = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Bolt, null, Modifier.size(14.dp), tint = p.onAccent)
        Text("Flash", Modifier.padding(start = Space.xxs), style = MaterialTheme.typography.labelMedium, color = p.onAccent)
    }
    val small = MaterialTheme.typography.labelSmall.fontSize
    val body = remember(m.deleted, m.text, r.time, r.progress, p) {
        buildAnnotatedString {
            if (m.deleted) withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = p.textSecondary)) { append(m.kind()) } else appendWithSmileys(m.text)
            withStyle(SpanStyle(color = p.textSecondary, fontSize = small)) { append("  " + r.time) }
            if (r.self) appendInlineContent(r.progress, r.progress)
        }
    }
    // Smileys: large when the message is nothing else, as on the site; in line with the words otherwise.
    val inline = remember(m.text, p) {
        if ("[e:" !in m.text || m.deleted) ticksContent else ticksContent + smileyContent(if (onlySmileys(m.text)) 2.8.em else SmileyInline, p.text)
    }
    Text(body, Modifier.padding(horizontal = if (media) Space.sm else 0.dp), style = MaterialTheme.typography.bodyLarge, color = p.text, inlineContent = inline)
    if (translation != null) Text(translation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = p.textSecondary)
}

/**
 * A quoted message, as messengers show it: a tinted block with an accent bar, who wrote it in the accent, the text
 * beneath. [author] null leaves the name out (the quoted message is not loaded).
 */
@Composable
private fun QuoteBlock(author: String?, text: String, modifier: Modifier = Modifier, lines: Int = 2) {
    val p = LocalPalette.current
    Row(modifier.height(IntrinsicSize.Min).clip(RoundedCornerShape(Radius.sm)).background(p.text.copy(alpha = 0.07f))) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(p.accent))
        Column(Modifier.padding(horizontal = Space.sm, vertical = Space.xs)) {
            if (author != null) Text(author, style = MaterialTheme.typography.labelMedium, color = p.accentInk, maxLines = 1)
            TextWithSmileys(text, Modifier, MaterialTheme.typography.bodySmall, p.textSecondary, lines)
        }
    }
}

@Composable
private fun BubbleMenu(
    vm: ThreadViewModel, r: ChatRow.Msg, open: Boolean, translation: String?, save: (MediaKind, suspend () -> String) -> Unit, onDismiss: () -> Unit,
    onReply: () -> Unit, onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val m = r.m
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun pick(action: () -> Unit) = closing({ onDismiss() }, action)
    CompactMenu(open, onDismiss) {
        Text(dateTime(context, m.date), Modifier.padding(horizontal = Space.row, vertical = Space.sm), style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
        if (m.deleted) return@CompactMenu
        Row(Modifier.padding(horizontal = Space.sm)) {
            reactions.forEach { (id, emoji) ->
                Text(
                    emoji,
                    Modifier.clip(CircleShape).background(if (id == r.myReaction) p.accentSoft else Color.Transparent)
                        .tap(label = "React", onClick = pick { vm.react(m, id, r.myReaction) }).padding(Space.xs),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
        MenuItem("Reply", Icons.AutoMirrored.Rounded.Reply, pick(onReply))
        if (m.text.isNotEmpty()) MenuItem("Copy", Icons.Rounded.ContentCopy, pick { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("message", m.text))) } })
        if (m.text.isNotEmpty() && translation == null) MenuItem("Translate", Icons.Rounded.Translate, pick { vm.translate(m) })
        // View-once media of the other member is saved from the viewer's private copy only.
        if (m.mediaRef.isNotEmpty() && !(m.expiring && !r.self)) MenuItem("Save to gallery", Icons.Rounded.Download, pick { save(if (m.video) MediaKind.Video else MediaKind.Image) { vm.mediaUrl(m) } })
        if (m.audio.isNotEmpty()) MenuItem("Save to gallery", Icons.Rounded.Download, pick { save(MediaKind.Audio) { m.audio } })
        if (r.self) MenuItem("Delete", Icons.Rounded.Delete, pick(onDelete), destructive = true)
    }
}

@Composable
private fun Composer(vm: ThreadViewModel, initialText: String, replyTo: Message?, onReplyDone: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var text by rememberSaveable { mutableStateOf(initialText) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    var attach by remember { mutableStateOf(false) }
    var expiring by rememberSaveable { mutableStateOf(false) }
    var showAlbum by remember { mutableStateOf(false) }
    var showPredefined by remember { mutableStateOf(false) }
    var smileys by rememberSaveable { mutableStateOf(false) }
    Back(smileys) { smileys = false }
    var recording by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf<Location?>(null) }
    var locating by remember { mutableStateOf(false) }
    // Always a fresh fix, as for the own position: a held one may be minutes and streets away.
    fun locate() = scope.launch {
        locating = true
        try {
            location = deviceLocation(context, 0)
        } finally {
            locating = false
        }
        if (location == null) vm.error.value = "No location yet"
    }
    val mic = rememberPermission(Manifest.permission.RECORD_AUDIO) { vm.error.value = "Microphone access needed" }
    val access = rememberLocationPermission { vm.error.value = "Location access needed" }
    val pickDevice = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch { vm.sendFromDevice(withContext(Dispatchers.IO) { context.uploadOf(u) }, expiring) }
    }
    fun pick(action: () -> Unit) = closing({ attach = false }, action)
    Column(Modifier.fillMaxWidth().bar(hairlineTop = true, hairlineBottom = false).padding(horizontal = Space.sm, vertical = 5.dp)) {
        val other = vm.conversation.collectAsStateWithLifecycle().value?.name.orEmpty()
        if (locating) Text("Locating…", Modifier.padding(start = Space.xs, bottom = Space.xs), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        replyTo?.let { q ->
            Row(Modifier.fillMaxWidth().padding(start = Space.xs, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                QuoteBlock(if (q.senderUid == vm.myUid) "You" else other, q.text.ifEmpty { q.kind() }, Modifier.weight(1f), lines = 1)
                IconAction(Icons.Rounded.Close, "Cancel reply", onReplyDone)
            }
        }
        // The site's smileys, two rows of five over the field (one row when wide); one tap sends one and closes them.
        if (smileys) Column(Modifier.fillMaxWidth().padding(bottom = Space.xs)) {
            SMILEY_IDS.chunked(if (isWide()) 10 else 5).forEach { row ->
                Row {
                    row.forEach { id ->
                        Box(
                            Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(Radius.sm)).tap(label = "Send smiley $id") {
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                vm.send(smileyCode(id), replyTo)
                                smileys = false
                                onReplyDone()
                            }.padding(Space.xs),
                            contentAlignment = Alignment.Center,
                        ) { SmileyImage(id, p.text, Modifier.fillMaxHeight().aspectRatio(1f)) }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Box {
                val f = progress
                if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (f != null) Progress({ f }) else Progress(small = true) }
                else IconAction(
                    if (expiring) Icons.Rounded.Timer else Icons.Rounded.Add, if (expiring) "Attach, view once" else "Attach", { attach = true },
                    tint = if (expiring) p.accentInk else p.textSecondary,
                )
                CompactMenu(attach, { attach = false }) {
                    MenuItem("Gallery", null, pick { pickDevice.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) })
                    MenuItem("Private album", null, pick {
                        vm.loadAlbum()
                        showAlbum = true
                    })
                    MenuItem("Voice message", null, pick { mic { recording = true } })
                    MenuItem("Send location", null, pick {
                        access { locate() }
                    })
                    MenuItem("Quick replies", null, pick {
                        vm.loadPredefined()
                        showPredefined = true
                    })
                    MenuItem("Smileys", null, pick { smileys = !smileys }, selected = smileys)
                    MenuItem("View once", null, { expiring = !expiring }, selected = expiring)
                }
            }
            CompactField(text, {
                text = it
                vm.onInput()
            }, "Message", Modifier.weight(1f).padding(vertical = Space.xs), singleLine = false, maxLines = 6)
            // Always there: a quiet disc with nothing to send, lit in the accent and grown to full size with text.
            val ready = text.isNotBlank()
            val fill by animateColorAsState(if (ready) p.accent else p.surface3, motion(), label = "send")
            val rim by animateColorAsState(if (ready) p.accent else p.border, motion(), label = "send rim")
            val ink by animateColorAsState(if (ready) p.onAccent else p.textSecondary, motion(), label = "send ink")
            val grown = animateFloatAsState(if (ready) 1f else 0.88f, pop(), label = "send size")
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.graphicsLayer { scaleX = grown.value; scaleY = grown.value }.size(36.dp).clip(CircleShape).background(fill).border(Hairline, rim, CircleShape)
                        .tap(enabled = ready) {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            vm.send(text.trim(), replyTo)
                            text = ""
                            onReplyDone()
                        },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send", Modifier.size(IconSize.sm), tint = ink) }
            }
        }
    }
    if (showAlbum) AlbumPicker(vm, { showAlbum = false }) { uids ->
        vm.sendFromAlbum(uids, expiring)
        showAlbum = false
    }
    if (showPredefined) PredefinedPicker(vm, { showPredefined = false }) { id ->
        showPredefined = false
        scope.launch {
            attempt({ vm.error.value = it }) { text += vm.usePredefined(id) }
        }
    }
    if (recording) Recorder(vm) { recording = false }
    location?.let { l ->
        TbnDialog("Send your location?", { location = null }, confirm = "Send", onConfirm = {
            vm.sendLocation(l.latitude, l.longitude)
            location = null
        })
    }
}

@Composable
private fun <T> TileGrid(items: List<T>, key: (T) -> String, tile: @Composable BoxScope.(T) -> Unit) =
    LazyVerticalGrid(GridCells.Adaptive(Tile), Modifier.height(360.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        items(items.size, key = { key(items[it]) }) { Box(Modifier.aspectRatio(1f).clip(CardShape)) { tile(items[it]) } }
    }

/** Media of the cached conversation, newest first. */
@Composable
private fun MediaList(vm: ThreadViewModel, onDismiss: () -> Unit, onOpen: (Message) -> Unit) {
    val p = LocalPalette.current
    var items by remember { mutableStateOf<List<Message>?>(null) }
    LaunchedEffect(Unit) { items = vm.media() }
    PickerDialog("Media", items, "No media", onDismiss) { list ->
        TileGrid(list, { it.postId }) { m ->
            val hidden = m.expiring && m.senderUid != vm.myUid
            Box(Modifier.matchParentSize().background(p.media).clickable { onOpen(m) })
            if (!hidden) AsyncImage(peopleImage(m.photoUrl), if (m.video) "Video" else "Photo", Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            if (m.video || hidden) Icon(
                if (hidden) Icons.Rounded.Timer else Icons.Rounded.PlayArrow, if (hidden) "View once" else null,
                Modifier.align(Alignment.Center).size(28.dp), tint = p.onMedia,
            )
        }
    }
}

@Composable
private fun AlbumPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onSend: (List<String>) -> Unit) {
    val items by vm.privateAlbum.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val selected = remember { mutableStateListOf<String>() }
    CloseOnLoadError(error, items != null, onDismiss)
    PickerDialog(
        "Private album", items, "No private media", onDismiss,
        confirm = if (selected.isEmpty()) "Send" else "Send ${selected.size}", confirmEnabled = selected.isNotEmpty(), onConfirm = { onSend(selected.toList()) },
    ) { list ->
        TileGrid(list, { it.uid }) { item ->
            val on = item.uid in selected
            AsyncImage(
                item.thumb, if (item.video) "Video" else "Photo",
                Modifier.matchParentSize().border(if (on) 3.dp else 0.dp, p.accentInk, CardShape).clickable { if (on) selected.remove(item.uid) else selected.add(item.uid) },
                contentScale = ContentScale.Crop,
            )
            if (on) Icon(Icons.Rounded.CheckCircle, "Selected", Modifier.align(Alignment.TopEnd).padding(Space.xs).size(IconSize.md), tint = p.accentInk)
        }
    }
}

@Composable
private fun PredefinedPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val items by vm.predefined.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    CloseOnLoadError(error, items != null, onDismiss)
    PickerDialog("Quick replies", items, "No quick replies", onDismiss) { list ->
        ChoiceList(list, null, onPick, lines = 3)
    }
}

/** Up to the site's 5 minutes; leaving the screen ends it. */
@Composable
private fun Recorder(vm: ThreadViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val file = remember { File(context.cacheDir, "voice_${System.currentTimeMillis()}.mp3") }
    var recorder by remember { mutableStateOf<Mp3Recorder?>(null) }
    var failed by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onDismiss() }
    LaunchedEffect(Unit) {
        // Made whole even if the dialog closes meanwhile, then let go at once: the microphone is never left recording.
        val job = coroutineContext.job
        val r = withContext(NonCancellable + Dispatchers.IO) { Mp3Recorder(file).also { if (job.isCancelled) it.cancel() } }
        if (r.started) recorder = r else failed = true
    }
    DisposableEffect(Unit) {
        onDispose { recorder?.let { if (!finishing) vm.cancelRecording(it) } }
    }
    LaunchedEffect(recorder) {
        while (recorder != null && !finishing && seconds < MAX_SECONDS) {
            delay(1_000)
            seconds++
        }
    }
    TbnDialog(
        title = "Voice message",
        onDismiss = onDismiss,
        confirm = "Send",
        confirmEnabled = recorder != null && !finishing && seconds >= 1,
        onConfirm = {
            finishing = true
            vm.finishRecording(recorder!!, file)
            onDismiss()
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Mic, null, tint = if (recorder != null) p.error else p.textSecondary)
            Text(if (failed) "No microphone" else formatTime(seconds * 1000L), Modifier.padding(start = Space.md), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun AudioClip(url: String, sources: MediaSource.Factory?) {
    val p = LocalPalette.current
    var started by remember { mutableStateOf(false) }
    Row(Modifier.width(220.dp).padding(vertical = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
        if (!started || sources == null) {
            IconAction(Icons.Rounded.PlayArrow, "Play", { started = true }, tint = p.accentInk)
            Text(VOICE_MESSAGE, style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
            return@Row
        }
        val player = rememberPlayer(url, sources, video = false) { MediaItem.fromUri(url) } ?: return@Row Progress(small = true)
        var playing by remember { mutableStateOf(true) }
        PlayerEvents(player) { object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            // Played to the end: back to the play button, and the player (with its buffers) is released.
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) started = false
            }
        } }
        val (position, duration) = rememberProgress(player)
        IconAction(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", {
            if (!playing && player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.playWhenReady = !playing
        }, tint = p.accentInk)
        LinearProgressIndicator({ if (duration > 0) position.toFloat() / duration else 0f }, Modifier.weight(1f).height(3.dp), color = p.accentInk, trackColor = p.border)
        Text(formatTime(if (playing) position else duration), Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
    }
}
