package tbn.feature.members

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
class MembersViewModel(private val members: Members, private val stored: UiPrefs.Text, private val distanceSource: suspend (Boolean) -> Map<String, String>) : ViewModel() {
    /** Distance labels by uid; empty until known. */
    val distances = MutableStateFlow<Map<String, String>>(emptyMap())

    /** [refresh] fetches the positions again (a pull to refresh); otherwise the session's are used. */
    fun loadDistances(refresh: Boolean = false) {
        viewModelScope.launch { attempt({}) { distances.value = distanceSource(refresh) } }
    }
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
        loadDistances()
    }

    fun apply(f: MemberFilter) {
        if (f == filter.value) return
        filter.value = f
        stored.set(f.stored())
        loadDistances()
        pager.items.value = null
        pager.refresh()
        loadDistances()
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
    distances: suspend (Boolean) -> Map<String, String>,
    videoUrl: suspend (Photo) -> String,
    mediaSources: (Boolean) -> MediaSource.Factory,
    onMessage: (String) -> Unit,
    showFavorites: Int,
    visits: Int,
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
        PullToRefreshBox(pulled && loading && !l.isNullOrEmpty(), {
            pulled = true
            vm.pager.refresh()
            vm.loadDistances(refresh = true)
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
                        Box(Modifier.animateItem()) { if (asList) MemberRow(m, far[m.uid], isOpen, toggle) else MemberTile(m, far[m.uid], isOpen, toggle) }
                    }
                }
            }
            // Over the grid, which never moves: the card morphs out of the tapped tile and back into it.
            BoxWithConstraints(Modifier.matchParentSize()) {
                // The card's photos are the size of a grid tile, worked out as the adaptive grid does, in either view.
                val available = maxWidth - Space.xs * 2
                val cols = ((available + Space.xs) / (116.dp + Space.xs)).toInt().coerceAtLeast(1)
                val thumb = (available - Space.xs * (cols - 1)) / cols
                DetailsOverlay(opened, { opened = null }) { m ->
                    Details(
                        m, far[m.uid], photos[m.uid].orEmpty(), thumb, videoUrl, mediaSources(true),
                        { open?.invoke(m.uid) }, { word -> apply(filter.copy(keyword = word)) }, { onMessage(m.uid) },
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
private fun Header(filter: MemberFilter, onApply: (MemberFilter) -> Unit, visits: Int, onVisits: () -> Unit, onFilters: () -> Unit) {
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
            ControlButton(Icons.Rounded.Tune, if (filter.narrowed) "Filters, narrowed" else "Filters", onFilters, Modifier.padding(start = Space.xs), active = filter.narrowed)
            // Visits, counted like the chats: the site updates them as they happen.
            Box {
                ControlButton(Icons.Rounded.Visibility, if (visits > 0) "Visits, $visits new" else "Visits", onVisits)
                CountBadge(visits, Modifier.align(Alignment.TopEnd))
            }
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
private fun MemberTile(m: Member, distance: String?, open: Boolean, onClick: (Rect) -> Unit) {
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
            .clickable(interaction, ripple()) { at[0]?.let { onClick(it.boundsInRoot()) } }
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
                PresenceBadge(m.presence, size = 7.dp, ring = Color.White)
                Spacer(Modifier.width(Space.xs))
            }
            Text(m.name, Modifier.weight(1f, false), style = MaterialTheme.typography.labelLarge, color = p.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(Space.xs))
            Text(m.age, style = MaterialTheme.typography.labelMedium, color = p.onMedia.copy(alpha = 0.75f))
        }
        Column(Modifier.align(Alignment.TopStart).padding(Space.xs), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Badge(m)
            if (distance != null) MediaChip(distance)
        }
        Marks(m, Modifier.align(Alignment.TopEnd).padding(Space.xs))
        // The opened tile stays put and takes an accent rim while its card is up.
        val rim by animateFloatAsState(if (open) 1f else 0f, motion(), label = "rim")
        if (rim > 0f) Box(Modifier.matchParentSize().graphicsLayer { alpha = rim }.border(2.dp, p.accent, CardShape))
    }
}

/** Verified, premium, favorite: the marks a member carries, in one order everywhere. */
@Composable
private fun Marks(m: Member, modifier: Modifier = Modifier) {
    if (m.certified || m.premium || m.favorite) Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (m.certified) VerifiedBadge()
        if (m.premium) PremiumBadge()
        if (m.favorite) FavoriteBadge()
    }
}

