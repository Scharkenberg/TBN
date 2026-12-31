package tbn.feature.chat

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import tbn.core.Albums
import tbn.core.BOOSTED
import tbn.core.Chat
import tbn.core.Conversation
import tbn.core.MODERATOR
import tbn.core.Moment
import tbn.core.Presence
import tbn.core.Profiles
import tbn.design.*

/** A request to open the chat with [userUid]; a new instance each time. */
class OpenChat(val userUid: String)

@Composable
fun ChatScreen(
    chat: Chat,
    albums: Albums,
    profiles: Profiles,
    mediaSources: (cached: Boolean) -> MediaSource.Factory,
    openWith: OpenChat?,
    onOpenWithUsed: () -> Unit,
    draft: String?,
    onDraftUsed: () -> Unit,
    onOpenProfile: (String) -> Unit,
    memberPrompt: MemberPrompt,
    /** Sends a fresh position. */
    locate: suspend () -> Unit,
    /** Counts changes of the own position. */
    moves: StateFlow<Int>,
) {
    val dao = ChatDb.get(LocalContext.current).dao()
    val prefs = LocalUiPrefs.current
    val placesOf = LocalPlaces.current
    val list = viewModel { ConversationsViewModel(chat, dao, prefs.discreet::on, locate, placesOf, moves, prefs::listed) { Moment(it, it).label(short = true) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // Only while the list itself is in view.
    val listed = open == null || isWide()
    LaunchedEffect(list, listed) { if (listed) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { list.live() } }
    if (listed) InView(NotificationTag.CHATS)
    var initialText by remember { mutableStateOf("") }
    val fail = LocalNotifyError.current
    LaunchedEffect(openWith) {
        if (openWith != null) {
            // One change: a thread open so far stays until the other is known, and stays if it cannot be (the list's own notice is under it then).
            attempt({ if (open == null) list.error.value = it else fail(it) }) {
                val uid = list.resolve(openWith.userUid)
                initialText = ""
                open = uid
            }
            onOpenWithUsed()
        }
    }
    fun close() {
        open = null
    }
    OnTabReselect { if (open != null) close() }
    // Something shared: the list with "Send to" shows, over no thread; leaving the tab drops it.
    LaunchedEffect(draft) { if (draft != null && open != null) close() }
    DisposableEffect(Unit) { onDispose { onDraftUsed() } }
    ListDetail(open, ::close, {
        Column {
            TopBar("")
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyState("No chat open", icon = Icons.Rounded.ChatBubbleOutline) }
        }
    }, {
        ConversationList(list, listed, open, if (draft != null) onDraftUsed else null, { if (it == open) close() }) {
            initialText = draft.orEmpty()
            if (draft != null) onDraftUsed()
            open = it
        }
    }) { current ->
        val row = remember(current) { list.conversations.value?.firstOrNull { it.c.uid == current }?.c }
        ThreadScreen(chat, albums, profiles, mediaSources, dao, current, row, row?.let { list.places.value[it.userUid] }, initialText, onOpenProfile, memberPrompt, ::close)
    }
}

/**
 * The chat with [userUid] as a page over whatever was shown (a profile, a card): back returns there. The Chats tab
 * opens threads in its own list instead.
 */
@Composable
fun ChatWith(
    chat: Chat,
    albums: Albums,
    profiles: Profiles,
    mediaSources: (cached: Boolean) -> MediaSource.Factory,
    userUid: String,
    onOpenProfile: (String) -> Unit,
    memberPrompt: MemberPrompt,
    onBack: () -> Unit,
    /** The chat's uid, where the opener knows it. */
    known: String? = null,
) {
    val dao = ChatDb.get(LocalContext.current).dao()
    var conversation by rememberSaveable { mutableStateOf(known) }
    var row by remember { mutableStateOf<Conversation?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(userUid, tries) {
        error = null
        if (conversation == null) attempt({ error = it }) {
            val uid = resolveConversation(chat, dao, userUid)
            row = dao.conversation(uid)
            conversation = uid
        }
    }
    val c = conversation
    if (c != null) ThreadScreen(chat, albums, profiles, mediaSources, dao, c, row, null, "", onOpenProfile, memberPrompt, onBack)
    else Column(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
        TopBar("", onBack)
        error?.let { ErrorState(it, { tries++ }, Modifier.fillMaxSize()) } ?: LoadingState()
    }
}

/** Which chats the list shows, as on the site. */
private enum class ChatFilter(val label: String, val icon: ImageVector, val none: String, val has: (Conversation) -> Boolean) {
    All("All chats", Icons.Rounded.FilterList, "No chats", { true }),
    Unread("Unread", Icons.Rounded.MarkChatUnread, "No unread chats", { it.unread > 0 }),
    Online("Online", Icons.Rounded.Circle, "No one online", { it.online }),
    Favorites("Favorites", Icons.Rounded.Favorite, "No favorites", { it.favorite }),
}

@Composable
fun DayLabel(t: Long) = Text(
    dayLabel(t),
    Modifier.bar(CircleShape, hairlineBottom = false).padding(horizontal = 10.dp, vertical = Space.xxs).semantics { heading() },
    style = MaterialTheme.typography.labelSmall, color = LocalPalette.current.textSecondary,
)

/**
 * As the list shows them: pinned chats first, then as on the site the moderators' and the boosted; the sort is stable, so each group
 * keeps the newest-first order.
 */
private fun UiPrefs.listed(l: List<ChatItem>) =
    l.sortedByDescending { (c) -> if (c.uid in pinned) 3 else if (c.rank == MODERATOR && moderatorsFirst.on || c.rank == BOOSTED && boostedFirst.on) c.rank else 0 }

/**
 * [shown]: no thread over the list ([open] may stand beside it); under one it keeps its last rows and stops watching the table, which every message
 * in the thread writes. [onCancelShare]: set while something shared waits for a chat; the header then says so, with a way out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationList(vm: ConversationsViewModel, shown: Boolean, open: String?, onCancelShare: (() -> Unit)?, onArchive: (String) -> Unit, onOpen: (String) -> Unit) {
    val items by remember(shown) { if (shown) vm.conversations else emptyFlow() }.collectAsStateWithLifecycle(vm.conversations.value)
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    val prefs = LocalUiPrefs.current
    val filter = ChatFilter.entries.firstOrNull { it.name == prefs.chatFilter.value } ?: ChatFilter.All
    var choosing by remember { mutableStateOf(false) }
    var archiving by remember { mutableStateOf<Conversation?>(null) }
    val forget = LocalForgetChat.current
    val rows = rememberLazyListState()
    OnTabReselect { rows.animateScrollToItem(0) }
    val pinned = prefs.pinned
    // A pin moves a row across the list: it keeps its place on screen by position, instead of following the moved row
    // (which hid a newly pinned chat above the top, or dragged the list down after an unpin). Before the next measure.
    DisposableEffect(pinned) {
        rows.requestScrollToItem(rows.firstVisibleItemIndex, rows.firstVisibleItemScrollOffset)
        onDispose {}
    }
    val moderators = prefs.moderatorsFirst.on
    val boosted = prefs.boostedFirst.on
    val unsent by vm.unsent.collectAsStateWithLifecycle()
    val list = remember(items, query, filter, pinned, moderators, boosted) {
        items?.filter { (query.isBlank() || it.c.name.contains(query.trim(), ignoreCase = true)) && filter.has(it.c) }?.let(prefs::listed)
    }
    // At the top it stays at the top: a chat that a new message moves there is seen, not hidden above.
    // As it is applied, before the next measure: a LaunchedEffect could come after it, with the row already above.
    DisposableEffect(list?.firstOrNull()?.c?.uid) {
        if (!rows.canScrollBackward) rows.requestScrollToItem(0)
        onDispose {}
    }
    Column(Modifier.fillMaxSize()) {
        SearchHeader(
            query, { query = it }, {},
            top = if (onCancelShare == null) null else {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Send to", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = p.accentInk)
                        IconAction(Icons.Rounded.Close, "Cancel sharing", onCancelShare, small = true)
                    }
                }
            },
        ) {
            Box {
                IconAction(filter.icon, "Show: ${filter.label}", { choosing = true }, active = filter != ChatFilter.All, filled = true,
                    // Held: the most used one, there and back in one touch.
                    onHold = (if (filter == ChatFilter.Unread) ChatFilter.All else ChatFilter.Unread).let { "Show ${it.label.lowercase()}" to { prefs.chatFilter.set(it.name) } })
                CompactMenu(choosing, { choosing = false }) {
                    ChatFilter.entries.forEach { f -> MenuItem(f.label, f.icon, closing({ choosing = false }) { prefs.chatFilter.set(f.name) }, selected = f == filter) }
                }
            }
        }
        Notice(error.takeIf { !list.isNullOrEmpty() }, error = true) { vm.error.value = null }
        // One spinner: the pull indicator over a list, the page spinner when there is none.
        PullToRefreshBox(refreshing && list != null, { vm.refresh(pull = true) }, Modifier.fillMaxSize()) {
            when {
                list == null && refreshing -> LoadingState()
                list.isNullOrEmpty() && error != null -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    ErrorState(error!!, { vm.refresh(pull = true) })
                }
                list.isNullOrEmpty() -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    EmptyState(filter.none, icon = Icons.Rounded.ChatBubbleOutline)
                }
                else -> LazyColumn(Modifier.fillMaxSize(), rows, contentPadding = PaddingValues(bottom = Space.md + LocalBottomInset.current)) {
                    items(list.orEmpty(), key = { it.c.uid }, contentType = { 0 }) { row -> Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) { ConversationRow(row.c, row.time, places[row.c.userUid], row.c.uid == open, row.c.uid in pinned, unsent[row.c.uid], { vm.recent(row.c) }, { onOpen(row.c.uid) }, { prefs.pin(row.c.uid, row.c.uid !in pinned) }) { archiving = row.c } } }
                }
            }
        }
    }
    archiving?.let { c ->
        TbnDialog("Delete chat?", { archiving = null }, confirm = "Delete", destructive = true, onConfirm = {
            forget(c.uid)
            // Open beside the list, it closes with its chat.
            onArchive(c.uid)
            vm.archive(c.uid)
            archiving = null
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationRow(
    c: Conversation, time: String, place: String?, open: Boolean, pinned: Boolean, unsent: String?, recent: () -> Flow<List<ChatRow>>, onOpen: () -> Unit, onPin: () -> Unit, onArchive: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val openProfile = LocalOpenProfile.current
    // Swiped to the right: pin or unpin. To the left: delete, after its confirmation. Press and hold: the latest messages,
    // read from this phone only.
    val swipe = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        swipe,
        onDismiss = { value ->
            if (value == SwipeToDismissBoxValue.StartToEnd) scope.launch {
                // Back in place first, then the row moves to its new place in the list: one movement at a time.
                swipe.reset()
                onPin()
            } else {
                onArchive()
                scope.launch { swipe.reset() }
            }
        },
        backgroundContent = {
            val pin = swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(
                Modifier.fillMaxSize().background(if (pin) p.accent else p.error).padding(horizontal = Space.xl),
                contentAlignment = if (pin) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                if (pin) Icon(if (pinned) Icons.Outlined.PushPin else Icons.Rounded.PushPin, if (pinned) "Unpin" else "Pin", Modifier.rotate(45f), tint = p.onAccent)
                else Icon(Icons.Rounded.Delete, null, tint = inkOn(p.error))
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                // Unread chats washed faintly in the accent, the one open beside the list plainly.
                .background(if (open) p.accentSoft else if (c.unread > 0) lerp(p.background, p.accent, 0.06f) else p.background)
                .peek(onOpen) { ConversationPeek(c, place, recent) }
                .clearAndSetSemantics {
                    contentDescription = listOf(
                        c.name, c.age, if (c.rank > 0) rankLabel(c.rank).lowercase() else "", if (c.online) "online" else "",
                        if (c.unread > 0) "${c.unread} unread" else "",
                        if (unsent != null) "not sent yet: " + unsent.smileysAsText() else (if (c.flash) "flash, " else "") + if (c.lastFromMe) "you: " + c.preview.smileysAsText() + if (c.lastRead) ", read" else ", sent" else c.preview.smileysAsText(),
                    ).filter { it.isNotEmpty() }.joinToString(", ")
                    onClick("Open") { onOpen(); true }
                    customActions = listOf(
                        CustomAccessibilityAction(if (pinned) "Unpin" else "Pin") { onPin(); true },
                        CustomAccessibilityAction("Delete chat") { onArchive(); true },
                        // The avatar's card is cleared with the rest of the row's semantics: its profile, as an action.
                        CustomAccessibilityAction("Profile") { openProfile?.invoke(c.userUid); openProfile != null },
                    )
                },
        ) {
            PersonLines(
                c.avatar, if (c.online) Presence.Online else Presence.Offline, uid = c.userUid,
                top = {
                    // The place has only the room the name leaves, where that is 48 dp: one that comes later moves nothing.
                    val arriving = Modifier.arriving(place != null)
                    Layout({
                        NameAge(c.name, c.age, uid = c.userUid)
                        // Beside an open chat the list is narrow, and the chat's own header tells the place.
                        if (place != null && !isWide()) Chip(place, arriving, compact = true)
                    }, Modifier.weight(1f)) { parts, room ->
                        val name = parts[0].measure(room.copy(minWidth = 0))
                        val left = room.maxWidth - name.width - Space.sm.roundToPx()
                        val chip = parts.getOrNull(1)?.takeIf { left >= 48.dp.roundToPx() }?.measure(Constraints(maxWidth = minOf(left, 120.dp.roundToPx())))
                        layout(room.maxWidth, name.height) {
                            name.place(0, 0)
                            chip?.place(room.maxWidth - chip.width, (name.height - chip.height) / 2)
                        }
                    }
                    if (c.rank > 0) Icon(
                        rankIcon(c.rank), null,
                        Modifier.padding(start = Space.sm).size(IconSize.xs), tint = p.accentInk,
                    )
                    if (pinned) Icon(Icons.Rounded.PushPin, "Pinned", Modifier.padding(start = Space.sm).size(IconSize.xs).rotate(45f), tint = p.textSecondary)
                    Text(
                        time, Modifier.padding(start = Space.md),
                        style = MaterialTheme.typography.labelMedium, color = if (c.unread > 0) p.accentInk else p.textSecondary,
                    )
                },
                bottom = {
                    if (unsent != null) Icon(Icons.Rounded.Schedule, null, Modifier.padding(end = Space.xs).size(IconSize.xs), tint = p.textSecondary)
                    else if (c.lastFromMe) Ticks(c.lastRead, Modifier.padding(end = Space.xs).size(14.dp, 9.dp))
                    if (c.flash && unsent == null) Icon(Icons.Rounded.Bolt, null, Modifier.padding(end = Space.xxs).size(IconSize.xs), tint = p.accentInk)
                    TextWithSmileys(
                        unsent ?: c.preview, Modifier.weight(1f),
                        MaterialTheme.typography.bodyMedium.copy(fontWeight = if (c.unread > 0) FontWeight.Medium else FontWeight.Normal),
                        if (c.unread > 0) p.text else p.textSecondary, maxLines = 1,
                    )
                    if (c.unread > 0) CountTag(c.unread, Modifier.padding(start = Space.sm))
                },
            )
        }
    }
}

/** The end of a chat, as the chat itself shows it, in a card. */
@Composable
private fun ConversationPeek(c: Conversation, place: String?, recent: () -> Flow<List<ChatRow>>) {
    // Drawn once the messages are there: the card never opens as a bare bar that grows.
    val rows = remember(c) { recent() }.collectAsState(null).value ?: return
    val presence = if (c.online) Presence.Online else Presence.Offline
    // Not at the top of the screen: the bar needs no room for the status bar.
    Column(Modifier.fillMaxWidth().consumeWindowInsets(WindowInsets.statusBars).heightIn(max = 520.dp).layer(Level.Overlay, CardShape).background(LocalPalette.current.background)) {
        TopBar(c.name, subtitle = lastOnline(c, presence), place = place, leading = { Avatar(c.avatar, presence, AvatarSize.sm) })
        ThreadEnd(rows, c.name, Modifier.weight(1f, false))
    }
}
