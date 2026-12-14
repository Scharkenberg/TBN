package tbn.design

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tbn.core.Member
import tbn.core.friendly

/** Runs [block] on the main thread; a failure (not a cancellation) lands in [error], which is cleared first. */
fun ViewModel.guarded(error: MutableStateFlow<String?>, block: suspend CoroutineScope.() -> Unit): Job = viewModelScope.launch {
    error.value = null
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        error.value = e.friendly()
    }
}

/**
 * A uid list fetched once, cards in batches. The cursor is the number of uids requested, so short pages cannot repeat a uid;
 * one job at a time, a refresh cancels a running page, and no page is loaded while an error shows.
 */
class Pager<T>(
    private val scope: CoroutineScope,
    private val batch: Int,
    private val key: (T) -> String,
    private val ids: suspend () -> List<String>,
    private val cards: suspend (List<String>) -> List<T>,
) {
    /** null until the first page arrives. */
    val items = MutableStateFlow<List<T>?>(null)
    val loading = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    private var uids = emptyList<String>()
    private var next = 0
    private var job: Job? = null

    val end get() = uids.isNotEmpty() && next >= uids.size

    fun refresh() {
        job?.cancel()
        job = scope.launch { load(reset = true) }
    }

    fun more() {
        if (job?.isActive == true || error.value != null || uids.isEmpty() || next >= uids.size) return
        job = scope.launch { load(reset = false) }
    }

    fun retry() {
        error.value = null
        if (uids.isEmpty()) refresh() else more()
    }

    fun remove(item: T) {
        items.update { list -> list?.filter { key(it) != key(item) } }
    }

    private suspend fun load(reset: Boolean) {
        loading.value = true
        error.value = null
        try {
            if (reset) {
                uids = ids()
                next = 0
            }
            val slice = uids.subList(next, minOf(next + batch, uids.size))
            val page = if (slice.isEmpty()) emptyList() else cards(slice)
            next += slice.size
            items.update { old -> ((if (reset) emptyList() else old.orEmpty()) + page).distinctBy(key) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error.value = e.friendly()
        } finally {
            loading.value = false
        }
    }
}

/** Calls [action] when the last visible item is within [n] of the end. */
@Composable
fun OnNearEnd(state: LazyGridState, n: Int, action: () -> Unit) {
    val current = rememberUpdatedState(action)
    LaunchedEffect(state) {
        snapshotFlow { state.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: -1) to it.totalItemsCount } }
            .collect { (last, total) -> if (total > 0 && last >= total - n) current.value() }
    }
}

@Composable
fun OnNearEnd(state: LazyListState, n: Int, action: () -> Unit) {
    val current = rememberUpdatedState(action)
    LaunchedEffect(state) {
        snapshotFlow { state.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: -1) to it.totalItemsCount } }
            .collect { (last, total) -> if (total > 0 && last >= total - n) current.value() }
    }
}

fun Member.description() = listOf(name, age, city, presence.label().lowercase()).filter { it.isNotEmpty() }.joinToString(", ")