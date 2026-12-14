@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package tbn.app

import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import tbn.design.Space
import tbn.design.Progress
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import tbn.design.windowBackground
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import tbn.design.motion
import tbn.design.Pushed
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import tbn.feature.chat.ChatDb
import androidx.core.app.NotificationManagerCompat
import tbn.core.friendly
import tbn.design.ErrorState
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import tbn.core.ListKind
import tbn.design.LocalBottomInset
import tbn.design.LocalEffects
import tbn.design.LocalNavHidden
import tbn.design.LocalPalette
import tbn.design.TbnTheme
import tbn.design.glass
import tbn.feature.account.AccountScreen
import tbn.feature.account.LocationPrefs
import tbn.feature.account.LoginScreen
import tbn.feature.chat.ChatScreen
import tbn.feature.map.MapScreen
import tbn.feature.members.MembersScreen
import tbn.feature.members.PeopleScreen
import tbn.feature.profile.ProfileScreen
import tbn.feature.videos.VideosScreen
import tbn.site.Site

private enum class Tab(val label: String, val icon: ImageVector) {
    Members("Members", Icons.Rounded.People),
    Map("Map", Icons.Rounded.Map),
    Chats("Chats", Icons.AutoMirrored.Rounded.Chat),
    Videos("Videos", Icons.Rounded.PlayCircle),
    Me("Settings", Icons.Rounded.Settings),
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

