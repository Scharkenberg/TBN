package tbn.feature.members

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tbn.core.ListKind
import tbn.core.Listed
import tbn.core.People
import tbn.design.*

/** The last list of each kind, for the app's life: shown at once when the list opens again, then updated in place. */
private val shownLists = HashMap<ListKind, List<Listed>>()

class PeopleViewModel(private val people: People, val kind: ListKind) : ViewModel() {
    val pager = Pager(viewModelScope, 20, { "${it.id}/${it.uid}" }, { people.ids(kind) }, { people.cards(kind, it) })
    val error = MutableStateFlow<String?>(null)

    init {
        pager.items.value = shownLists[kind]
        viewModelScope.launch { pager.items.collect { if (it != null) shownLists[kind] = it } }
        pager.refresh()
        // Seen once the first page is in, as the site's "read all": this visit still shows which were new.
        viewModelScope.launch {
            pager.items.first { it != null }
            attempt({}) { people.markSeen(kind) }
        }
    }

    fun remove(item: Listed) = guarded(error) {
        people.remove(kind, item)
        pager.remove(item)
    }
}

@Composable
fun PeopleScreen(people: People, kind: ListKind, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val vm = viewModel(key = "people${kind.name}") { PeopleViewModel(people, kind) }
    if (kind == ListKind.Visits) ClearNotification(NotificationTag.VISITS)
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val loadError by vm.pager.error.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var confirm by remember { mutableStateOf<Listed?>(null) }
    val list = rememberLazyListState()
    OnNearEnd(list, 6, vm.pager::more)
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar(kind.label, onBack)
        Notice(error, error = true)
        val l = items
        val e = loadError
        when {
            l == null && e != null -> ErrorState(e, vm.pager::retry)
            l == null -> LoadingState()
            l.isEmpty() -> EmptyState(if (kind == ListKind.Blocked) "No blocked members" else "No visits", Modifier.fillMaxSize())
            else -> LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = Space.xs, bottom = Space.xs + LocalBottomInset.current)) {
                items(l, key = { "${it.id}/${it.uid}" }) { m -> Box(Modifier.animateItem()) { PersonRow(m, kind, { onOpen(m.uid) }) { confirm = m } } }
                if (e != null) item { ErrorState(e, vm.pager::retry) }
            }
        }
    }
    confirm?.let { m ->
        val blocked = kind == ListKind.Blocked
        TbnDialog(if (blocked) "Unblock ${m.name}?" else "Remove ${m.name}?", { confirm = null }, confirm = if (blocked) "Unblock" else "Remove", onConfirm = {
            vm.remove(m)
            confirm = null
        })
    }
}

@Composable
private fun PersonRow(m: Listed, kind: ListKind, onOpen: () -> Unit, onRemove: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = Space.row, end = Space.xs, top = Space.sm, bottom = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.avatar, m.presence, 44.dp, uid = m.uid)
        Column(
            Modifier.weight(1f).padding(start = 11.dp).clearAndSetSemantics {
                contentDescription = listOf(m.name, m.age, m.city, m.presence.label(), m.ago).filter { it.isNotEmpty() }.joinToString(", ")
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(m.name, m.age, Modifier.weight(1f, false), uid = m.uid)
                if (kind == ListKind.Visits && m.unread) Box(Modifier.padding(start = Space.sm).size(7.dp).background(p.accent, CircleShape))
            }
            Text(listOf(m.city, m.ago).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        }
        TbnTextButton(onRemove, color = p.textSecondary) { Text(if (kind == ListKind.Blocked) "Unblock" else "Remove") }
    }
}
