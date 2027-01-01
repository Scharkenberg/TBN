package tbn.design

import kotlinx.coroutines.currentCoroutineContext
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import android.util.Log
import java.io.IOException
import tbn.core.SessionExpired
import tbn.core.SiteError
import tbn.core.friendly
import tbn.core.Member

/** The one failure handler: a cancellation goes on, any other failure becomes its user message. */
suspend fun attempt(onError: (String) -> Unit, block: suspend () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A fault of the app's own: where it was, never its message (a parser's quotes the site's answer).
        if (e !is IOException && e !is SiteError && e !is SessionExpired) Log.w("TBN", e.stackTrace.take(12).joinToString("\n", e.javaClass.name + "\n"))
        onError(e.friendly())
    }
}

/** A [Task] without a busy flag: the error cleared first, a failure set in [error]. */
fun ViewModel.guarded(error: MutableStateFlow<String?>, block: suspend CoroutineScope.() -> Unit): Job =
    Task(viewModelScope, false, {}, { error.value = it }).run { coroutineScope(block) }!!

/**
 * A uid list fetched once, cards in batches; the cursor counts uids requested, so a short page cannot repeat one.
 * One job at a time; a refresh cancels a running page.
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
    /** [loading] a fresh list, not a further page: what pull-to-refresh shows. */
    val refreshing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    /** What [error] is about: the fresh list (else a further page). */
    var refreshFailed = false
        private set
    /** Counts finished fresh loads: a list that replaces the shown one starts at its top. */
    val resets = MutableStateFlow(0)
    private var uids = emptyList<String>()
    private var next = 0
    private var job: Job? = null

    val end get() = uids.isNotEmpty() && next >= uids.size

    /** [first] runs before the list is asked for, under the same spinner; a newer refresh takes its place. */
    fun refresh(first: suspend () -> Unit = {}) {
        job?.cancel()
        job = scope.launch { load(reset = true, first) }
    }

    fun more() {
        if (job?.isActive == true || error.value != null || uids.isEmpty() || next >= uids.size) return
        job = scope.launch { load(reset = false) }
    }

    fun retry() {
        error.value = null
        if (refreshFailed || uids.isEmpty()) refresh() else more()
    }

    /** Reorders the ids not loaded yet: what is shown never moves. */
    fun reorderPending(order: (List<String>) -> List<String>) {
        if (next < uids.size) uids = uids.take(next) + order(uids.drop(next))
    }

    fun remove(item: T) {
        items.update { list -> list?.filter { key(it) != key(item) } }
    }

    private suspend fun load(reset: Boolean, first: suspend () -> Unit = {}) {
        loading.value = true
        refreshing.value = reset
        error.value = null
        try {
            attempt({
                refreshFailed = reset
                error.value = it
            }) {
                if (reset) {
                    first()
                    uids = ids()
                    next = 0
                } else beforeMore()
                // Batches the filter empties are skipped; three in a row end the list.
                var page = emptyList<T>()
                var empty = 0
                while (next < uids.size && page.isEmpty()) {
                    val slice = uids.subList(next, minOf(next + batch, uids.size))
                    page = cards(slice)
                    next += slice.size
                    if (page.isEmpty() && ++empty == 3) next = uids.size
                }
                items.update { old -> ((if (reset) emptyList() else old.orEmpty()) + page).distinctBy(key) }
                if (reset) resets.value++
            }
        } finally {
            // Not when cut off by a newer load, which has these set.
            if (currentCoroutineContext()[Job] === job) {
                loading.value = false
                refreshing.value = false
            }
        }
    }
}

/** A failed further page, as the last item of [pager]'s grid. */
fun LazyGridScope.pageError(pager: Pager<*>, error: String?) {
    if (error != null && !pager.refreshFailed) item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(error, pager::retry) }
}

/** A failed refresh over the list it leaves standing, under the header; a tap, or the connection's return, tries again. */
@Composable
fun RefreshError(pager: Pager<*>, error: String?) {
    // Watched here: a kept list may arrive after the error, which alone would not draw this again.
    val listed = pager.items.collectAsState().value != null
    val shown = error.takeIf { pager.refreshFailed && listed }
    Notice(shown, error = true, onDone = pager::retry)
    if (shown != null) OnBackOnline(pager::retry)
}

/** Calls [action] when the last visible item is within [n] of the end. */
@Composable
private fun OnNearEnd(key: Any, last: () -> Int, total: () -> Int, n: Int, action: () -> Unit) {
    val current = rememberUpdatedState(action)
    LaunchedEffect(key) {
        // Once on nearing the end, and again for each page that leaves the end in sight (a tablet shows more than one).
        snapshotFlow { total().takeIf { it > 0 && last() >= it - n } }.distinctUntilChanged().collect { if (it != null) current.value() }
    }
}

/** [pager]'s next page near the end of its grid; asked again as each load ends, for a saved list gives way to one of the same length. */
@Composable
fun OnNearEnd(state: LazyGridState, n: Int, pager: Pager<*>) =
    OnNearEnd(pager.loading.collectAsState().value, { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }, { state.layoutInfo.totalItemsCount }, n, pager::more)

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

fun Member.description() = listOf(name, age, if (rank > 0) rankLabel(rank).lowercase() else "", city, if (availableNow) "available now" else "", presence.label().lowercase()).filter { it.isNotEmpty() }.joinToString(", ")

/** Counts taps on the shown tab's own button; each tab gets its own count. */
val LocalTabReselect = compositionLocalOf { 0 }

/** Runs [action] when [value] changes while this is shown, not on first show. */
@Composable
fun <T> OnChange(value: T, action: suspend () -> Unit) {
    val current by rememberUpdatedState(action)
    var seen by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != seen) {
            seen = value
            current()
        }
    }
}

/** Android's battery saver is on and the phone not charging. */
val batterySaver = MutableStateFlow(false)

/** Between refreshes that only keep statuses and places up to date: three times as long under the battery saver. */
fun pace(ms: Long) = if (batterySaver.value) ms * 3 else ms

/** Runs [action] when this shows again (uncovered, or the app back in front) 2 min or more after it was last read: what it shows may have moved on. */
@Composable
fun OnShownAgain(action: () -> Unit) {
    val current by rememberUpdatedState(action)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        var read = SystemClock.elapsedRealtime()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (SystemClock.elapsedRealtime() - read >= 120_000) {
                read = SystemClock.elapsedRealtime()
                current()
            }
        }
    }
}

/** The tab's own button tapped again: the tab returns to its first view. */
@Composable
fun OnTabReselect(action: suspend () -> Unit) = OnChange(LocalTabReselect.current, action)

/** Discreet mode switched while this is composed; a view model that outlives its screen listens to [unblurred] instead. */
@Composable
fun OnDiscreetChange(action: suspend () -> Unit) = OnChange(LocalUiPrefs.current.discreet.on, action)

/** A fresh list replacing the shown one starts at its top; returning to the screen does not scroll. */
@Composable
fun ScrollTopOnReset(pager: Pager<*>, scroll: suspend () -> Unit) = OnChange(pager.resets.collectAsState().value, scroll)

/** Runs a user's action: busy while running, error cleared then set on failure, [rollback] on failure; [single] drops a second start. */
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
