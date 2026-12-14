package tbn.feature.members

import android.content.res.Configuration
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import tbn.core.Members
import tbn.core.Photo
import tbn.design.CompactField
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.LocalBottomInset
import tbn.design.LocalEffects
import tbn.design.LocalPalette
import tbn.design.LocalThemeState
import tbn.design.NameAge
import tbn.design.Pill
import tbn.design.StatusDot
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
    val photos = mutableStateMapOf<String, List<Photo>>()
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

    fun loadPhotos(uid: String) {
        if (uid in photos) return
        photos[uid] = emptyList()
        viewModelScope.launch {
            try {
                photos[uid] = members.photos(uid)
            } catch (e: Exception) {
                photos.remove(uid)
            }
        }
    }

    private fun load(refresh: Boolean) {
        state.update { it.copy(loading = true, refreshing = refresh, error = null) }
        viewModelScope.launch {
            try {
                if (refresh) uids = members.search(filter.value)
                val start = if (refresh) 0 else state.value.items.size
                val batch = uids.subList(start, minOf(start + 40, uids.size))
                val cards = if (batch.isEmpty()) emptyList() else members.cards(batch)
                state.update { MembersState(items = if (refresh) cards else it.items + cards, end = start + batch.size >= uids.size) }
            } catch (e: Exception) {
                state.update { it.copy(loading = false, refreshing = false, error = e.toString()) }
            }
        }
    }
}

