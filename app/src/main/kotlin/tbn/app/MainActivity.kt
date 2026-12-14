package tbn.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.IOException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import tbn.core.Event
import tbn.core.ListKind
import tbn.core.friendly
import tbn.design.ErrorState
import tbn.design.LocalBottomInset
import tbn.design.LocalEffects
import tbn.design.LocalNavHidden
import tbn.design.LocalPalette
import tbn.design.NavHeight
import tbn.design.Progress
import tbn.design.Pushed
import tbn.design.Space
import tbn.design.TbnTheme
import tbn.design.ThemeChoice
import tbn.design.bar
import tbn.design.launchTheme
import tbn.design.motion
import tbn.design.windowBackground
import tbn.feature.account.LocationPrefs
import tbn.feature.account.LoginScreen
import tbn.feature.account.SettingsScreen
import tbn.feature.account.syncDeviceLocation
import tbn.feature.chat.ChatScreen
import tbn.feature.chat.OpenChat
import tbn.feature.map.MapFocus
import tbn.feature.map.MapScreen
import tbn.feature.members.MembersScreen
import tbn.feature.members.PeopleScreen
import tbn.feature.profile.ProfileScreen
import tbn.feature.videos.VideosScreen

const val CHAT_WITH = "chat_with"
private const val ASKED_NOTIFICATIONS = "asked_notifications"

private enum class Tab(val label: String, val icon: ImageVector) {
    Members("Members", Icons.Rounded.People),
    Map("Map", Icons.Rounded.Map),
    Chats("Chats", Icons.AutoMirrored.Rounded.Chat),
    Videos("Videos", Icons.Rounded.PlayCircle),
    Settings("Settings", Icons.Rounded.Settings),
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

