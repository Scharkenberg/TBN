package tbn.feature.members

import android.content.res.Configuration
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMode
import tbn.core.Members
import tbn.core.Photo
import tbn.core.Presence
import tbn.design.Avatar
import tbn.design.CompactField
import tbn.design.Divider
import tbn.design.EmptyState
import tbn.design.ErrorState
import tbn.design.Group
import tbn.design.IconAction
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.LocalUiPrefs
import tbn.design.NameAge
import tbn.design.OnNearEnd
import tbn.design.Pager
import tbn.design.Pill
import tbn.design.PresenceBadge
import tbn.design.Progress
import tbn.design.Radius
import tbn.design.SectionHeader
import tbn.design.Space
import tbn.design.TbnRangeSlider
import tbn.design.TbnSheet
import tbn.design.bar
import tbn.design.description
import tbn.design.label

class MembersViewModel(private val members: Members) : ViewModel() {
    val filter = MutableStateFlow(MemberFilter())
    val pager = Pager(viewModelScope, 40, Member::uid, { members.search(filter.value) }, members::cards)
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
        pager.items.value = null
        pager.refresh()
    }

    fun loadPhotos(uid: String) {
        if (uid in photos.value) return
        photos.update { it + (uid to emptyList()) }
        viewModelScope.launch {
            try {
                val list = members.photos(uid)
                photos.update { it + (uid to list) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                photos.update { it - uid }
            }
        }
    }
}

private fun shortSeen(s: String) = s.removePrefix("online ").replace(Regex(" minutes? ago"), " min").replace(Regex(" hours? ago"), " h")
    .replace(Regex(" days? ago"), " d").replace("currently online", "Online")

