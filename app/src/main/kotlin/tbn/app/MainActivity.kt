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
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.launch
import tbn.core.distanceKm
import tbn.core.distanceLabel
import tbn.core.Event
import tbn.core.friendly
import tbn.core.ListKind
import tbn.core.MemberMode
import tbn.design.*
import tbn.design.AppLock
import tbn.design.ChatHints
import tbn.design.LocalChatHints
import tbn.design.LocalPlaces
import tbn.design.LocalMyUid
import tbn.design.LocalNotify
import tbn.design.LocalPip
import tbn.design.locationOn
import tbn.design.LockGate
import tbn.design.MemberCardHost
import tbn.design.MemberCardSource
import tbn.design.NoticeHost
import tbn.design.PipState
import tbn.feature.account.LocationPrefs
import tbn.feature.account.LoginScreen
import tbn.feature.account.SettingsScreen
import tbn.feature.chat.ChatDb
import tbn.feature.chat.PlaceEntity
import tbn.feature.chat.ChatScreen
import tbn.feature.chat.ChatWith
import tbn.feature.chat.MemberPrompt
import tbn.feature.chat.OpenChat
import tbn.feature.map.MapFocus
import tbn.feature.map.MapScreen
import tbn.feature.members.MemberFilterSheet
import tbn.feature.members.MembersScreen
import tbn.feature.members.MembersViewModel
import tbn.feature.members.PeopleScreen
import tbn.feature.profile.MemberActions
import tbn.feature.profile.MemberAsk
import tbn.feature.profile.MemberMenu
import tbn.feature.profile.MemberPrompts
import tbn.feature.profile.ProfileScreen
import tbn.feature.videos.VideosScreen

const val CHAT_WITH = "chat_with"
/** A count notification's place: a [NotificationTag] value. */
const val OPEN = "open"

/** In the nav bar's order: Members in the middle, Map and Chats beside it, Videos and Settings at the ends. */
private enum class Tab(val label: String, val icon: ImageVector) {
    Videos("Videos", Icons.Rounded.PlayCircle),
    Map("Map", Icons.Rounded.Map),
    Members("Members", Icons.Rounded.People),
    Chats("Chats", Icons.AutoMirrored.Rounded.Chat),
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

