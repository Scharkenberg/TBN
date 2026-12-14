package tbn.feature.chat

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import tbn.design.Space
import tbn.design.Radius
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import tbn.design.Progress
import tbn.design.Pushed
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.automirrored.rounded.Notes
import tbn.core.reactions
import tbn.design.hhmm
import tbn.design.dateTime
import tbn.core.Profiles
import tbn.design.ReportDialog
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Flag
import tbn.design.rememberProgress
import tbn.design.formatTime
import androidx.compose.material.icons.rounded.Pause
import tbn.design.MediaViewer
import tbn.design.MediaPage
import tbn.design.rememberPlayer
import tbn.design.upload
import coil3.request.ImageRequest
import coil3.request.CachePolicy
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import tbn.core.friendly
import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tbn.core.Albums
import tbn.core.Chat
import tbn.core.Presence
import tbn.design.Avatar
import tbn.design.CompactField
import tbn.design.CompactMenu
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.LocalBottomInset
import tbn.design.LocalEffects
import tbn.design.LocalPalette
import tbn.design.MenuItem
import tbn.design.NameAge
import tbn.design.Ticks
import tbn.design.TopBar
import tbn.design.TypingDots
import tbn.design.backdropBlur
import tbn.design.glass
import tbn.design.label
import tbn.design.layer
import java.util.Calendar

@Composable
fun ChatScreen(
    chat: Chat,
    albums: Albums,
    profiles: Profiles,
    mediaSources: (cached: Boolean) -> MediaSource.Factory,
    openWith: String?,
    onOpenWithUsed: () -> Unit,
    draft: String?,
    onDraftUsed: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val dao = ChatDb.get(LocalContext.current).dao()
    val list = viewModel { ConversationsViewModel(chat, dao) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { list.refreshIfStale() }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(openWith) {
        if (openWith != null) {
            open = try { list.resolve(openWith.substringBefore('|')) } catch (e: Exception) { list.error.value = e.friendly(); null }
            onOpenWithUsed()
        }
    }
    ConversationList(list, draft != null) {
        if (draft != null) {
            text = draft
            onDraftUsed()
        }
        open = it
    }
    Pushed(open, { open = null; text = "" }) { current ->
        ThreadScreen(chat, albums, profiles, mediaSources, dao, current, text, { text = it }, onOpenProfile) { open = null; text = "" }
    }
}

private fun Context.fullTime(t: Long) = dateTime(this, t)

private fun dayOf(t: Long) = ((t + java.util.TimeZone.getDefault().getOffset(t)) / 86_400_000L).toInt()

private fun Context.dayLabel(t: Long): String = when (dayOf(System.currentTimeMillis()) - dayOf(t)) {
    0 -> "Today"
    1 -> "Yesterday"
    in 2..6 -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_WEEKDAY)
    else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
}

private fun Context.listTime(t: Long): String = when (dayOf(System.currentTimeMillis()) - dayOf(t)) {
    0 -> hhmm(t)
    in 1..6 -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)
    else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE)
}

