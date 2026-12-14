package tbn.feature.members

import androidx.compose.ui.platform.LocalFocusManager
import tbn.design.ErrorState
import tbn.core.friendly
import android.content.res.Configuration
import android.location.Geocoder
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMode
import tbn.core.Members
import tbn.core.Photo
import tbn.core.Presence
import tbn.design.Avatar
import tbn.design.CompactField
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.LocalBottomInset
import tbn.design.LocalEffects
import tbn.design.LocalPalette
import tbn.design.LocalThemeState
import tbn.design.NameAge
import tbn.design.PresenceBadge
import tbn.design.SectionHeader
import tbn.design.glass
import tbn.design.label
import tbn.design.layer
import tbn.design.pressScale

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
    /** StateFlow, not snapshot state: written from Dispatchers.Default. */
    val photos = MutableStateFlow<Map<String, List<Photo>>>(emptyMap())
    private var uids = emptyList<String>()

    init {
        viewModelScope.launch(Dispatchers.Default) {
            val cached = members.cached()
            if (cached.isNotEmpty() && state.value.items.isEmpty()) state.update { it.copy(items = cached) }
        }
        load(refresh = true, quiet = true)
    }

    fun refresh() = load(refresh = true)

    fun apply(f: MemberFilter) {
        if (f == filter.value) return
        filter.value = f
        state.value = MembersState()
        refresh()
    }

    fun more() {
        if (!state.value.loading && !state.value.end) load(refresh = false)
    }

    fun loadPhotos(uid: String) {
        if (uid in photos.value) return
        photos.update { it + (uid to emptyList()) }
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val list = members.photos(uid)
                photos.update { it + (uid to list) }
            } catch (e: Exception) {
                photos.update { it - uid }
            }
        }
    }

    private var job: kotlinx.coroutines.Job? = null

    /** quiet: revalidate behind cached items without the pull-to-refresh spinner. */
    private fun load(refresh: Boolean, quiet: Boolean = false) {
        if (refresh) job?.cancel()
        state.update { it.copy(loading = true, refreshing = refresh && !quiet, error = null) }
        job = viewModelScope.launch(Dispatchers.Default) {
            try {
                if (refresh) uids = members.search(filter.value)
                val start = if (refresh) 0 else state.value.items.size
                val batch = uids.subList(start, minOf(start + 40, uids.size))
                val cards = if (batch.isEmpty()) emptyList() else members.cards(batch)
                state.update { MembersState(items = if (refresh) cards else it.items + cards, end = start + batch.size >= uids.size) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(loading = false, refreshing = false, error = e.friendly()) }
            }
        }
    }
}

private fun shortSeen(s: String) = s.removePrefix("online ").replace(Regex(" minutes? ago"), " min").replace(Regex(" hours? ago"), " h").replace(Regex(" days? ago"), " d").replace("currently online", "online")

