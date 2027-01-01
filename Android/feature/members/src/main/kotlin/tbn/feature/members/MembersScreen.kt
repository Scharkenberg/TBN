package tbn.feature.members

import kotlinx.coroutines.async
import tbn.feature.shared.DetailsOverlay
import tbn.feature.shared.MemberDetails
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tbn.core.distanceLabel
import tbn.core.favoriteChanged
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.memberFilterOf
import tbn.core.MemberMode
import tbn.core.Members
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.stored
import tbn.design.*

/**
 * [stored] keeps the filter (not the keyword) over restarts; the map follows the same filter. [moves] counts changes of the own position, by the
 * device or set on the map. [locate] sends a fresh one.
 */
class MembersViewModel(
    private val members: Members, private val stored: UiPrefs.Line, private val distanceSource: suspend (Boolean, Collection<String>, Boolean) -> Map<String, Double>,
    moves: StateFlow<Int>, private val locate: suspend () -> Unit,
) : ViewModel() {
    /** Distances in km by uid; empty until known. */
    val distances = MutableStateFlow<Map<String, Double>>(emptyMap())
    /** Set by a pull to refresh: the positions are fetched again with the list. */
    private var freshPositions = false
    /** [distances] are from the place the user left. */
    private var displaced = false
    /** When the status of those shown was last read. */
    private var presenceAt = 0L
    val filter = MutableStateFlow(memberFilterOf(stored.value))

    /** Nearest first, then the members without a position in the site's order, group by group: the own card and the boosted lead. New keeps its order. */
    private suspend fun ranked(f: MemberFilter): List<String> {
        presenceAt = System.currentTimeMillis()
        rest?.cancel()
        val groups = members.search(f)
        val all = groups.flatten()
        val refresh = freshPositions.also { freshPositions = false }
        var far = if (displaced) emptyMap() else distances.value
        // The near rings first, waited for at most 1.5 s but never cut short: the rest of the map goes on from them, and re-sorts
        // only the pages not loaded yet. After a pull or a move they are waited for in full: the first page would stay in the old place's order.
        val near = viewModelScope.async { distanceSource(refresh, all, true) }.also { this.near = it }
        attempt({}) {
            (if (refresh || displaced) near.await() else withTimeoutOrNull(1_500) { near.await() })?.let {
                far = it
                displaced = false
            }
        }
        distances.value = far
        if (f.mode == MemberMode.New) return all
        val group = HashMap<String, Int>().apply { groups.forEachIndexed { i, g -> g.forEach { put(it, i) } } }
        fun order(ids: List<String>, d: Map<String, Double>) = ids.sortedWith(compareBy({ group[it] ?: 0 }, { d[it] ?: Double.MAX_VALUE }))
        rest = viewModelScope.launch {
            attempt({}) {
                val full = distanceSource(false, all, false)
                distances.value = full
                if (filter.value == f) pager.reorderPending { order(it, full) }
            }
        }
        return order(all, far)
    }

    private var near: Job? = null
    private var rest: Job? = null

    /** Out of sight (tab left, app in the background): the far rings wait for the next search. */
    fun pause() {
        rest?.cancel()
    }

    // Online means online now; Active adds members active earlier today. Cards decide, as the site's lists can lag.
    val pager = Pager(viewModelScope, 40, Member::uid, { ranked(filter.value) }, { uids ->
        members.cards(uids).let { c ->
            when (filter.value.mode) {
                MemberMode.Online -> c.filter { it.presence == Presence.Online }
                MemberMode.Active -> c.filter { it.presence != Presence.Offline }
                else -> c
            }
        }
    }, beforeMore = { rest?.join() })
    val photos = MutableStateFlow<Map<String, List<Photo>>>(emptyMap())

    init {
        viewModelScope.launch {
            // The last first page of this very search shows at once; the fresh one replaces it in place.
            val cached = members.cached(filter.value)
            if (cached.isNotEmpty()) pager.items.compareAndSet(null, cached)
        }
        pager.refresh()
    }

    /** A pull to refresh: a fresh device fix sent, then the list and the positions fetched again. A move found by it searches in its place. */
    fun pull() {
        freshPositions = true
        pager.refresh(locate)
    }

    fun apply(f: MemberFilter) {
        if (f == filter.value) return
        filter.value = f
        stored.set(f.stored())
        // The shown grid stays (or this search's last first page, when kept) until the new one moves in.
        viewModelScope.launch {
            val kept = members.cached(f)
            if (kept.isNotEmpty() && filter.value == f && pager.loading.value) pager.items.value = kept
        }
        pager.refresh()
    }

    /** What changes by the hour, from [f]; the pictures and the rest stay as shown. */
    private fun Member.now(f: Member) = copy(presence = f.presence, seen = f.seen, availableNow = f.availableNow, rank = f.rank)

    /** How long until the status of those shown is due again, 2 min after the last time: none left when it aged unseen. */
    fun presenceDue() = presenceAt + pace(120_000) - System.currentTimeMillis()

    /** Presence and last seen of the 40 members around [first], the first one on screen, merged in place: nothing moves. */
    suspend fun refreshPresence(first: Int) {
        presenceAt = System.currentTimeMillis()
        val shown = pager.items.value?.drop((first - 8).coerceAtLeast(0))?.take(40) ?: return
        if (pager.loading.value || shown.isEmpty()) return
        val fresh = HashMap<String, Member>()
        attempt({}) { members.cards(shown.map { it.uid }, keep = false).forEach { fresh[it.uid] = it } }
        if (fresh.isEmpty()) return
        pager.items.value = pager.items.value?.map { m ->
            fresh[m.uid]?.let { m.now(it) } ?: m
        }
    }

    init {
        // Here, not in a screen: another tab or a page in front, the list is right when it shows again. What still learns distances from the old place stops.
        viewModelScope.launch {
            moves.drop(1).collect {
                displaced = true
                near?.cancel()
                pager.refresh()
            }
        }
        viewModelScope.launch {
            unblurred.collect {
                photos.value = emptyMap()
                pager.refresh()
            }
        }
        // A favorite toggled anywhere (the card, a menu, a profile, a chat): the tile shows it at once.
        viewModelScope.launch { favoriteChanged.collect { (uid, on) -> pager.items.value = pager.items.value?.map { if (it.uid == uid) it.copy(favorite = on) else it } } }
    }

    /** The open card's member as the site has it now; the list keeps the copy. */
    suspend fun refreshMember(uid: String) {
        val f = members.card(uid)
        pager.items.value = pager.items.value?.map { m ->
            if (m.uid == uid) m.now(f).copy(favorite = f.favorite) else m
        }
    }

    fun loadPhotos(uid: String) {
        if (uid in photos.value) return
        photos.update { it + (uid to emptyList()) }
        viewModelScope.launch {
            attempt({ photos.update { it - uid } }) {
                val list = members.photos(uid)
                photos.update { it + (uid to list) }
            }
        }
    }
}

