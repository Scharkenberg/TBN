package tbn.feature.chat

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.rounded.PushPin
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import tbn.core.Albums
import tbn.core.Chat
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
) {
    val dao = ChatDb.get(LocalContext.current).dao()
    val appContext = LocalContext.current.applicationContext
    val list = viewModel { ConversationsViewModel(chat, dao, appContext::listTime) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { list.refreshIfStale() }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var initialText by remember { mutableStateOf("") }
    LaunchedEffect(openWith) {
        if (openWith != null) {
            initialText = ""
            open = null
            attempt({ list.error.value = it }) { open = list.resolve(openWith.userUid) }
            onOpenWithUsed()
        }
    }
    OnTabReselect {
        if (open != null) {
            open = null
            list.refresh()
        }
    }
    ConversationList(list, draft != null) {
        initialText = draft.orEmpty()
        if (draft != null) onDraftUsed()
        open = it
    }
    Pushed(open, {
        open = null
        list.refresh()
    }) { current ->
        ThreadScreen(chat, albums, profiles, mediaSources, dao, current, initialText, onOpenProfile) {
            open = null
            list.refresh()
        }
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
    onBack: () -> Unit,
) {
    val dao = ChatDb.get(LocalContext.current).dao()
    var conversation by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(userUid, tries) {
        error = null
        if (conversation == null) attempt({ error = it }) { conversation = resolveConversation(chat, dao, userUid) }
    }
    val c = conversation
    if (c != null) ThreadScreen(chat, albums, profiles, mediaSources, dao, c, "", onOpenProfile, onBack)
    else Column(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
        TopBar("", onBack)
        error?.let { ErrorState(it, { tries++ }, Modifier.fillMaxSize()) } ?: LoadingState()
    }
}

private fun Context.dayLabel(t: Long): String = when (dayOf(System.currentTimeMillis()) - dayOf(t)) {
    0 -> "Today"
    1 -> "Yesterday"
    in 2..6 -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_WEEKDAY)
    else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
}

fun Context.listTime(t: Long): String = when (dayOf(System.currentTimeMillis()) - dayOf(t)) {
    0 -> hhmm(t)
    in 1..6 -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)
    else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE)
}

