package tbn.app

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Icon
import android.location.LocationManager
import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.delay
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tbn.core.ChatEvent
import tbn.core.Event
import tbn.core.ListKind
import tbn.design.*
import tbn.design.AppLock
import tbn.design.smileysAsText
import tbn.design.locationOn
import tbn.design.PipState
import tbn.feature.account.LocationPrefs
import tbn.feature.account.SettingsScreen
import tbn.feature.chat.ChatScreen
import tbn.feature.chat.ChatDb
import tbn.feature.chat.ChatWindow
import tbn.feature.chat.ChatWith
import tbn.feature.chat.latestWith
import tbn.feature.chat.LocalChatWindow
import tbn.feature.chat.OpenChat
import tbn.feature.map.MapFocus
import tbn.feature.map.MapScreen
import tbn.feature.members.MemberFilterSheet
import tbn.feature.members.MembersScreen
import tbn.feature.members.MembersViewModel
import tbn.feature.members.PeopleScreen
import tbn.feature.profile.MemberMenu
import tbn.feature.profile.ProfileScreen
import tbn.feature.videos.VideosScreen

const val CHAT_WITH = "chat_with"
/** What to open: a [NotificationTag] value for a count notification's place, else a member's uid for their profile. */
const val OPEN = "open"

/** In the nav bar's order: Members in the middle, Map and Chats beside it, Videos and Settings at the ends. */
private enum class Tab(val label: String, val icon: ImageVector) {
    Members("Members", Icons.Rounded.People),
    Map("Map", Icons.Rounded.Map),
    Chats("Chats", Icons.AutoMirrored.Rounded.Chat),
    Videos("Videos", Icons.Rounded.PlayCircle),
    Settings("Settings", Icons.Rounded.Settings),
}

/** A page over the tabs; [id] keeps two pages of the same member apart. */
private sealed interface Page {
    val id: Int
}

private data class ProfilePage(override val id: Int, val uid: String) : Page

private data class ListPage(override val id: Int, val kind: ListKind) : Page

