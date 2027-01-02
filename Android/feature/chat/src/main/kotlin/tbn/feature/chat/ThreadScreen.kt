package tbn.feature.chat

import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tbn.core.Albums
import tbn.core.Chat
import tbn.core.Conversation
import tbn.core.Message
import tbn.core.Presence
import tbn.core.Profiles
import tbn.design.*

/** The member's block or report dialog ([report] false: block), provided by the app. */
typealias MemberPrompt = @Composable (uid: String, name: String, report: Boolean, onDone: () -> Unit) -> Unit

/** What the window around a thread offers: [bubble] opens the chat as one (null: not here), [toApp] leaves a bubble for the app. */
class ChatWindow(val bubble: ((conversation: String) -> Unit)? = null, val toApp: (() -> Unit)? = null)

val LocalChatWindow = staticCompositionLocalOf { ChatWindow() }

private sealed interface Prompt {
    data object Block : Prompt
    data object Report : Prompt
    data object Archive : Prompt
    class DeleteMessage(val m: Message) : Prompt
}

/** [once]: a single one to view once, from its private [file]. */
private class Viewing(val all: List<Message>, val start: Int = 0, val once: Boolean = false, val file: String = "")

@Composable
fun ThreadScreen(
    chat: Chat,
    albums: Albums,
    profiles: Profiles,
    mediaSources: (cached: Boolean) -> MediaSource.Factory,
    dao: ChatDao,
    uid: String,
    /** The chat's row and where the other member is, where the opener holds them: the header is whole from its first frame. */
    row: Conversation?,
    place: String?,
    initialText: String,
    onOpenProfile: (String) -> Unit,
    memberPrompt: MemberPrompt,
    onBack: () -> Unit,
) {
    val vm = viewModel { ThreadViewModel(chat, albums, profiles, dao, uid, row) }
    ClearNotification(uid)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.live() } }
    // Its chat gone, deleted or blocked, here or by the other member: it closes.
    val back by rememberUpdatedState(onBack)
    val forget = LocalForgetChat.current
    var there by remember { mutableStateOf(false) }
    LaunchedEffect(vm) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.conversation.collect {
                if (there && it == null) {
                    forget(uid)
                    back()
                }
                there = it != null
            }
        }
    }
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
                if (!m.expiring) {
                    // Swiped as they stand in the chat. Those to view once stay out: they open by a tap only.
                    val all = vm.media.first().filterNot { it.expiring }.asReversed()
                    viewing = Viewing(all, all.indexOfFirst { it.postId == m.postId })
                } else attempt({ vm.error.value = it }) {
                    // Fetched once into a private file: shown and saved from there, deleted on close.
                    viewing = Viewing(listOf(m), once = true, file = fetchOnce(vm.mediaUrl(m)))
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
        else ThreadTopBar(vm, place, opening, onBack, onOpenProfile, { showMedia = true }) { prompt = it }
        Notice(error, error = true) { vm.error.value = null }
        // One saver for the chat: a menu's own would go when the menu closes, mid-download.
        val save = rememberSaveMedia { vm.notice.value = it }
        Notice(notice, save) { vm.notice.value = null }
        val suspicious by vm.suspicious.collectAsStateWithLifecycle()
        Notice(
            if (suspicious) "This member seems suspicious. Keep your contact details private." else null, error = true,
            action = "Report" to { prompt = Prompt.Report },
        ) { vm.suspicious.value = false }
        MessageList(vm, save, mediaSources, Modifier.weight(1f), ::open, { replyTo = it }) { prompt = Prompt.DeleteMessage(it) }
        Composer(vm, initialText, replyTo) { replyTo = null }
    }
    ThreadPrompts(vm, prompt, memberPrompt) { prompt = null }
    if (showMedia) MediaOverview(vm, { showMedia = false }, ::open)
    viewing?.let { v ->
        MediaViewer(
            v.all.map { MediaPage(v.file, it.video, preview = if (v.once) "" else it.photoUrl) }, v.start, mediaSources, {
                if (v.once) File(Uri.parse(v.file).path!!).delete()
                viewing = null
            }, cache = !v.once, onShown = { if (v.once) vm.shown(v.all[0]) },
            resolve = { if (v.once) v.file else vm.mediaUrl(v.all[it]) },
        )
    }
}

/** Under a chat's name: when last online, exact where the chat list told it ("Seen yesterday 23:10" rather than "Active today"). */
internal fun lastOnline(c: Conversation, presence: Presence) = if (presence != Presence.Online && c.lastSeen > 0) seen(seenTime(c.lastSeen)) else presence.label()

