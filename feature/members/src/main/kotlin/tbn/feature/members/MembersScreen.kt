package tbn.feature.members

import android.content.res.Configuration
import androidx.compose.foundation.*
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tbn.core.distanceLabel
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.memberFilterOf
import tbn.core.MemberMode
import tbn.core.Members
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.stored
import tbn.design.*

/** [stored] keeps the filter (not the keyword) over restarts; the map follows the same filter. */
class MembersViewModel(private val members: Members, private val stored: UiPrefs.Text, private val distanceSource: suspend (Boolean, Collection<String>, Boolean) -> Map<String, Double>) : ViewModel() {
    /** Distances in km by uid; empty until known. */
    val distances = MutableStateFlow<Map<String, Double>>(emptyMap())
    /** Set by a pull to refresh: the positions are fetched again with the list. */
    private var freshPositions = false
    val filter = MutableStateFlow(memberFilterOf(stored.value))

    /**
     * One rule for every mode: nearest first, then the members without a known position in the site's order. Active keeps
     * its two groups (online now, then earlier today), each nearest first; New stays newest first. The positions come after
     * the search, which gives them the own location (cached for the session after the first time).
     */
    private suspend fun ranked(f: MemberFilter): List<String> {
        val groups = members.search(f)
        val all = groups.flatten()
        val refresh = freshPositions.also { freshPositions = false }
        var far = distances.value
        // The near rings first (quick); the first pages are exact within them. The rest of the map follows in the
        // background, and only the part of the list not loaded yet is sorted again: nothing shown moves.
        // At most 1.5 s for the first page (a cold start without saved positions); past that the site's order, which the
        // background placing re-sorts for the pages not shown yet.
        attempt({}) { withTimeoutOrNull(1_500) { distanceSource(refresh, all, true) }?.let { far = it } }
        distances.value = far
        if (f.mode == MemberMode.New) return all
        val group = HashMap<String, Int>().apply { groups.forEachIndexed { i, g -> g.forEach { put(it, i) } } }
        fun order(ids: List<String>, d: Map<String, Double>) = ids.sortedWith(compareBy({ group[it] ?: 0 }, { d[it] ?: Double.MAX_VALUE }))
        rest?.cancel()
        rest = viewModelScope.launch {
            attempt({}) {
                val full = distanceSource(false, all, false)
                distances.value = full
                if (filter.value == f) pager.reorderPending { order(it, full) }
            }
        }
        return order(all, far)
    }

    private var rest: Job? = null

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

    /** The own position changed: the list searched again from there (the distances follow the new centre). */
    fun relocate() {
        pager.refresh()
    }