/** A chat opened from a profile or a card: a page over that place, so back returns there. */
private data class ChatPage(override val id: Int, val user: String) : Page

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
private class Nav(tab: MutableState<Tab>, val pages: SnapshotStateList<Page>, mapVisited: MutableState<Boolean>, val pageStates: SaveableStateHolder, private val focus: FocusManager) {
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
        pages.removeLastOrNull()?.let { pageStates.removeState(it.id) }
    }

    fun clearPages() {
        pages.forEach { pageStates.removeState(it.id) }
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
        history.removeAll { (h, ps) -> (h == t).also { if (it) ps.forEach { p -> pageStates.removeState(p.id) } } }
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
private fun rememberNav(): Nav {
    val tab = rememberSaveable { mutableStateOf(Tab.Members) }
    val pages = rememberSaveable(saver = pagesSaver) { mutableStateListOf() }
    val mapVisited = rememberSaveable { mutableStateOf(false) }
    val pageStates = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    return remember { Nav(tab, pages, mapVisited, pageStates, focus) }
}

class MainActivity : ComponentActivity() {
    private val pendingChat = mutableStateOf<String?>(null)
    private val pendingShare = mutableStateOf<String?>(null)
    private val pendingOpen = mutableStateOf<String?>(null)

    private fun consume(intent: Intent) {
        intent.getStringExtra(CHAT_WITH)?.let { pendingChat.value = it }
        intent.getStringExtra(OPEN)?.let { pendingOpen.value = it }
        if (intent.action == Intent.ACTION_SEND) pendingShare.value = intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    private val app get() = application as App

    private val pipAction get() = "$packageName.PIP_TOGGLE"

    /** The video that may go picture-in-picture, and whether it is in PiP now. */
    private val pip = PipState()

    /** Play and pause from the picture-in-picture window. */
    private val pipToggle = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            pip.player?.let { if (it.isPlaying) it.pause() else it.play() }
        }
    }

    @RequiresApi(26)
    private fun pipParams() = PictureInPictureParams.Builder().setAspectRatio(pip.aspect).apply {
        val label = if (pip.playing) "Pause" else "Play"
        val toggle = PendingIntent.getBroadcast(this@MainActivity, 0, Intent(pipAction).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        setActions(listOf(RemoteAction(Icon.createWithResource(this@MainActivity, if (pip.playing) R.drawable.ic_pause else R.drawable.ic_play), label, label, toggle)))
        // From Android 12 the system shrinks a playing video by itself when the user leaves, with a smooth resize.
        if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(pip.playing).setSeamlessResizeEnabled(true)
    }.build()

    private val canPip get() = Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 8 to 11: the app enters PiP itself when a video plays as the user leaves.
        if (Build.VERSION.SDK_INT in 26..30 && canPip && pip.playing) enterPictureInPictureMode(pipParams())
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip.inPip = isInPictureInPictureMode
        // In that small window no toast shows: news are notifications again, counted from what is unread now.
        app.mainFront.value = !isInPictureInPictureMode && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (isInPictureInPictureMode) app.scope.launch { attempt({}) { checkAndNotify(app, notify = false) } }
    }

    override fun onStart() {
        super.onStart()
        app.mainFront.value = true
    }

    override fun onPause() {
        super.onPause()
        // With the app lock on, the recents screen shows no picture of the app; before Android 13 only a secure window does that.
        val open = app.lock.method == AppLock.Method.Off
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(open)
        else if (open) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** Before Android 9 the keyboard of a closed dialog or sheet stays up, for no field. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && Build.VERSION.SDK_INT < 28) window.decorView.post {
            if (currentFocus?.onCheckIsTextEditor() != true) getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken, 0)
        }
    }

    override fun onStop() {
        super.onStop()
        // Left (not turned or put in picture-in-picture): the lock closes, when set to every time.
        if (!isChangingConfigurations) {
            app.mainFront.value = false
            app.lockIfLeft()
        }
        // Android 13+ reuses this theme for the next splash.
        if (Build.VERSION.SDK_INT >= 33) splashScreen.setSplashScreenTheme(app.launchStyle())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(app.launchStyle())
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(windowBackground(app.uiPrefs, this)))
        enableEdgeToEdge()
        // A restored or recents-launched activity must not replay its launch intent.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) consume(intent)
        ContextCompat.registerReceiver(this, pipToggle, IntentFilter(pipAction), ContextCompat.RECEIVER_NOT_EXPORTED)
        // The window's play/pause and aspect follow the video (and from 12, whether it may enter by itself).
        if (canPip) lifecycleScope.launch {
            snapshotFlow { pip.playing to pip.aspect }.collect { setPictureInPictureParams(pipParams()) }
        }
        setAppContent(app.uiPrefs) {
            AppWindow(app, { clearNotification(this, it) }, pip) { onSignOut -> Main(app, pendingChat, pendingShare, pendingOpen, onSignOut) }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(pipToggle)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consume(intent)
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun Main(app: App, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>, pendingOpen: MutableState<String?>, onSignOut: () -> Unit) {
    val site = app.site
    val context = LocalContext.current
    val nav = rememberNav()
    var tab by nav::tab
    val pages = nav.pages
    // Counts held as state objects and read only where shown (nav bar, visits button): a new message must not
    // recompose the whole app.
    val unread = remember { mutableIntStateOf(0) }
    val visits = remember { mutableIntStateOf(0) }
    var chatWith by remember { mutableStateOf<OpenChat?>(null) }

    var showMine by remember { mutableIntStateOf(0) }
    val tabState = rememberSaveableStateHolder()
    var mapFocus by remember { mutableStateOf<MapFocus?>(null) }
    val live by app.live.collectAsState()
    val trimmed by app.trimmed.collectAsState()
    val locationPrefs = remember { LocationPrefs(context) }
    val navHidden = remember { mutableIntStateOf(0) }
    // The map follows the Members filter: one filter, one sheet.
    val membersVm = viewModel { MembersViewModel(site.members, app.uiPrefs.memberFilter, site.map::distances) { app.locate() } }
    val memberFilter by membersVm.filter.collectAsState()
    // The own position changed (sent from the device, or set on the map): Members searches again from there.
    val moves by site.moves.collectAsState()
    var seenMoves by remember { mutableIntStateOf(moves) }
    LaunchedEffect(moves) {
        if (moves != seenMoves) {
            seenMoves = moves
            membersVm.relocate()
        }
    }
    var mapFilters by remember { mutableStateOf(false) }
    val openProfile = { uid: String -> if ((pages.lastOrNull() as? ProfilePage)?.uid != uid) nav.push { ProfilePage(it, uid) } }
    // A chat opened from anywhere but the chat list is a page over that place.
    val openChat = { user: String ->
        if (tab == Tab.Chats && pages.isEmpty()) chatWith = OpenChat(user) else nav.push { ChatPage(it, user) }
    }
    val showOnMap = { lat: Double, lng: Double ->
        mapFocus = MapFocus(lat, lng)
        nav.jump(Tab.Map)
    }
    // A keyword search in Members; every other filter stays as set.
    val searchWord = { word: String ->
        membersVm.apply(membersVm.filter.value.copy(keyword = word))
        nav.jump(Tab.Members)
    }
    /** The chat list on top, kept for back like any tab switch: what the user was on comes back after it. */
    fun toChats() = if (tab == Tab.Chats) nav.clearPages() else nav.select(Tab.Chats)

    /** A notification's chat: the Chats tab with the thread, as from the list. */
    fun openChatTab(user: String) {
        toChats()
        chatWith = OpenChat(user)
    }

    // Back with nothing left to close would leave the app: ask first. Registered before every screen's own handler,
    // so pages, sheets and threads still take back first.
    var leaving by remember { mutableStateOf(false) }
    BackHandler { leaving = true }
    if (leaving) TbnDialog("Leave ${stringResource(tbn.design.R.string.app_name)}?", { leaving = false }, confirm = "Leave", onConfirm = {
        leaving = false
        // Closed, not just sent to the background: the next start begins afresh, lists at their top and loaded anew.
        (context as ComponentActivity).finish()
    })
    // Back with no page left: where the last jump came from.
    BackHandler(nav.history.isNotEmpty() && pages.isEmpty()) { nav.back() }
    val notifications = rememberPermission(Manifest.permission.POST_NOTIFICATIONS) {}
    fun askNotificationsOnce(force: Boolean = false) {
        if (Build.VERSION.SDK_INT < 33 || (!force && app.uiPrefs.askedNotifications.on)) return
        app.uiPrefs.askedNotifications.set(true)
        notifications { scheduleSync(app) }
    }
    LaunchedEffect(Unit) {
        askNotificationsOnce()
        if (app.live.value) app.setLive(true)
    }
    // Something shared: the chat list, over no page.
    LaunchedEffect(pendingShare.value) {
        if (pendingShare.value == null) return@LaunchedEffect
        toChats()
    }
    // A count notification opens the place it is about.
    LaunchedEffect(pendingOpen.value) {
        when (pendingOpen.value ?: return@LaunchedEffect) {
            NotificationTag.VISITS -> {
                nav.clearPages()
                nav.push { ListPage(it, ListKind.Visits) }
            }
            NotificationTag.COMMENTS -> {
                nav.clearPages()
                openProfile(site.session.uid.value)
            }
            NotificationTag.VIDEO_COMMENTS -> {
                nav.clearPages()
                showMine++
                nav.select(Tab.Videos)
            }
            NotificationTag.CHATS -> {
                nav.clearPages()
                // The list itself, not a thread left open there: shown, a reselect closes it; hidden, its saved state goes.
                if (tab != Tab.Chats) tabState.removeState(Tab.Chats.name)
                nav.select(Tab.Chats)
            }
            else -> openProfile(pendingOpen.value!!)
        }
        pendingOpen.value = null
    }
    LaunchedEffect(pendingChat.value) {
        pendingChat.value?.let {
            openChatTab(it)
            pendingChat.value = null
        }
    }
    ForegroundSync(app, { tab }, unread, visits)
    val sysNav = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val showNav = navHidden.intValue == 0
    // On a wide screen the tabs sit in a rail on the left, there on every page (full-screen video apart).
    val wide = isWide()
    Shell(app, navHidden, if (wide) sysNav else NavHeight + sysNav, openProfile, openChat, searchWord, place = tab to pages.lastOrNull()?.id) { cardSource, distanceOf, memberPrompt ->
        CompositionLocalProvider(LocalChatWindow provides ChatWindow(bubble = rememberBubbleOpener(app))) {
            // Only full-screen video hides the rail: black around it too.
            Box(Modifier.fillMaxSize().background(LocalPalette.current.run { if (wide && !showNav) media else background })) {
                // Before Android 9 a closed page's focus goes to the first that takes it: this, not a text field with its keyboard.
                Box(Modifier.size(1.dp).focusTarget())
                Arrivals(app, openChat) { pendingOpen.value = it }
                // The site counts the visits as seen once the list opens.
                val openVisits = {
                    visits.intValue = 0
                    nav.push { ListPage(it, ListKind.Visits) }
                }
                Box(Modifier.fillMaxSize().windowInsetsPadding(SideInsets).padding(start = if (wide && showNav) RailWidth else 0.dp)) {
                // The map stays composed underneath so camera and style survive.
                if (nav.mapVisited) {
                    remember { app.mapReady }
                    CompositionLocalProvider(LocalTabReselect provides (nav.reselects[Tab.Map] ?: 0)) {
                        Shown(tab == Tab.Map && pages.isEmpty()) { MapScreen(
                            site.map, !locationPrefs.system, tab == Tab.Map, openProfile, site::setFixedPosition, mapFocus, trimmed,
                            memberFilter, app.uiPrefs.mapFavoritesFirst.on, membersVm::apply,
                            cardSource, moves, { app.locate() }, visits::intValue, openVisits,
                        ) { mapFilters = true } }
                    }
                }
                val content: @Composable (Tab) -> Unit = { t ->
                    if (t != Tab.Map) Box(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
                        tabState.SaveableStateProvider(t.name) {
                            CompositionLocalProvider(LocalTabReselect provides (nav.reselects[t] ?: 0)) {
                                Shown(t == tab && pages.isEmpty()) { when (t) {
                                    Tab.Members -> MembersScreen(membersVm, site.profiles::videoUrl, app::mediaSources, openChat, site.profiles::toggleFavorite,
                                        { m, open, dismiss, onBlocked ->
                                            MemberMenu(
                                                site.profiles, m, open, dismiss, { openProfile(m.uid) }, { openChat(m.uid) }, showOnMap, onBlocked,
                                            )
                                        },
                                        visits::intValue, openVisits,
                                    )
                                    Tab.Chats -> ChatScreen(site.chat, site.albums, site.profiles, app::mediaSources, chatWith, { chatWith = null }, pendingShare.value, { pendingShare.value = null }, openProfile, memberPrompt)
                                    Tab.Settings -> SettingsScreen(
                                        site, site.albums, app::mediaSources, app, BuildConfig.VERSION_NAME, live,
                                        onLive = {
                                            if (it) askNotificationsOnce(force = true)
                                            app.setLive(it)
                                        },
                                        onNotifyOpen = {
                                            if (it) askNotificationsOnce(force = true)
                                            app.uiPrefs.notifyOpen.set(it)
                                        },
                                        onProfile = { openProfile(site.session.uid.value) },
                                        onSignOut = onSignOut,
                                        onList = { kind -> nav.push { ListPage(it, kind) } },
                                        lock = app.lock,
                                    )
                                    Tab.Videos -> VideosScreen(site.videos, app::mediaSources, openProfile, showMine)
                                    Tab.Map -> {}
                                } }
                            }
                        }
                    }
                }
                // One structure either way: switching Effects must not drop the tabs' state (scroll, open pages).
                // Fade-through: the old tab goes, then the new one comes; never both at once, see-through over each other.
                AnimatedContent(tab, label = "tab", transitionSpec = { TabIn togetherWith TabOut }) { content(it) }
                if (mapFilters) MemberFilterSheet(memberFilter, {
                    membersVm.apply(it)
                    mapFilters = false
                }) { mapFilters = false }
                PageStack(pages.toList(), nav::pop, key = { it.id }) { page ->
                    nav.pageStates.SaveableStateProvider(page.id) {
                        when (page) {
                            is ListPage -> PeopleScreen(site.people, page.kind, onBack = nav::pop, onOpen = openProfile)
                            is ChatPage -> ChatWith(site.chat, site.albums, site.profiles, app::mediaSources, page.user, openProfile, memberPrompt, nav::pop)
                            is ProfilePage -> ProfileScreen(site.profiles, page.uid, app::mediaSources, distanceOf, onBack = nav::pop, onMessage = openChat, onShowOnMap = showOnMap, onHashtag = searchWord)
                        }
                    }
                }
                }
                // A cutout or button bar on the other side: under the same surface as the rail.
                if (wide && showNav) Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().bar(hairlineBottom = false).windowInsetsEndWidth(SideInsets))
                if (wide) AnimatedVisibility(showNav, Modifier.align(Alignment.CenterStart), enter = slideInHorizontally(motion()) { -it }, exit = slideOutHorizontally(motion()) { -it }) {
                    NavRail(tab, unread::intValue, nav::select)
                } else AnimatedVisibility(showNav, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(motion()) { it }, exit = slideOutVertically(motion()) { it }) {
                    NavBar(tab, unread::intValue, nav::select)
                }
            }
        }
    }
}