/** [visits] counts unseen visits; [onVisits] opens their list. Videos among a member's photos preview through [videoUrl]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(
    vm: MembersViewModel,
    videoUrl: suspend (Photo) -> String,
    mediaSources: (Boolean) -> MediaSource.Factory,
    onMessage: (String) -> Unit,
    toggleFavorite: suspend (String) -> Boolean,
    /** A member's long-press menu: (member, open, dismiss, favorite changed, blocked). */
    memberMenu: @Composable (Member, Boolean, () -> Unit, () -> Unit) -> Unit,
    visits: () -> Int,
    onVisits: () -> Unit,
) {
    val far by vm.distances.collectAsStateWithLifecycle()
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val refreshing by vm.pager.refreshing.collectAsStateWithLifecycle()
    val error by vm.pager.error.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val prefs = LocalUiPrefs.current
    val asList = prefs.membersAsList.on
    // The opened member and where its tile or row sat when tapped; the details card grows out of that spot.
    var opened by remember { mutableStateOf<Pair<Member, Rect>?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    OnTabReselect {
        opened = null
        grid.animateScrollToItem(0)
    }
    val focus = LocalFocusManager.current
    val apply = vm::apply
    // A new search, from here or elsewhere (a hashtag, Favorites in Settings), closes the card; the pager's reset scrolls up.
    OnChange(filter) { opened = null }
    // Scrolling closes the card: it belongs to a spot on screen.
    LaunchedEffect(grid.isScrollInProgress) { if (grid.isScrollInProgress) opened = null }
    OnNearEnd(grid, 12, vm.pager)
    // While the list is on screen (tab shown, app in front): status every two minutes, in place, and at once when shown again later than that.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                while (true) {
                    delay(vm.presenceDue())
                    vm.refreshPresence(grid.firstVisibleItemIndex)
                }
            } finally {
                vm.pause()
            }
        }
    }
    ScrollTopOnReset(vm.pager) { grid.scrollToItem(0) }
    OnDiscreetChange { opened = null }
    val open = LocalOpenProfile.current
    Column(Modifier.fillMaxSize()) {
        MemberHeader(filter, apply, visits, onVisits) { sheet = true }
        val l = items
        val e = error
        RefreshError(vm.pager, e)
        // One spinner: the pull indicator over a list, the page spinner when there is none.
        // The indicator also shows while a new search loads over the shown grid.
        PullToRefreshBox(refreshing && l != null, vm::pull, Modifier.fillMaxSize()) {
            when {
                l == null && e != null -> ErrorState(e, vm.pager::retry, Modifier.align(Alignment.Center))
                l == null -> LoadingState()
                l.isEmpty() -> EmptyState(if (filter.mode == MemberMode.Favorites) "No favorites" else "No members", Modifier.align(Alignment.Center), if (filter.mode == MemberMode.Favorites) Icons.Rounded.FavoriteBorder else Icons.Rounded.PersonSearch)
                else -> LazyVerticalGrid(
                    if (asList) GridCells.Adaptive(Grid.person) else GridCells.Adaptive(Grid.member),
                    state = grid,
                    contentPadding = if (asList) PaddingValues(bottom = LocalBottomInset.current)
                    else PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = Space.xs + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(if (asList) 0.dp else Space.xs),
                    verticalArrangement = Arrangement.spacedBy(if (asList) 0.dp else Space.xs),
                ) {
                    items(l, key = { it.uid }, contentType = { 0 }) { m ->
                        val toggle = { at: Rect ->
                            opened = if (opened?.first?.uid == m.uid) null else (m to at).also { vm.loadPhotos(m.uid) }
                        }
                        // Derived: a card opening or closing redraws its own tile, not all of them.
                        val isOpen by remember(m.uid) { derivedStateOf { opened?.first?.uid == m.uid } }
                        // Long press: the profile page's actions in a menu at the tile, without opening the profile.
                        val long = {
                            menuFor = m.uid
                            menuOpen = true
                        }
                        Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) {
                            if (asList) MemberRow(m, far[m.uid]?.let(::distanceLabel), isOpen, long, toggle) else MemberTile(m, far[m.uid]?.let(::distanceLabel), isOpen, long, toggle)
                            // Composed only for the last pressed member (its dialogs outlive the menu).
                            if (menuFor == m.uid) memberMenu(m, menuOpen, { menuOpen = false }) { vm.pager.remove(m) }
                        }
                    }
                    pageError(vm.pager, e)
                }
            }
            // Over the grid, which never moves: the card morphs out of the tapped tile and back into it.
            BoxWithConstraints(Modifier.matchParentSize()) {
                // The card's photos are the size of a grid tile, worked out as the adaptive grid does, in either view.
                val thumb = gridTile(maxWidth)
                DetailsOverlay(opened, { opened = null }) { shownAt ->
                    // The card follows the list's latest copy of the member: status refreshes reach it too.
                    val m = items?.firstOrNull { it.uid == shownAt.uid } ?: shownAt
                    MemberDetails(
                        m, far[m.uid]?.let(::distanceLabel), photos[m.uid].orEmpty(), thumb, videoUrl, mediaSources(true),
                        // Every action closes the card first: left open under a profile or another tab, it would take the next back.
                        { opened = null; open?.invoke(m.uid) }, { word -> opened = null; apply(filter.copy(keyword = word)) }, { opened = null; onMessage(m.uid) },
                        toggleFavorite, { vm.refreshMember(m.uid) },
                    )
                }
            }
        }
    }
    if (sheet) MemberFilterSheet(filter, {
        apply(it)
        sheet = false
        focus.clearFocus()
    }, showLayout = true) {
        sheet = false
        focus.clearFocus()
    }
}