    /** From the nav bar: [t] afresh. A focused field would otherwise hand its focus, and the keyboard, to the new tab. */
    fun select(t: Tab) {
        focus.clearFocus()
        if (t == Tab.Map) mapVisited = true
        if (t == tab && pages.isEmpty()) reselects[t] = (reselects[t] ?: 0) + 1
        clearPages()
        history.forEach { (_, ps) -> ps.forEach { pageStates.removeState(it.id) } }
        history.clear()
        tab = t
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

private sealed interface Start {
    data object Loading : Start
    data object Login : Start
    data object Ready : Start
    class Failed(val message: String) : Start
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
    }

    private fun launchStyle() = when (launchTheme(app.uiPrefs, this)) {
        ThemeChoice.System, ThemeChoice.LightColorful -> R.style.Theme_TBN_LightColorful
        ThemeChoice.LightPlain -> R.style.Theme_TBN_LightPlain
        ThemeChoice.LightSolarized -> R.style.Theme_TBN_LightSolarized
        ThemeChoice.DarkSolarized -> R.style.Theme_TBN_DarkSolarized
        ThemeChoice.DarkColorful -> R.style.Theme_TBN_DarkColorful
        ThemeChoice.DarkAmoled -> R.style.Theme_TBN_DarkAmoled
    }

    override fun onPause() {
        super.onPause()
        // With the app lock on, the recents screen shows no picture of the app; before Android 13 only a secure window does that.
        val open = app.lock.method == AppLock.Method.Off
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(open)
        else if (open) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onStop() {
        super.onStop()
        // Left (not turned or put in picture-in-picture): the lock closes, when set to every time.
        if (!isChangingConfigurations) app.lock.onLeave()
        // Android 13+ reuses this theme for the next splash.
        if (Build.VERSION.SDK_INT >= 33) splashScreen.setSplashScreenTheme(launchStyle())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(launchStyle())
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(windowBackground(app.uiPrefs, this)))
        enableEdgeToEdge()
        // A restored or recents-launched activity must not replay its launch intent.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) consume(intent)
        val clear: (String) -> Unit = { tag -> clearNotification(this, tag) }
        ContextCompat.registerReceiver(this, pipToggle, IntentFilter(pipAction), ContextCompat.RECEIVER_NOT_EXPORTED)
        // The window's play/pause and aspect follow the video (and from 12, whether it may enter by itself).
        if (canPip) lifecycleScope.launch {
            snapshotFlow { pip.playing to pip.aspect }.collect { setPictureInPictureParams(pipParams()) }
        }
        setContent {
            TbnTheme(app.uiPrefs) {
                CompositionLocalProvider(LocalSaveMedia provides app::saveMedia, LocalFetchOnce provides app::fetchOnce, LocalClearNotification provides clear, LocalPip provides pip) {
                    LockGate(app.lock) { Root(app, pendingChat, pendingShare, pendingOpen) }
                }
            }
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

@Composable
private fun Root(app: App, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>, pendingOpen: MutableState<String?>) {
    var start by remember { mutableStateOf<Start>(Start.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    val expired by app.site.session.expired.collectAsState()
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as ComponentActivity
    fun signedOut() {
        start = Start.Login
        scope.launch {
            app.wipe()
            activity.viewModelStore.clear()
        }
    }
    LaunchedEffect(attempt) {
        // Stored session: show cached screens, verify behind them.
        if (attempt == 0 && app.site.cachedUid()) {
            start = Start.Ready
            attempt({}) {
                if (!app.site.resume()) signedOut()
            }
            return@LaunchedEffect
        }
        start = Start.Loading
        start = try {
            if (app.site.resume()) Start.Ready else Start.Login
        } catch (e: Exception) {
            Start.Failed(e.friendly())
        }
    }
    LaunchedEffect(expired) { if (expired && start == Start.Ready) signedOut() }
    val p = LocalPalette.current
    val online by app.online.collectAsState()
    CompositionLocalProvider(LocalOnline provides online) {
        when (val s = start) {
            Start.Loading -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { Progress() }
            Start.Login -> LoginScreen(app.site) {
                start = Start.Ready
                scheduleSync(app)
            }
            is Start.Failed -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { ErrorState(s.message, { attempt++ }) }
            Start.Ready -> Main(app, pendingChat, pendingShare, pendingOpen, ::signedOut)
        }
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
    // The thread's block and report: the member actions of the profile module, results in the notice bar.
    val memberPrompt: MemberPrompt = { uid, name, report, onDone, onBlocked ->
        val notify = LocalNotify.current
        val scope = rememberCoroutineScope()
        val actions = remember(uid) { MemberActions(site.profiles, uid, { block -> scope.launch { attempt(notify) { block() } } }, notify) }
        MemberPrompts(actions, name, if (report) MemberAsk.Report else MemberAsk.Block, null, onDone, onBlocked)
    }
    val openProfile = { uid: String -> if ((pages.lastOrNull() as? ProfilePage)?.uid != uid) nav.push { ProfilePage(it, uid) } }
    // A chat opened from anywhere but the chat list is a page over that place.
    val openChat = { user: String ->
        if (tab == Tab.Chats && pages.isEmpty()) chatWith = OpenChat(user) else nav.push { ChatPage(it, user) }
    }
    /** A notification's chat: the Chats tab with the thread, as from the list. */
    fun openChatTab(user: String) {
        nav.clearPages()
        nav.history.clear()
        chatWith = OpenChat(user)
        tab = Tab.Chats
    }

    // Back with nothing left to close would leave the app: ask first. Registered before every screen's own handler,
    // so pages, sheets and threads still take back first.
    var leaving by remember { mutableStateOf(false) }
    BackHandler { leaving = true }
    if (leaving) TbnDialog("Leave ${stringResource(tbn.design.R.string.app_name)}?", { leaving = false }, confirm = "Leave", onConfirm = {
        leaving = false
        (context as ComponentActivity).moveTaskToBack(true)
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
        nav.clearPages()
        tab = Tab.Chats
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
    // The member card, from the map's markers and from profile pictures anywhere: one source for both.
    val cardSource = remember {
        MemberCardSource(site.members::photos, site.profiles::videoUrl, app::mediaSources, site.profiles::toggleFavorite, openChat) { word ->
            membersVm.apply(membersVm.filter.value.copy(keyword = word))
            nav.jump(Tab.Members)
        }
    }
    // From the member's own position when it has one, so any member, however far, gets a distance.
    // Positions already learned this session first (no request); the member's own location popin otherwise.
    val distanceOf: suspend (String) -> String? = { uid ->
        site.map.distances()[uid]?.let(::distanceLabel) ?: run {
            // Only with the own location known already: a search just for a chip is not worth it.
            val me = site.map.knownCenter() ?: return@run null
            val at = site.profiles.location(uid)
            if (at != null) distanceLabel(distanceKm(me.first, me.second, at.first, at.second)) else null
        }
    }
    // Chat partners' cities, for the chat rows and the thread's header: kept in the chat cache, and with [ask] read again from
    // the members' cards (40 a request) when a partner was active since (a move comes with activity; at most every 15 min),
    // else daily. Without a city, the distance where already known. [active]: each partner's last activity, now if online.
    val places: suspend (Map<String, Long>, Boolean) -> Map<String, String> = remember {
        { active, ask ->
            val dao = ChatDb.get(context).dao()
            var known = dao.places().associateBy { it.userUid }
            val now = System.currentTimeMillis()
            val due = if (!ask) emptyList() else active.filter { (uid, seen) ->
                val at = known[uid]?.at ?: 0
                now - at > 86_400_000L || (seen > at && now - at > 900_000L)
            }.keys.take(40)
            val uids = active.keys
            // One request a pass: a first open with many partners catches up over the list's next refreshes, not in a burst.
            if (due.isNotEmpty()) attempt({}) {
                val found = site.members.cards(due, keep = false).associate { it.uid to it.city }
                dao.upsertPlaces(due.map { PlaceEntity(it, found[it].orEmpty(), now) })
            }
            if (due.isNotEmpty()) known = dao.places().associateBy { it.userUid }
            val far = site.map.knownCenter()?.let { site.map.distances() }.orEmpty()
            uids.associateWith { known[it]?.city.orEmpty().ifEmpty { far[it]?.let(::distanceLabel).orEmpty() } }.filterValues { it.isNotEmpty() }
        }
    }
    // From the chat cache: each partner's exact last connection and unread count, for cards, rows and tiles.
    // A State, read only where shown: a chat write recomposes those marks, not this screen.
    val hints = remember {
        ChatDb.get(context).dao().conversations().map { list ->
            ChatHints(
                list.filter { it.lastSeen > 0 }.associate { it.userUid to it.lastSeen },
                list.filter { it.unread > 0 }.associate { it.userUid to it.unread },
            )
        }.flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(ChatHints())
    val myUid by site.session.uid.collectAsState()
    CompositionLocalProvider(
        LocalNavHidden provides navHidden, LocalBottomInset provides NavHeight + sysNav, LocalOpenProfile provides openProfile, LocalChatHints provides hints,
        LocalMyUid provides myUid, LocalPlaces provides places,
    ) {
        PeekHost {
            NoticeHost {
            MemberCardHost(cardSource, site.map::info, distanceOf, openProfile) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal))) {
                ReactionNotices(app)
                // The map stays composed underneath so camera and style survive.
                if (nav.mapVisited) {
                    remember { app.mapReady }
                    CompositionLocalProvider(LocalTabReselect provides (nav.reselects[Tab.Map] ?: 0)) {
                        MapScreen(
                            site.map, !locationPrefs.system, tab == Tab.Map, openProfile, site::setFixedPosition, mapFocus, trimmed,
                            memberFilter, app.uiPrefs.mapFavoritesFirst.on, membersVm::apply,
                            cardSource, moves, { app.locate() },
                        ) { mapFilters = true }
                    }
                }
                val content: @Composable (Tab) -> Unit = { t ->
                    if (t != Tab.Map) Box(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
                        tabState.SaveableStateProvider(t.name) {
                            CompositionLocalProvider(LocalTabReselect provides (nav.reselects[t] ?: 0)) {
                                when (t) {
                                    Tab.Members -> MembersScreen(membersVm, site.profiles::videoUrl, app::mediaSources, openChat, site.profiles::toggleFavorite,
                                        { m, open, dismiss, onFavorite, onBlocked ->
                                            MemberMenu(
                                                site.profiles, m, open, dismiss, { openProfile(m.uid) }, { openChat(m.uid) }, onFavorite,
                                                { lat, lng ->
                                                    mapFocus = MapFocus(lat, lng)
                                                    nav.jump(Tab.Map)
                                                }, onBlocked,
                                            )
                                        },
                                        visits::intValue,
                                    ) {
                                        // The site counts the visits as seen once the list opens.
                                        visits.intValue = 0
                                        nav.push { ListPage(it, ListKind.Visits) }
                                    }
                                    Tab.Chats -> ChatScreen(site.chat, site.albums, site.profiles, app::mediaSources, chatWith, { chatWith = null }, pendingShare.value, { pendingShare.value = null }, openProfile, memberPrompt)
                                    Tab.Settings -> SettingsScreen(
                                        site, site.albums, app::mediaSources, app, BuildConfig.VERSION_NAME, live,
                                        onLive = {
                                            if (it) askNotificationsOnce(force = true)
                                            app.setLive(it)
                                        },
                                        onProfile = { openProfile(site.session.uid.value) },
                                        onSignOut = onSignOut,
                                        onList = { kind -> nav.push { ListPage(it, kind) } },
                                        lock = app.lock,
                                        onFavorites = {
                                            membersVm.apply(membersVm.filter.value.copy(mode = MemberMode.Favorites))
                                            nav.jump(Tab.Members)
                                        },
                                    )
                                    Tab.Videos -> VideosScreen(site.videos, app::mediaSources, openProfile, showMine)
                                    Tab.Map -> {}
                                }
                            }
                        }
                    }
                }
                // One structure either way: switching Effects must not drop the tabs' state (scroll, open pages).
                // Fade-through: the old tab goes, then the new one comes; never both at once, see-through over each other.
                val effects = LocalEffects.current
                AnimatedContent(tab, label = "tab", transitionSpec = { if (effects) fadeIn(tween(120, delayMillis = 60)) togetherWith fadeOut(tween(60)) else EnterTransition.None togetherWith ExitTransition.None }) { content(it) }
                if (mapFilters) MemberFilterSheet(memberFilter, {
                    membersVm.apply(it)
                    mapFilters = false
                }) { mapFilters = false }
                Pushed(pages.lastOrNull(), nav::pop, depth = { it.id }) { page ->
                    nav.pageStates.SaveableStateProvider(page.id) {
                        when (page) {
                            is ListPage -> PeopleScreen(site.people, page.kind, onBack = nav::pop, onOpen = openProfile)
                            is ChatPage -> ChatWith(site.chat, site.albums, site.profiles, app::mediaSources, page.user, openProfile, memberPrompt, nav::pop)
                            is ProfilePage -> ProfileScreen(site.profiles, page.uid, app::mediaSources, distanceOf, onBack = nav::pop, onMessage = openChat, onShowOnMap = { lat, lng ->
                                mapFocus = MapFocus(lat, lng)
                                nav.jump(Tab.Map)
                            }, onHashtag = { word ->
                                // A keyword search for the tag in Members; every other filter stays as set.
                                membersVm.apply(memberFilter.copy(keyword = word))
                                nav.jump(Tab.Members)
                            })
                        }
                    }
                }
                AnimatedVisibility(showNav, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                    NavBar(tab, unread::intValue, nav::select)
                }
            }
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

/** In front: another member's reaction to one of the user's messages, as a line in the notice bar. */
@Composable
private fun ReactionNotices(app: App) {
    val notify = LocalNotify.current
    LaunchedEffect(Unit) {
        // Behind, Live's service takes it: one write per reaction.
        app.site.chat.events.filter { it.type == Event.REACT && app.foreground.value }.collect { e ->
            attempt({}) { reactionNews(app, e)?.let { (_, text) -> notify(text) } }
        }
    }
}

@Composable
private fun NavBar(selected: Tab, unreadCount: () -> Int, onSelect: (Tab) -> Unit) {
    val unread = unreadCount()
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().bar(hairlineTop = true, hairlineBottom = false).navigationBarsPadding().height(IntrinsicSize.Min).heightIn(min = NavHeight)) {
        Tab.entries.forEach { t ->
            val on = selected == t
            val tint by animateColorAsState(if (on) p.accent else p.textSecondary, tween(100), label = "tint")
            val pill by animateColorAsState(if (on) p.accentSoft else p.accentSoft.copy(alpha = 0f), tween(100), label = "pill")
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .selectable(on, role = Role.Tab) { onSelect(t) }
                    .semantics { contentDescription = t.label + if (t == Tab.Chats && unread > 0) ", $unread unread" else "" },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box {
                    Box(Modifier.background(pill, CircleShape).padding(horizontal = Space.row, vertical = 3.dp)) { Icon(t.icon, null, Modifier.size(IconSize.lg), tint = tint) }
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
    }
}