/** While the app is in front: unread counts, the device's position, and the position again when location is switched on. */
@OptIn(FlowPreview::class)
@Composable
private fun ForegroundSync(app: App, tab: () -> Tab, unread: MutableIntState, visits: MutableIntState) {
    val site = app.site
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The app opened (a new window, also after a swipe from recents while Live kept the process): a fresh fix at once.
    val opened = remember { booleanArrayOf(true) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            suspend fun refreshUnread() {
                attempt({}) {
                    val u = site.chat.unread(active = true)
                    unread.intValue = u.chat
                    visits.intValue = u.visits
                }
            }
            launch { app.locate(force = opened[0]) }
            opened[0] = false
            // The phone's location switched on while the app is open: the position is sent at once, freshly.
            launch {
                callbackFlow {
                    val r = object : BroadcastReceiver() {
                        override fun onReceive(c: Context, i: Intent) {
                            trySend(Unit)
                        }
                    }
                    ContextCompat.registerReceiver(context, r, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
                    awaitClose { context.unregisterReceiver(r) }
                }.debounce(1_000).collect {
                    if (context.locationOn()) app.locate()
                }
            }
            launch { snapshotFlow { tab() }.collect { if (it == Tab.Chats) app.chatsSeen = true } }
            launch { site.chat.events.filter { it.type == Event.MESSAGE || it.type == Event.FLASH || it.type == Event.VISIT }.debounce(1_000).collect { refreshUnread() } }
            // Every connection change refreshes; the keeper reconnects the socket when the network returns, so no poll is needed.
            site.socket.connected.collect { refreshUnread() }
        }
    }
}