@Composable
fun DayLabel(t: Long) = Text(
    LocalContext.current.dayLabel(t),
    Modifier.bar(CircleShape, hairlineBottom = false).padding(horizontal = 10.dp, vertical = Space.xxs),
    style = MaterialTheme.typography.labelSmall, color = LocalPalette.current.textSecondary,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationList(vm: ConversationsViewModel, sharing: Boolean, onOpen: (String) -> Unit) {
    val items by vm.conversations.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    val prefs = LocalUiPrefs.current
    val unreadOnly = prefs.unreadOnly.on
    var archiving by remember { mutableStateOf<ConversationEntity?>(null) }
    val rows = rememberLazyListState()
    OnTabReselect { rows.animateScrollToItem(0) }
    // Avatars and previews come as censored or plain files: every card is fetched again.
    OnDiscreetChange { vm.refreshAll() }
    val pinned = prefs.pinned
    // A pin moves a row across the list: it keeps its place on screen by position, instead of following the moved row
    // (which hid a newly pinned chat above the top, or dragged the list down after an unpin). Before the next measure.
    remember(pinned) { rows.requestScrollToItem(rows.firstVisibleItemIndex, rows.firstVisibleItemScrollOffset) }
    // Pinned chats first; the sort is stable, so each group keeps the newest-first order.
    val list = remember(items, query, unreadOnly, pinned) {
        items?.filter { (query.isBlank() || it.c.name.contains(query.trim(), ignoreCase = true)) && (!unreadOnly || it.c.unread > 0) }
            ?.sortedByDescending { it.c.uid in pinned }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().bar().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = Space.lg, vertical = Space.md)) {
            if (sharing) Text("Send to", Modifier.padding(bottom = Space.sm), style = MaterialTheme.typography.titleSmall, color = p.accent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompactField(query, { query = it }, "Search", Modifier.weight(1f), leading = Icons.Rounded.Search, onClear = {})
                ControlButton(Icons.Rounded.MarkChatUnread, if (unreadOnly) "Unread only, on" else "Unread only", { prefs.unreadOnly.set(!unreadOnly) }, Modifier.padding(start = Space.xs), active = unreadOnly)
            }
        }
        // One spinner: the pull indicator over a list, the page spinner when there is none.
        PullToRefreshBox(refreshing && !list.isNullOrEmpty(), vm::refresh, Modifier.fillMaxSize()) {
            when {
                list.isNullOrEmpty() && refreshing -> LoadingState()
                list.isNullOrEmpty() && error != null -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    ErrorState(error!!, vm::refresh)
                }
                list.isNullOrEmpty() -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    EmptyState(if (unreadOnly) "No unread chats" else "No chats")
                }
                else -> LazyColumn(Modifier.fillMaxSize(), rows, contentPadding = PaddingValues(bottom = Space.md + LocalBottomInset.current)) {
                    if (error != null) item(key = "error") { ErrorState(error!!, vm::refresh) }
                    items(list.orEmpty(), key = { it.c.uid }, contentType = { 0 }) { row -> Box(Modifier.animateItem()) { ConversationRow(row.c, row.time, row.c.uid in pinned, { vm.recent(row.c.uid) }, { onOpen(row.c.uid) }, { prefs.pin(row.c.uid, row.c.uid !in pinned) }) { archiving = row.c } } }
                }
            }
        }
    }
    archiving?.let { c ->
        TbnDialog("Delete discussion?", { archiving = null }, confirm = "Delete", destructive = true, onConfirm = {
            vm.archive(c.uid)
            archiving = null
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationRow(
    c: ConversationEntity, time: String, pinned: Boolean, recent: () -> Flow<List<MessageEntity>>, onOpen: () -> Unit, onPin: () -> Unit, onArchive: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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
                else Icon(Icons.Rounded.Delete, null, tint = Color.White)
            }
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(p.background)
                .peek(onOpen) { ConversationPeek(c, recent) }
                .padding(horizontal = Space.row, vertical = 7.dp)
                .clearAndSetSemantics {
                    contentDescription = listOf(
                        c.name, c.age, if (c.online) "online" else "",
                        if (c.unread > 0) "${c.unread} unread" else "",
                        (if (c.flash) "flash, " else "") + if (c.lastFromMe) "you: " + c.preview + if (c.lastRead) ", read" else ", sent" else c.preview,
                    ).filter { it.isNotEmpty() }.joinToString(", ")
                    onClick("Open") { onOpen(); true }
                    customActions = listOf(
                        CustomAccessibilityAction(if (pinned) "Unpin" else "Pin") { onPin(); true },
                        CustomAccessibilityAction("Delete discussion") { onArchive(); true },
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
                Avatar(c.avatar, if (c.online) Presence.Online else Presence.Offline, 46.dp, uid = c.userUid)
                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NameAge(c.name, c.age, Modifier.weight(1f), uid = c.userUid)
                        if (pinned) Icon(Icons.Rounded.PushPin, "Pinned", Modifier.padding(start = Space.sm).size(14.dp).rotate(45f), tint = p.textSecondary)
                        Text(
                            time, Modifier.padding(start = Space.sm),
                            style = MaterialTheme.typography.labelSmall, color = if (c.unread > 0) p.accent else p.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(Space.xxs))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (c.lastFromMe) Ticks(c.lastRead, Modifier.padding(end = Space.xs).size(14.dp, 9.dp))
                        if (c.flash) Icon(Icons.Rounded.Bolt, null, Modifier.padding(end = Space.xxs).size(15.dp), tint = p.accent)
                        Text(
                            c.preview, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            color = if (c.unread > 0) p.text else p.textSecondary,
                            fontWeight = if (c.unread > 0) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (c.unread > 0) Text(
                            "${c.unread}",
                            Modifier.padding(start = Space.sm).background(p.accent, CircleShape).padding(horizontal = Space.sm, vertical = 1.dp),
                            color = p.onAccent, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }

        }
    }
}

/** The latest cached messages of a conversation, newest at the bottom: what press and hold shows. Nothing is fetched or marked read. */
@Composable
private fun ConversationPeek(c: ConversationEntity, recent: () -> Flow<List<MessageEntity>>) {
    val p = LocalPalette.current
    val messages by remember(c.uid) { recent() }.collectAsState(emptyList())
    Column(Modifier.fillMaxWidth().layer(Level.Overlay, CardShape).padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(c.avatar, if (c.online) Presence.Online else Presence.Offline, 32.dp)
            NameAge(c.name, c.age, Modifier.padding(start = Space.sm))
        }
        if (messages.isEmpty()) Text(c.preview, style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
        messages.asReversed().forEach { m ->
            val self = m.senderUid != c.userUid
            val text = when {
                m.deleted -> "Message deleted"
                m.audio.isNotEmpty() -> "Voice message"
                m.location.isNotEmpty() -> "Location"
                m.mediaRef.isNotEmpty() -> if (m.video) "Video" else "Photo"
                else -> m.text
            }
            Text(
                text,
                Modifier.align(if (self) Alignment.End else Alignment.Start).widthIn(max = 260.dp)
                    .background(if (self) p.bubbleSelf else p.incoming(), RoundedCornerShape(Radius.md)).padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
