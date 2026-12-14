package tbn.feature.members

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tbn.core.Member
import tbn.core.Members
import tbn.design.MemberCard

data class MembersState(
    val items: List<Member> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val end: Boolean = false,
    val error: String? = null,
)

class MembersViewModel(private val members: Members) : ViewModel() {
    val state = MutableStateFlow(MembersState())
    private var uids = emptyList<String>()

    init {
        refresh()
    }

    fun refresh() = load(refresh = true)

    fun more() {
        if (!state.value.loading && !state.value.end) load(refresh = false)
    }

    private fun load(refresh: Boolean) {
        state.update { it.copy(loading = true, refreshing = refresh, error = null) }
        viewModelScope.launch {
            try {
                if (refresh) uids = members.search()
                val start = if (refresh) 0 else state.value.items.size
                val batch = uids.subList(start, minOf(start + 40, uids.size))
                val cards = if (batch.isEmpty()) emptyList() else members.cards(batch)
                state.update {
                    MembersState(
                        items = if (refresh) cards else it.items + cards,
                        end = start + batch.size >= uids.size,
                    )
                }
            } catch (e: Exception) {
                state.update { it.copy(loading = false, refreshing = false, error = e.toString()) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(members: Members, onOpen: (String) -> Unit) {
    val vm = viewModel { MembersViewModel(members) }
    val s by vm.state.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && last >= total - 12) vm.more() }
    }
    PullToRefreshBox(s.refreshing, vm::refresh, Modifier.fillMaxSize()) {
        when {
            s.error != null && s.items.isEmpty() -> Text(s.error!!, Modifier.align(Alignment.Center))
            s.items.isEmpty() && s.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> LazyVerticalGrid(
                GridCells.Adaptive(150.dp),
                state = grid,
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(s.items, key = { it.uid }) { MemberCard(it, Modifier.clickable { onOpen(it.uid) }) }
            }
        }
    }
}
