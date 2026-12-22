package tbn.design

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tbn.core.favoriteChanged
import tbn.core.Member
import tbn.core.Photo
import tbn.core.Presence

/** What the member card needs besides the member, where it is opened outside the members grid (the map). */
class MemberCardSource(
    val photos: suspend (String) -> List<Photo>,
    val videoUrl: suspend (Photo) -> String,
    val mediaSources: (Boolean) -> MediaSource.Factory,
    val toggleFavorite: suspend (String) -> Boolean,
    val onMessage: (String) -> Unit,
    val onHashtag: (String) -> Unit,
)

/** Opens the member card over the screen for a member's uid and the bounds of what was tapped (a profile picture). */
val LocalOpenCard = staticCompositionLocalOf<((String, Rect) -> Unit)?> { null }

/** A member by uid where only the uid is known (a video's uploader): picture and presence, as the card's lookup has them. */
val LocalMemberOf = staticCompositionLocalOf<suspend (String) -> Member?> { { null } }

/** The member for [uid], null until looked up (or when the lookup fails). */
@Composable
fun memberOf(uid: String): Member? {
    val of = LocalMemberOf.current
    return produceState<Member?>(null, uid) { value = of(uid) }.value
}

/** Hosts the member card for profile pictures anywhere in [content] ([Avatar] with a uid opens it), until [place] changes. */
@Composable
fun MemberCardHost(
    source: MemberCardSource,
    info: suspend (String) -> Member,
    distance: suspend (String) -> String?,
    onProfile: (String) -> Unit,
    place: Any,
    content: @Composable () -> Unit,
) {
    var opened by remember { mutableStateOf<Pair<Member, Rect>?>(null) }
    var photos by remember { mutableStateOf(emptyList<Photo>()) }
    var far by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val notify = LocalNotify.current
    // The last touch wins: any other while a member is still being looked up drops that lookup, so its card never lands on
    // what was opened meanwhile. A failure shows in the notice bar.
    val lookup = remember { arrayOfNulls<Job>(1) }
    val open = remember {
        { uid: String, at: Rect ->
            lookup[0]?.cancel()
            lookup[0] = scope.launch {
                attempt(notify) {
                    val m = info(uid)
                    photos = emptyList()
                    far = null
                    opened = m to at
                    launch { attempt({}) { photos = source.photos(uid) } }
                    launch { attempt({}) { far = distance(uid) } }
                }
            }
            Unit
        }
    }
    // Elsewhere, however the user got there (back, a notification): the card belonged to where it was opened.
    LaunchedEffect(place) {
        lookup[0]?.cancel()
        opened = null
    }
    // A fresher copy of the open member (its refresh, a favorite toggled anywhere) replaces the one shown.
    fun update(m: Member) {
        opened = opened?.let { (o, at) -> if (o.uid == m.uid) m to at else o to at }
    }
    LaunchedEffect(Unit) { favoriteChanged.collect { (uid, on) -> opened?.first?.takeIf { it.uid == uid }?.let { update(it.copy(favorite = on)) } } }
    // The same lookup for pictures that know only a uid; each member asked once a session.
    val known = remember { HashMap<String, Member>() }
    val memberOf: suspend (String) -> Member? = remember {
        { uid ->
            known[uid] ?: run {
                var m: Member? = null
                attempt({}) { m = info(uid) }
                m?.also { known[uid] = it }
            }
        }
    }
    CompositionLocalProvider(LocalOpenCard provides open, LocalMemberOf provides memberOf) {
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // With the card open, the same job is loading its photos.
                    if (opened == null) lookup[0]?.cancel()
                }
            },
        ) {
            content()
            BoxWithConstraints(Modifier.matchParentSize()) {
                val thumb = gridTile(maxWidth)
                DetailsOverlay(opened, { opened = null }) { m ->
                    MemberDetails(
                        m, far, photos, thumb, source.videoUrl, source.mediaSources(true),
                        { opened = null; onProfile(m.uid) }, { opened = null; source.onHashtag(it) }, { opened = null; source.onMessage(m.uid) },
                        source.toggleFavorite, { update(info(m.uid)) }, fresh = true,
                    )
                }
            }
        }
    }
}

/** A grid tile's width for [width], as the members grid lays its tiles out (adaptive cells, xs gaps and edges). */
@Composable
fun gridTile(width: Dp): Dp {
    val available = width - Space.xs * 2
    val cols = ((available + Space.xs) / (Grid.member + Space.xs)).toInt().coerceAtLeast(1)
    return (available - Space.xs * (cols - 1)) / cols
}

/** What the chat list tells about members, by member uid: the exact last connection, and unread messages. */
data class ChatHints(val seen: Map<String, Long> = emptyMap(), val unread: Map<String, Int> = emptyMap())