    private fun read(intent: Intent) {
        if (BuildConfig.DEBUG && intent.getBooleanExtra("debug_notify", false)) debugNotification(this)
        pendingChat.value = intent.getStringExtra("chat_with")
        if (intent.action == Intent.ACTION_SEND) pendingShare.value = intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    /** Launch theme whose background matches the chosen palette. */
    private fun launchTheme() = when (windowBackground(this) and 0xFFFFFF) {
        0xEEE8D5 -> R.style.Theme_TBN_LightSolarized
        0x0F0F12 -> R.style.Theme_TBN_Dark
        0x002B36 -> R.style.Theme_TBN_DarkSolarized
        0x000000 -> R.style.Theme_TBN_Black
        else -> R.style.Theme_TBN_Light
    }

    override fun onStop() {
        super.onStop()
        // Android 13+ shows this theme's background in the next launch's splash, so explicit themes start in their own colour.
        if (Build.VERSION.SDK_INT >= 33) splashScreen.setSplashScreenTheme(launchTheme())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(launchTheme())
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(windowBackground(this)))
        enableEdgeToEdge()
        read(intent)
        val app = application as App
        setContent { TbnTheme { Root(app, pendingChat, pendingShare) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }
}

@Composable
private fun Root(app: App, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>) {
    var start by remember { mutableStateOf<Start>(Start.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    val expired by app.site.session.expired.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(attempt) {
        // Stale-while-revalidate: with a stored session show cached screens at once and check the session behind them.
        if (attempt == 0 && app.site.cachedUid()) {
            start = Start.Ready
            runCatching { if (!app.site.resume()) start = Start.Login }
            return@LaunchedEffect
        }
        start = Start.Loading
        start = try {
            if (app.site.resume()) Start.Ready else Start.Login
        } catch (e: Exception) {
            Start.Failed(e.friendly())
        }
    }
    LaunchedEffect(expired) { if (expired && start == Start.Ready) start = Start.Login }
    val logout: () -> Unit = {
        scope.launch {
            app.setLive(false)
            app.site.logout()
            withContext(Dispatchers.IO) { ChatDb.get(app).clearAllTables() }
            NotificationManagerCompat.from(app).cancelAll()
            start = Start.Login
        }
    }
    val p = LocalPalette.current
    when (val s = start) {
        Start.Loading -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { Progress(Modifier.size(28.dp), strokeWidth = 2.5.dp) }
        Start.Login -> LoginScreen(app.site) { start = Start.Ready }
        is Start.Failed -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { ErrorState(s.message, { attempt++ }) }
        Start.Ready -> Main(app, pendingChat, pendingShare, logout)
    }
}

@Composable
private fun Main(app: App, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>, onLogout: () -> Unit) {
    val site = app.site
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var unread by remember { mutableIntStateOf(0) }
    var profile by rememberSaveable { mutableStateOf<String?>(null) }
    var chatWith by rememberSaveable { mutableStateOf<String?>(null) }
    var peopleList by rememberSaveable { mutableStateOf<ListKind?>(null) }
    val tabState = rememberSaveableStateHolder()
    var mapVisited by rememberSaveable { mutableStateOf(false) }
    var mapFocus by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val navHidden = remember { mutableIntStateOf(0) }
    val openProfile = { uid: String -> profile = uid }
    val openChat = { user: String ->
        profile = null
        chatWith = "$user|${System.nanoTime()}"
        tab = Tab.Chats.ordinal
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (app.live.value) app.setLive(true)
    }
    LaunchedEffect(pendingShare.value) { if (pendingShare.value != null) tab = Tab.Chats.ordinal }
    LaunchedEffect(pendingChat.value) {
        pendingChat.value?.let {
            openChat(it)
            pendingChat.value = null
        }
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            site.socket.start()
            runCatching { unread = site.chat.counters(active = true).chat }
            launch { site.chat.notifications().filter { it.type == "chat_message_sent" || it.type == "flash_sent" }.debounce(1_000).collect { runCatching { unread = site.chat.counters(active = true).chat } } }
            // Poll only while the socket is down; when subscribed, events drive the badge.
            site.socket.connected.collectLatest { up ->
                while (!up) {
                    delay(90_000)
                    runCatching { unread = site.chat.counters(active = true).chat }
                }
            }
        }
    }
    val sysNav = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val showNav = navHidden.intValue == 0
    CompositionLocalProvider(LocalNavHidden provides navHidden, LocalBottomInset provides if (showNav) 56.dp + sysNav else sysNav) {
        Box(Modifier.fillMaxSize().background(LocalPalette.current.background).statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal))) {
            // The map is composed once and kept underneath (it only renders while its tab shows); the other tabs
            // keep their saveable state (scroll positions, open thread, search text) across switches.
            if (tab == Tab.Map.ordinal) mapVisited = true
            if (mapVisited) MapScreen(site.map, !LocationPrefs(LocalContext.current).system, tab == Tab.Map.ordinal, openProfile, site::setFixedPosition, mapFocus)
            val content: @Composable (Int) -> Unit = { t ->
                if (t != Tab.Map.ordinal) Box(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
                    tabState.SaveableStateProvider(t) {
                        when (Tab.entries[t]) {
                            Tab.Members -> MembersScreen(site.members, openProfile, openChat)
                            Tab.Chats -> ChatScreen(site.chat, site.albums, site.profiles, app::mediaSources, chatWith, { chatWith = null }, pendingShare.value, { pendingShare.value = null }, openProfile)
                            Tab.Me -> AccountScreen(site, site.albums, app, BuildConfig.VERSION_NAME, { profile = site.session.myUid }, app::setLive, onLogout) { peopleList = it }
                            Tab.Videos -> VideosScreen(site.videos, app.mediaSourceFactory, openProfile)
                            Tab.Map -> {}
                        }
                    }
                }
            }
            if (LocalEffects.current) Crossfade(tab, animationSpec = motion(160), label = "tab") { content(it) } else content(tab)
            Pushed(peopleList, { peopleList = null }) { k -> PeopleScreen(site.people, k, onBack = { peopleList = null }, onOpen = openProfile) }
            Pushed(profile, { profile = null }) { uid -> ProfileScreen(site.profiles, uid, app::mediaSources, onBack = { profile = null }, onMessage = openChat, onShowOnMap = { lat, lng ->
                mapFocus = lat to lng
                profile = null
                peopleList = null
                tab = Tab.Map.ordinal
            }) }
            AnimatedVisibility(showNav, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                NavBar(tab, unread) { tab = it }
            }
        }
    }
}

@Composable
private fun NavBar(selected: Int, unread: Int, onSelect: (Int) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().glass(hairlineTop = true, hairlineBottom = false).navigationBarsPadding().height(IntrinsicSize.Min).heightIn(min = 56.dp)) {
        Tab.entries.forEach { t ->
            val on = selected == t.ordinal
            val tint by animateColorAsState(if (on) p.accent else p.textSecondary, tween(150), label = "tint")
            val pill by animateColorAsState(if (on) p.accentSoft else p.accentSoft.copy(alpha = 0f), tween(150), label = "pill")
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(remember { MutableInteractionSource() }, ripple(bounded = false, radius = 32.dp), role = Role.Tab) { onSelect(t.ordinal) }
                    .semantics { contentDescription = t.label + if (t == Tab.Chats && unread > 0) ", $unread unread" else "" },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box {
                    Box(Modifier.background(pill, CircleShape).padding(horizontal = 14.dp, vertical = 3.dp)) { Icon(t.icon, null, Modifier.size(22.dp), tint = tint) }
                    if (t == Tab.Chats) androidx.compose.animation.AnimatedVisibility(unread > 0, Modifier.align(Alignment.TopEnd), enter = scaleIn(motion()) + fadeIn(motion()), exit = scaleOut(motion()) + fadeOut(motion())) {
                        androidx.compose.animation.AnimatedContent(
                            if (unread > 99) "99+" else "$unread", label = "badge",
                            transitionSpec = { (slideInVertically(motion()) { it / 2 } + fadeIn(motion())) togetherWith fadeOut(motion(120)) },
                        ) { n ->
                            Text(n, Modifier.background(p.accent, CircleShape).padding(horizontal = Space.xs), color = p.onAccent, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                // Labels follow the font scale up to 1.3× so five tabs still fit at 200 %; the content description carries the full name.
                val scale = LocalDensity.current.fontScale
                Text(
                    t.label, style = MaterialTheme.typography.labelSmall.let { it.copy(fontSize = it.fontSize * (minOf(scale, 1.3f) / scale)) },
                    color = if (on) p.text else p.textSecondary, maxLines = 1,
                )
            }
        }
    }
}
