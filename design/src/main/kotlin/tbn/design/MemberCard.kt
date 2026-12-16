package tbn.design

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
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
import androidx.compose.ui.util.lerp
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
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

/**
 * Hosts the member card for profile pictures anywhere in [content]: a tap on one ([Avatar] with a uid) looks the
 * member up with [info] and grows the card out of the picture, as on the members grid and the map.
 */
@Composable
fun MemberCardHost(
    source: MemberCardSource,
    info: suspend (String) -> Member,
    distance: suspend (String) -> String?,
    onProfile: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    var opened by remember { mutableStateOf<Pair<Member, Rect>?>(null) }
    var photos by remember { mutableStateOf(emptyList<Photo>()) }
    var far by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val notify = LocalNotify.current
    // One lookup at a time: a second tap while the first is on its way does nothing.
    val opening = remember { booleanArrayOf(false) }
    val open = remember {
        { uid: String, at: Rect ->
            if (!opening[0]) scope.launch {
                opening[0] = true
                attempt({ notify(it) }) {
                    val m = info(uid)
                    photos = emptyList()
                    far = null
                    opened = m to at
                    launch { attempt({}) { photos = source.photos(uid) } }
                    launch { attempt({}) { far = distance(uid) } }
                }
                opening[0] = false
            }
            Unit
        }
    }
    CompositionLocalProvider(LocalOpenCard provides open) {
        Box(Modifier.fillMaxSize()) {
            content()
            BoxWithConstraints(Modifier.matchParentSize()) {
                val thumb = gridTile(maxWidth)
                DetailsOverlay(opened, { opened = null }) { m ->
                    MemberDetails(
                        m, far, photos, thumb, source.videoUrl, source.mediaSources(true),
                        { opened = null; onProfile(m.uid) }, { opened = null; source.onHashtag(it) }, { opened = null; source.onMessage(m.uid) },
                        source.toggleFavorite,
                    )
                }
            }
        }
    }
}

/** A grid tile's width for [width], as the members grid lays its tiles out (adaptive 116 dp cells, xs gaps and edges). */
fun gridTile(width: Dp): Dp {
    val available = width - Space.xs * 2
    val cols = ((available + Space.xs) / (116.dp + Space.xs)).toInt().coerceAtLeast(1)
    return (available - Space.xs * (cols - 1)) / cols
}
/** What the chat list tells about members, by member uid: the exact last connection, and unread messages. */
class ChatHints(val seen: Map<String, Long> = emptyMap(), val unread: Map<String, Int> = emptyMap())

/** Provided by the app from the chat cache; every card, row and tile reads it. */
val LocalChatHints = compositionLocalOf { ChatHints() }

private val agoHoursOrDays = Regex("(\\d+) (hour|day)s? ago")

/**
 * The exact moment a member was last online, when known: the site's minutes (to the minute), else the chat list's own
 * timestamp for a chat partner, taken only when it agrees with what the site says now ("2 hours ago": 2 to 3 h back).
 */
fun seenExact(m: Member, chatSeen: Long?): Long {
    if (m.seenAt > 0) return m.seenAt
    val t = chatSeen ?: return 0
    val ago = agoHoursOrDays.find(m.lastSeen) ?: return if (m.lastSeen.isEmpty()) t else 0
    val unit = if (ago.groupValues[2] == "hour") 3_600_000L else 86_400_000L
    val back = System.currentTimeMillis() - t
    val n = ago.groupValues[1].toLong()
    return if (back in n * unit - 60_000..(n + 1) * unit + 60_000) t else 0
}

/**
 * When the member was last online, one way everywhere: "Online"; the exact time where known ("Seen today 13:27", or in
 * [short] "13:27" today and "Mon 09:12" before); else the site's words ("Seen 2 hours ago", short "2 h").
 */
