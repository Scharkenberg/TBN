package tbn.feature.members

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tbn.core.Listed
import tbn.core.ListKind
import tbn.core.People
import tbn.design.*

class PeopleViewModel(private val people: People, val kind: ListKind, private val locate: suspend () -> Unit) : ViewModel() {
    val pager = Pager(viewModelScope, 20, { "${it.id}/${it.uid}" }, { people.ids(kind) }, { people.cards(kind, it) })
    val error = MutableStateFlow<String?>(null)

    init {
        pager.items.value = people.shown[kind]
        viewModelScope.launch { pager.items.collect { if (it != null) people.shown[kind] = it } }
        pager.refresh()
        // Seen once the first page is in (fresh, not the one kept from last time), as the site's "read all": this visit still shows which were new.
        viewModelScope.launch {
            pager.resets.first { it > 0 }
            attempt({}) { people.markSeen(kind) }
        }
    }

    /** The blocklist does not depend on where one is. */
    fun pull() = if (kind == ListKind.Visits) pager.refresh(locate) else pager.refresh()

    fun remove(item: Listed) = guarded(error) {
        people.remove(kind, item)
        pager.remove(item)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleScreen(people: People, kind: ListKind, locate: suspend () -> Unit, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val vm = viewModel(key = "people${kind.name}") { PeopleViewModel(people, kind, locate) }
    if (kind == ListKind.Visits) ClearNotification(NotificationTag.VISITS)
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val loadError by vm.pager.error.collectAsStateWithLifecycle()
    val refreshing by vm.pager.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var confirm by remember { mutableStateOf<Listed?>(null) }
    val list = rememberLazyGridState()
    OnNearEnd(list, 6, vm.pager)
    // Not while further down: the first page would take the rest's place.
    OnShownAgain { if (list.firstVisibleItemIndex == 0) vm.pager.refresh() }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar(kind.label, onBack)
        Notice(error, error = true)
        RefreshError(vm.pager, loadError)
        val l = items
        val e = loadError
        when {
            l == null && e != null -> ErrorState(e, vm.pager::retry)
            l == null -> LoadingState()
            else -> PullToRefreshBox(refreshing, vm::pull, Modifier.fillMaxSize()) { if (l.isEmpty()) Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                EmptyState(if (kind == ListKind.Blocked) "No blocked members" else "No visits", icon = if (kind == ListKind.Blocked) Icons.Rounded.Block else Icons.Rounded.Visibility)
            } else LazyVerticalGrid(GridCells.Adaptive(Grid.person), Modifier.fillMaxSize(), list, contentPadding = PaddingValues(top = Space.xs, bottom = Space.xs + LocalBottomInset.current)) {
                items(l, key = { "${it.id}/${it.uid}" }) { m -> Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                    Column {
                        // Unblocking is undone by blocking again: only a visit goes for good.
                        ListedRow(m, kind, { onOpen(m.uid) }) { if (kind == ListKind.Visits) confirm = m else vm.remove(m) }
                        Divider()
                    }
                } }
                pageError(vm.pager, e)
            } }
        }
    }
    confirm?.let { m ->
        TbnDialog("Remove visit?", { confirm = null }, confirm = "Remove", onConfirm = {
            vm.remove(m)
            confirm = null
        })
    }
}

@Composable
private fun ListedRow(m: Listed, kind: ListKind, onOpen: () -> Unit, onRemove: () -> Unit) {
    val p = LocalPalette.current
    PersonRow(
        m.avatar, m.presence, m.name, m.age, m.uid,
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = listOf(m.name, m.age, m.city, m.presence.label(), m.at?.label().orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")
        },
        // When first: a long city gives way to it.
        secondary = listOf(m.at?.label().orEmpty(), m.city).filter { it.isNotEmpty() }.joinToString(" · "),
        onClick = onOpen,
        marks = { if (kind == ListKind.Visits && m.unread) Box(Modifier.padding(start = Space.sm).size(DotSize.sm).background(p.accent, CircleShape)) },
        // The label or cross, not the room around it, ends where the separators do.
        trailing = {
            if (kind == ListKind.Blocked) TbnTextButton(onRemove, Modifier.offset(x = Space.lg), color = p.accentInk) { Text("Unblock") }
            else IconAction(Icons.Rounded.Close, "Remove", onRemove, Modifier.offset(x = Space.xl), tint = p.textSecondary, small = true)
        },
    )
}