/** One spoken line for a tile or row, with its two actions kept (clearing the semantics drops the click's own). */
private fun Modifier.memberSemantics(m: Member, open: Boolean, onOpen: () -> Unit, onMore: () -> Unit) = clearAndSetSemantics {
    contentDescription = m.description()
    stateDescription = if (open) "expanded" else "collapsed"
    onClick("Open") { onOpen(); true }
    customActions = listOf(CustomAccessibilityAction("More") { onMore(); true })
}

@Composable
private fun MemberTile(m: Member, distance: String?, open: Boolean, onLongPress: () -> Unit, onClick: (Rect) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val scrim = p.media
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier
            .onPlaced { at[0] = it }
            .aspectRatio(1f)
            .pressScale(interaction)
            .clip(CardShape)
            .background(p.surface3)
            // The opened tile stays put and is marked while its card is up, as a row is.
            .chosen(open, CardShape)
            .combinedClickable(interaction, ripple(), onLongClickLabel = "More", onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
            }) { at[0]?.let { onClick(it.boundsInRoot()) } }
            .memberSemantics(m, open, { at[0]?.let { onClick(it.boundsInRoot()) } }, onLongPress),
    ) {
        AsyncImage(
            peopleImage(m.avatar), null,
            // The name scrim is drawn over the image in the same node, built once per size.
            Modifier.fillMaxSize().drawWithCache {
                val h = 56.dp.toPx()
                val brush = Brush.verticalGradient(listOf(Color.Transparent, scrim.copy(alpha = 0.75f)), startY = size.height - h, endY = size.height)
                onDrawWithContent {
                    drawContent()
                    drawRect(brush, topLeft = Offset(0f, size.height - h))
                }
            },
            contentScale = ContentScale.Crop,
        )
        Row(Modifier.align(Alignment.BottomStart).padding(horizontal = Space.sm, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (m.presence != Presence.Offline) {
                // A white rim makes the dot a badge on any photo.
                PresenceBadge(m.presence, size = DotSize.sm, ring = p.onMedia)
                Spacer(Modifier.width(Space.xs))
            }
            Text(m.name, Modifier.weight(1f, false), style = MaterialTheme.typography.labelLarge, color = p.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(Space.xs))
            Text(m.age, style = MaterialTheme.typography.labelMedium, color = p.onMedia.copy(alpha = 0.75f))
            NowNew(m, Modifier.padding(start = Space.xs))
            UnreadMark(chatHints().unread[m.uid] ?: 0, Modifier.padding(start = Space.xs), onMedia = true)
        }
        // One line along the top: the distance on the left, the marks on the right. Crowded, the distance gives way.
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(Space.xs), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) { if (distance != null) MediaChip(distance, Modifier.weight(1f, false)) }
            Marks(m)
        }
    }
}

