package tbn.feature.chat

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import tbn.core.Chat
import tbn.core.Presence
import tbn.design.Avatar

@Composable
fun ChatScreen(chat: Chat) {
    val dao = ChatDb.get(LocalContext.current).dao()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val current = open
    if (current == null) ConversationList(chat, dao) { open = it }
    else {
        BackHandler { open = null }
        ThreadScreen(chat, dao, current) { open = null }
    }
}

private fun ago(t: Long) = DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationList(chat: Chat, dao: ChatDao, onOpen: (String) -> Unit) {
    val vm = viewModel { ConversationsViewModel(chat, dao) }
    val items by vm.conversations.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    PullToRefreshBox(refreshing, vm::refresh, Modifier.fillMaxSize()) {
        val list = items
        when {
            list.isNullOrEmpty() && error != null -> Text(error!!, Modifier.align(Alignment.Center).padding(24.dp))
            list.isNullOrEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.uid }) { c ->
                    val presence = if (c.online) Presence.Online else Presence.Offline
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(c.uid) }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .clearAndSetSemantics {
                                contentDescription = listOf(c.name, c.age, if (c.online) "online" else "", if (c.unread > 0) "${c.unread} unread" else "", c.preview)
                                    .filter { it.isNotEmpty() }.joinToString(", ")
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(c.avatar, presence, 52.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${c.name} ${c.age}", Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (c.unread > 0) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(ago(c.lastDate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                c.preview, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (c.unread > 0) Badge(containerColor = MaterialTheme.colorScheme.primary) { Text("${c.unread}") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThreadScreen(chat: Chat, dao: ChatDao, uid: String, onBack: () -> Unit) {
    val vm = viewModel(key = uid) { ThreadViewModel(chat, dao, uid) }
    val messages by vm.messages.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index to list.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 5) vm.older() }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            title = {
                conversation?.let { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(c.avatar, if (c.online) Presence.Online else Presence.Offline, 36.dp)
                        Text("  ${c.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
        )
        error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(messages, key = { it.id }) { m ->
                val self = m.senderUid == vm.myUid
                Box(Modifier.fillMaxWidth(), contentAlignment = if (self) Alignment.CenterEnd else Alignment.CenterStart) {
                    Column(
                        Modifier
                            .widthIn(max = 300.dp)
                            .background(
                                if (self) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                RoundedCornerShape(16.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(if (m.type == "text") m.text else "[${m.type}] ${m.text}", style = MaterialTheme.typography.bodyLarge)
                        Text(ago(m.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        var text by remember { mutableStateOf("") }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f).heightIn(min = 48.dp),
                placeholder = { Text("Message") }, shape = MaterialTheme.shapes.extraLarge, maxLines = 4,
            )
            IconButton(
                onClick = { vm.send(text.trim()); text = "" },
                enabled = text.isNotBlank(),
                modifier = Modifier.padding(start = 4.dp).size(48.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.onPrimary) }
        }
    }
}