/** Provided by the app from the chat cache; every card, row and tile reads it. */
val LocalChatHints = staticCompositionLocalOf<State<ChatHints>> { mutableStateOf(ChatHints()) }

/** Read where shown: a chat write then recomposes the marks that use it, not the screens around them. */
@Composable
fun chatHints() = LocalChatHints.current.value

/** "Now" (available now) or "New", right after the age: on the tile, the row and the card alike. */
@Composable
fun NowNew(m: Member, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    if (m.availableNow || m.isNew) Chip(if (m.availableNow) "Now" else "New", modifier, compact = true, fill = if (m.availableNow) p.online else p.accent)
}

/** Verified, premium, favorite: the marks a member carries, in one order everywhere. */
@Composable
fun Marks(m: Member, modifier: Modifier = Modifier) {
    if (m.certified || m.premium || m.favorite) Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (m.certified) VerifiedBadge()
        if (m.premium) PremiumBadge()
        if (m.favorite) FavoriteBadge()
    }
}

/** The member card over a screen, grown out of the bounds in [opened] and back into them; what is under it never moves. */
@Composable
fun DetailsOverlay(opened: Pair<Member, Rect>?, onDismiss: () -> Unit, content: @Composable (Member) -> Unit) {
    val last = remember { arrayOfNulls<Pair<Member, Rect>>(1) }
    if (opened != null) last[0] = opened
    val progress = remember { Animatable(0f) }
    // Keyed on the member: a fresher copy of the one open updates the card in place instead of growing it again.
    LaunchedEffect(opened?.first?.uid) {
        if (opened != null) {
            progress.snapTo(0f)
            // No overshoot: a spring past 1 made the card swell beyond its place and shimmer back.
            progress.animateTo(1f, motion(300))
        } else progress.animateTo(0f, motion())
    }
    // Read through derivedStateOf: the overlay recomposes when it appears or goes, not on every frame of the morph.
    val shown by remember { derivedStateOf { progress.value > 0f } }
    val (member, anchor) = last[0] ?: return
    if (opened == null && !shown) return
    Back(opened != null, onDismiss)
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
            .background(LocalPalette.current.scrim.copy(alpha = 0.32f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
    )
    Layout({
        Box(
            Modifier
                .graphicsLayer {
                    val t = progress.value
                    // Faded in over the first fifth and out over the last: at the tile's size the bare card surface
                    // would stand over the photo for a frame, a dark flash.
                    alpha = (t / 0.2f).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = lerp(from[2] / frame[2], 1f, t)
                    scaleY = lerp(from[3] / frame[3], 1f, t)
                    translationX = lerp(from[0] - frame[0], 0f, t)
                    translationY = lerp(from[1] - frame[1], 0f, t)
                    shape = CardShape
                    clip = true
                }
                .layer(Level.Overlay, CardShape)
                // What the bio's scroll leaves over at its ends stops here: no pull-to-refresh of the list behind.
                .nestedScroll(Swallow)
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

/** The opened member: name, marks and last seen, a strip of photos, the facts, the bio and the actions. */
@Composable
fun MemberDetails(
    m: Member,
    distance: String?,
    photos: List<Photo>,
    thumb: Dp,
    videoUrl: suspend (Photo) -> String,
    sources: MediaSource.Factory,
    onProfile: () -> Unit,
    onTag: (String) -> Unit,
    onMessage: () -> Unit,
    /** Toggles the favorite; answers whether it now is one. */
    onFavorite: suspend (String) -> Boolean,
    /** Fetches the member again into what [m] comes from. */
    refresh: suspend () -> Unit,
    /** [m] was fetched just now: the first refresh waits its turn. */
    fresh: Boolean = false,
) {
    val p = LocalPalette.current
    // While open and in sight: the member as the site has it now (status, last seen, favorite), and again every minute.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(m.uid) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (fresh) delay(CARD_REFRESH_MS)
            while (true) {
                attempt({}) { refresh() }
                delay(CARD_REFRESH_MS)
            }
        }
    }
    val head: @Composable () -> Unit = {
        Row(Modifier.padding(horizontal = Space.md)) {
            // The name side takes all the free width, so the last-seen label ends exactly at the card's edge (a spacer
            // sharing the width with the name left part of it unused, short of the edge), on the name's baseline.
            Row(Modifier.weight(1f).alignByBaseline(), verticalAlignment = Alignment.CenterVertically) {
                PresenceBadge(m.presence, size = DotSize.sm, ring = Color.Transparent)
                if (m.presence != Presence.Offline) Spacer(Modifier.width(6.dp))
                NameAge(m.name, m.age, Modifier.weight(1f, false), MaterialTheme.typography.titleMedium, uid = m.uid)
                NowNew(m, Modifier.padding(start = Space.sm))
                Marks(m.copy(favorite = false), Modifier.padding(start = Space.sm))
                UnreadMark(chatHints().unread[m.uid] ?: 0, Modifier.padding(start = Space.sm))
            }
            Text(
                seenLabel(m), Modifier.padding(start = Space.sm).alignByBaseline(), style = MaterialTheme.typography.labelMedium, maxLines = 1,
                color = if (m.presence == Presence.Online) p.online else p.textSecondary,
            )
        }
    }
    val strip: @Composable (Modifier, Dp) -> Unit = { modifier, tile ->
        LazyRow(modifier, contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val list = photos.ifEmpty { listOf(Photo("avatar", m.avatar, false)) }
            // The first tile keeps its place when the photos arrive, with the avatar (in memory from the grid) beneath the
            // first photo: no blank frame, no tile swapped out, which flickered once on every open.
            itemsIndexed(list, key = { i, ph -> if (i == 0) "lead" else ph.uid }) { i, ph ->
                Box(
                    Modifier.size(tile).clip(CardShape).background(p.surface3)
                        .peek { PeekMedia(ph.url, ph.video, sources) { videoUrl(ph) } },
                ) {
                    if (i == 0 && ph.url != m.avatar) AsyncImage(peopleImage(m.avatar), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    // Whole medium copies, cut only by the tile: the press-and-hold preview starts from this one, in memory.
                    AsyncImage(peopleImage(photoFile(ph.url, "medium")), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    if (ph.video) Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).size(28.dp).background(p.scrim, CircleShape), tint = p.onMedia)
                }
            }
        }
    }
    val facts: @Composable ColumnScope.() -> Unit = {
        // The facts and bio give way first when the card has little height: the bio then scrolls within its space.
        Column(Modifier.weight(1f, fill = false).padding(horizontal = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (distance != null) Chip(distance, Modifier.padding(end = Space.xs), compact = true)
                Text(
                    listOf(m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            SocialAccounts(m.socials, Modifier.padding(vertical = Space.xxs))
            if (m.presentation.isNotEmpty()) HashtagText(
                m.presentation, onTag, Modifier.weight(1f, fill = false).heightIn(max = 132.dp).verticalScroll(rememberScrollState()),
                MaterialTheme.typography.bodyMedium,
            )
        }
    }
    val actions: @Composable () -> Unit = {
        Row(Modifier.padding(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            // One's own card: the profile only.
            if (m.uid == LocalMyUid.current) return@Row PillButton(Icons.Rounded.Person, "Profile", onProfile, filled = true, modifier = Modifier.weight(1f))
            PillButton(Icons.AutoMirrored.Rounded.Chat, "Message", onMessage, filled = true, modifier = Modifier.weight(1f))
            PillButton(Icons.Rounded.Person, "Profile", onProfile, filled = false, modifier = Modifier.weight(1f))
            // A toggle, as on the profile page: filled heart in the accent when a favorite.
            // Flips at once; the requests run one after another on the screen's scope, so closing the card cancels none, and
            // the last answer sets the heart. A failure flips it back and says why.
            var fav by remember(m.uid, m.favorite) { mutableStateOf(m.favorite) }
            val scope = LocalLifecycleOwner.current.lifecycleScope
            val notify = LocalNotify.current
            val queue = remember { Mutex() }
            val pending = remember { intArrayOf(0) }
            PillButton(
                if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null, {
                    fav = !fav
                    pending[0]++
                    scope.launch {
                        queue.withLock {
                            attempt({ fav = !fav; notify(it) }) { onFavorite(m.uid).let { if (pending[0] == 1) fav = it } }
                            pending[0]--
                        }
                    }
                },
                filled = false, Modifier.width(56.dp), tint = if (fav) p.accentInk else null,
                description = if (fav) "Remove from favorites" else "Add to favorites",
            )
        }
    }
    // On a wide screen, where height is short, the photos stand beside the rest.
    if (isWide()) Row(Modifier.padding(vertical = Space.md)) {
        strip(Modifier.widthIn(max = widthShare(0.38f, WideTile * 1.75f)), WideTile)
        Column(Modifier.weight(1f).height(WideTile), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                head()
                facts()
            }
            actions()
        }
    } else Column(Modifier.padding(vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        head()
        strip(Modifier, thumb)
        facts()
        actions()
    }
}

/** A photo in the wide card: with it the card fits between the header and the foot of a phone on its side. */
private val WideTile = 200.dp

private const val CARD_REFRESH_MS = 60_000L

/** Takes whatever scroll and fling its children leave over, so nothing reaches the scrollables around. */
private object Swallow : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
}