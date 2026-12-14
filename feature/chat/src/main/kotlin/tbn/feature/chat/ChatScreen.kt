package tbn.feature.chat

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.CancellationException
import tbn.core.Albums
import tbn.core.Chat
import tbn.core.Presence
import tbn.core.Profiles
import tbn.core.friendly
import tbn.design.Avatar
import tbn.design.CompactField
import tbn.design.CompactMenu
import tbn.design.EmptyState
import tbn.design.ErrorState
import tbn.design.IconAction
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.MenuItem
import tbn.design.NameAge
import tbn.design.Progress
import tbn.design.Pushed
import tbn.design.Space
import tbn.design.TbnDialog
import tbn.design.Ticks
import tbn.design.bar
import tbn.design.hhmm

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
    val list = viewModel { ConversationsViewModel(chat, dao) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { list.refreshIfStale() }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var initialText by remember { mutableStateOf("") }
    LaunchedEffect(openWith) {
        if (openWith != null) {
            initialText = ""
            open = try {
                list.resolve(openWith.userUid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                list.error.value = e.friendly()
                null
            }
            onOpenWithUsed()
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
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var archiving by remember { mutableStateOf<ConversationEntity?>(null) }
    val list = remember(items, query, unreadOnly) {
        items?.filter { (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true)) && (!unreadOnly || it.unread > 0) }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().bar().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = Space.lg, vertical = Space.md)) {
            if (sharing) Text("Send to", Modifier.padding(bottom = Space.sm), style = MaterialTheme.typography.titleSmall, color = p.accent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompactField(
                    query, { query = it }, "Search", Modifier.weight(1f), leading = Icons.Rounded.Search,
                    trailing = { if (query.isNotEmpty()) IconAction(Icons.Rounded.Close, "Clear", { query = "" }) },
                )
                IconAction(Icons.Rounded.MarkChatUnread, if (unreadOnly) "All" else "Unread", { unreadOnly = !unreadOnly }, tint = if (unreadOnly) p.accent else p.textSecondary)
            }
        }
        // No pull indicator on first load.
        PullToRefreshBox(refreshing && items != null, vm::refresh, Modifier.fillMaxSize()) {
            when {
                list.isNullOrEmpty() && refreshing -> Progress(Modifier.align(Alignment.Center))
                list.isNullOrEmpty() && error != null -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    ErrorState(error!!, vm::refresh)
                }
                list.isNullOrEmpty() -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    EmptyState(if (unreadOnly) "No unread chats" else "No chats")
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.md + LocalBottomInset.current)) {
                    if (error != null) item(key = "error") { ErrorState(error!!, vm::refresh) }
                    items(list.orEmpty(), key = { it.uid }, contentType = { 0 }) { c -> ConversationRow(c, { onOpen(c.uid) }, { archiving = c }) }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(c: ConversationEntity, onOpen: () -> Unit, onArchive: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu = true
                })
                .padding(horizontal = Space.row, vertical = 7.dp)
                .clearAndSetSemantics {
                    contentDescription = listOf(
                        c.name, c.age, if (c.online) "online" else "",
                        if (c.unread > 0) "${c.unread} unread" else "",
                        (if (c.flash) "flash, " else "") + if (c.lastFromMe) "you: " + c.preview + if (c.lastRead) ", read" else ", sent" else c.preview,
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
                        style = MaterialTheme.typography.labelSmall, color = if (c.unread > 0) p.accent else p.textSecondary,
                    )
                }
                Spacer(Modifier.height(Space.xxs))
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
        CompactMenu(menu, { menu = false }) {
            MenuItem("Delete discussion", null, {
                menu = false
                onArchive()
            }, destructive = true)
        }
    }
}