    /** A pull to refresh: the list and the positions both fetched again. */
    fun pull() {
        freshPositions = true
        pager.refresh()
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
    /**
     * Presence and last seen of the members loaded (the first 120), from the site's cards, merged in place: nothing
     * moves, only dots and times change. Called every two minutes while the list is on screen.
     */
    suspend fun refreshPresence() {
        val shown = pager.items.value?.take(120) ?: return
        if (pager.loading.value || shown.isEmpty()) return
        val fresh = HashMap<String, Member>()
        attempt({}) { shown.map { it.uid }.chunked(40).forEach { c -> members.cards(c, keep = false).forEach { fresh[it.uid] = it } } }
        if (fresh.isEmpty()) return
        pager.items.value = pager.items.value?.map { m ->
            fresh[m.uid]?.let { f -> m.copy(presence = f.presence, lastSeen = f.lastSeen, lastSeenShort = f.lastSeenShort, seenAt = f.seenAt, availableNow = f.availableNow) } ?: m
        }
    }

    /** A favorite toggled from the card: the tile shows it at once. */
    fun setFavorite(uid: String, on: Boolean) {
        pager.items.value = pager.items.value?.map { if (it.uid == uid) it.copy(favorite = on) else it }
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

/**
 * [showFavorites] changes when another screen asks for the Favorites mode. [visits] counts unseen visits; [onVisits]
 * opens their list. Videos among a member's photos preview through [videoUrl] and [mediaSources].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(
    members: Members,
    distances: suspend (Boolean, Collection<String>, Boolean) -> Map<String, Double>,
    videoUrl: suspend (Photo) -> String,
    mediaSources: (Boolean) -> MediaSource.Factory,
    onMessage: (String) -> Unit,
    toggleFavorite: suspend (String) -> Boolean,
    /** A member's long-press menu: (member, open, dismiss, favorite changed, blocked). */
    memberMenu: @Composable (Member, Boolean, () -> Unit, (Boolean) -> Unit, () -> Unit) -> Unit,
    showFavorites: Int,
    visits: () -> Int,
    onVisits: () -> Unit,
) {
    val stored = LocalUiPrefs.current.memberFilter
    val vm = viewModel { MembersViewModel(members, stored, distances) }
    val far by vm.distances.collectAsStateWithLifecycle()
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val loading by vm.pager.loading.collectAsStateWithLifecycle()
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
    var pulled by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    OnTabReselect {
        opened = null
        grid.animateScrollToItem(0)
    }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    fun apply(f: MemberFilter) {
        vm.apply(f)
        opened = null
        scope.launch { grid.scrollToItem(0) }
    }
    var seenFavorites by rememberSaveable { mutableStateOf(showFavorites) }
    LaunchedEffect(showFavorites) {
        if (showFavorites != seenFavorites) {
            seenFavorites = showFavorites
            apply(vm.filter.value.copy(mode = MemberMode.Favorites))
        }
    }
    LaunchedEffect(loading) { if (!loading) pulled = false }
    // A new search starts at the top, also when it comes from elsewhere (a hashtag on a profile); coming back to the tab does not.
    var searched by rememberSaveable { mutableIntStateOf(filter.hashCode()) }
    LaunchedEffect(filter) {
        if (filter.hashCode() != searched) {
            searched = filter.hashCode()
            grid.scrollToItem(0)
        }
    }
    // Scrolling closes the card: it belongs to a spot on screen.
    LaunchedEffect(grid.isScrollInProgress) { if (grid.isScrollInProgress) opened = null }
    OnNearEnd(grid, 12, vm.pager::more)
    // While the list is on screen (tab shown, app in front): status every two minutes, in place.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(120_000)
                vm.refreshPresence()
            }
        }
    }
    ScrollTopOnReset(vm.pager) { grid.scrollToItem(0) }
    OnDiscreetChange {
        opened = null
        vm.pager.refresh()
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val open = LocalOpenProfile.current
    Column(Modifier.fillMaxSize()) {
        Header(filter, ::apply, visits, onVisits) { sheet = true }
        val l = items
        val e = error
        if (l != null && e != null) ErrorState(e, vm.pager::retry)
        // One spinner: the pull indicator over a list, the page spinner when there is none.
        // The indicator also shows while a new search loads over the shown grid.
        PullToRefreshBox(loading && l != null, {
            pulled = true
            vm.pull()
        }, Modifier.fillMaxSize()) {
            when {
                l == null && e != null -> ErrorState(e, vm.pager::retry, Modifier.align(Alignment.Center))
                l == null -> LoadingState()
                l.isEmpty() -> EmptyState(if (filter.mode == MemberMode.Favorites) "No favorites" else "No members", Modifier.align(Alignment.Center))
                else -> LazyVerticalGrid(
                    if (asList) GridCells.Adaptive(if (landscape) 300.dp else 340.dp) else GridCells.Adaptive(116.dp),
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
                        val isOpen = opened?.first?.uid == m.uid
                        // Long press: the profile page's actions in a menu at the tile, without opening the profile.
                val long = {
                    menuFor = m.uid
                    menuOpen = true
                }
                Box(Modifier.animateItem()) {
                    if (asList) MemberRow(m, far[m.uid]?.let(::distanceLabel), isOpen, long, toggle) else MemberTile(m, far[m.uid]?.let(::distanceLabel), isOpen, long, toggle)
                    // Composed only for the last pressed member (its dialogs outlive the menu): a menu per tile cost every tile.
                    if (menuFor == m.uid) memberMenu(m, menuOpen, { menuOpen = false }, { on -> vm.setFavorite(m.uid, on) }) { vm.pager.remove(m) }
                }
                    }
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
                        { uid -> toggleFavorite(uid).also { on -> vm.setFavorite(uid, on) } },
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
@Composable
private fun Header(filter: MemberFilter, onApply: (MemberFilter) -> Unit, visitCount: () -> Int, onVisits: () -> Unit, onFilters: () -> Unit) {
    val visits = visitCount()
    val p = LocalPalette.current
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    HeaderBar {
        Row(Modifier.padding(start = HeaderInset, end = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
            CompactField(
                keyword, { keyword = it }, "Search", Modifier.weight(1f), leading = Icons.Rounded.Search,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onAction = { onApply(filter.copy(keyword = keyword.trim())) },
                onClear = { onApply(filter.copy(keyword = "")) },
            )
            ControlButton(Icons.Rounded.Tune, if (filter.narrowed) "Filters, narrowed" else "Filters", onFilters, Modifier.padding(start = Space.xs), active = filter.narrowed)
            // Visits, counted like the chats: the site updates them as they happen.
            Box {
                ControlButton(Icons.Rounded.Visibility, if (visits > 0) "Visits, $visits new" else "Visits", onVisits)
                CountBadge(visits, Modifier.align(Alignment.TopEnd))
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = HeaderInset), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(MemberMode.entries) { mode -> Pill(filter.mode == mode, mode.label, { onApply(filter.copy(mode = mode)) }) }
            if (filter.mode == MemberMode.Favorites) {
                item { Spacer(Modifier.width(Space.xs)) }
                item { Pill(!filter.favoritesOf, "My favorites", { onApply(filter.copy(favoritesOf = false)) }) }
                item { Pill(filter.favoritesOf, "Favorited me", { onApply(filter.copy(favoritesOf = true)) }) }
            }
        }
    }
}

@Composable
private fun Badge(m: Member, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    if (m.availableNow || m.isNew) Chip(if (m.availableNow) "Now" else "New", modifier, compact = true, fill = if (m.availableNow) p.online else p.accent)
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
            .aspectRatio(0.8f)
            .pressScale(interaction)
            .clip(CardShape)
            .background(p.surface3)
            // The opened tile stays put and is marked while its card is up, as a row is.
            .chosen(open, CardShape)
            .combinedClickable(interaction, ripple(), onLongClickLabel = "More", onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
            }) { at[0]?.let { onClick(it.boundsInRoot()) } }
            .clearAndSetSemantics {
                contentDescription = m.description()
                stateDescription = if (open) "expanded" else "collapsed"
            },
    ) {
        AsyncImage(
            m.avatar, null,
            // The name scrim is drawn over the image in the same node, built once per size.
            Modifier.fillMaxSize().discreet(LocalUiPrefs.current.discreet.on, p.surface3).drawWithCache {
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
            UnreadMark(LocalChatHints.current.unread[m.uid] ?: 0, Modifier.padding(start = Space.xs), onMedia = true)
        }
        // One line along the top: distance and Now/New on the left, the marks on the right.
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(Space.xs), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (distance != null) MediaChip(distance)
            Badge(m)
            Spacer(Modifier.weight(1f))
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
    Row(
        Modifier
            .onPlaced { at[0] = it }
            .fillMaxWidth()
            .chosen(open, RectangleShape)
            .combinedClickable(onLongClickLabel = "More", onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
            }) { at[0]?.let { onClick(it.boundsInRoot()) } }
            .padding(start = Space.lg, top = Space.sm, bottom = Space.sm)
            .clearAndSetSemantics {
                contentDescription = m.description()
                stateDescription = if (open) "expanded" else "collapsed"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.avatar, m.presence, AvatarSize.lg)
        Column(Modifier.weight(1f).padding(horizontal = Space.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NameAge(m.name, m.age, Modifier.weight(1f, false), uid = m.uid)
                    // The same marks as the tile and the card.
                    Marks(m, Modifier.padding(start = Space.xs))
                }
                Text(
                    seenLabel(m, short = true), Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelMedium,
                    color = if (m.presence == Presence.Online) p.online else p.textSecondary, maxLines = 1,
                )
            }
            // Everything else on one line; the bio is the card's.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(distance, m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.weight(1f, false),
                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Badge(m, Modifier.padding(start = Space.sm))
                UnreadMark(LocalChatHints.current.unread[m.uid] ?: 0, Modifier.padding(start = Space.sm))
            }
        }
    }
    Divider(76.dp)
    }
}

private val lookingFor = listOf("pump" to "Blower", "pumped" to "Blowee", "both" to "Blower / Blowee")
private val mobilities = listOf("move" to "Visits", "recieve" to "Hosts")

@Composable
/** [showLayout] adds the grid/list switch, which only the Members screen has. */
fun MemberFilterSheet(filter: MemberFilter, onApply: (MemberFilter) -> Unit, showLayout: Boolean = false, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    var f by remember { mutableStateOf(filter) }
    var ages by remember { mutableStateOf(filter.minAge.toFloat()..filter.maxAge.toFloat()) }
    TbnSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = Space.lg, end = Space.lg, bottom = Space.md)) {
            Row(Modifier.fillMaxWidth().padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(
                    "Reset",
                    Modifier.clip(CardShape).clickable(role = Role.Button) {
                        f = MemberFilter(keyword = filter.keyword, mode = filter.mode, favoritesOf = filter.favoritesOf)
                        ages = 18f..99f
                    }.padding(10.dp),
                    color = p.accent, style = MaterialTheme.typography.labelLarge,
                )
                IconAction(Icons.Rounded.Check, "Apply", {
                    onApply(f.copy(city = f.city.trim(), username = f.username.trim(), minAge = ages.start.toInt(), maxAge = ages.endInclusive.toInt()))
                }, tint = p.accent)
            }
            Group {
                CompactField(f.city, { f = f.copy(city = it) }, "Nearby", Modifier.fillMaxWidth(), label = "City", boxed = false)
                Divider()
                CompactField(f.username, { f = f.copy(username = it) }, "Anyone", Modifier.fillMaxWidth(), label = "Username", boxed = false)
            }
            SectionHeader("Age ${ages.start.toInt()}–${ages.endInclusive.toInt()}${if (ages.endInclusive >= 99f) "+" else ""}")
            Group { TbnSlider(listOf(ages.start, ages.endInclusive), { ages = it[0]..it[1] }, 18f..99f, Modifier.padding(horizontal = Space.md)) }
            SectionHeader("Looking for")
            // Empty means all: every row checked.
            MultiChoiceList(lookingFor, f.pumping.ifEmpty { lookingFor.map { it.first }.toSet() }, { v ->
                f = f.copy(pumping = toggle(f.pumping, v, lookingFor.map { it.first }))
            })
            SectionHeader("Mobility")
            MultiChoiceList(mobilities, f.mobility.ifEmpty { mobilities.map { it.first }.toSet() }, { v ->
                f = f.copy(mobility = toggle(f.mobility, v, mobilities.map { it.first }))
            })
            if (showLayout) {
                SectionHeader("Layout")
                val prefs = LocalUiPrefs.current
                Group { ToggleRow("Show as list", prefs.membersAsList.on, prefs.membersAsList::set) }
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

