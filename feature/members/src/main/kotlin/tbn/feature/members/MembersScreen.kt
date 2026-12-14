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
import tbn.core.MemberFilter
import tbn.core.Members
import tbn.design.Level
import tbn.design.layer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.input.ImeAction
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
    val filter = MutableStateFlow(MemberFilter())
    private var uids = emptyList<String>()

    init {
        refresh()
    }

    fun refresh() = load(refresh = true)

    fun apply(f: MemberFilter) {
        filter.value = f
        state.value = MembersState()
        refresh()
    }

    fun more() {
        if (!state.value.loading && !state.value.end) load(refresh = false)
    }

    private fun load(refresh: Boolean) {
        state.update { it.copy(loading = true, refreshing = refresh, error = null) }
        viewModelScope.launch {
            try {
                if (refresh) uids = members.search(filter.value)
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
    val filter by vm.filter.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && last >= total - 12) vm.more() }
    }
    Column(Modifier.fillMaxSize()) {
    Filters(filter, vm::apply)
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
}

private val pumpings = listOf("" to "All", "pump" to "Blower", "pumped" to "Blowee", "both" to "Both")
private val mobilities = listOf("both" to "Any", "recieve" to "Hosts", "move" to "Visits")

@Composable
private fun Filters(filter: MemberFilter, onApply: (MemberFilter) -> Unit) {
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    var ages by remember(filter) { mutableStateOf(filter.minAge.toFloat()..filter.maxAge.toFloat()) }
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                keyword, { keyword = it }, Modifier.weight(1f).heightIn(min = 48.dp),
                placeholder = { Text("Search members") }, singleLine = true, shape = MaterialTheme.shapes.large,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onApply(filter.copy(keyword = keyword.trim())) }),
                textStyle = MaterialTheme.typography.bodyMedium,
            )
            TextButton({ expanded = !expanded }) { Text(if (expanded) "Less" else "Filters") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(filter.onlineOnly, { onApply(filter.copy(onlineOnly = !filter.onlineOnly)) }, { Text("Online now") })
            if (expanded) {
                pumpings.forEach { (v, l) -> FilterChip(filter.pumping == v, { onApply(filter.copy(pumping = v)) }, { Text(l) }) }
                mobilities.forEach { (v, l) -> FilterChip(filter.mobility == v, { onApply(filter.copy(mobility = v)) }, { Text(l) }) }
            }
        }
        if (expanded) {
            Text("Age ${ages.start.toInt()}–${ages.endInclusive.toInt()}", style = MaterialTheme.typography.labelMedium)
            RangeSlider(
                ages, { ages = it }, valueRange = 18f..99f,
                onValueChangeFinished = { onApply(filter.copy(minAge = ages.start.toInt(), maxAge = ages.endInclusive.toInt())) },
            )
        }
    }
}
