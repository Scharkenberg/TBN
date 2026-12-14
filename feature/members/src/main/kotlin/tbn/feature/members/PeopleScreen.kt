package tbn.feature.members

import kotlinx.coroutines.Dispatchers
import tbn.core.friendly
import tbn.design.LocalBottomInset
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tbn.core.ListKind
import tbn.core.Listed
import tbn.core.People
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LockOpen
import tbn.design.Avatar
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.NameAge
import tbn.design.Pill
import tbn.design.TopBar
import tbn.design.glass
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.label
import tbn.design.layer

class PeopleViewModel(private val people: People, start: ListKind) : ViewModel() {
    val kind = MutableStateFlow(start)
    val items = MutableStateFlow<List<Listed>?>(null)
    val error = MutableStateFlow<String?>(null)
    private var ids = emptyList<String>()
    private var loading = false
    private var job: Job? = null

    init {
        show(start)
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.Default) {
        try {
            block()
        } catch (e: Exception) {
            error.value = e.friendly()
        }
    }

    fun show(k: ListKind) {
        kind.value = k
        items.value = null
        loading = false
        job?.cancel()
        job = guarded {
            ids = people.ids(k)
            items.value = emptyList()
            more()
        }
    }

    fun more() {
        val have = items.value ?: return
        if (loading || have.size >= ids.size) return
        loading = true
        guarded {
            items.value = have + people.cards(kind.value, ids.subList(have.size, minOf(have.size + 20, ids.size)))
            loading = false
        }
    }

    fun remove(item: Listed) = guarded {
        people.remove(kind.value, item)
        ids = ids - item.uid - item.id
        items.value = items.value!!.filter { it != item }
    }
}

@Composable
fun PeopleScreen(people: People, start: ListKind, onBack: () -> Unit, onOpen: (String) -> Unit) {
    BackHandler(onBack = onBack)
    val vm = viewModel(key = "people${start.name}") { PeopleViewModel(people, start) }
    val kind by vm.kind.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var confirm by remember { mutableStateOf<Listed?>(null) }
    val list = rememberLazyListState()
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index to list.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 6) vm.more() }
    }
    HideNav()
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar(if (start == ListKind.Visits || start == ListKind.Blocked) start.label else "Favourites", onBack)
        if (start == ListKind.Favorites || start == ListKind.FavoriteOf) Row(Modifier.fillMaxWidth().glass().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(ListKind.Favorites, ListKind.FavoriteOf).forEach { k -> Pill(kind == k, k.label, { vm.show(k) }) }
        }
        error?.let { Text(it, Modifier.padding(12.dp), color = p.error, style = MaterialTheme.typography.bodySmall) }
        val l = items
        if (l == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp) }
        else LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = 4.dp, bottom = 4.dp + LocalBottomInset.current)) {
            items(l, key = { it.id.ifEmpty { it.uid } }) { m ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(m.uid) }.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(m.avatar, m.presence, 44.dp)
                    Column(
                        Modifier.weight(1f).padding(start = 11.dp).clearAndSetSemantics {
                            contentDescription = listOf(m.name, m.age, m.city, m.presence.label(), m.ago).filter { it.isNotEmpty() }.joinToString(", ")
                        },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NameAge(m.name, m.age, Modifier.weight(1f, false))
                            if (kind == ListKind.Visits && m.unread) Box(Modifier.padding(start = 6.dp).size(7.dp).background(p.accent, CircleShape))
                        }
                        Text(listOf(m.city, m.ago).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                    }
                    if (kind == ListKind.Blocked) IconAction(Icons.Rounded.LockOpen, "Unblock ${m.name}", { confirm = m }, tint = p.textSecondary)
                    else if (kind != ListKind.FavoriteOf) IconAction(Icons.Rounded.Close, "Remove ${m.name}", { confirm = m }, tint = p.textSecondary)
                }
            }
        }
    }
    confirm?.let { m ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (kind == ListKind.Blocked) "Unblock ${m.name}?" else "Remove ${m.name}?") },
            confirmButton = { TextButton({ vm.remove(m); confirm = null }) { Text("Yes") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}
