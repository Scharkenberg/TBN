package tbn.feature.members

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMode
import tbn.core.memberFilterOf
import tbn.core.stored
import tbn.core.Members
import tbn.core.Photo
import tbn.core.Presence
import tbn.design.*

/** [stored] keeps the filter (not the keyword) over restarts; the map follows the same filter. */
class MembersViewModel(private val members: Members, private val stored: UiPrefs.Text) : ViewModel() {
    val filter = MutableStateFlow(memberFilterOf(stored.value))
    // Online means online now; Active adds members active earlier today. Cards decide, as the site's lists can lag.
    val pager = Pager(viewModelScope, 40, Member::uid, { members.search(filter.value) }, { uids ->
        members.cards(uids).let { c ->
            when (filter.value.mode) {
                MemberMode.Online -> c.filter { it.presence == Presence.Online }
                // The site's Online list misses some online members under a keyword: online now goes first in each page.
                MemberMode.Active -> c.filter { it.presence != Presence.Offline }.sortedBy { it.presence.ordinal }
                else -> c
            }
        }
    })
    val photos = MutableStateFlow<Map<String, List<Photo>>>(emptyMap())

    init {
        viewModelScope.launch {
            val cached = members.cached()
            if (cached.isNotEmpty()) pager.items.compareAndSet(null, cached)
        }
        pager.refresh()
    }

