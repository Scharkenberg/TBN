package tbn.feature.members

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import tbn.core.ListKind
import tbn.core.Listed
import tbn.core.People
import tbn.design.Avatar
import tbn.design.EmptyState
import tbn.design.ErrorState
import tbn.design.HideNav
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.NameAge
import tbn.design.OnNearEnd
import tbn.design.Pager
import tbn.design.Progress
import tbn.design.Space
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import tbn.design.TopBar
import tbn.design.guarded
import tbn.design.label

class PeopleViewModel(private val people: People, val kind: ListKind) : ViewModel() {
    val pager = Pager(viewModelScope, 20, { "${it.id}/${it.uid}" }, { people.ids(kind) }) { people.cards(kind, it) }
    val error = MutableStateFlow<String?>(null)

    init {
        pager.refresh()
    }

    fun remove(item: Listed) = guarded(error) {
        people.remove(kind, item)
        pager.remove(item)
    }
}

@Composable
fun PeopleScreen(people: People, kind: ListKind, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val vm = viewModel(key = "people${kind.name}") { PeopleViewModel(people, kind) }
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val loadError by vm.pager.error.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var confirm by remember { mutableStateOf<Listed?>(null) }
    val list = rememberLazyListState()
    OnNearEnd(list, 6, vm.pager::more)
    HideNav()
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar(kind.label, onBack)
        error?.let { Text(it, Modifier.padding(horizontal = Space.lg, vertical = Space.sm), color = p.error, style = MaterialTheme.typography.bodySmall) }
        val l = items
        val e = loadError
        when {
            l == null && e != null -> ErrorState(e, vm.pager::retry)
            l == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Progress() }
            l.isEmpty() -> EmptyState(if (kind == ListKind.Blocked) "Nobody blocked" else "No visits yet", Modifier.fillMaxSize())
            else -> LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = Space.xs, bottom = Space.xs + LocalBottomInset.current)) {
                items(l, key = { "${it.id}/${it.uid}" }) { m -> PersonRow(m, kind, { onOpen(m.uid) }) { confirm = m } }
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
        Avatar(m.avatar, m.presence, 44.dp)
        Column(
            Modifier.weight(1f).padding(start = 11.dp).clearAndSetSemantics {
                contentDescription = listOf(m.name, m.age, m.city, m.presence.label(), m.ago).filter { it.isNotEmpty() }.joinToString(", ")
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(m.name, m.age, Modifier.weight(1f, false))
                if (kind == ListKind.Visits && m.unread) Box(Modifier.padding(start = Space.sm).size(7.dp).background(p.accent, CircleShape))
            }
            Text(listOf(m.city, m.ago).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        }
        TbnTextButton(onRemove, color = p.textSecondary) { Text(if (kind == ListKind.Blocked) "Unblock" else "Remove") }
    }
}