@Composable
fun seenLabel(m: Member, short: Boolean = false): String {
    val exact = seenExact(m, LocalChatHints.current.seen[m.uid])
    return when {
        m.presence == Presence.Online && (m.lastSeen.isEmpty() || "currently" in m.lastSeen) -> "Online"
        exact > 0 -> if (short) (if (DateUtils.isToday(exact)) hhmm(exact) else seenTime(exact)) else "Seen " + seenTime(exact)
        short -> m.lastSeenShort
        m.lastSeen.isNotEmpty() -> "Seen " + m.lastSeen.removePrefix("online ")
        else -> ""
    }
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

/**
 * The member card over a screen (the members grid, the map), for [opened] (a member and the bounds its tile or row had): a scrim, and the card growing out
 * of those bounds to its place beside them (below if it fits, else above), its content fading in once it has room.
 * Closing runs the same morph back into the tile. What is underneath never moves.
 */
@Composable
fun DetailsOverlay(opened: Pair<Member, Rect>?, onDismiss: () -> Unit, content: @Composable (Member) -> Unit) {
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
    // Read through derivedStateOf: the overlay recomposes when it appears or goes, not on every frame of the morph.
    val shown by remember { derivedStateOf { progress.value > 0f } }
    val (member, anchor) = last[0] ?: return
    if (opened == null && !shown) return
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
            .background(LocalPalette.current.scrim.copy(alpha = 0.32f))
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
) {
    val p = LocalPalette.current
    val discreet = LocalUiPrefs.current.discreet.on
    Column(Modifier.padding(vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(Modifier.padding(horizontal = Space.md)) {
            // The name side takes all the free width, so the last-seen label ends exactly at the card's edge (a spacer
            // sharing the width with the name left part of it unused, short of the edge), on the name's baseline.
            Row(Modifier.weight(1f).alignByBaseline(), verticalAlignment = Alignment.CenterVertically) {
                PresenceBadge(m.presence, size = DotSize.sm, ring = Color.Transparent)
                if (m.presence != Presence.Offline) Spacer(Modifier.width(6.dp))
                NameAge(m.name, m.age, Modifier.weight(1f, false), MaterialTheme.typography.titleMedium, uid = m.uid)
                Marks(m.copy(favorite = false), Modifier.padding(start = Space.sm))
                UnreadMark(LocalChatHints.current.unread[m.uid] ?: 0, Modifier.padding(start = Space.sm))
            }
            Text(
                seenLabel(m), Modifier.padding(start = Space.sm).alignByBaseline(), style = MaterialTheme.typography.labelMedium, maxLines = 1,
                color = if (m.presence == Presence.Online) p.online else p.textSecondary,
            )
        }
        LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val list = photos.ifEmpty { listOf(Photo("avatar", m.avatar, false)) }
            // The first tile keeps its place when the photos arrive, with the avatar (in memory from the grid) beneath the
            // first photo: no blank frame, no tile swapped out, which flickered once on every open.
            itemsIndexed(list, key = { i, ph -> if (i == 0) "lead" else ph.uid }) { i, ph ->
                Box(
                    Modifier.width(thumb).aspectRatio(0.8f).clip(CardShape).background(p.surface3)
                        .peek { PeekMedia(ph.url, ph.video, sources) { videoUrl(ph) } },
                ) {
                    if (i == 0 && ph.url != m.avatar) AsyncImage(m.avatar, null, Modifier.fillMaxSize().discreet(discreet, p.surface3), contentScale = ContentScale.Crop)
                    AsyncImage(ph.url, null, Modifier.fillMaxSize().discreet(discreet, p.surface3), contentScale = ContentScale.Crop)
                    if (ph.video) Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).size(28.dp).background(p.scrim, CircleShape), tint = p.onMedia)
                }
            }
        }
        // The facts and bio give way first when the card has little height: the bio then scrolls within its space.
        Column(Modifier.weight(1f, fill = false).padding(horizontal = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (distance != null) Chip(distance, Modifier.padding(end = Space.xs), compact = true)
                Text(
                    listOf(m.city, m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (m.presentation.isNotEmpty()) HashtagText(
                m.presentation, onTag, Modifier.weight(1f, fill = false).heightIn(max = 132.dp).verticalScroll(rememberScrollState()),
                MaterialTheme.typography.bodyMedium,
            )
        }
        Row(Modifier.padding(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            PillButton(Icons.AutoMirrored.Rounded.Chat, "Message", onMessage, filled = true, modifier = Modifier.weight(1f))
            PillButton(Icons.Rounded.Person, "Profile", onProfile, filled = false, modifier = Modifier.weight(1f))
            // A toggle, as on the profile page: filled heart in the accent when a favorite.
            var fav by remember(m.uid, m.favorite) { mutableStateOf(m.favorite) }
            var busy by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            PillButton(
                if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null, {
                    if (!busy) scope.launch {
                        busy = true
                        attempt({}) { fav = onFavorite(m.uid) }
                        busy = false
                    }
                }, filled = false, Modifier.width(56.dp), tint = if (fav) p.accent else null,
                description = if (fav) "Remove from favorites" else "Add to favorites",
            )
        }
    }
}

