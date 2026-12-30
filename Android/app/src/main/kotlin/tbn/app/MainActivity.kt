package tbn.app

import tbn.feature.account.AppLock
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import tbn.core.ListKind
import tbn.design.*
import tbn.feature.account.LocationPrefs
import tbn.feature.account.SettingsScreen
import tbn.feature.chat.ChatScreen
import tbn.feature.chat.ChatWindow
import tbn.feature.chat.ChatWith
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
    val membersVm = viewModel { MembersViewModel(site.members, app.uiPrefs.memberFilter, site.map::distances, site.moves, app::locateForPull) }
    val memberFilter by membersVm.filter.collectAsState()
    val moves by site.moves.collectAsState()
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
    /** [then] runs once they are allowed: at once when they are already. */
    fun askNotifications(then: () -> Unit = {}) {
        if (Build.VERSION.SDK_INT < 33) return then()
        app.uiPrefs.askedNotifications.set(true)
        notifications {
            scheduleSync(app)
            then()
        }
    }
    LaunchedEffect(Unit) {
        if (!app.uiPrefs.askedNotifications.on) askNotifications()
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
    Shell(app, navHidden, if (wide) sysNav else NavHeight + sysNav, openProfile, openChat, searchWord, place = tab to pages.lastOrNull()) { cardSource, distance, memberPrompt ->
        CompositionLocalProvider(LocalChatWindow provides ChatWindow(bubble = rememberBubbleOpener(app))) {
            // Only full-screen video hides the rail: black around it too.
            Box(Modifier.fillMaxSize().background(LocalPalette.current.run { if (wide && !showNav) media else background })) {
                // Before Android 9 a closed page's focus goes to the first that takes it: this, not a text field with its keyboard.
                Box(Modifier.size(1.dp).focusTarget())
                val toast = LocalToast.current
                val notify = LocalNotify.current
                LaunchedEffect(Unit) { app.toasts.collect { news -> toast(news(openChat) { pendingOpen.value = it }) } }
                LaunchedEffect(Unit) { app.locationNotes.collect(notify) }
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
                            cardSource, moves, { app.locate("map") }, visits::intValue, openVisits,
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
                                    Tab.Chats -> ChatScreen(site.chat, site.albums, site.profiles, app::mediaSources, chatWith, { chatWith = null }, pendingShare.value, { pendingShare.value = null }, openProfile, memberPrompt, app::locateForPull, site.moves)
                                    Tab.Settings -> SettingsScreen(
                                        site, site.albums, app::mediaSources, app, BuildConfig.VERSION_NAME, live,
                                        onLive = {
                                            if (!it) app.setLive(false)
                                            else askNotifications {
                                                app.setLive(true)
                                                if (!app.live.value) notify("Notifications are off for this app")
                                            }
                                        },
                                        push = app.push.on.takeIf { app.push.available },
                                        lastPush = app.push.last,
                                        onPush = {
                                            if (it) askNotifications()
                                            app.push.set(it)
                                        },
                                        onNotifyOpen = {
                                            if (it) askNotifications()
                                            app.uiPrefs.notifyOpen.set(it)
                                        },
                                        onProfile = { openProfile(site.session.uid.value) },
                                        onSignOut = onSignOut,
                                        onList = { kind -> nav.push { ListPage(it, kind) } },
                                        lock = app.lock,
                                        locate = { app.locate("update") },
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
                PageStack(pages.toList(), nav::pop) { page ->
                    nav.pageStates.SaveableStateProvider(page.toString()) {
                        when (page) {
                            is ListPage -> PeopleScreen(site.people, page.kind, app::locateForPull, onBack = nav::pop, onOpen = openProfile)
                            is ChatPage -> ChatWith(site.chat, site.albums, site.profiles, app::mediaSources, page.user, openProfile, memberPrompt, nav::pop)
                            is ProfilePage -> ProfileScreen(site.profiles, page.uid, app::mediaSources, distance, onBack = nav::pop, onMessage = openChat, onShowOnMap = showOnMap, onHashtag = searchWord, moves = moves)
                        }
                    }
                }
                }
                // A cutout or button bar on the other side: under the same surface as the rail.
                if (wide && showNav) Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().bar(hairlineBottom = false).windowInsetsEndWidth(SideInsets))
                if (wide) AnimatedVisibility(showNav, Modifier.align(Alignment.CenterStart), enter = slideInHorizontally(motion()) { -it }, exit = slideOutHorizontally(motion()) { -it }) {
                    NavRail(tab, unread::intValue, nav::select)
                } else if (LocalEffects.current) AnimatedVisibility(showNav, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(motion()) { it }, exit = slideOutVertically(motion()) { it }) {
                    NavBar(tab, unread::intValue, nav::select)
                } else Box(Modifier.align(Alignment.BottomCenter).layout { bar, room ->
                    // Read while placing: it goes and comes in the same frame as the page, not one later.
                    val b = bar.measure(room)
                    layout(b.width, b.height) { if (navHidden.intValue == 0) b.place(0, 0) }
                }) { NavBar(tab, unread::intValue, nav::select) }
            }
        }
    }
}
