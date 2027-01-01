package tbn.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One value per role. */
object Radius {
    val xs = 4.dp // badges, ticks
    val sm = 8.dp // chips inside cards, thumbnails
    val md = 12.dp // cards, fields, groups, menus, tiles
    val lg = 18.dp // dialogs, sheets, floating panels
    val bubble = 16.dp // chat bubbles; 4 dp (xs) where a bubble joins its neighbour
}

object Space {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 6.dp
    val md = 8.dp
    val lg = 12.dp
    val row = 14.dp // list row inset
    val xl = 16.dp
    val xxl = 24.dp
}

object IconSize {
    val xs = 14.dp // inline with text: stars
    val sm = 16.dp // badges, as high as a tag
    val md = 20.dp
    val lg = 22.dp
}

/** Avatars by place: peeks (xs), headers and comments (sm), every list of people (lg). */
object AvatarSize {
    val xs = 32.dp
    val sm = 36.dp
    val lg = 52.dp
}

/** Presence and unread dots: inline and on small avatars (sm), on large avatars (md). */
object DotSize {
    val sm = 8.dp
    val md = 11.dp
}

/** Adaptive grid cells by list: members, videos, albums, a thread's media picker. */
object Grid {
    val person = 320.dp // rows of people: one column on a phone, two on its side
    val member @Composable get() = tile(116.dp)
    val video @Composable get() = tile(110.dp)
    val album @Composable get() = tile(104.dp)
    val media = 88.dp

    /** Larger on a tablet, which is held further away, and with very large text, which has to fit in. */
    @Composable
    private fun tile(phone: Dp) = LocalConfiguration.current.run { phone * (if (smallestScreenWidthDp >= 600) 1.4f else 1f) * (fontScale / 1.3f).coerceAtLeast(1f) }
}

object RowHeight {
    val compact = 40.dp // fields, segments
    val list = 48.dp // settings and menu rows, list rows with a control
}

/** The one border width for cards, fields, overlays and dividers. */
val Hairline = 1.dp

val CardShape = RoundedCornerShape(Radius.md)
val PanelShape = RoundedCornerShape(Radius.lg)

/** The widest a card, a preview or a page of settings gets. */
val ReadableWidth = 720.dp

val NavHeight = 56.dp