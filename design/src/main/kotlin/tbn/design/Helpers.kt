package tbn.design

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tbn.core.friendly
import tbn.core.Member

/** The one failure handler: a cancellation goes on, any other failure becomes its user message. */
suspend fun attempt(onError: (String) -> Unit, block: suspend () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e.friendly())
    }
}

/** Runs [block] on the main thread; a failure (not a cancellation) lands in [error], which is cleared first. */
fun ViewModel.guarded(error: MutableStateFlow<String?>, block: suspend CoroutineScope.() -> Unit): Job = viewModelScope.launch {
    error.value = null
    attempt({ error.value = it }) { block() }
}

/**
 * A uid list fetched once, cards in batches (a batch the filter empties is skipped). The cursor is the number of uids requested, so short pages cannot repeat a uid;
 * one job at a time, a refresh cancels a running page, and no page is loaded while an error shows.
 */
class Pager<T>(
    private val scope: CoroutineScope,
    private val batch: Int,
    private val key: (T) -> String,
    private val ids: suspend () -> List<String>,
    private val cards: suspend (List<String>) -> List<T>,
    /** Runs before each further page: lets a running reorder of the rest finish first. */
    private val beforeMore: suspend () -> Unit = {},
) {
    /** null until the first page arrives. */
    val items = MutableStateFlow<List<T>?>(null)
    val loading = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    /** Counts finished fresh loads: a list that replaces the shown one starts at its top. */
    val resets = MutableStateFlow(0)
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

    /** Reorders the ids not loaded yet: what is shown never moves. */
    fun reorderPending(order: (List<String>) -> List<String>) {
        if (next < uids.size) uids = uids.take(next) + order(uids.drop(next))
    }

    fun remove(item: T) {
        items.update { list -> list?.filter { key(it) != key(item) } }
    }

    private suspend fun load(reset: Boolean) {
        loading.value = true
        error.value = null
        try {
            attempt({ error.value = it }) {
                if (reset) {
                    uids = ids()
                    next = 0
                } else beforeMore()
                // A batch the caller's filter empties (Active, Online: all offline) is skipped, not taken as the end: the
                // ranking mixes them, so members to show can follow. It goes on until it has some or the list ends: an
                // empty load would leave nothing to scroll that asks for more.
                var page = emptyList<T>()
                while (next < uids.size && page.isEmpty()) {
                    val slice = uids.subList(next, minOf(next + batch, uids.size))
                    page = cards(slice)
                    next += slice.size
                }
                items.update { old -> ((if (reset) emptyList() else old.orEmpty()) + page).distinctBy(key) }
                if (reset) resets.value++
            }
        } finally {
            loading.value = false
        }
    }
}

/** Calls [action] when the last visible item is within [n] of the end. */
@Composable
private fun OnNearEnd(key: Any, last: () -> Int, total: () -> Int, n: Int, action: () -> Unit) {
    val current = rememberUpdatedState(action)
    LaunchedEffect(key) {
        // A Boolean per layout pass, acted on only when it turns true: no pair per frame, no repeated calls.
        snapshotFlow { total() > 0 && last() >= total() - n }.distinctUntilChanged().collect { if (it) current.value() }
    }
}

@Composable
fun OnNearEnd(state: LazyGridState, n: Int, action: () -> Unit) =
    OnNearEnd(state, { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }, { state.layoutInfo.totalItemsCount }, n, action)

@Composable
fun OnNearEnd(state: LazyListState, n: Int, action: () -> Unit) =
    OnNearEnd(state, { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }, { state.layoutInfo.totalItemsCount }, n, action)

/** The one way to ask for a runtime permission: runs [onGranted] at once when held, after the prompt when granted. */
@Composable
fun rememberPermission(permission: String, onDenied: () -> Unit): (onGranted: () -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<() -> Unit>(1) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pending[0]?.invoke() else onDenied()
        pending[0] = null
    }
    // One instance for the screen's life: a new lambda per call recomposed everything it was passed to.
    return remember(permission) {
        { onGranted ->
            if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) onGranted()
            else {
                pending[0] = onGranted
                ask.launch(permission)
            }
        }
    }
}
fun Member.description() = listOf(name, age, city, presence.label().lowercase()).filter { it.isNotEmpty() }.joinToString(", ")

/** Counts taps on the shown tab's own button; each tab gets its own count. */
val LocalTabReselect = compositionLocalOf { 0 }

/** Runs [action] when the user taps the button of the tab already shown: the tab returns to its first view. */
@Composable
fun OnTabReselect(action: suspend () -> Unit) {
    val count = LocalTabReselect.current
    val current by rememberUpdatedState(action)
    var seen by remember { mutableIntStateOf(count) }
    LaunchedEffect(count) {
        if (count != seen) {
            seen = count
            current()
        }
    }
}
/**
 * Runs [action] when discreet mode changes while this is shown (not on first show): the site serves censored or plain
 * picture files depending on it, so what a screen holds must be fetched again.
 */
@Composable
fun OnDiscreetChange(action: suspend () -> Unit) {
    val on = LocalUiPrefs.current.discreet.on
    val current by rememberUpdatedState(action)
    var seen by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on != seen) {
            seen = on
            current()
        }
    }
}
/**
 * A fresh list replacing the shown one (the cached members at start, a pull to refresh) starts at its top; a keyed list
 * would otherwise stay on the item it showed, a few rows down the new list. Coming back to the screen does not scroll.
 */
@Composable
fun ScrollTopOnReset(pager: Pager<*>, scroll: suspend () -> Unit) {
    val resets by pager.resets.collectAsState()
    val current by rememberUpdatedState(scroll)
    var seen by remember { mutableIntStateOf(resets) }
    LaunchedEffect(resets) {
        if (resets != seen) {
            seen = resets
            current()
        }
    }
}

/**
 * The one way to run a user's action: [busy] while it runs, the error cleared first and set on failure, [rollback] on
 * failure (a change shown before it was saved goes back), and with [single] a second start while busy is dropped.
 * Screens keep the state themselves ([rememberTask]); view models hand in their flows ([ViewModel.task]).
 */
class Task(
    private val scope: CoroutineScope,
    private val single: Boolean,
    private val setBusy: (Boolean) -> Unit,
    private val setError: (String?) -> Unit,
) {
    private var running = 0

    fun run(rollback: () -> Unit = {}, block: suspend () -> Unit): Job? {
        if (single && running > 0) return null
        running++
        setBusy(true)
        setError(null)
        return scope.launch {
            try {
                attempt({
                    rollback()
                    setError(it)
                }) { block() }
            } finally {
                if (--running == 0) setBusy(false)
            }
        }
    }
}

/** A screen's [Task], with its [busy] and [error] as state. */
class ScreenTask(scope: CoroutineScope, single: Boolean) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    val task = Task(scope, single, { busy = it }, { error = it })
    fun run(rollback: () -> Unit = {}, block: suspend () -> Unit) = task.run(rollback, block)
}

@Composable
fun rememberTask(single: Boolean = false): ScreenTask {
    val scope = rememberCoroutineScope()
    return remember { ScreenTask(scope, single) }
}

/** A view model's [Task] over its own flows. */
fun ViewModel.task(error: MutableStateFlow<String?>, busy: MutableStateFlow<Boolean>, single: Boolean = true) =
    Task(viewModelScope, single, { busy.value = it }, { error.value = it })

/** A menu item's action: the menu closes first ([close]), then [action] runs. */
fun closing(close: () -> Unit, action: () -> Unit): () -> Unit = {
    close()
    action()
}