private val announced = setOf(Event.MESSAGE, Event.FLASH, Event.COMMENT, Event.VIDEO_COMMENT, Event.REACT)

/** In front: messages, flashes, testimonials, comments and reactions as toasts. Behind, [watchEvents] makes notifications of them. */
@Composable
private fun Arrivals(app: App, openChat: (String) -> Unit, open: (String) -> Unit) {
    val show = LocalToast.current
    LaunchedEffect(Unit) {
        val due = HashMap<String, Job>()
        app.site.chat.events.filter { it.type in announced && app.mainFront.value }.collect { e ->
            // Several in a row from one member make one toast; the site also needs a moment to list what it announced.
            val key = e.type + e.userUid + if (e.type == Event.REACT) e.postId else ""
            due.remove(key)?.cancel()
            due[key] = launch {
                delay(800)
                attempt({}) { arrival(app, e, openChat, open)?.let { if (app.mainFront.value && !app.lock.locked) show(it) } }
            }
        }
    }
}

/** [e] as a toast; null when its place is in view, or it was read elsewhere meanwhile. */
private suspend fun arrival(app: App, e: ChatEvent, openChat: (String) -> Unit, open: (String) -> Unit): Toast? {
    // Discreet mode: only what kind it is, as in the notifications.
    fun toast(tag: String, icon: ImageVector, kind: String, name: String, text: String, avatar: String, count: Int = 1, onOpen: () -> Unit) =
        if (app.uiPrefs.discreet.on) Toast(tag, icon, kind, "", null, 1, onOpen) else Toast(tag, icon, name, text, avatar, count, onOpen)
    return when (e.type) {
        Event.REACT -> reactionNews(app, e)?.let { (c, text) ->
            if (app.uiPrefs.notifyOpen.on && NotificationManagerCompat.from(app).areNotificationsEnabled() && c.uid !in inView) showReaction(app, c, text, quiet = true)
            toast(c.uid, Icons.Rounded.AddReaction, "New reaction", c.name, text.removePrefix(c.name).trim().replaceFirstChar { it.uppercase() }, c.avatar) { openChat(c.userUid) }
        }
        Event.COMMENT, Event.VIDEO_COMMENT -> {
            val video = e.type == Event.VIDEO_COMMENT
            val tag = if (video) NotificationTag.VIDEO_COMMENTS else NotificationTag.COMMENTS
            val m = app.site.map.info(e.userUid)
            toast(tag, Icons.Rounded.FormatQuote, if (video) "New video comment" else "New testimonial", m.name, if (video) "Commented on your video" else "Wrote you a testimonial", m.avatar) { open(tag) }
        }
        else -> {
            val dao = ChatDb.get(app).dao()
            if (NotificationTag.CHATS in inView || dao.conversationWith(e.userUid)?.uid in inView) return null
            val c = latestWith(app.site.chat, dao, e.userUid)?.takeIf { it.unread > 0 } ?: return null
            toast(
                c.uid, if (c.flash) Icons.Rounded.Bolt else Icons.AutoMirrored.Rounded.Chat, if (c.flash) "New flash" else "New message",
                c.name, c.preview.smileysAsText(), c.avatar, c.unread,
            ) { openChat(c.userUid) }
        }
    }
}