@Composable
private fun MemberRow(m: Member, distance: String?, open: Boolean, onClick: (Rect) -> Unit) {
    val p = LocalPalette.current
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val tint by animateColorAsState(if (open) p.accentSoft else p.accentSoft.copy(alpha = 0f), motion(), label = "row")
    Column {
    Row(
        Modifier
            .onPlaced { at[0] = it }
            .fillMaxWidth()
            .background(tint)
            .clickable { at[0]?.let { onClick(it.boundsInRoot()) } }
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
                    NameAge(m.name, m.age, Modifier.weight(1f, false), uid = m.uid)
                    if (m.certified) Icon(Icons.Rounded.Verified, "Verified", Modifier.padding(start = Space.xs).size(IconSize.xs), tint = p.online)
                    if (m.premium) PremiumBadge(modifier = Modifier.padding(start = Space.xxs))
                    if (m.favorite) FavoriteBadge(modifier = Modifier.padding(start = Space.xxs))
                    Badge(m, Modifier.padding(start = Space.sm))
                }
                Text(
                    m.lastSeenShort, Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelMedium,
                    color = if (m.presence == Presence.Online) p.online else p.textSecondary, maxLines = 1,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (distance != null) Chip(distance, Modifier.padding(end = Space.xs), compact = true)
                Text(listOf(m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Divider(76.dp)
    }
}

/**
 * The card over the grid, for [opened] (a member and the bounds its tile or row had): a scrim, and the card growing out
 * of those bounds to its place beside them (below if it fits, else above), its content fading in once it has room.
 * Closing runs the same morph back into the tile. The grid underneath never moves.
 */
@Composable
private fun DetailsOverlay(opened: Pair<Member, Rect>?, onDismiss: () -> Unit, content: @Composable (Member) -> Unit) {
    val last = remember { arrayOfNulls<Pair<Member, Rect>>(1) }
    if (opened != null) last[0] = opened
    val progress = remember { Animatable(0f) }
    val effects = LocalEffects.current
    LaunchedEffect(opened) {
        if (opened != null) {
            progress.snapTo(0f)
            // No overshoot: a spring past 1 made the card swell beyond its place and shimmer back.
            if (effects) progress.animateTo(1f, tween(300, easing = MotionEasing)) else progress.snapTo(1f)
        } else if (effects) progress.animateTo(0f, tween(220, easing = MotionEasing)) else progress.snapTo(0f)
    }
    val (member, anchor) = last[0] ?: return
    if (opened == null && progress.value == 0f) return
    BackHandler(opened != null, onDismiss)
    // The card's place and the anchor, both in this overlay's coordinates; written at placement, read when drawing.
    val frame = remember { floatArrayOf(0f, 0f, 1f, 1f) }
    val from = remember { floatArrayOf(0f, 0f, 1f, 1f) }
    val margin = with(LocalDensity.current) { Space.md.toPx() }
    // The nav bar floats over the bottom of this area: the card stays above it.
    val navBar = with(LocalDensity.current) { LocalBottomInset.current.toPx() }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }
            .background(Color.Black.copy(alpha = 0.32f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
    )
    Layout({
        Box(
            Modifier
                .graphicsLayer {
                    val t = progress.value
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = lerp(from[2] / frame[2], 1f, t)
                    scaleY = lerp(from[3] / frame[3], 1f, t)
                    translationX = lerp(from[0] - frame[0], 0f, t)
                    translationY = lerp(from[1] - frame[1], 0f, t)
                    shape = CardShape
                    clip = true
                }
                .layer(Level.Overlay, CardShape)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Box(Modifier.graphicsLayer { alpha = ((progress.value - 0.35f) / 0.65f).coerceIn(0f, 1f) }) { content(member) }
        }
    }) { measurables, constraints ->
        val width = (constraints.maxWidth - 2 * margin).toInt().coerceAtMost(ReadableWidth.roundToPx())
        val usable = constraints.maxHeight - navBar
        val card = measurables.first().measure(Constraints(width, width, 0, (usable - 2 * margin).toInt().coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val o = coordinates?.positionInRoot() ?: Offset.Zero
            val a = anchor.translate(-o.x, -o.y)
            // Below the tile when it fits above the nav bar, else above the tile, else wherever there is most room.
            val below = a.bottom + margin / 2
            val above = a.top - margin / 2 - card.height
            val top = when {
                below + card.height <= usable - margin -> below
                above >= margin -> above
                else -> if (usable - a.bottom > a.top) usable - margin - card.height else margin
            }.coerceIn(margin, (usable - margin - card.height).coerceAtLeast(margin))
            val left = (constraints.maxWidth - width) / 2f
            frame[0] = left; frame[1] = top; frame[2] = width.toFloat(); frame[3] = card.height.toFloat().coerceAtLeast(1f)
            from[0] = a.left; from[1] = a.top; from[2] = a.width; from[3] = a.height
            card.place(left.toInt(), top.toInt())
        }
    }
}

/**
 * The opened member, compact: marks and last seen, a strip of photos (press and hold one to see it large, videos muted),
 * the facts on one line, the bio, and two actions.
 */
@Composable
private fun Details(
    m: Member,
    distance: String?,
    photos: List<Photo>,
    thumb: Dp,
    videoUrl: suspend (Photo) -> String,
    sources: MediaSource.Factory,
    onProfile: () -> Unit,
    onTag: (String) -> Unit,
    onMessage: () -> Unit,
) {
    val p = LocalPalette.current
    val discreet = LocalUiPrefs.current.discreet.on
    Column(Modifier.padding(vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(Modifier.padding(horizontal = Space.md), verticalAlignment = Alignment.CenterVertically) {
            PresenceBadge(m.presence, size = 8.dp, ring = Color.Transparent)
            if (m.presence != Presence.Offline) Spacer(Modifier.width(6.dp))
            NameAge(m.name, m.age, Modifier.weight(1f, false), MaterialTheme.typography.titleMedium, uid = m.uid)
            Marks(m, Modifier.padding(start = Space.sm))
            Spacer(Modifier.weight(1f))
            Text(m.lastSeenShort, style = MaterialTheme.typography.labelMedium, color = if (m.presence == Presence.Online) p.online else p.textSecondary)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val list = photos.ifEmpty { listOf(Photo("avatar", m.avatar, false)) }
            items(list, key = { it.uid }) { ph ->
                Box(
                    Modifier.width(thumb).aspectRatio(0.8f).clip(CardShape).background(p.surface3)
                        .peek { PeekMedia(ph.url, ph.video, sources) { videoUrl(ph) } },
                ) {
                    AsyncImage(ph.url, null, Modifier.fillMaxSize().discreet(discreet, p.surface3), contentScale = ContentScale.Crop)
                    if (ph.video) Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).size(28.dp).background(p.scrim, CircleShape), tint = p.onMedia)
                }
            }
        }
        Column(Modifier.padding(horizontal = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (distance != null) Chip(distance, Modifier.padding(end = Space.xs), compact = true)
                Text(
                    listOf(m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (m.presentation.isNotEmpty()) HashtagText(m.presentation, onTag, Modifier.heightIn(max = 88.dp), MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.padding(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            ActionPill(Icons.AutoMirrored.Rounded.Chat, "Message", onMessage, filled = true, modifier = Modifier.weight(1f))
            ActionPill(Icons.Rounded.Person, "Profile", onProfile, filled = false, modifier = Modifier.weight(1f))
        }
    }
}

/** A compact action button: filled accent for the main one, outlined for the other. */
@Composable
private fun ActionPill(icon: ImageVector, label: String, onClick: () -> Unit, filled: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(interaction)
            .height(38.dp)
            .clip(CircleShape)
            .background(if (filled) p.accent else Color.Transparent)
            .border(Hairline, if (filled) p.accent else p.border, CircleShape)
            .clickable(interaction, ripple(), role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(IconSize.sm), tint = if (filled) p.onAccent else p.text)
        Spacer(Modifier.width(Space.xs))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (filled) p.onAccent else p.text)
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