private fun Member.description() = listOf(name, age, city, presence.label()).filter { it.isNotEmpty() }.joinToString(", ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(members: Members, onOpen: (String) -> Unit, onMessage: (String) -> Unit) {
    val vm = viewModel { MembersViewModel(members) }
    val s by vm.state.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val theme = LocalThemeState.current
    val asList = theme.membersAsList
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (asList) 1 else 2) * (if (landscape) 2 else 1)
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && last >= total - 12) vm.more() }
    }
    Column(Modifier.fillMaxSize()) {
        Filters(filter, vm::apply, asList, theme::toggleMembersLayout)
        PullToRefreshBox(s.refreshing, vm::refresh, Modifier.fillMaxSize()) {
            when {
                s.error != null && s.items.isEmpty() -> Text(s.error!!, Modifier.align(Alignment.Center).padding(24.dp), color = LocalPalette.current.error)
                s.items.isEmpty() && s.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
                else -> LazyVerticalGrid(
                    GridCells.Fixed(columns),
                    state = grid,
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(s.items, key = { it.uid }, span = { if (it.uid == expanded && !asList) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { m ->
                        val open = m.uid == expanded
                        val toggle = {
                            expanded = if (open) null else m.uid
                            if (!open) vm.loadPhotos(m.uid)
                        }
                        Box(Modifier.gridItem(this)) {
                            when {
                                open -> Expanded(m, vm.photos[m.uid].orEmpty(), toggle, { onOpen(m.uid) }, { onMessage(m.uid) })
                                asList -> MemberRow(m, toggle)
                                else -> MemberTile(m, toggle)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.gridItem(scope: LazyGridItemScope): Modifier = with(scope) {
    if (LocalEffects.current) animateItem(fadeInSpec = spring(stiffness = 600f), placementSpec = spring(stiffness = 500f, visibilityThreshold = androidx.compose.ui.unit.IntOffset(1, 1)), fadeOutSpec = null)
    else this@gridItem
}

@Composable
private fun MemberTile(m: Member, onClick: () -> Unit) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressScale(interaction)
            .layer(Level.Card)
            .aspectRatio(0.82f)
            .clickable(interaction, null, onClick = onClick)
            .clearAndSetSemantics { contentDescription = m.description(); stateDescription = "collapsed" },
    ) {
        AsyncImage(m.avatar, null, Modifier.fillMaxSize().background(p.surface3), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxWidth().height(72.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, p.media.copy(alpha = 0.72f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 9.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(m.presence, size = 8.dp)
                Spacer(Modifier.width(5.dp))
                Text(m.name, Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall, color = p.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(5.dp))
                Text(
                    m.age, Modifier.background(p.onMedia.copy(alpha = 0.18f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall, color = p.onMedia,
                )
            }
            if (m.city.isNotEmpty()) Text(m.city, style = MaterialTheme.typography.labelSmall, color = p.onMedia.copy(alpha = 0.85f), maxLines = 1)
        }
        if (m.premium || m.certified) Row(Modifier.align(Alignment.TopEnd).padding(6.dp).background(p.scrim, RoundedCornerShape(6.dp)).padding(3.dp)) {
            if (m.certified) Icon(Icons.Rounded.Verified, "certified", Modifier.size(14.dp), tint = p.onMedia)
            if (m.premium) Icon(Icons.Rounded.WorkspacePremium, "premium", Modifier.size(14.dp), tint = p.recent)
        }
    }
}

@Composable
private fun MemberRow(m: Member, onClick: () -> Unit) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .pressScale(interaction)
            .fillMaxWidth()
            .layer(Level.Card)
            .clickable(interaction, null, onClick = onClick)
            .clearAndSetSemantics { contentDescription = m.description(); stateDescription = "collapsed" },
    ) {
        AsyncImage(m.avatar, null, Modifier.size(96.dp).background(p.surface3), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(m.presence, size = 8.dp)
                Spacer(Modifier.width(5.dp))
                NameAge(m.name, m.age, Modifier.weight(1f))
                if (m.certified) Icon(Icons.Rounded.Verified, "certified", Modifier.size(15.dp), tint = p.online)
            }
            Text(listOf(m.city, m.lastSeen).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1)
            Text(listOf(m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = p.text, maxLines = 1)
            if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Expanded(m: Member, photos: List<Photo>, onCollapse: () -> Unit, onProfile: () -> Unit, onMessage: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxWidth().layer(Level.Raised).animateContentSize(spring(stiffness = 500f)).clickable(onClick = onCollapse)
            .clearAndSetSemantics { contentDescription = m.description() + ". " + m.presentation; stateDescription = "expanded" },
    ) {
        LazyRow(contentPadding = PaddingValues(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val list = photos.ifEmpty { listOf(Photo("avatar", m.avatar, false)) }
            items(list, key = { it.uid }) { ph ->
                AsyncImage(ph.url, null, Modifier.height(180.dp).aspectRatio(0.8f).clip(RoundedCornerShape(8.dp)).background(p.surface3), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.padding(start = 12.dp, end = 6.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(m.presence)
                Spacer(Modifier.width(6.dp))
                NameAge(m.name, m.age, Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                IconAction(Icons.Rounded.Close, "Collapse", onCollapse, tint = p.textSecondary)
            }
            Text(listOf(m.city, m.lastSeen.ifEmpty { m.presence.label() }).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(m.pumping, m.mobility).filter { it.isNotEmpty() }.forEach {
                    Text(it, Modifier.background(p.surface3, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
            if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                Pill(false, "Message", onMessage, icon = Icons.AutoMirrored.Rounded.Chat)
                Pill(false, "Full profile", onProfile, icon = Icons.AutoMirrored.Rounded.OpenInNew)
            }
        }
    }
}

private val pumpings = listOf("" to "All", "pump" to "Blower", "pumped" to "Blowee", "both" to "Both")
private val mobilities = listOf("both" to "Any", "recieve" to "Hosts", "move" to "Visits")

@Composable
private fun Filters(filter: MemberFilter, onApply: (MemberFilter) -> Unit, asList: Boolean, onToggleLayout: () -> Unit) {
    val p = LocalPalette.current
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    var ages by remember(filter) { mutableStateOf(filter.minAge.toFloat()..filter.maxAge.toFloat()) }
    var more by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().glass().padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CompactField(
                keyword, { keyword = it }, "Search members", Modifier.weight(1f), leading = Icons.Rounded.Search,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onApply(filter.copy(keyword = keyword.trim())) }),
            )
            IconAction(Icons.Rounded.Tune, if (more) "Hide filters" else "Filters", { more = !more }, tint = if (more) p.accent else p.text)
            IconAction(if (asList) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList, if (asList) "Grid layout" else "List layout", onToggleLayout)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(filter.onlineOnly, "Online", { onApply(filter.copy(onlineOnly = !filter.onlineOnly)) })
            if (filter.pumping.isNotEmpty() || filter.mobility != "both" || filter.minAge != 18 || filter.maxAge != 99)
                Pill(true, "Filtered", { onApply(MemberFilter(keyword = filter.keyword, onlineOnly = filter.onlineOnly)) }, icon = Icons.Rounded.Close)
        }
        if (more) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                pumpings.forEach { (v, l) -> Pill(filter.pumping == v, l, { onApply(filter.copy(pumping = v)) }) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                mobilities.forEach { (v, l) -> Pill(filter.mobility == v, l, { onApply(filter.copy(mobility = v)) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${ages.start.toInt()}–${ages.endInclusive.toInt()}", Modifier.width(52.dp), style = MaterialTheme.typography.labelMedium)
                RangeSlider(
                    ages, { ages = it }, Modifier.weight(1f).padding(end = 8.dp), valueRange = 18f..99f,
                    onValueChangeFinished = { onApply(filter.copy(minAge = ages.start.toInt(), maxAge = ages.endInclusive.toInt())) },
                )
            }
        }
    }
}
