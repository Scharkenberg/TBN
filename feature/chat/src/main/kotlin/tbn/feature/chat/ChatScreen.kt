package tbn.feature.chat

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import tbn.core.Chat
import tbn.core.Presence
import tbn.design.Avatar
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.layer
import java.util.Calendar

@Composable
fun ChatScreen(chat: Chat, openWith: String?, draft: String?, onDraftUsed: () -> Unit, onOpenProfile: (String) -> Unit) {
    val dao = ChatDb.get(LocalContext.current).dao()
    val list = viewModel { ConversationsViewModel(chat, dao) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openWith) {
        if (openWith != null) open = list.resolve(openWith)
    }
    val current = open
    var text by rememberSaveable { mutableStateOf("") }
    if (current == null) Column {
        if (draft != null) Text(
            "Choose a conversation to share to",
            Modifier.fillMaxWidth().background(LocalPalette.current.bubbleSelf).padding(12.dp),
            style = MaterialTheme.typography.labelLarge,
        )
        ConversationList(list) {
            if (draft != null) {
                text = draft
                onDraftUsed()
            }
            open = it
        }
    }
    else {
        BackHandler { open = null; text = "" }
        ThreadScreen(chat, dao, current, text, { text = it }, onOpenProfile) { open = null; text = "" }
    }
}

private fun Context.time(t: Long) = DateFormat.getTimeFormat(this).format(t).replace(' ', ' ')

private fun Context.fullTime(t: Long) =
    DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME)

private fun dayOf(t: Long) = Calendar.getInstance().run { timeInMillis = t; get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR) }

private fun Context.dayLabel(t: Long): String = when (dayOf(System.currentTimeMillis()) - dayOf(t)) {
    0 -> "Today"
    1 -> "Yesterday"
    else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_YEAR)
}

private fun Context.listTime(t: Long): String =
    if (dayOf(t) == dayOf(System.currentTimeMillis())) time(t)
    else DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NUMERIC_DATE)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ConversationList(vm: ConversationsViewModel, onOpen: (String) -> Unit) {
    val items by vm.conversations.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val p = LocalPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    var archive by remember { mutableStateOf<ConversationEntity?>(null) }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            query, { query = it },
            Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).padding(horizontal = 8.dp, vertical = 6.dp).heightIn(min = 48.dp),
            placeholder = { Text("Search conversations") }, singleLine = true, shape = MaterialTheme.shapes.large,
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        PullToRefreshBox(refreshing, vm::refresh, Modifier.fillMaxSize()) {
            val list = items?.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
            when {
                list.isNullOrEmpty() && error != null -> Text(error!!, Modifier.align(Alignment.Center).padding(24.dp))
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.uid }) { c ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .combinedClickable(onClick = { onOpen(c.uid) }, onLongClick = { archive = c })
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .clearAndSetSemantics {
                                    contentDescription = listOf(c.name, c.age, if (c.online) "online" else "", if (c.unread > 0) "${c.unread} unread" else "", c.preview)
                                        .filter { it.isNotEmpty() }.joinToString(", ")
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(c.avatar, if (c.online) Presence.Online else Presence.Offline, 44.dp)
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${c.name} ${c.age}", Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (c.unread > 0) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(context.listTime(c.lastDate), style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        c.preview, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                        color = if (c.unread > 0) p.text else p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    if (c.unread > 0) Badge(containerColor = p.accent, contentColor = p.onAccent) { Text("${c.unread}") }
                                }
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 66.dp), color = p.border)
                    }
                }
            }
        }
    }
    archive?.let { c ->
        AlertDialog(
            onDismissRequest = { archive = null },
            title = { Text("Archive conversation with ${c.name}?") },
            confirmButton = { TextButton({ vm.archive(c.uid); archive = null }) { Text("Archive") } },
            dismissButton = { TextButton({ archive = null }) { Text("Cancel") } },
        )
    }
}

private sealed interface ChatRow {
    data class Msg(val m: MessageEntity, val self: Boolean, val firstOfGroup: Boolean, val lastOfGroup: Boolean) : ChatRow
    data class Day(val t: Long) : ChatRow
}