private fun Member.description() = listOf(name, age, city, presence.label()).filter { it.isNotEmpty() }.joinToString(", ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(members: Members, onOpen: (String) -> Unit, onMessage: (String) -> Unit) {
    val vm = viewModel { MembersViewModel(members) }
    val s by vm.state.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val theme = LocalThemeState.current
    val asList = theme.membersAsList
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (asList) 1 else 3) * (if (landscape) 2 else 1)
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && last >= total - 12) vm.more() }
    }
    Column(Modifier.fillMaxSize()) {
        Header(filter, vm::apply, asList, theme::toggleMembersLayout) { sheet = true }
        PullToRefreshBox(s.refreshing, vm::refresh, Modifier.fillMaxSize()) {
            when {
                s.error != null && s.items.isEmpty() -> ErrorState(s.error!!, vm::refresh, Modifier.align(Alignment.Center))
                s.items.isEmpty() && s.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
                s.items.isEmpty() -> Text("Nobody matches", Modifier.align(Alignment.Center), color = LocalPalette.current.textSecondary)
                else -> LazyVerticalGrid(
                    GridCells.Fixed(columns),
                    state = grid,
                    contentPadding = PaddingValues(bottom = LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(if (asList) 0.dp else 2.dp),
                    verticalArrangement = Arrangement.spacedBy(if (asList) 0.dp else 2.dp),
                ) {
                    items(s.items, key = { it.uid }, span = { if (it.uid == expanded) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { m ->
                        val open = m.uid == expanded
                        val toggle = {
                            expanded = if (open) null else m.uid
                            if (!open) vm.loadPhotos(m.uid)
                        }
                        Box(Modifier.gridItem(this)) {
                            when {
                                open -> Expanded(m, photos[m.uid].orEmpty(), toggle, { onOpen(m.uid) }, { onMessage(m.uid) })
                                asList -> MemberRow(m, toggle)
                                else -> MemberTile(m, toggle)
                            }
                        }
                    }
                    if (s.error != null) item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(s.error!!, vm::more) }
                }
            }
        }
    }
    val focus = LocalFocusManager.current
    if (sheet) FilterSheet(filter, { vm.apply(it); sheet = false; focus.clearFocus() }) { sheet = false; focus.clearFocus() }
}

@Composable
private fun Modifier.gridItem(scope: LazyGridItemScope): Modifier = with(scope) {
    if (LocalEffects.current) animateItem(fadeInSpec = spring(stiffness = 600f), placementSpec = spring(stiffness = 500f, visibilityThreshold = androidx.compose.ui.unit.IntOffset(1, 1)), fadeOutSpec = null)
    else this@gridItem
}

@Composable
private fun Header(filter: MemberFilter, onApply: (MemberFilter) -> Unit, asList: Boolean, onToggleLayout: () -> Unit, onFilters: () -> Unit) {
    val p = LocalPalette.current
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    Column(Modifier.fillMaxWidth().glass()) {
        Row(Modifier.padding(start = 10.dp, end = 2.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            MemberMode.entries.forEach { mode ->
                val selected = filter.mode == mode
                Column(
                    Modifier.weight(1f).clickable { onApply(filter.copy(mode = mode)) }.padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(mode.label, style = MaterialTheme.typography.labelLarge, color = if (selected) p.text else p.textSecondary)
                    val w by animateDpAsState(if (selected) 28.dp else 0.dp, spring(stiffness = 700f), label = "tab")
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.width(w).height(3.dp).background(p.accent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                }
            }
        }
    }
}

@Composable
private fun MemberTile(m: Member, onClick: () -> Unit) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressScale(interaction)
            .aspectRatio(0.8f)
            .background(p.surface3)
            .clickable(interaction, null, onClick = onClick)
            .clearAndSetSemantics { contentDescription = m.description(); stateDescription = "collapsed" },
    ) {
        AsyncImage(m.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxWidth().height(56.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, p.media.copy(alpha = 0.75f)))))
        Row(Modifier.align(Alignment.BottomStart).padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (m.presence != Presence.Offline) {
                PresenceBadge(m.presence, size = 7.dp, ring = Color.Transparent)
                Spacer(Modifier.width(4.dp))
            }
            Text(m.name, Modifier.weight(1f, false), style = MaterialTheme.typography.labelLarge, color = p.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(4.dp))
            Text(m.age, style = MaterialTheme.typography.labelMedium, color = p.onMedia.copy(alpha = 0.75f))
        }
        if (m.availableNow || m.isNew) Text(
            if (m.availableNow) "NOW" else "NEW",
            Modifier.align(Alignment.TopStart).padding(4.dp).background(if (m.availableNow) p.online else p.accent, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = p.onAccent,
        )
        if (m.premium || m.certified) Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            if (m.certified) Icon(Icons.Rounded.Verified, "certified", Modifier.size(14.dp), tint = p.onMedia)
            if (m.premium) Icon(Icons.Rounded.WorkspacePremium, "premium", Modifier.size(14.dp), tint = p.recent)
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
            .padding(start = 12.dp, top = 7.dp, bottom = 7.dp)
            .clearAndSetSemantics { contentDescription = m.description(); stateDescription = "collapsed" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.avatar, m.presence, 52.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    NameAge(m.name, m.age, Modifier.weight(1f, false))
                    if (m.certified) Icon(Icons.Rounded.Verified, "certified", Modifier.padding(start = 4.dp).size(14.dp), tint = p.online)
                    if (m.availableNow || m.isNew) Text(
                        if (m.availableNow) "NOW" else "NEW",
                        Modifier.padding(start = 6.dp).background(if (m.availableNow) p.online else p.accent, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelSmall, color = p.onAccent,
                    )
                }
                Text(shortSeen(m.lastSeen), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium, color = if (m.presence == Presence.Online) p.online else p.textSecondary, maxLines = 1)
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
    Column(
        Modifier.fillMaxWidth().background(p.surface1).animateContentSize(spring(stiffness = 500f)).clickable(onClick = onCollapse)
            .clearAndSetSemantics { contentDescription = m.description() + ". " + m.presentation; stateDescription = "expanded" },
    ) {
        LazyRow(contentPadding = PaddingValues(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            val list = photos.ifEmpty { listOf(Photo("avatar", m.avatar, false)) }
            items(list, key = { it.uid }) { ph ->
                AsyncImage(ph.url, null, Modifier.height(200.dp).aspectRatio(0.8f).background(p.surface3), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PresenceBadge(m.presence, size = 8.dp, ring = Color.Transparent)
                if (m.presence != Presence.Offline) Spacer(Modifier.width(6.dp))
                NameAge(m.name, m.age, Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                IconAction(Icons.AutoMirrored.Rounded.Chat, "Message", onMessage, tint = p.accent)
                IconAction(Icons.AutoMirrored.Rounded.OpenInNew, "Full profile", onProfile)
            }
            Text(listOf(m.city, m.lastSeen.ifEmpty { m.presence.label() }, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
            if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

private val lookingFor = listOf("pump" to "Blower", "pumped" to "Blowee", "both" to "Blower / Blowee")
private val mobilities = listOf("move" to "Visits", "recieve" to "Hosts")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(filter: MemberFilter, onApply: (MemberFilter) -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var f by remember { mutableStateOf(filter) }
    var ages by remember { mutableStateOf(filter.minAge.toFloat()..filter.maxAge.toFloat()) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.background, dragHandle = null) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("Reset", Modifier.clip(RoundedCornerShape(8.dp)).clickable { f = MemberFilter(keyword = filter.keyword, mode = filter.mode); ages = 18f..99f }.padding(10.dp), color = p.accent, style = MaterialTheme.typography.labelLarge)
                IconAction(Icons.Rounded.Check, "Apply", {
                    val city = f.city.trim()
                    scope.launch {
                        val country = if (city.isEmpty()) "" else withContext(Dispatchers.IO) {
                            runCatching { @Suppress("DEPRECATION") Geocoder(context).getFromLocationName(city, 1)?.firstOrNull()?.countryCode }.getOrNull()
                        } ?: java.util.Locale.getDefault().country
                        onApply(f.copy(city = city, country = country, username = f.username.trim(), minAge = ages.start.toInt(), maxAge = ages.endInclusive.toInt()))
                    }
                }, tint = p.accent)
            }
            Group {
                Field(Icons.Rounded.LocationCity, f.city, { f = f.copy(city = it) }, "City (around me if empty)")
                Divider()
                Field(Icons.Rounded.Person, f.username, { f = f.copy(username = it) }, "Username")
            }
            SectionHeader("Age  ${ages.start.toInt()}–${ages.endInclusive.toInt()}${if (ages.endInclusive >= 99f) "+" else ""}")
            Group {
                RangeSlider(
                    ages, { ages = it }, Modifier.padding(horizontal = 14.dp), valueRange = 18f..99f,
                    colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent, inactiveTrackColor = p.surface3),
                )
            }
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

/** Empty means "all"; unchecking from "all" leaves the others; checking the last one returns to "all". */
private fun toggle(set: Set<String>, v: String, all: List<String>): Set<String> {
    val current = set.ifEmpty { all.toSet() }
    val next = if (v in current) current - v else current + v
    return if (next.isEmpty() || next.size == all.size) emptySet() else next
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().layer(Level.Card, RoundedCornerShape(12.dp))) { content() }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 14.dp), 0.5.dp, LocalPalette.current.border)

@Composable
private fun CheckRow(label: String, checked: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onClick).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (checked) Icon(Icons.Rounded.Check, "selected", Modifier.size(20.dp), tint = p.accent)
    }
}

@Composable
private fun Field(icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, onChange: (String) -> Unit, hint: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 14.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = p.textSecondary)
        Spacer(Modifier.width(12.dp))
        androidx.compose.foundation.text.BasicTextField(
            value, onChange, Modifier.weight(1f), singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(p.accent),
            decorationBox = { inner -> Box { if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = p.textSecondary); inner() } },
        )
    }
}