@Composable
private fun MemberRow(m: Member, distance: String?, open: Boolean, onLongPress: () -> Unit, onClick: (Rect) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val p = LocalPalette.current
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Column {
        PersonLines(
            m.avatar, m.presence,
            Modifier
                .onPlaced { at[0] = it }
                .chosen(open, RectangleShape)
                .combinedClickable(onLongClickLabel = "More", onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                }) { at[0]?.let { onClick(it.boundsInRoot()) } }
                .memberSemantics(m, open, { at[0]?.let { onClick(it.boundsInRoot()) } }, onLongPress),
            top = {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NameAge(m.name, m.age, Modifier.weight(1f, false))
                    // Now/New and the marks as on the tile and the card.
                    NowNew(m, Modifier.padding(start = Space.xs))
                    Marks(m, Modifier.padding(start = Space.xs))
                }
                Text(
                    seenLabel(m, short = true), Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelMedium,
                    color = if (m.presence == Presence.Online) p.online else p.textSecondary, maxLines = 1,
                )
            },
            // Everything else on one line; the bio is the card's.
            bottom = {
                Text(
                    listOfNotNull(distance, m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                UnreadMark(chatHints().unread[m.uid] ?: 0, Modifier.padding(start = Space.sm))
            },
        )
    }
}

private val lookingFor = listOf("pump" to "Blower", "pumped" to "Blowee", "both" to "Blower / Blowee")
private val mobilities = listOf("move" to "Visits", "recieve" to "Hosts")