private val RailWidth = 80.dp

/** What a camera cutout or the navigation buttons take at the sides. */
private val SideInsets @Composable get() = WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)

/** The tabs along the bottom. */
@Composable
private fun NavBar(selected: Tab, unreadCount: () -> Int, onSelect: (Tab) -> Unit) {
    val unread = unreadCount()
    Row(Modifier.fillMaxWidth().bar(hairlineTop = true, hairlineBottom = false).navigationBarsPadding().height(IntrinsicSize.Min).heightIn(min = NavHeight)) {
        Tab.entries.forEach { t -> NavItem(t, selected == t, unread, onSelect, Modifier.weight(1f).fillMaxHeight()) }
    }
}

/** The tabs down the left side, on a wide screen: the same items sharing the height, the bar reaching under a camera cutout. */
@Composable
private fun NavRail(selected: Tab, unreadCount: () -> Int, onSelect: (Tab) -> Unit) {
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
    val tint by animateColorAsState(if (on) p.accentInk else p.textSecondary, tween(100), label = "tint")
    val pill by animateColorAsState(if (on) p.accentSoft else p.accentSoft.copy(alpha = 0f), tween(100), label = "pill")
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
        // Cap at 1.3× so five tabs fit at 200 %.
        val scale = LocalDensity.current.fontScale
        Text(
            t.label, style = MaterialTheme.typography.labelSmall.let { it.copy(fontSize = it.fontSize * (minOf(scale, 1.3f) / scale)) },
            color = if (on) p.text else p.textSecondary, maxLines = 1,
        )
    }
}