private fun rows(messages: List<MessageEntity>, me: String): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 8)
    messages.forEachIndexed { i, m ->
        val newer = messages.getOrNull(i - 1)
        val older = messages.getOrNull(i + 1)
        fun joined(o: MessageEntity?) = o != null && o.senderUid == m.senderUid && dayOf(o.date) == dayOf(m.date) && kotlin.math.abs(o.date - m.date) < 5 * 60_000
        out += ChatRow.Msg(m, m.senderUid == me, firstOfGroup = !joined(older), lastOfGroup = !joined(newer))
        if (older == null || dayOf(older.date) != dayOf(m.date)) out += ChatRow.Day(m.date)
    }
    return out
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThreadScreen(chat: Chat, dao: ChatDao, uid: String, text: String, onText: (String) -> Unit, onOpenProfile: (String) -> Unit, onBack: () -> Unit) {
    val vm = viewModel(key = uid) { ThreadViewModel(chat, dao, uid) }
    val messages by vm.messages.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val typing by vm.typing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val p = LocalPalette.current
    val list = rememberLazyListState()
    var menu by remember { mutableLongStateOf(-1L) }
    var replyTo by remember { mutableStateOf<MessageEntity?>(null) }
    var deleting by remember { mutableStateOf<MessageEntity?>(null) }
    var viewing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index to list.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 5) vm.older() }
    }
    val rows = remember(messages) { rows(messages, vm.myUid) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).padding(end = 12.dp).height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            conversation?.let { c ->
                Avatar(c.avatar, if (c.online) Presence.Online else Presence.Offline, 36.dp, Modifier.clickable { onOpenProfile(c.userUid) })
                Column(Modifier.padding(start = 10.dp).clickable { onOpenProfile(c.userUid) }) {
                    Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (typing) "typing…" else if (c.online) "online" else "offline",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (typing) p.accent else p.textSecondary,
                    )
                }
            }
        }
        error?.let { Text(it, Modifier.padding(12.dp), color = p.error) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        ) {
            if (typing) item(key = "typing") {
                Text(
                    "${conversation?.name.orEmpty()} is typing…",
                    Modifier.padding(start = 6.dp, top = 6.dp, bottom = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = p.textSecondary,
                )
            }
            items(rows, key = { r -> if (r is ChatRow.Msg) r.m.id else "day${(r as ChatRow.Day).t}" }) { r ->
                when (r) {
                    is ChatRow.Day -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(
                            context.dayLabel(r.t),
                            Modifier.layer(Level.Card, MaterialTheme.shapes.small).padding(horizontal = 10.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = p.textSecondary,
                        )
                    }
                    is ChatRow.Msg -> {
                        val m = r.m
                        val big = 12.dp
                        val small = 3.dp
                        val shape = if (r.self) RoundedCornerShape(big, if (r.firstOfGroup) big else small, small, big)
                        else RoundedCornerShape(if (r.firstOfGroup) big else small, big, big, small)
                        val time = context.time(m.date)
                        val ticks = if (!r.self) "" else if (m.read) " ✓✓" else " ✓"
                        val meta = buildAnnotatedString {
                            withStyle(SpanStyle(color = p.textSecondary, fontSize = MaterialTheme.typography.labelSmall.fontSize)) {
                                append("  $time")
                                withStyle(SpanStyle(color = if (m.read) p.accent else p.textSecondary)) { append(ticks) }
                            }
                        }
                        Column(
                            Modifier.fillMaxWidth().padding(top = if (r.firstOfGroup) 6.dp else 1.dp),
                            horizontalAlignment = if (r.self) Alignment.End else Alignment.Start,
                        ) {
                            Box {
                                Column(
                                    Modifier
                                        .widthIn(max = 300.dp)
                                        .then(if (r.self) Modifier.background(p.bubbleSelf, shape) else Modifier.layer(Level.Card, shape))
                                        .combinedClickable(
                                            onClick = { if (m.photoUrl.isNotEmpty() && !m.deleted) viewing = m.photoUrl },
                                            onLongClick = { menu = m.id },
                                        )
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .clearAndSetSemantics {
                                            contentDescription = "${if (r.self) "You" else conversation?.name.orEmpty()}: " +
                                                (if (m.deleted) "message deleted" else if (m.photoUrl.isNotEmpty()) "photo ${m.text}" else m.text) +
                                                ", ${context.fullTime(m.date)}" + if (r.self) if (m.read) ", read" else ", sent" else ""
                                        },
                                ) {
                                    if (m.quote.isNotEmpty() && !m.deleted) Row(Modifier.padding(bottom = 4.dp)) {
                                        Box(Modifier.width(3.dp).height(36.dp).background(p.accent, RoundedCornerShape(2.dp)))
                                        Text(
                                            m.quote, Modifier.padding(start = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                                        )
                                    }
                                    if (m.photoUrl.isNotEmpty() && !m.deleted) AsyncImage(
                                        m.photoUrl, null,
                                        Modifier.size(200.dp).clip(RoundedCornerShape(8.dp)).background(p.media),
                                        contentScale = ContentScale.Crop,
                                    )
                                    Text(
                                        when {
                                            m.deleted -> AnnotatedString("Message deleted", SpanStyle(fontStyle = FontStyle.Italic, color = p.textSecondary)) + meta
                                            m.text.isEmpty() -> meta
                                            else -> AnnotatedString(m.text) + meta
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = p.text,
                                    )
                                }
                                DropdownMenu(menu == m.id, { menu = -1 }) {
                                    DropdownMenuItem(
                                        { Text(context.fullTime(m.date) + if (r.self) if (m.read) " · read" else " · sent" else "", style = MaterialTheme.typography.labelMedium) },
                                        {}, enabled = false,
                                    )
                                    if (!m.deleted) {
                                        DropdownMenuItem({ Text("Reply") }, { replyTo = m; menu = -1 })
                                        if (m.text.isNotEmpty()) DropdownMenuItem({ Text("Copy") }, { clipboard.setText(AnnotatedString(m.text)); menu = -1 })
                                        if (r.self) DropdownMenuItem({ Text("Delete") }, { deleting = m; menu = -1 })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).padding(horizontal = 8.dp, vertical = 6.dp)) {
            replyTo?.let { q ->
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).height(32.dp).background(p.accent, RoundedCornerShape(2.dp)))
                    Text(
                        q.text.ifEmpty { "Photo" }, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                    )
                    IconButton({ replyTo = null }) { Icon(Icons.Filled.Close, "Cancel reply") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    text, { onText(it); vm.onInput() }, Modifier.weight(1f).heightIn(min = 48.dp),
                    placeholder = { Text("Message") }, shape = MaterialTheme.shapes.large, maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.size(6.dp))
                IconButton(
                    onClick = { vm.send(text.trim(), replyTo); onText(""); replyTo = null },
                    enabled = text.isNotBlank(),
                    modifier = Modifier.size(48.dp).background(p.accent, CircleShape),
                ) { Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = p.onAccent) }
            }
        }
    }
    deleting?.let { m ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this message?") },
            text = { Text(m.text.ifEmpty { "Photo" }, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = { TextButton({ vm.delete(m); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
    viewing?.let { url ->
        Dialog({ viewing = null }, DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(p.media).clickable { viewing = null }, contentAlignment = Alignment.Center) {
                AsyncImage(url, "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
    }
}