@Composable
private fun Modifier.listItem(scope: androidx.compose.foundation.lazy.LazyItemScope): Modifier = with(scope) {
    if (LocalEffects.current) animateItem(fadeInSpec = spring(stiffness = 600f), placementSpec = spring(stiffness = 500f, visibilityThreshold = androidx.compose.ui.unit.IntOffset(1, 1)), fadeOutSpec = spring(stiffness = 600f))
    else this@listItem
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ConversationList(vm: ConversationsViewModel, sharing: Boolean, onOpen: (String) -> Unit) {
    val items by vm.conversations.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val p = LocalPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    var menuFor by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().glass().padding(horizontal = Space.lg, vertical = Space.md)) {
            if (sharing) Text("Share to…", Modifier.padding(bottom = Space.sm), style = MaterialTheme.typography.titleSmall, color = p.accent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompactField(
                    query, { query = it }, "Search", Modifier.weight(1f), leading = Icons.Rounded.Search,
                    trailing = { if (query.isNotEmpty()) IconAction(Icons.Rounded.Close, "Clear", { query = "" }) },
                )
                IconAction(Icons.Rounded.MarkChatUnread, if (unreadOnly) "Show all" else "Unread only", { unreadOnly = !unreadOnly }, tint = if (unreadOnly) p.accent else p.textSecondary)
            }
        }
        // First load shows the central spinner only; the pull indicator is for refreshing existing content.
        PullToRefreshBox(refreshing && items != null, vm::refresh, Modifier.fillMaxSize()) {
            val list = items?.filter { (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true)) && (!unreadOnly || it.unread > 0) }
            when {
                list.isNullOrEmpty() && error != null -> Text(error!!, Modifier.align(Alignment.Center).padding(Space.xxl), color = p.error)
                list == null -> Progress(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp + LocalBottomInset.current)) {
                    items(list, key = { it.uid }, contentType = { 0 }) { c ->
                        Box {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(onClick = { onOpen(c.uid) }, onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); menuFor = c.uid })
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                                    .clearAndSetSemantics {
                                        contentDescription = listOf(
                                            c.name, c.age, if (c.online) "online" else "",
                                            if (c.unread > 0) "${c.unread} unread" else "",
                                            (if (c.flash) "flash: " else "") + if (c.lastFromMe) "you: " + c.preview + if (c.lastRead) ", read" else ", sent" else c.preview,
                                        ).filter { it.isNotEmpty() }.joinToString(", ")
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(c.avatar, if (c.online) Presence.Online else Presence.Offline, 46.dp)
                                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        NameAge(c.name, c.age, Modifier.weight(1f))
                                        Text(
                                            context.listTime(c.lastDate), Modifier.padding(start = Space.sm),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (c.unread > 0) p.accent else p.textSecondary,
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (c.lastFromMe) Ticks(c.lastRead, Modifier.padding(end = Space.xs))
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
                            CompactMenu(menuFor == c.uid, { menuFor = null }) {
                                MenuItem("Archive", Icons.Rounded.Archive, { vm.archive(c.uid); menuFor = null })
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed interface ChatRow {
    data class Msg(val m: MessageEntity, val self: Boolean, val firstOfGroup: Boolean, val lastOfGroup: Boolean, val time: String) : ChatRow
    data class Day(val t: Long) : ChatRow
}

/** Day keys and time strings are computed once per list change, not per bubble recomposition. */
private fun rows(messages: List<MessageEntity>, me: String): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 8)
    val days = IntArray(messages.size) { dayOf(messages[it].date) }
    messages.forEachIndexed { i, m ->
        fun joined(j: Int) = j in messages.indices && messages[j].senderUid == m.senderUid && days[j] == days[i] && kotlin.math.abs(messages[j].date - m.date) < 5 * 60_000
        out += ChatRow.Msg(m, m.senderUid == me, firstOfGroup = !joined(i + 1), lastOfGroup = !joined(i - 1), time = hhmm(m.date))
        if (i == messages.lastIndex || days[i + 1] != days[i]) out += ChatRow.Day(m.date)
    }
    return out
}

private val ticksContent = mapOf(
    "read" to InlineTextContent(Placeholder(19.sp, 10.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(true, Modifier.padding(start = Space.xs)) },
    "sent" to InlineTextContent(Placeholder(19.sp, 10.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(false, Modifier.padding(start = Space.xs)) },
)

private class Viewing(val url: String, val video: Boolean, val once: Boolean)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThreadScreen(
    chat: Chat,
    albums: Albums,
    profiles: Profiles,
    mediaSources: (cached: Boolean) -> MediaSource.Factory,
    dao: ChatDao,
    uid: String,
    text: String,
    onText: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onBack: () -> Unit,
) {
    val vm = viewModel(key = uid) { ThreadViewModel(chat, albums, dao, uid) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.catchUp() }
    val messages by vm.messages.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val presence by vm.presence.collectAsStateWithLifecycle()
    val typing by vm.typing.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var menu by remember { mutableStateOf<String?>(null) }
    var replyTo by remember { mutableStateOf<MessageEntity?>(null) }
    var viewing by remember { mutableStateOf<Viewing?>(null) }
    var attach by remember { mutableStateOf(false) }
    var expiring by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var threadMenu by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    var confirm by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var exchanged by remember { mutableStateOf(false) }
    var predef by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    val translations by vm.translations.collectAsStateWithLifecycle()
    fun granted(vararg permissions: String) = permissions.any { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) recording = true else vm.error.value = "Audio messages need the microphone permission" }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) sendPosition(context, vm) else vm.error.value = "Sharing your position needs the location permission" }
    fun act(done: String, after: () -> Unit = {}, block: suspend () -> Unit) = scope.launch {
        try {
            block()
            notice = done
            after()
        } catch (e: Exception) {
            vm.error.value = e.friendly()
        }
    }
    val pickDevice = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch { vm.sendFromDevice(withContext(Dispatchers.IO) { context.upload(u) }, expiring) }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index to list.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 5) vm.older() }
    }
    LaunchedEffect(messages.firstOrNull()?.postId) { if (list.firstVisibleItemIndex <= 1) list.animateScrollToItem(0) }
    val rows = remember(messages) { rows(messages, vm.myUid) }
    HideNav()
    fun open(m: MessageEntity) {
        if (m.deleted || m.mediaRef.isEmpty() || (m.expiring && m.viewed && m.senderUid != vm.myUid)) return
        scope.launch {
            try {
                viewing = Viewing(vm.mediaUrl(m), m.video, m.expiring)
            } catch (e: Exception) {
                vm.error.value = e.friendly()
            }
        }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).backdropBlur(viewing != null)) {
        val c = conversation
        TopBar(
            title = c?.name.orEmpty(),
            onBack = onBack,
            subtitle = if (typing) null else presence.label(),
            leading = { if (c != null) Avatar(c.avatar, presence, 34.dp) },
            onTitleClick = { if (c != null) onOpenProfile(c.userUid) },
        ) {
            if (c != null) Box {
                IconAction(Icons.Rounded.MoreVert, "More", { threadMenu = true })
                CompactMenu(threadMenu, { threadMenu = false }) {
                    MenuItem("Photos and videos exchanged", Icons.Rounded.PhotoLibrary, { threadMenu = false; exchanged = true })
                    MenuItem("Add to favourites", Icons.Rounded.FavoriteBorder, { threadMenu = false; act("Favourite updated") { profiles.toggleFavorite(c.userUid) } })
                    MenuItem("Block", Icons.Rounded.Block, { threadMenu = false; confirm = "block" })
                    MenuItem("Report", Icons.Rounded.Flag, { threadMenu = false; confirm = "report" })
                    MenuItem("Delete discussion", Icons.Rounded.Delete, { threadMenu = false; confirm = "delete" }, destructive = true)
                }
            }
        }
        error?.let { Text(it, Modifier.padding(horizontal = Space.lg, vertical = Space.xs), color = p.error, style = MaterialTheme.typography.bodySmall) }
        notice?.let { Text(it, Modifier.padding(horizontal = Space.lg, vertical = Space.xs), color = p.online, style = MaterialTheme.typography.bodySmall) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        ) {
            items(pending.asReversed(), key = { "p${it.id}" }) { m ->
                Column(Modifier.fillMaxWidth().listItem(this).padding(top = Space.xxs), horizontalAlignment = Alignment.End) {
                    Row(
                        Modifier.widthIn(max = 300.dp).background(p.bubbleSelf.copy(alpha = if (m.failed) 1f else 0.7f), RoundedCornerShape(Radius.lg))
                            .clickable(enabled = m.failed) { vm.retry(m) }.padding(horizontal = 10.dp, vertical = Space.sm),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text(m.text, Modifier.weight(1f, false), style = MaterialTheme.typography.bodyLarge)
                        Icon(if (m.failed) Icons.Rounded.ErrorOutline else Icons.Rounded.Schedule, if (m.failed) "Not sent, tap to retry" else "Sending",
                            Modifier.padding(start = Space.sm).size(13.dp), tint = if (m.failed) p.error else p.textSecondary)
                    }
                    if (m.failed) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Not sent · tap to retry", style = MaterialTheme.typography.labelSmall, color = p.error)
                        IconAction(Icons.Rounded.Close, "Discard", { vm.discard(m) }, tint = p.textSecondary)
                    }
                }
            }
            if (typing) item(key = "typing") {
                Box(Modifier.listItem(this).padding(top = Space.sm)) {
                    Box(Modifier.layer(Level.Card, RoundedCornerShape(Radius.md)).padding(horizontal = Space.lg, vertical = 10.dp)) { TypingDots() }
                }
            }
            items(rows, key = { r -> if (r is ChatRow.Msg) r.m.postId else "day${(r as ChatRow.Day).t}" }, contentType = { r -> if (r is ChatRow.Msg) if (r.m.mediaRef.isNotEmpty()) 1 else 0 else 2 }) { r ->
                when (r) {
                    is ChatRow.Day -> Box(Modifier.fillMaxWidth().padding(vertical = Space.md), contentAlignment = Alignment.Center) {
                        Text(
                            context.dayLabel(r.t),
                            Modifier.glass(CircleShape, hairlineBottom = false).padding(horizontal = 10.dp, vertical = Space.xxs),
                            style = MaterialTheme.typography.labelSmall, color = p.textSecondary,
                        )
                    }
                    is ChatRow.Msg -> Bubble(
                        r, context, Modifier.listItem(this),
                        onOpen = { open(r.m) },
                        onMenu = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); menu = r.m.postId },
                        menuOpen = menu == r.m.postId,
                        onDismissMenu = { menu = null },
                        onReply = { replyTo = r.m; menu = null },
                        onCopy = { scope.launch { clipboard.setClipEntry(ClipEntry(android.content.ClipData.newPlainText("message", r.m.text))) }; menu = null },
                        onDelete = { vm.delete(r.m); menu = null },
                        onReact = { vm.react(r.m, it); menu = null },
                        onTranslate = { vm.translate(r.m); menu = null },
                        translation = translations[r.m.postId],
                        audioSources = mediaSources(true),
                    )
                }
            }
        }
        Column(Modifier.fillMaxWidth().glass(hairlineTop = true, hairlineBottom = false).padding(horizontal = Space.sm, vertical = 5.dp)) {
            replyTo?.let { q ->
                Row(Modifier.fillMaxWidth().padding(start = Space.md, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(2.dp).height(28.dp).background(p.accent, RoundedCornerShape(1.dp)))
                    Text(
                        q.text.ifEmpty { "Photo" }, Modifier.weight(1f).padding(start = Space.md), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                    )
                    IconAction(Icons.Rounded.Close, "Cancel reply", { replyTo = null })
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Box {
                    if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        val f = progress
                        if (f != null) Progress({ f }, Modifier.size(20.dp), strokeWidth = 2.dp) else Progress(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    else IconAction(Icons.Rounded.Add, "Attach", { attach = true }, tint = p.textSecondary)
                    CompactMenu(attach, { attach = false }) {
                        MenuItem("Photo or video", Icons.Rounded.Image, {
                            attach = false
                            pickDevice.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        })
                        MenuItem("Private album", Icons.Rounded.PhotoLibrary, { attach = false; vm.loadAlbum(); picking = true })
                        MenuItem("Audio message", Icons.Rounded.Mic, {
                            attach = false
                            if (granted(android.Manifest.permission.RECORD_AUDIO)) recording = true else askMic.launch(android.Manifest.permission.RECORD_AUDIO)
                        })
                        MenuItem("My position", Icons.Rounded.LocationOn, {
                            attach = false
                            if (granted(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) sendPosition(context, vm)
                            else askLocation.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                        })
                        MenuItem("Predefined message", Icons.AutoMirrored.Rounded.Notes, { attach = false; vm.loadPredefined(); predef = true })
                        MenuItem("View once", if (expiring) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, { expiring = !expiring })
                    }
                }
                CompactField(
                    text, { onText(it); vm.onInput() }, "Message", Modifier.weight(1f).padding(vertical = Space.xs),
                    singleLine = false, maxLines = 6,
                    trailing = { if (expiring) Icon(Icons.Rounded.Timer, "View once on", Modifier.size(16.dp), tint = p.accent) },
                )
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.animation.AnimatedVisibility(visible = text.isNotBlank(), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(p.accent).clickable(onClickLabel = "Send") {
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                vm.send(text.trim(), replyTo)
                                onText("")
                                replyTo = null
                            },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send", Modifier.size(18.dp), tint = p.onAccent) }
                    }
                }
            }
        }
    }
    if (picking) AlbumPicker(vm, onDismiss = { picking = false }) { uids -> vm.sendFromAlbum(uids, expiring); picking = false }
    if (exchanged) ExchangedMedia(messages.filter { it.mediaRef.isNotEmpty() && !it.deleted }, vm.myUid, { exchanged = false }) { exchanged = false; open(it) }
    if (predef) PredefPicker(vm, { predef = false }) { id ->
        predef = false
        scope.launch {
            try {
                onText(text + vm.usePredefined(id))
            } catch (e: Exception) {
                vm.error.value = e.friendly()
            }
        }
    }
    if (recording) Recorder({ recording = false }) { file -> recording = false; vm.sendAudio(file) }
    val other = conversation
    when (confirm) {
        "block" -> TbnDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Block ${other?.name.orEmpty()}?", style = MaterialTheme.typography.titleMedium) },
            confirmButton = { TbnTextButton({ confirm = null; act("Blocked") { profiles.block(other!!.userUid) } }) { Text("Block", color = p.error) } },
            dismissButton = { TbnTextButton({ confirm = null }) { Text("Cancel") } },
        )
        "report" -> ReportDialog({ confirm = null }) { type, message, mine -> confirm = null; act("Report sent") { profiles.report(other!!.userUid, type, message, mine) } }
        "delete" -> TbnDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this discussion?", style = MaterialTheme.typography.titleMedium) },
            text = { Text("It is removed from your list; the site calls this archiving.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TbnTextButton({ confirm = null; act("Deleted", onBack) { chat.archive(uid); dao.deleteConversation(uid) } }) { Text("Delete", color = p.error) } },
            dismissButton = { TbnTextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
    viewing?.let { v -> MediaViewer(listOf(MediaPage(v.url, v.video)), 0, mediaSources, { viewing = null }, cache = !v.once) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    r: ChatRow.Msg,
    context: Context,
    modifier: Modifier,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
    menuOpen: Boolean,
    onDismissMenu: () -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onReact: (Int) -> Unit,
    onTranslate: () -> Unit,
    translation: String?,
    audioSources: MediaSource.Factory,
) {
    val p = LocalPalette.current
    val m = r.m
    val flash = m.type == "flash"
    val reacted = m.reacts.split(',').mapNotNull { id -> reactions.firstOrNull { it.first.toString() == id }?.second }
    val big = Radius.lg
    val small = Radius.xs
    val shape = if (r.self) RoundedCornerShape(big, if (r.firstOfGroup) big else small, if (r.lastOfGroup) small else small, big)
    else RoundedCornerShape(if (r.firstOfGroup) big else small, big, big, if (r.lastOfGroup) small else small)
    val meta = buildAnnotatedString {
        withStyle(SpanStyle(color = p.textSecondary, fontSize = 11.sp)) { append("  " + r.time) }
        if (r.self) appendInlineContent(if (m.read) "read" else "sent", if (m.read) "read" else "sent")
    }
    val hiddenForMe = m.expiring && !r.self
    Column(
        modifier.fillMaxWidth().padding(top = if (r.firstOfGroup) 5.dp else 1.dp),
        horizontalAlignment = if (r.self) Alignment.End else Alignment.Start,
    ) {
        Box {
            Column(
                Modifier
                    .widthIn(max = 290.dp)
                    .then(
                        when {
                            flash -> Modifier.clip(shape).background(p.accentSoft).border(1.dp, p.accent.copy(alpha = 0.5f), shape)
                            r.self -> Modifier.clip(shape).background(p.bubbleSelf)
                            else -> Modifier.layer(Level.Card, shape, border = !p.dark)
                        }
                    )
                    .combinedClickable(onClick = onOpen, onLongClick = onMenu)
                    .padding(horizontal = if (m.photoUrl.isNotEmpty() && !m.deleted) 4.dp else 10.dp, vertical = if (m.photoUrl.isNotEmpty() && !m.deleted) 4.dp else 6.dp)
                    .clearAndSetSemantics {
                        contentDescription = (if (r.self) "You" else "Them") + ": " + when {
                            m.deleted -> "message deleted"
                            m.expiring -> "view-once ${if (m.video) "video" else "photo"}, " + if (m.viewed) "viewed" else "not viewed"
                            m.mediaRef.isNotEmpty() -> if (m.video) "video" else "photo"
                            m.position.isNotEmpty() -> "shared position"
                            flash -> "flash, " + m.text
                            else -> m.text
                        } + (if (reacted.isEmpty()) "" else ", reactions " + reacted.joinToString(" ")) +
                            ", " + context.fullTime(m.date) + if (r.self) if (m.read) ", read" else ", sent" else ""
                    },
            ) {
                if (m.quote.isNotEmpty() && !m.deleted) Row(Modifier.padding(bottom = 3.dp)) {
                    Box(Modifier.width(2.dp).height(30.dp).background(p.accent, RoundedCornerShape(1.dp)))
                    Text(m.quote, Modifier.padding(start = Space.sm), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                }
                if (m.mediaRef.isNotEmpty() && !m.deleted) {
                    if (hiddenForMe) Row(
                        Modifier.padding(horizontal = Space.md, vertical = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(18.dp), tint = if (m.viewed) p.textSecondary else p.accent)
                        Text(
                            if (m.viewed) "Viewed" else "View once · tap to open",
                            Modifier.padding(start = Space.sm), style = MaterialTheme.typography.bodyMedium,
                            color = if (m.viewed) p.textSecondary else p.text,
                        )
                    }
                    else Box {
                        AsyncImage(
                            m.photoUrl, null,
                            Modifier.size(210.dp).clip(RoundedCornerShape(Radius.md)).background(p.media),
                            contentScale = ContentScale.Crop,
                        )
                        if (m.video) Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).size(40.dp).background(p.scrim, CircleShape).padding(Space.sm), tint = p.onMedia)
                        if (m.expiring) Row(
                            Modifier.align(Alignment.TopStart).padding(Space.sm).background(p.scrim, CircleShape).padding(horizontal = Space.sm, vertical = Space.xxs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(12.dp), tint = p.onMedia)
                            Text(if (m.viewed) " Viewed" else " View once", style = MaterialTheme.typography.labelSmall, color = p.onMedia)
                        }
                    }
                }
                if (m.audio.isNotEmpty() && !m.deleted) AudioClip(m.audio, audioSources)
                if (m.position.isNotEmpty() && !m.deleted) Row(
                    Modifier.clip(RoundedCornerShape(Radius.sm)).clickable {
                        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:${m.position}?q=${m.position}"))) }
                    }.padding(vertical = Space.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.LocationOn, null, Modifier.size(18.dp), tint = p.accent)
                    Text("Shared position · open in maps", Modifier.padding(start = Space.xs), style = MaterialTheme.typography.bodyMedium, color = p.accent)
                }
                if (flash && !m.deleted) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Bolt, null, Modifier.size(16.dp), tint = p.accent)
                    Text("Flash", Modifier.padding(start = Space.xxs), style = MaterialTheme.typography.labelMedium, color = p.accent)
                }
            val body = when {
                    m.deleted -> AnnotatedString("Message deleted", SpanStyle(fontStyle = FontStyle.Italic, color = p.textSecondary))
                    else -> AnnotatedString(m.text)
                }
                Text(
                    body + meta, Modifier.padding(horizontal = if (m.photoUrl.isNotEmpty() && !m.deleted) 6.dp else 0.dp),
                    style = MaterialTheme.typography.bodyLarge, color = p.text, inlineContent = ticksContent,
                )
                if (translation != null) Text(translation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = p.textSecondary)
            }
            CompactMenu(menuOpen, onDismissMenu) {
                Text(
                    context.fullTime(m.date), Modifier.padding(horizontal = 14.dp, vertical = Space.sm),
                    style = MaterialTheme.typography.labelSmall, color = p.textSecondary,
                )
                if (!m.deleted) {
                    Row(Modifier.padding(horizontal = Space.sm)) {
                        reactions.forEach { (id, emoji) ->
                            Text(
                                emoji,
                                Modifier.clip(CircleShape).background(if (emoji in reacted) p.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable(onClickLabel = "React") { onReact(id) }.padding(Space.xs),
                                fontSize = 20.sp,
                            )
                        }
                    }
                    MenuItem("Reply", Icons.AutoMirrored.Rounded.Reply, onReply)
                    if (m.text.isNotEmpty()) MenuItem("Copy", Icons.Rounded.ContentCopy, onCopy)
                    if (m.text.isNotEmpty() && translation == null) MenuItem("Translate", Icons.Rounded.Translate, onTranslate)
                    if (r.self) MenuItem("Delete", Icons.Rounded.Delete, onDelete, destructive = true)
                }
            }
        }
        if (reacted.isNotEmpty() && !m.deleted) Text(
            reacted.joinToString(" "),
            Modifier.padding(horizontal = Space.sm).layer(Level.Card, CircleShape).padding(horizontal = Space.sm, vertical = 1.dp).clearAndSetSemantics {},
            fontSize = 14.sp,
        )
    }
}

/** Media of the loaded conversation, newest first, as the site's "Photos/videos exchanged" list. */
@Composable
private fun ExchangedMedia(items: List<MessageEntity>, me: String, onDismiss: () -> Unit, onOpen: (MessageEntity) -> Unit) {
    val p = LocalPalette.current
    Dialog(onDismiss) {
        Column(Modifier.fillMaxWidth().layer(Level.Overlay, RoundedCornerShape(Radius.lg)).padding(10.dp)) {
            Text("Photos and videos exchanged", Modifier.padding(Space.xs), style = MaterialTheme.typography.titleMedium)
            if (items.isEmpty()) Text("Nothing exchanged yet", Modifier.padding(Space.lg), color = p.textSecondary)
            else LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.height(380.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                items(items.size, key = { items[it].postId }) { i ->
                    val m = items[i]
                    val hidden = m.expiring && m.senderUid != me
                    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(Radius.md)).background(p.media).clickable { onOpen(m) }) {
                        if (!hidden) AsyncImage(m.photoUrl, if (m.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        if (m.video || hidden) Icon(if (hidden) Icons.Rounded.Timer else Icons.Rounded.PlayArrow, if (hidden) "View once" else null, Modifier.align(Alignment.Center).size(28.dp), tint = p.onMedia)
                    }
                }
            }
        }
    }
}

@Composable
private fun PredefPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val items by vm.predefined.collectAsStateWithLifecycle()
    Dialog(onDismiss) {
        Column(Modifier.fillMaxWidth().layer(Level.Overlay, RoundedCornerShape(Radius.lg)).padding(vertical = Space.sm)) {
            Text("Predefined messages", Modifier.padding(horizontal = 14.dp, vertical = Space.sm), style = MaterialTheme.typography.titleMedium)
            val list = items
            if (list == null) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { Progress(Modifier.size(24.dp)) }
            else if (list.isEmpty()) Text("No predefined messages", Modifier.padding(horizontal = 14.dp, vertical = Space.md), color = LocalPalette.current.textSecondary)
            else LazyColumn(Modifier.height(360.dp)) { items(list, key = { it.first }) { (id, text) -> MenuItem(text, null, { onPick(id) }) } }
        }
    }
}

/** Platform recorder (AAC in an ADTS stream, up to the site's 5 minutes); the timer runs only while this dialog is open. */
@Composable
private fun Recorder(onDismiss: () -> Unit, onSend: (java.io.File) -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val file = remember { java.io.File(context.cacheDir, "voice_${System.currentTimeMillis()}.mp3") }
    var seconds by remember { mutableStateOf(0) }
    val recorder = remember {
        runCatching {
            (if (android.os.Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(context) else @Suppress("DEPRECATION") android.media.MediaRecorder()).apply {
                setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
                setOutputFormat(android.media.MediaRecorder.OutputFormat.AAC_ADTS)
                setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(64_000)
                setMaxDuration(300_000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
        }.getOrNull()
    }
    var stopped by remember { mutableStateOf(false) }
    val sent = remember { booleanArrayOf(false) }
    fun stop(): Boolean {
        if (stopped) return true
        stopped = true
        return runCatching { recorder?.stop() }.isSuccess.also { recorder?.release() }
    }
    DisposableEffect(Unit) {
        onDispose {
            stop()
            if (!sent[0]) file.delete()
        }
    }
    LaunchedEffect(recorder) {
        while (recorder != null && !stopped && seconds < 300) {
            kotlinx.coroutines.delay(1_000)
            seconds++
        }
    }
    TbnDialog(
        onDismissRequest = onDismiss,
        title = { Text("Audio message", style = MaterialTheme.typography.titleMedium) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Mic, null, tint = if (recorder != null) p.error else p.textSecondary)
                Text(
                    if (recorder == null) "The microphone is not available" else formatTime(seconds * 1000L),
                    Modifier.padding(start = Space.md), style = MaterialTheme.typography.titleMedium,
                )
            }
        },
        confirmButton = {
            TbnTextButton({ if (stop()) { sent[0] = true; onSend(file) } else onDismiss() }, enabled = recorder != null && seconds >= 1) { Text("Send") }
        },
        dismissButton = { TbnTextButton(onDismiss) { Text("Cancel") } },
    )
}

@android.annotation.SuppressLint("MissingPermission")
private fun sendPosition(context: Context, vm: ThreadViewModel) {
    val lm = context.getSystemService(android.location.LocationManager::class.java)
    val l = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER)
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    if (l == null) vm.error.value = "Your position is not known yet" else vm.sendPosition(l.latitude, l.longitude)
}

@Composable
private fun AlbumPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onSend: (List<String>) -> Unit) {
    val items by vm.privateAlbum.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val selected = remember { mutableStateListOf<String>() }
    Dialog(onDismiss) {
        Column(Modifier.fillMaxWidth().layer(Level.Overlay, RoundedCornerShape(Radius.lg)).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Private album", Modifier.weight(1f).padding(start = Space.xs), style = MaterialTheme.typography.titleMedium)
                TbnTextButton({ onSend(selected.toList()) }, enabled = selected.isNotEmpty()) { Text("Send ${if (selected.isEmpty()) "" else selected.size}") }
            }
            val list = items
            if (list == null) Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { Progress(Modifier.size(24.dp)) }
            else LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.height(360.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                items(list.size) { i ->
                    val it = list[i]
                    val on = it.uid in selected
                    Box(
                        Modifier.aspectRatio(1f).clip(RoundedCornerShape(Radius.md))
                            .border(if (on) 3.dp else 0.dp, p.accent, RoundedCornerShape(Radius.md))
                            .clickable { if (on) selected.remove(it.uid) else selected.add(it.uid) },
                    ) {
                        AsyncImage(it.thumb, if (it.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        if (on) Icon(Icons.Rounded.CheckCircle, "Selected", Modifier.align(Alignment.TopEnd).padding(Space.xs).size(20.dp), tint = p.accent)
                    }
                }
            }
        }
    }
}



@Composable
private fun AudioClip(url: String, sources: MediaSource.Factory) {
    val p = LocalPalette.current
    var started by remember { mutableStateOf(false) }
    Row(Modifier.width(220.dp).padding(vertical = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
        if (!started) {
            IconAction(Icons.Rounded.PlayArrow, "Play audio message", { started = true }, tint = p.accent)
            Text("Audio message", style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
            return@Row
        }
        val player = rememberPlayer(url, sources) { MediaItem.fromUri(url) }
        var playing by remember { mutableStateOf(true) }
        val (position, duration) = rememberProgress(player)
        IconAction(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", {
            playing = !playing
            if (playing && player.playbackState == androidx.media3.common.Player.STATE_ENDED) player.seekTo(0)
            player.playWhenReady = playing
        }, tint = p.accent)
        androidx.compose.material3.LinearProgressIndicator(
            { if (duration > 0) position.toFloat() / duration else 0f }, Modifier.weight(1f).height(3.dp),
            color = p.accent, trackColor = p.border,
        )
        Text(formatTime(if (playing) position else duration), Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
    }
}
