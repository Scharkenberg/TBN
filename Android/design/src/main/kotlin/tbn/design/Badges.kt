
package tbn.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import android.graphics.Bitmap
import androidx.core.graphics.scale
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.PI
import kotlin.math.sin
import tbn.core.MODERATOR
import tbn.core.Presence

// Marks of a person: avatar, presence, badges, name and age, chips, counts, ticks.

@Composable
fun StatusDot(presence: Presence, modifier: Modifier = Modifier, size: Dp = DotSize.sm) {
    val p = LocalPalette.current
    Canvas(modifier.size(size).clearAndSetSemantics { contentDescription = presence.label() }) {
        drawCircle(presence.color(p))
    }
}


fun Presence.color(p: Palette) = when (this) {
    Presence.Online -> p.online
    Presence.Recent -> p.recent
    Presence.Offline -> p.offline
}


/**
 * The premium mark: a white diamond on an accent disc with a rim in the theme's background, like the presence dots.
 * The diamond's mass sits in its wide top, so it is set a little low to look centred.
 */
@Composable
fun PremiumBadge(size: Dp = IconSize.sm, modifier: Modifier = Modifier) = BadgeDisc(size, LocalPalette.current.accent, modifier) {
    Icon(Icons.Rounded.Diamond, "Premium", Modifier.offset(y = size * 0.05f).size(size * 0.74f), tint = LocalPalette.current.onAccent)
}


/** A favourite: a white heart on the accent disc, beside the verified and premium marks. */
@Composable
fun FavoriteBadge(size: Dp = IconSize.sm, modifier: Modifier = Modifier) = BadgeDisc(size, LocalPalette.current.accent, modifier) {
    Icon(Icons.Rounded.Favorite, "Favorite", Modifier.size(size * 0.62f), tint = LocalPalette.current.onAccent)
}


/** What the site says of [rank] above 0: a moderator, or a member on top of the lists for a while. */
fun rankLabel(rank: Int) = if (rank == MODERATOR) "Moderator" else "Boosted"

fun rankIcon(rank: Int) = if (rank == MODERATOR) Icons.Rounded.Shield else Icons.Rounded.RocketLaunch

/** A moderator's shield or a boosted member's rocket, beside the other marks. */
@Composable
fun RankBadge(rank: Int, size: Dp = IconSize.sm, modifier: Modifier = Modifier) = BadgeDisc(size, LocalPalette.current.accent, modifier) {
    Icon(rankIcon(rank), rankLabel(rank), Modifier.size(size * 0.68f), tint = LocalPalette.current.onAccent)
}


/** The verified seal on a photo: white on a dark disc, so it reads on any picture and in every theme. */
@Composable
fun VerifiedBadge(size: Dp = IconSize.sm, modifier: Modifier = Modifier) = BadgeDisc(size, Color.Black.copy(alpha = 0.75f), modifier) {
    Icon(Icons.Rounded.Verified, "Verified", Modifier.size(size * 0.86f), tint = LocalPalette.current.onMedia)
}


/** One disc for every badge: [fill] inside a 1 dp rim of the theme's background. */
@Composable
private fun BadgeDisc(size: Dp, fill: Color, modifier: Modifier, mark: @Composable () -> Unit) = Box(
    modifier.size(size).background(LocalPalette.current.background, CircleShape).padding(1.dp).background(fill, CircleShape),
    contentAlignment = Alignment.Center,
) { mark() }


/** Hidden when offline. */
@Composable
fun PresenceBadge(presence: Presence, modifier: Modifier = Modifier, size: Dp = DotSize.sm, ring: Color = LocalPalette.current.background) {
    if (presence == Presence.Offline) return
    StatusDot(presence, modifier.background(ring, CircleShape).padding(size / 5), size)
}


fun Presence.label() = when (this) {
    Presence.Online -> "Online"
    Presence.Recent -> "Active today"
    Presence.Offline -> "Offline"
}


@Composable
fun Avatar(url: String, presence: Presence?, size: Dp, modifier: Modifier = Modifier, uid: String? = null) {
    val p = LocalPalette.current
    // With a uid, a tap opens the member card, grown out of the picture.
    val card = LocalOpenCard.current
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // No clip on the frame: the presence dot sits on its edge. The ripple is drawn round, unbounded, at the picture's size.
    val tap = if (uid == null || card == null) Modifier else Modifier.onPlaced { at[0] = it }
        .clickable(remember { MutableInteractionSource() }, ripple(bounded = false, radius = size / 2), role = Role.Button) {
            at[0]?.let { card(uid, it.boundsInRoot()) }
        }.semantics { contentDescription = "Profile card" }
    Box(modifier.size(size).then(tap)) {
        AsyncImage(peopleImage(url), null, Modifier.size(size).clip(CircleShape).background(p.surface3).border(Hairline, p.border.copy(alpha = 0.7f), CircleShape), contentScale = ContentScale.Crop)
        if (presence != null) PresenceBadge(presence, Modifier.align(Alignment.BottomEnd), if (size > 40.dp) DotSize.md else DotSize.sm)
    }
}