/** [showFavorites] changes when another screen asks for the Favorites mode. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(members: Members, onOpen: (String) -> Unit, onMessage: (String) -> Unit, showFavorites: Int) {
    val vm = viewModel { MembersViewModel(members) }
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val loading by vm.pager.loading.collectAsStateWithLifecycle()
    val error by vm.pager.error.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val prefs = LocalUiPrefs.current
    val asList = prefs.membersAsList
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    var pulled by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()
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
    OnNearEnd(grid, 12, vm.pager::more)
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    Column(Modifier.fillMaxSize()) {
        Header(filter, ::apply, asList, { prefs.setMembersAsList(!asList) }) { sheet = true }
        val l = items
        val e = error
        if (l != null && e != null) ErrorState(e, vm.pager::retry)
        PullToRefreshBox(pulled && loading, {
            pulled = true
            vm.pager.refresh()
        }, Modifier.fillMaxSize()) {
            when {
                l == null && e != null -> ErrorState(e, vm.pager::retry, Modifier.align(Alignment.Center))
                l == null -> Progress(Modifier.align(Alignment.Center))
                l.isEmpty() -> EmptyState(if (filter.mode == MemberMode.Favorites) "No favorites" else "No members", Modifier.align(Alignment.Center))
                else -> LazyVerticalGrid(
                    if (asList) GridCells.Adaptive(if (landscape) 300.dp else 340.dp) else GridCells.Adaptive(116.dp),
                    state = grid,
                    contentPadding = PaddingValues(bottom = LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(if (asList) 0.dp else 2.dp),
                    verticalArrangement = Arrangement.spacedBy(if (asList) 0.dp else 2.dp),
                ) {
                    items(l, key = { it.uid }, span = { if (it.uid == expanded) GridItemSpan(maxLineSpan) else GridItemSpan(1) }, contentType = { if (it.uid == expanded) 1 else 0 }) { m ->
                        val open = m.uid == expanded
                        val toggle = {
                            expanded = if (open) null else m.uid
                            if (!open) vm.loadPhotos(m.uid)
                        }
                        when {
                            open -> Expanded(m, photos[m.uid].orEmpty(), toggle, { onOpen(m.uid) }) { onMessage(m.uid) }
                            asList -> MemberRow(m, toggle)
                            else -> MemberTile(m, toggle)
                        }
                    }
                }
            }
        }
    }
    if (sheet) FilterSheet(filter, {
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
                keyboardActions = KeyboardActions(onSearch = { onApply(filter.copy(keyword = keyword.trim())) }),
            )
            Box {
                IconAction(Icons.Rounded.Tune, "Filters", onFilters, tint = if (filter.narrowed) p.accent else p.text)
                if (filter.narrowed) Box(Modifier.align(Alignment.TopEnd).offset((-8).dp, 8.dp).size(7.dp).background(p.accent, CircleShape))
            }
            IconAction(if (asList) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList, if (asList) "Grid" else "List", onToggleLayout)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs)) {
            MemberMode.entries.forEach { mode ->
                val selected = filter.mode == mode
                Column(
                    // Width follows the label so "Suggested" stays on one line at large font scales.
                    Modifier.weight(if (mode == MemberMode.Favorites) 5f else mode.label.length + 4f)
                        .selectable(selected, role = Role.Tab) { onApply(filter.copy(mode = mode)) }.padding(top = Space.md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // A heart so five modes fit at large font scales.
                    if (mode == MemberMode.Favorites) Icon(Icons.Rounded.Favorite, mode.label, Modifier.size(20.dp), tint = if (selected) p.accent else p.textSecondary)
                    else Text(mode.label, style = MaterialTheme.typography.labelLarge, color = if (selected) p.text else p.textSecondary, maxLines = 1, softWrap = false)
                    val w by animateDpAsState(if (selected) 28.dp else 0.dp, spring(stiffness = 700f), label = "tab")
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.width(w).height(3.dp).background(p.accent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                }
            }
        }
        if (filter.mode == MemberMode.Favorites) Row(Modifier.padding(horizontal = Space.lg, vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Pill(!filter.favoritesOf, "My favorites", { onApply(filter.copy(favoritesOf = false)) })
            Pill(filter.favoritesOf, "Favorited me", { onApply(filter.copy(favoritesOf = true)) })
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
private fun MemberTile(m: Member, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .aspectRatio(0.8f)
            .background(p.surface3)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = m.description()
                stateDescription = "collapsed"
            },
    ) {
        AsyncImage(m.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxWidth().height(56.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, p.media.copy(alpha = 0.75f)))))
        Row(Modifier.align(Alignment.BottomStart).padding(horizontal = Space.sm, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (m.presence != Presence.Offline) {
                PresenceBadge(m.presence, size = 7.dp, ring = Color.Transparent)
                Spacer(Modifier.width(Space.xs))
            }
            Text(m.name, Modifier.weight(1f, false), style = MaterialTheme.typography.labelLarge, color = p.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(Space.xs))
            Text(m.age, style = MaterialTheme.typography.labelMedium, color = p.onMedia.copy(alpha = 0.75f))
        }
        Badge(m, Modifier.align(Alignment.TopStart).padding(Space.xs))
        if (m.premium || m.certified) Row(Modifier.align(Alignment.TopEnd).padding(Space.xs)) {
            if (m.certified) Icon(Icons.Rounded.Verified, null, Modifier.size(14.dp), tint = p.onMedia)
            if (m.premium) Icon(Icons.Rounded.WorkspacePremium, null, Modifier.size(14.dp), tint = p.recent)
        }
    }
}

@Composable
private fun MemberRow(m: Member, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = Space.lg, top = 7.dp, bottom = 7.dp)
            .clearAndSetSemantics {
                contentDescription = m.description()
                stateDescription = "collapsed"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.avatar, m.presence, 52.dp)
        Column(Modifier.weight(1f).padding(horizontal = Space.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NameAge(m.name, m.age, Modifier.weight(1f, false))
                    if (m.certified) Icon(Icons.Rounded.Verified, null, Modifier.padding(start = Space.xs).size(14.dp), tint = p.online)
                    Badge(m, Modifier.padding(start = Space.sm))
                }
                Text(
                    shortSeen(m.lastSeen), Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelMedium,
                    color = if (m.presence == Presence.Online) p.online else p.textSecondary, maxLines = 1,
                )
            }
            Text(listOf(m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(Modifier.padding(start = 76.dp), 0.5.dp, p.border)
}

@Composable
private fun Expanded(m: Member, photos: List<Photo>, onCollapse: () -> Unit, onProfile: () -> Unit, onMessage: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().background(p.surface1).animateContentSize(spring(stiffness = 500f))) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PresenceBadge(m.presence, size = 8.dp, ring = Color.Transparent)
                    if (m.presence != Presence.Offline) Spacer(Modifier.width(6.dp))
                    NameAge(m.name, m.age, Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                }
                Text(
                    listOf(m.city, m.lastSeen.ifEmpty { m.presence.label() }, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                )
                if (m.presentation.isNotEmpty()) Text(m.presentation, Modifier.padding(top = Space.xxs), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs), horizontalArrangement = Arrangement.End) {
            IconAction(Icons.AutoMirrored.Rounded.Chat, "Message", onMessage, tint = p.accent)
            IconAction(Icons.AutoMirrored.Rounded.OpenInNew, "Full profile", onProfile)
        }
    }
}

private val lookingFor = listOf("pump" to "Blower", "pumped" to "Blowee", "both" to "Blower / Blowee")
private val mobilities = listOf("move" to "Visits", "recieve" to "Hosts")

@Composable
private fun FilterSheet(filter: MemberFilter, onApply: (MemberFilter) -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    var f by remember { mutableStateOf(filter) }
    var ages by remember { mutableStateOf(filter.minAge.toFloat()..filter.maxAge.toFloat()) }
    TbnSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = Space.lg, end = Space.lg, bottom = Space.md)) {
            Row(Modifier.fillMaxWidth().padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(
                    "Reset",
                    Modifier.clip(RoundedCornerShape(Radius.md)).clickable(role = Role.Button) {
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
                CompactField(f.city, { f = f.copy(city = it) }, "City, or blank for nearby", Modifier.fillMaxWidth().padding(Space.sm))
                Divider()
                CompactField(f.username, { f = f.copy(username = it) }, "Username", Modifier.fillMaxWidth().padding(Space.sm))
            }
            SectionHeader("Age ${ages.start.toInt()}–${ages.endInclusive.toInt()}${if (ages.endInclusive >= 99f) "+" else ""}")
            Group { TbnRangeSlider(ages, { ages = it }, 18f..99f, Modifier.padding(horizontal = Space.md)) }
            SectionHeader("Looking for")
            Group {
                lookingFor.forEachIndexed { i, (v, l) ->
                    if (i > 0) Divider()
                    CheckRow(l, v in f.pumping || f.pumping.isEmpty()) { f = f.copy(pumping = toggle(f.pumping, v, lookingFor.map { it.first })) }
                }
            }
            SectionHeader("Mobility")
            Group {
                mobilities.forEachIndexed { i, (v, l) ->
                    if (i > 0) Divider()
                    CheckRow(l, v in f.mobility || f.mobility.isEmpty()) { f = f.copy(mobility = toggle(f.mobility, v, mobilities.map { it.first })) }
                }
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

@Composable
private fun CheckRow(label: String, checked: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(checked, role = Role.Checkbox, onClick = onClick).padding(horizontal = Space.row),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = p.accent)
    }
}