    fun apply(f: MemberFilter) {
        if (f == filter.value) return
        filter.value = f
        stored.set(f.stored())
        pager.items.value = null
        pager.refresh()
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

/** [showFavorites] changes when another screen asks for the Favorites mode. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(members: Members, onOpen: (String) -> Unit, onMessage: (String) -> Unit, showFavorites: Int) {
    val stored = LocalUiPrefs.current.memberFilter
    val vm = viewModel { MembersViewModel(members, stored) }
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val loading by vm.pager.loading.collectAsStateWithLifecycle()
    val error by vm.pager.error.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val prefs = LocalUiPrefs.current
    val asList = prefs.membersAsList.on
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    var pulled by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    OnTabReselect {
        expanded = null
        grid.animateScrollToItem(0)
    }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    fun apply(f: MemberFilter) {
        vm.apply(f)
        expanded = null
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
    OnNearEnd(grid, 12, vm.pager::more)
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    Column(Modifier.fillMaxSize()) {
        Header(filter, ::apply, asList, { prefs.membersAsList.set(!asList) }) { sheet = true }
        val l = items
        val e = error
        if (l != null && e != null) ErrorState(e, vm.pager::retry)
        // One spinner: the pull indicator over a list, the page spinner when there is none.
        PullToRefreshBox(pulled && loading && !l.isNullOrEmpty(), {
            pulled = true
            vm.pager.refresh()
        }, Modifier.fillMaxSize()) {
            when {
                l == null && e != null -> ErrorState(e, vm.pager::retry, Modifier.align(Alignment.Center))
                l == null -> LoadingState()
                l.isEmpty() -> EmptyState(if (filter.mode == MemberMode.Favorites) "No favorites" else "No members", Modifier.align(Alignment.Center))
                else -> BoxWithConstraints {
                    // Columns counted as GridCells.Adaptive would, so the details can sit right after the opened member's line.
                    val edge = if (asList) 0.dp else Space.xs
                    val gap = if (asList) 0.dp else Space.xs
                    val min = if (!asList) 116.dp else if (landscape) 300.dp else 340.dp
                    val cols = ((maxWidth - edge * 2 + gap) / (min + gap)).toInt().coerceAtLeast(1)
                    // The opened member keeps its tile or row exactly where it is; its details open as a full-width card after its line.
                    val entries = remember(l, expanded, cols) {
                        val at = l.indexOfFirst { it.uid == expanded }
                        if (at < 0) l.map { Entry.Card(it) }
                        else l.map<Member, Entry> { Entry.Card(it) }.toMutableList().apply { add(minOf((at / cols + 1) * cols, l.size), Entry.Details(l[at])) }
                    }
                    LazyVerticalGrid(
                        GridCells.Fixed(cols),
                        state = grid,
                        contentPadding = PaddingValues(start = edge, end = edge, top = edge, bottom = edge + LocalBottomInset.current),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        items(
                            entries, key = { if (it is Entry.Card) it.m.uid else DETAILS },
                            span = { if (it is Entry.Details) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                            contentType = { if (it is Entry.Details) 1 else 0 },
                        ) { e ->
                            val m = e.m
                            val open = m.uid == expanded
                            val toggle = {
                                expanded = if (open) null else m.uid
                                if (!open) vm.loadPhotos(m.uid)
                            }
                            val motion = Modifier.animateItem(fadeInSpec = tween(180), placementSpec = spring(stiffness = 500f), fadeOutSpec = tween(140))
                            when {
                                e is Entry.Details -> Details(m, photos[m.uid].orEmpty(), motion, toggle, { onOpen(m.uid) }, { word -> apply(filter.copy(keyword = word)) }) { onMessage(m.uid) }
                                asList -> MemberRow(m, open, motion, toggle)
                                else -> MemberTile(m, open, motion, toggle)
                            }
                        }
                    }
                }
            }
        }
    }
    if (sheet) MemberFilterSheet(filter, {
        apply(it)
        sheet = false
        focus.clearFocus()
    }) {
        sheet = false
        focus.clearFocus()
    }
}

@Composable
private fun Header(filter: MemberFilter, onApply: (MemberFilter) -> Unit, asList: Boolean, onToggleLayout: () -> Unit, onFilters: () -> Unit) {
    val p = LocalPalette.current
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    Column(Modifier.fillMaxWidth().bar().windowInsetsPadding(WindowInsets.statusBars)) {
        Row(Modifier.padding(start = 10.dp, end = Space.xxs, top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
            CompactField(
                keyword, { keyword = it }, "Search", Modifier.weight(1f), leading = Icons.Rounded.Search,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onAction = { onApply(filter.copy(keyword = keyword.trim())) },
                onClear = { onApply(filter.copy(keyword = "")) },
            )
            Box {
                IconAction(Icons.Rounded.Tune, "Filters", onFilters, tint = if (filter.narrowed) p.accent else p.text)
                if (filter.narrowed) Box(Modifier.align(Alignment.TopEnd).offset((-8).dp, 8.dp).size(7.dp).background(p.accent, CircleShape))
            }
            IconAction(if (asList) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList, if (asList) "Grid" else "List", onToggleLayout)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 10.dp, vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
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
    if (m.availableNow || m.isNew) Text(
        if (m.availableNow) "Now" else "New",
        modifier.background(if (m.availableNow) p.online else p.accent, RoundedCornerShape(Radius.xs)).padding(horizontal = Space.xs),
        style = MaterialTheme.typography.labelSmall, color = p.onAccent,
    )
}

@Composable
private fun MemberTile(m: Member, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val scrim = p.media
    Box(
        modifier
            .aspectRatio(0.8f)
            .pressScale(interaction)
            .clip(CardShape)
            .background(p.surface3)
            .clickable(interaction, ripple(), onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = m.description()
                stateDescription = if (open) "expanded" else "collapsed"
            },
    ) {
        AsyncImage(
            m.avatar, null,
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
                PresenceBadge(m.presence, size = 7.dp, ring = Color.White)
                Spacer(Modifier.width(Space.xs))
            }
            Text(m.name, Modifier.weight(1f, false), style = MaterialTheme.typography.labelLarge, color = p.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(Space.xs))
            Text(m.age, style = MaterialTheme.typography.labelMedium, color = p.onMedia.copy(alpha = 0.75f))
        }
        Badge(m, Modifier.align(Alignment.TopStart).padding(Space.xs))
        if (m.premium || m.certified) Row(Modifier.align(Alignment.TopEnd).padding(Space.xs), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (m.certified) VerifiedBadge()
            if (m.premium) PremiumBadge()
        }
        // The opened tile stays put and takes an accent rim; its details are the card below its line.
        if (open) Box(Modifier.matchParentSize().border(2.dp, p.accent, CardShape))
    }
}

@Composable
private fun MemberRow(m: Member, open: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(modifier) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            // The opened row stays put, tinted; its details are the card below it.
            .background(if (open) p.accentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = Space.lg, top = 7.dp, bottom = 7.dp)
            .clearAndSetSemantics {
                contentDescription = m.description()
                stateDescription = if (open) "expanded" else "collapsed"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.avatar, m.presence, 52.dp)
        Column(Modifier.weight(1f).padding(horizontal = Space.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NameAge(m.name, m.age, Modifier.weight(1f, false))
                    if (m.certified) Icon(Icons.Rounded.Verified, "Verified", Modifier.padding(start = Space.xs).size(IconSize.xs), tint = p.online)
                    if (m.premium) PremiumBadge(modifier = Modifier.padding(start = Space.xxs))
                    Badge(m, Modifier.padding(start = Space.sm))
                }
                Text(
                    m.lastSeenShort, Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelMedium,
                    color = if (m.presence == Presence.Online) p.online else p.textSecondary, maxLines = 1,
                )
            }
            Text(listOf(m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Divider(76.dp)
}

/** The opened member's details, under its line: photos, the full line of facts, the bio, actions. Unfolds when it appears. */
@Composable
private fun Details(m: Member, photos: List<Photo>, modifier: Modifier, onCollapse: () -> Unit, onProfile: () -> Unit, onTag: (String) -> Unit, onMessage: () -> Unit) {
    val p = LocalPalette.current
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(shown, modifier.fillMaxWidth(), enter = expandVertically(spring(stiffness = 500f), expandFrom = Alignment.Top) + fadeIn(tween(180))) {
        Column(Modifier.padding(vertical = Space.xs).layer(Level.Card, CardShape)) {
            Column(
                Modifier.clickable(onClick = onCollapse).clearAndSetSemantics {
                    contentDescription = m.description() + ". " + m.presentation
                    stateDescription = "expanded"
                },
            ) {
                LazyRow(contentPadding = PaddingValues(2.dp), horizontalArrangement = Arrangement.spacedBy(Space.xxs)) {
                    val list = photos.ifEmpty { listOf(Photo("avatar", m.avatar, false)) }
                    items(list, key = { it.uid }) { ph ->
                        AsyncImage(ph.url, null, Modifier.height(200.dp).aspectRatio(0.8f).background(p.surface3), contentScale = ContentScale.Crop)
                    }
                }
                Column(Modifier.padding(start = Space.lg, end = Space.lg, top = Space.md), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        listOf(m.city, m.lastSeen.ifEmpty { m.presence.label() }, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                    )
                    if (m.presentation.isNotEmpty()) HashtagText(m.presentation, onTag, Modifier.padding(top = Space.xxs), MaterialTheme.typography.bodyMedium)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs), horizontalArrangement = Arrangement.End) {
                IconAction(Icons.AutoMirrored.Rounded.Chat, "Message", onMessage, tint = p.accent)
                IconAction(Icons.AutoMirrored.Rounded.OpenInNew, "Full profile", onProfile)
            }
        }
    }
}

/** A grid entry: a member's tile or row, or the opened member's details after its line. */
private sealed class Entry(val m: Member) {
    class Card(m: Member) : Entry(m)
    class Details(m: Member) : Entry(m)
}

private const val DETAILS = "details"

private val lookingFor = listOf("pump" to "Blower", "pumped" to "Blowee", "both" to "Blower / Blowee")
private val mobilities = listOf("move" to "Visits", "recieve" to "Hosts")

@Composable
fun MemberFilterSheet(filter: MemberFilter, onApply: (MemberFilter) -> Unit, onDismiss: () -> Unit) {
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
        }
    }
}

/** Empty means all; unchecking from all leaves the others; checking the last one returns to all. */
private fun toggle(set: Set<String>, v: String, all: List<String>): Set<String> {
    val current = set.ifEmpty { all.toSet() }
    val next = if (v in current) current - v else current + v
    return if (next.isEmpty() || next.size == all.size) emptySet() else next
}