@Composable
fun AgeBadge(age: String) {
    if (age.isEmpty()) return
    Chip(age, emphasis = true, compact = true)
}


/**
 * The one small tag: ages, places, Now and New, distances, durations, counts. Its text and 1 dp above and below make it as
 * high as the badges beside it ([IconSize.sm]); round for counts.
 */
fun Modifier.tag(fill: Color, rim: Color = fill, shape: Shape = RoundedCornerShape(Radius.xs)) =
    background(fill, shape).border(Hairline, rim, shape).padding(horizontal = 5.dp, vertical = 1.dp)

/** A [tag] over a photo: the media scrim with a faint rim, so it reads on any picture. */
@Composable
fun Modifier.mediaTag(): Modifier = LocalPalette.current.let { tag(it.scrim, it.onMedia.copy(alpha = 0.35f)) }

/** A count, round, in the accent. */
@Composable
fun CountTag(n: Int, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.labelSmall) {
    val p = LocalPalette.current
    Text(
        countLabel(n.toLong()), modifier.tag(p.accent, shape = CircleShape).widthIn(min = 6.dp), color = p.onAccent, textAlign = TextAlign.Center,
        style = style, maxLines = 1, softWrap = false,
    )
}


/**
 * A fact as a chip (role, mobility, HIV status, age). A hairline rim keeps it visible in every theme, also where the
 * fill matches the page; [emphasis] (the age) takes the accent's tint and rim. Text is the theme's text colour.
 */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, emphasis: Boolean = false, compact: Boolean = false, fill: Color? = null) {
    val p = LocalPalette.current
    val back = fill ?: if (emphasis) p.accentSoft else p.surface3
    val rim = fill ?: if (emphasis) p.accentInk.copy(alpha = 0.6f) else p.border
    val shape = RoundedCornerShape(Radius.sm)
    FitText(
        text,
        if (compact) modifier.tag(back, rim)
        else modifier.background(sheen(back, p.text, 0.06f), shape).border(Hairline, rim, shape).padding(horizontal = 7.dp, vertical = 3.dp),
        style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
        // [fill]: a solid marker (Now, New), its text in whichever ink stands out on it.
        color = if (fill != null) inkOn(fill) else p.text,
        hold = true,
    )
}


@Composable
fun NameAge(name: String, age: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleSmall, uid: String? = null) {
    // With a uid the name is a link to that profile, everywhere names show.
    val open = LocalOpenProfile.current
    val link = if (uid != null && open != null) Modifier.clip(RoundedCornerShape(Radius.xs)).clickable(role = Role.Button, onClickLabel = "Profile") { open(uid) } else Modifier
    // The link covers the name and the age chip only, not the space the row is given around them.
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f, false).then(link), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            FitText(name, Modifier.weight(1f, false), style)
            AgeBadge(age)
        }
    }
}


/** Opens a member's profile on the app's page stack; the app provides it. */
val LocalOpenProfile = staticCompositionLocalOf<((String) -> Unit)?> { null }

/**
 * Where members are, for chat rows and headers, provided by the app: by uid (given with its last activity, now if online),
 * their city, else how far they are where already known. Without ask, only what is kept; with it, the site is asked for
 * what may have changed.
 */
val LocalPlaces = staticCompositionLocalOf<suspend (Map<String, Long>, Boolean) -> Map<String, String>> { { _, _ -> emptyMap() } }

/** The signed-in member's uid: cards and menus offer no message, favorite, flash, block or report to oneself. */
val LocalMyUid = staticCompositionLocalOf { "" }


/** An unread count on an icon, which stays to be seen: [countLabel] digits, accent pill, popping in and out. */
@Composable
fun CountBadge(n: Int, modifier: Modifier = Modifier) {
    androidx.compose.animation.AnimatedVisibility(n > 0, modifier, enter = PopIn, exit = PopOut) {
        AnimatedContent(n, label = "badge", transitionSpec = { (slideInVertically(pop()) { it / 2 } + fadeIn(motion(120))) togetherWith fadeOut(motion(60)) }) { CountTag(it, style = MaterialTheme.typography.labelSmall.atMost(1.15f)) }
    }
}