@Composable
private fun ThreadTopBar(vm: ThreadViewModel, known: String?, opening: Boolean, onBack: () -> Unit, onOpenProfile: (String) -> Unit, onMedia: () -> Unit, onPrompt: (Prompt) -> Unit) {
    val c by vm.conversation.collectAsStateWithLifecycle()
    val presence by vm.presence.collectAsStateWithLifecycle()
    val typing by vm.typing.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val conversation = c
    // Where the other member is: their city, else how far, as on the chat list; what is kept first, then as the site has it.
    val placesOf = LocalPlaces.current
    val place by produceState(known, conversation?.userUid) {
        val c = conversation ?: return@produceState
        val active = mapOf(c.userUid to if (c.online) System.currentTimeMillis() else c.lastSeen)
        if (value == null) value = placesOf(active, false)[c.userUid]
        value = placesOf(active, true)[c.userUid]
    }
    fun pick(action: () -> Unit) = closing({ menu = false }, action)
    val window = LocalChatWindow.current
    TopBar(
        title = conversation?.name.orEmpty(),
        // A bubble has no page behind it; it offers the app instead.
        onBack = onBack.takeIf { window.toApp == null },
        // Always a line, so the name never moves.
        subtitle = if (conversation == null) "" else if (typing) "typing…" else lastOnline(conversation, presence),
        place = place.takeIf { conversation != null && !typing },
        subtitleColor = if (typing) LocalPalette.current.accentInk else LocalPalette.current.textSecondary,
        leading = { if (conversation != null) Avatar(conversation.avatar, presence, AvatarSize.sm, uid = conversation.userUid) },
        onTitleClick = { if (conversation != null) onOpenProfile(conversation.userUid) },
        loading = loading || opening,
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
                MenuItem("Media", Icons.Rounded.PhotoLibrary, pick(onMedia))
                window.bubble?.let { open -> MenuItem("Open as bubble", Icons.Rounded.ChatBubbleOutline, pick { open(conversation.uid) }) }
                MenuItem(if (conversation.favorite) "Remove from favorites" else "Add to favorites", if (conversation.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, pick(vm::toggleFavorite))
                MenuItem("Block", Icons.Rounded.Block, pick { onPrompt(Prompt.Block) }, destructive = true)
                MenuItem("Report", Icons.Rounded.Flag, pick { onPrompt(Prompt.Report) })
                MenuItem("Delete chat", Icons.Rounded.Delete, pick { onPrompt(Prompt.Archive) }, destructive = true)
            }
        }
    }
}

@Composable
private fun ThreadPrompts(vm: ThreadViewModel, prompt: Prompt?, memberPrompt: MemberPrompt, onDone: () -> Unit) {
    val c by vm.conversation.collectAsStateWithLifecycle()
    when (prompt) {
        Prompt.Block, Prompt.Report -> c?.let { memberPrompt(it.userUid, it.name, prompt == Prompt.Report, onDone) }
        Prompt.Archive -> TbnDialog("Delete chat?", onDone, confirm = "Delete", destructive = true, onConfirm = {
            onDone()
            vm.archive()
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
    save: Saver,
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

/** The chat's photos and videos, newest first; older ones come as its end is reached. */
@Composable
private fun MediaOverview(vm: ThreadViewModel, onDismiss: () -> Unit, onOpen: (Message) -> Unit) = TbnSheet(onDismiss) {
    val p = LocalPalette.current
    val items by vm.media.collectAsStateWithLifecycle(null)
    val more by vm.hasMore.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text("Media", Modifier.padding(horizontal = Space.lg, vertical = Space.md), style = MaterialTheme.typography.titleMedium)
        Notice(error, error = true) { vm.error.value = null }
        val all = items ?: return@Column
        if (all.isEmpty() && !more) return@Column EmptyState("No media")
        LazyVerticalGrid(
            GridCells.Adaptive(Grid.album), contentPadding = PaddingValues(Space.md) + WindowInsets.navigationBars.asPaddingValues(),
            horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            items(all, key = { it.postId }) { m ->
                Box(Modifier.aspectRatio(1f).clip(CardShape).background(p.media).clickable { onOpen(m) }) {
                    if (m.expiring && m.senderUid != vm.myUid) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Timer, "View once", Modifier.size(28.dp), tint = p.onMedia)
                        Text(if (m.video) "Video" else "Photo", Modifier.padding(top = Space.xs), color = p.onMedia, style = MaterialTheme.typography.labelMedium)
                    }
                    else {
                        AsyncImage(peopleImage(m.photoUrl), if (m.video) "Video" else "Photo", Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        if (m.video) PlayMark(Modifier.align(Alignment.Center))
                    }
                }
            }
            if (more) item("older", { GridItemSpan(maxLineSpan) }) { Older(vm, all.size) }
        }
    }
}

/** In sight at the end of the overview: looks further back, and by a tap when that brought nothing. */
@Composable
private fun Older(vm: ThreadViewModel, count: Int) {
    var tries by remember { mutableIntStateOf(0) }
    var looking by remember { mutableStateOf(true) }
    LaunchedEffect(count, tries) {
        looking = true
        vm.olderMedia()
        looking = false
    }
    Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
        if (looking) Progress(small = true) else TbnTextButton({ tries++ }) { Text("Load older") }
    }
}