    private fun consume(intent: Intent) {
        intent.getStringExtra(CHAT_WITH)?.let { pendingChat.value = it }
        if (intent.action == Intent.ACTION_SEND) pendingShare.value = intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    private fun launchStyle() = when (launchTheme(this)) {
        ThemeChoice.System, ThemeChoice.LightColorful -> R.style.Theme_TBN_LightColorful
        ThemeChoice.LightPlain -> R.style.Theme_TBN_LightPlain
        ThemeChoice.LightSolarized -> R.style.Theme_TBN_LightSolarized
        ThemeChoice.DarkSolarized -> R.style.Theme_TBN_DarkSolarized
        ThemeChoice.DarkColorful -> R.style.Theme_TBN_DarkColorful
        ThemeChoice.DarkAmoled -> R.style.Theme_TBN_DarkAmoled
    }

    override fun onStop() {
        super.onStop()
        // Android 13+ reuses this theme for the next splash.
        if (Build.VERSION.SDK_INT >= 33) splashScreen.setSplashScreenTheme(launchStyle())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(launchStyle())
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(windowBackground(this)))
        enableEdgeToEdge()
        // A restored or recents-launched activity must not replay its launch intent.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) consume(intent)
        val app = application as App
        setContent { TbnTheme { Root(app, pendingChat, pendingShare) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consume(intent)
    }
}

@Composable
private fun Root(app: App, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>) {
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
            try {
                if (!app.site.resume()) signedOut()
            } catch (e: IOException) {
            } catch (e: IllegalStateException) {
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
    when (val s = start) {
        Start.Loading -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { Progress() }
        Start.Login -> LoginScreen(app.site) { start = Start.Ready }
        is Start.Failed -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { ErrorState(s.message, { attempt++ }) }
        Start.Ready -> Main(app, pendingChat, pendingShare, ::signedOut)
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun Main(app: App, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>, onSignOut: () -> Unit) {
    val site = app.site
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(Tab.Members) }
    var unread by remember { mutableIntStateOf(0) }
    var profile by rememberSaveable { mutableStateOf<String?>(null) }
    var chatWith by remember { mutableStateOf<OpenChat?>(null) }
    var peopleList by rememberSaveable { mutableStateOf<ListKind?>(null) }
    var showFavorites by remember { mutableIntStateOf(0) }
    val tabState = rememberSaveableStateHolder()
    var mapVisited by rememberSaveable { mutableStateOf(false) }
    var mapFocus by remember { mutableStateOf<MapFocus?>(null) }
    val live by app.live.collectAsState()
    val trimmed by app.trimmed.collectAsState()
    val locationPrefs = remember { LocationPrefs(context) }
    val navHidden = remember { mutableIntStateOf(0) }
    val openProfile = { uid: String -> profile = uid }
    val openChat = { user: String ->
        profile = null
        chatWith = OpenChat(user)
        tab = Tab.Chats
    }
    val focus = LocalFocusManager.current
    fun select(t: Tab) {
        // A focused field in the old tab would hand its focus, and the keyboard, to the new one.
        focus.clearFocus()
        if (t == Tab.Map) mapVisited = true
        tab = t
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val uiPrefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    fun askNotificationsOnce(force: Boolean = false) {
        if (Build.VERSION.SDK_INT < 33 || (!force && uiPrefs.getBoolean(ASKED_NOTIFICATIONS, false))) return
        uiPrefs.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply()
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(Unit) {
        askNotificationsOnce()
        if (app.live.value) app.setLive(true)
    }
    LaunchedEffect(pendingShare.value) { if (pendingShare.value != null) tab = Tab.Chats }
    LaunchedEffect(pendingChat.value) {
        pendingChat.value?.let {
            openChat(it)
            pendingChat.value = null
        }
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            suspend fun refreshUnread() {
                try {
                    unread = site.chat.unread(active = true).chat
                } catch (e: IOException) {
                } catch (e: IllegalStateException) {
                    // SiteError or SessionExpired: the badge keeps its value.
                }
            }
            launch {
                try {
                    syncDeviceLocation(context, site)
                } catch (e: IOException) {
                } catch (e: IllegalStateException) {
                }
            }
            refreshUnread()
            launch { site.chat.events.filter { it.type == Event.MESSAGE || it.type == Event.FLASH }.debounce(1_000).collect { refreshUnread() } }
            // Poll only while the socket is down; when subscribed, events drive the badge.
            site.socket.connected.collectLatest { up ->
                while (!up) {
                    delay(90_000)
                    refreshUnread()
                }
            }
        }
    }
    val sysNav = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val showNav = navHidden.intValue == 0
    CompositionLocalProvider(LocalNavHidden provides navHidden, LocalBottomInset provides if (showNav) NavHeight + sysNav else sysNav) {
        Box(Modifier.fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal))) {
            // The map stays composed underneath so camera and style survive.
            if (mapVisited) {
                remember { app.mapReady }
                MapScreen(site.map, !locationPrefs.system, tab == Tab.Map, openProfile, site::setFixedPosition, mapFocus, trimmed)
            }
            val content: @Composable (Tab) -> Unit = { t ->
                if (t != Tab.Map) Box(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
                    tabState.SaveableStateProvider(t.name) {
                        when (t) {
                            Tab.Members -> MembersScreen(site.members, openProfile, openChat, showFavorites)
                            Tab.Chats -> ChatScreen(site.chat, site.albums, site.profiles, app::mediaSources, chatWith, { chatWith = null }, pendingShare.value, { pendingShare.value = null }, openProfile)
                            Tab.Settings -> SettingsScreen(
                                site, site.albums, app, BuildConfig.VERSION_NAME, live,
                                onLive = {
                                    if (it) askNotificationsOnce(force = true)
                                    app.setLive(it)
                                },
                                onProfile = { profile = site.session.myUid },
                                onSignOut = onSignOut,
                                onList = { peopleList = it },
                                onFavorites = {
                                    showFavorites++
                                    tab = Tab.Members
                                },
                            )
                            Tab.Videos -> VideosScreen(site.videos, app::mediaSources, openProfile)
                            Tab.Map -> {}
                        }
                    }
                }
            }
            if (LocalEffects.current) Crossfade(tab, animationSpec = motion(160), label = "tab") { content(it) } else content(tab)
            Pushed(peopleList, { peopleList = null }) { k -> PeopleScreen(site.people, k, onBack = { peopleList = null }, onOpen = openProfile) }
            Pushed(profile, { profile = null }) { uid ->
                ProfileScreen(site.profiles, uid, app::mediaSources, onBack = { profile = null }, onMessage = openChat, onShowOnMap = { lat, lng ->
                    mapFocus = MapFocus(lat, lng)
                    profile = null
                    peopleList = null
                    select(Tab.Map)
                })
            }
            AnimatedVisibility(showNav, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                NavBar(tab, unread, ::select)
            }
        }
    }
}

@Composable
private fun NavBar(selected: Tab, unread: Int, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().bar(hairlineTop = true, hairlineBottom = false).navigationBarsPadding().height(IntrinsicSize.Min).heightIn(min = NavHeight)) {
        Tab.entries.forEach { t ->
            val on = selected == t
            val tint by animateColorAsState(if (on) p.accent else p.textSecondary, tween(150), label = "tint")
            val pill by animateColorAsState(if (on) p.accentSoft else p.accentSoft.copy(alpha = 0f), tween(150), label = "pill")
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
                    Box(Modifier.background(pill, CircleShape).padding(horizontal = Space.row, vertical = 3.dp)) { Icon(t.icon, null, Modifier.size(22.dp), tint = tint) }
                    if (t == Tab.Chats) androidx.compose.animation.AnimatedVisibility(unread > 0, Modifier.align(Alignment.TopEnd), enter = scaleIn(motion()) + fadeIn(motion()), exit = scaleOut(motion()) + fadeOut(motion())) {
                        AnimatedContent(
                            if (unread > 99) "99+" else "$unread", label = "badge",
                            transitionSpec = { (slideInVertically(motion()) { it / 2 } + fadeIn(motion())) togetherWith fadeOut(motion(120)) },
                        ) { n ->
                            Text(n, Modifier.background(p.accent, CircleShape).padding(horizontal = Space.xs), color = p.onAccent, style = MaterialTheme.typography.labelSmall)
                        }
                    }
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