/** [showLayout] adds the grid/list switch, which only the Members screen has. */
@Composable
fun MemberFilterSheet(filter: MemberFilter, onApply: (MemberFilter) -> Unit, showLayout: Boolean = false, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    var f by remember { mutableStateOf(filter) }
    var ages by remember { mutableStateOf(filter.minAge.toFloat()..filter.maxAge.toFloat()) }
    TbnSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = Space.lg, end = Space.lg, bottom = Space.md)) {
            Row(Modifier.fillMaxWidth().padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TbnTextButton({
                    f = MemberFilter(keyword = filter.keyword, mode = filter.mode, favoritesOf = filter.favoritesOf)
                    ages = 18f..99f
                }, color = p.accentInk) { Text("Reset") }
                IconAction(Icons.Rounded.Check, "Apply", {
                    onApply(f.copy(city = f.city.trim(), username = f.username.trim(), minAge = ages.start.toInt(), maxAge = ages.endInclusive.toInt()))
                }, tint = p.accentInk)
            }
            // Whom, and what they like: under each other, or in two columns on a wide screen.
            val whom: @Composable () -> Unit = {
                if (isWide()) SectionHeader("Place and name")
                Group {
                    CompactField(f.city, { f = f.copy(city = it) }, "Nearby", Modifier.fillMaxWidth(), label = "City", boxed = false)
                    Divider()
                    CompactField(f.username, { f = f.copy(username = it) }, "Anyone", Modifier.fillMaxWidth(), label = "Username", boxed = false)
                }
                SectionHeader("Age ${ages.start.toInt()}–${ages.endInclusive.toInt()}${if (ages.endInclusive >= 99f) "+" else ""}")
                Group { TbnSlider(listOf(ages.start, ages.endInclusive), { ages = it[0]..it[1] }, 18f..99f, Modifier.padding(horizontal = Space.md)) }
                if (showLayout) {
                    SectionHeader("Layout")
                    val prefs = LocalUiPrefs.current
                    Group { ToggleRow("Show as list", prefs.membersAsList.on, prefs.membersAsList::set) }
                }
            }
            val likes: @Composable () -> Unit = {
                SectionHeader("Looking for")
                // Empty means all: every row checked.
                MultiChoiceList(lookingFor, f.pumping.ifEmpty { lookingFor.map { it.first }.toSet() }, { v ->
                    f = f.copy(pumping = toggle(f.pumping, v, lookingFor.map { it.first }))
                })
                SectionHeader("Mobility")
                MultiChoiceList(mobilities, f.mobility.ifEmpty { mobilities.map { it.first }.toSet() }, { v ->
                    f = f.copy(mobility = toggle(f.mobility, v, mobilities.map { it.first }))
                })
            }
            if (isWide()) Row(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
                Column(Modifier.weight(1f)) { whom() }
                Column(Modifier.weight(1f)) { likes() }
            } else {
                whom()
                likes()
            }
        }
    }
}

/** Empty means all; unchecking from all leaves the others; checking the last one returns to all. */
private fun toggle(set: Set<String>, v: String, all: List<String>): Set<String> {
    val current = set.ifEmpty { all.toSet() }
    val next = if (v in current) current - v else current + v
    return if (next.isEmpty() || next.size == all.size) emptySet() else next
}