/** A 16 px copy smoothed at 48 px: as soft across the whole screen as on an avatar, where 16 px alone show their grid. */
private object Haze : Transformation() {
    override val cacheKey = "haze"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = 48
        val h = (w * input.height / input.width).coerceIn(16, 144)
        var from = IntArray(w * h)
        var to = IntArray(w * h)
        input.scale(w, h).getPixels(from, 0, w, 0, 0, w, h)
        // The mean of 7 pixels, twice each way: close to a Gaussian.
        repeat(4) { pass ->
            val across = pass % 2 == 0
            for (y in 0 until h) for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (d in -3..3) {
                    val c = if (across) from[y * w + (x + d).coerceIn(0, w - 1)] else from[(y + d).coerceIn(0, h - 1) * w + x]
                    r += c shr 16 and 255
                    g += c shr 8 and 255
                    b += c and 255
                }
                to[y * w + x] = (255 shl 24) or (r / 7 shl 16) or (g / 7 shl 8) or b / 7
            }
            from = to.also { to = from }
        }
        return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
    }
}

/**
 * A picture of people: in discreet mode its [Haze], mere colours (no layer per image, every Android), the same everywhere: the site's
 * own censored files are pixelated instead.
 * The site signs picture links anew with each answer; the copy in memory under the unsigned link stays shown while a
 * re-signed link loads, so a refreshed list or card never blinks empty. Not in discreet mode: that copy may be sharp,
 * and would also do for the small one, which has a memory key of its own.
 */
@Composable
fun peopleImage(url: String): Any {
    // Censored links keep the haze without it: one to view once, or left over until the plain one is there.
    val discreet = LocalUiPrefs.current.discreet.on || "/censored." in url
    val context = LocalContext.current
    return remember(url, discreet) {
        ImageRequest.Builder(context).data(url).apply { if (discreet) size(16).transformations(Haze).memoryCacheKey(url.substringBefore('?') + "#16") else placeholderMemoryCacheKey(url.substringBefore('?')) }.build()
    }
}


/** Text on a [mediaTag]. */
@Composable
fun MediaChip(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    FitText(
        text,
        modifier.mediaTag(),
        style = MaterialTheme.typography.labelSmall, color = p.onMedia, hold = true,
    )
}


@Composable
fun TypingDots() {
    val effects = LocalEffects.current
    val color = LocalPalette.current.textSecondary
    val phase = if (effects) rememberInfiniteTransition(label = "typing").animateFloat(0f, 3f, infiniteRepeatable(tween(1050), RepeatMode.Restart), label = "dots") else null
    Canvas(Modifier.size(22.dp, 8.dp).clearAndSetSemantics { contentDescription = "Typing" }) {
        val t = phase?.value ?: 0f
        val r = size.height / 2.6f
        for (i in 0..2) {
            val d = (t - i + 3f) % 3f
            val lift = if (phase != null && d < 1f) sin(d * PI).toFloat() else 0f
            drawCircle(color.copy(alpha = 0.45f + 0.55f * lift), r, Offset(r + i * (size.width - 2 * r) / 2, size.height / 2 - lift * r * 0.8f))
        }
    }
}


/** One check for sent, two for read; the marks are centred in whatever size the caller gives. */
@Composable
fun Ticks(read: Boolean, modifier: Modifier = Modifier.size(14.dp, 9.dp)) {
    val color = if (read) LocalPalette.current.accentInk else LocalPalette.current.textSecondary
    Canvas(modifier.clearAndSetSemantics { contentDescription = if (read) "Read" else "Sent" }) {
        val w = 1.4.dp.toPx()
        val h = minOf(size.height, 9.dp.toPx())
        val glyph = h * 0.95f
        val gap = h * 0.5f
        val total = if (read) glyph + gap else glyph
        val x0 = (size.width - total) / 2
        val y0 = (size.height - h) / 2
        fun check(dx: Float) {
            drawLine(color, Offset(x0 + dx, y0 + h * 0.55f), Offset(x0 + dx + h * 0.35f, y0 + h * 0.9f), w, StrokeCap.Round)
            drawLine(color, Offset(x0 + dx + h * 0.35f, y0 + h * 0.9f), Offset(x0 + dx + glyph, y0 + h * 0.1f), w, StrokeCap.Round)
        }
        check(0f)
        if (read) check(gap)
    }
}

/**
 * Unread messages from a member, quietly: a small chat glyph and the count, in the accent on a page or on the media
 * scrim over a photo ([onMedia]). Nothing when there are none.
 */
@Composable
fun UnreadMark(n: Int, modifier: Modifier = Modifier, onMedia: Boolean = false) {
    if (n <= 0) return
    val p = LocalPalette.current
    val ink = if (onMedia) p.onMedia else p.accentInk
    Row(
        modifier.then(if (onMedia) Modifier.mediaTag() else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = "$n unread" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Rounded.Chat, null, Modifier.size(11.dp), tint = ink)
        Text(" " + countLabel(n.toLong()), style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1)
    }
}
