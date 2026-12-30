package tbn.design

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import tbn.core.Member
import tbn.core.Social

// What every row, tile and card says about a member beside the member itself.

/** Opens the member card over the screen for a member's uid and the bounds of what was tapped (a profile picture). */
val LocalOpenCard = staticCompositionLocalOf<((String, Rect) -> Unit)?> { null }

/** A member by uid where only the uid is known (a video's uploader): picture and presence, as the card's lookup has them. */
val LocalMemberOf = staticCompositionLocalOf<suspend (String) -> Member?> { { null } }

/** How far a member is, as shown: [known] at once, null while their position is not in memory; [find] asks the site then, null when they show none. */
class MemberDistance(val known: (String) -> String?, val find: suspend (String) -> String?)

/** The member for [uid], null until looked up (or when the lookup fails). */
@Composable
fun memberOf(uid: String): Member? {
    val of = LocalMemberOf.current
    return produceState<Member?>(null, uid) { value = of(uid) }.value
}

/** A grid tile's width for [width], as the members grid lays its tiles out (adaptive cells, xs gaps and edges). */
@Composable
fun gridTile(width: Dp): Dp {
    val available = width - Space.xs * 2
    val cols = ((available + Space.xs) / (Grid.member + Space.xs)).toInt().coerceAtLeast(1)
    return (available - Space.xs * (cols - 1)) / cols
}

/** What the cache tells about members, by member uid: from the chat list the exact last connection and unread messages, from profiles opened the linked accounts. */
data class ChatHints(val seen: Map<String, Long> = emptyMap(), val unread: Map<String, Int> = emptyMap(), val socials: Map<String, List<Social>> = emptyMap())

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

/** Moderator or boosted, verified, premium, favorite: the marks a member carries, in one order everywhere. */
@Composable
fun Marks(m: Member, modifier: Modifier = Modifier) {
    if (m.rank > 0 || m.certified || m.premium || m.favorite) Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (m.rank > 0) RankBadge(m.rank)
        if (m.certified) VerifiedBadge()
        if (m.premium) PremiumBadge()
        if (m.favorite) FavoriteBadge()
    }
}
