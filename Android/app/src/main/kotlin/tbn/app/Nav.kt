package tbn.app

import android.graphics.drawable.Icon
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import tbn.core.ListKind
import tbn.design.*

/** In the nav bar's order: Members in the middle, Map and Chats beside it, Videos and Settings at the ends. */
internal enum class Tab(val label: String, val icon: ImageVector) {
    Members("Members", Icons.Rounded.People),
    Map("Map", Icons.Rounded.Map),
    Chats("Chats", Icons.AutoMirrored.Rounded.Chat),
    Videos("Videos", Icons.Rounded.PlayCircle),
    Settings("Settings", Icons.Rounded.Settings),
}

/** A page over the tabs; [id] keeps two pages of the same member apart. Pages kept in the history count up from 1 like those shown: only the whole page tells them apart. */
internal sealed interface Page {
    val id: Int
}

internal data class ProfilePage(override val id: Int, val uid: String) : Page

internal data class ListPage(override val id: Int, val kind: ListKind) : Page

/** A chat opened from a profile or a card: a page over that place, so back returns there. */
internal data class ChatPage(override val id: Int, val user: String) : Page

/** The stack survives recreation as one short string per page. */
private val pagesSaver = listSaver<SnapshotStateList<Page>, String>(
    save = { s ->
        s.map {
            when (it) {
                is ProfilePage -> "${it.id}|p|${it.uid}"
                is ChatPage -> "${it.id}|c|${it.user}"
                is ListPage -> "${it.id}|l|${it.kind.name}"
            }
        }
    },
    // A list kind that an update removed is dropped.
    restore = { l ->
        l.mapNotNull { e ->
            val (id, type, arg) = e.split('|', limit = 3)
            when (type) {
                "p" -> ProfilePage(id.toInt(), arg)
                "c" -> ChatPage(id.toInt(), arg)
                else -> ListKind.entries.find { it.name == arg }?.let { ListPage(id.toInt(), it) }
            }
        }.toMutableStateList()
    },
)

/** The tab, the pages over the tabs and the jumps back between tabs. */
internal class Nav(tab: MutableState<Tab>, val pages: SnapshotStateList<Page>, mapVisited: MutableState<Boolean>, val pageStates: SaveableStateHolder, private val focus: FocusManager) {
    var tab by tab
    var mapVisited by mapVisited
    /** Where each jump came from, for back. */
    val history = mutableStateListOf<Pair<Tab, List<Page>>>()
    /** Taps on the shown tab's button, per tab: that tab goes back to its first view. */
    val reselects = mutableStateMapOf<Tab, Int>()

    fun push(page: (Int) -> Page) {
        pages.add(page((pages.maxOfOrNull { it.id } ?: 0) + 1))
    }

    fun pop() {
        pages.removeLastOrNull()?.let { pageStates.removeState(it.toString()) }
    }

    fun clearPages() {
        pages.forEach { pageStates.removeState(it.toString()) }
        pages.clear()
    }

    /**
     * From the nav bar. The shown tab again: back to its first view. Another tab: a step back can return to where the user
     * was, as from a jump; each tab is in the history once, at its latest place. A focused field would otherwise hand its
     * focus, and the keyboard, to the new tab.
     */
    fun select(t: Tab) {
        focus.clearFocus()
        if (t == tab) {
            if (pages.isEmpty()) reselects[t] = (reselects[t] ?: 0) + 1
            clearPages()
            return
        }
        history.removeAll { (h, ps) -> (h == t).also { if (it) ps.forEach { p -> pageStates.removeState(p.toString()) } } }
        jump(t)
    }

    /** To [t] from where the user is, kept for back: the pages stay saved, only hidden. */
    fun jump(t: Tab) {
        focus.clearFocus()
        if (t == Tab.Map) mapVisited = true
        history += tab to pages.toList()
        pages.clear()
        tab = t
    }

    fun back() {
        val (t, ps) = history.removeAt(history.lastIndex)
        if (t == Tab.Map) mapVisited = true
        tab = t
        pages.addAll(ps)
    }
}

@Composable
internal fun rememberNav(): Nav {
    val tab = rememberSaveable { mutableStateOf(Tab.Members) }
    val pages = rememberSaveable(saver = pagesSaver) { mutableStateListOf() }
    val mapVisited = rememberSaveable { mutableStateOf(false) }
    val pageStates = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    return remember { Nav(tab, pages, mapVisited, pageStates, focus) }
}

internal val RailWidth = 80.dp

/** What a camera cutout or the navigation buttons take at the sides. */
internal val SideInsets @Composable get() = WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)

/** The tabs along the bottom. */
@Composable
internal fun NavBar(selected: Tab, unreadCount: () -> Int, onSelect: (Tab) -> Unit) {
    val unread = unreadCount()
    Row(Modifier.fillMaxWidth().bar(hairlineTop = true, hairlineBottom = false).navigationBarsPadding().height(IntrinsicSize.Min).heightIn(min = NavHeight)) {
        Tab.entries.forEach { t -> NavItem(t, selected == t, unread, onSelect, Modifier.weight(1f).fillMaxHeight()) }
    }
}

/** The tabs down the left side, on a wide screen: the same items sharing the height, the bar reaching under a camera cutout. */
@Composable
internal fun NavRail(selected: Tab, unreadCount: () -> Int, onSelect: (Tab) -> Unit) {
    val unread = unreadCount()
    Column(
        Modifier.fillMaxHeight().bar(hairlineBottom = false, hairlineEnd = true).windowInsetsPadding(SideInsets.only(WindowInsetsSides.Start).union(WindowInsets.systemBars.only(WindowInsetsSides.Vertical))).width(RailWidth),
        verticalArrangement = Arrangement.spacedBy(Space.xs, Alignment.CenterVertically),
    ) {
        Tab.entries.forEach { t -> NavItem(t, selected == t, unread, onSelect, Modifier.fillMaxWidth().weight(1f, false).height(64.dp)) }
    }
}

@Composable
private fun NavItem(t: Tab, on: Boolean, unread: Int, onSelect: (Tab) -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val tint by animateColorAsState(if (on) p.accentInk else p.textSecondary, motion(120), label = "tint")
    val pill by animateColorAsState(if (on) p.accentSoft else p.accentSoft.copy(alpha = 0f), motion(120), label = "pill")
    // The chosen tab's icon pops a little as it lights up.
    val grow by animateFloatAsState(if (on) 1f else 0.9f, pop(), label = "grow")
    Column(
        modifier
            .selectable(on, role = Role.Tab) { onSelect(t) }
            .semantics { contentDescription = t.label + if (t == Tab.Chats && unread > 0) ", $unread unread" else "" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            Box(Modifier.background(pill, CircleShape).padding(horizontal = Space.row, vertical = 3.dp)) { Icon(t.icon, null, Modifier.size(IconSize.lg).graphicsLayer { scaleX = grow; scaleY = grow }, tint = tint) }
            if (t == Tab.Chats) CountBadge(unread, Modifier.align(Alignment.TopEnd))
        }
        // Grows to 1.3× at most, less on a narrow phone: five tabs fit at any text size.
        val scale = LocalDensity.current.fontScale
        Text(
            t.label, style = MaterialTheme.typography.labelSmall.let { it.copy(fontSize = it.fontSize * (minOf(scale, 1.3f, LocalConfiguration.current.screenWidthDp / 266f) / scale)) },
            color = if (on) p.text else p.textSecondary, maxLines = 1,
        )
    }
}
