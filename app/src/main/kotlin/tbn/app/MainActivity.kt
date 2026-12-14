package tbn.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.MutableState
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.TbnTheme
import tbn.design.layer
import tbn.feature.account.AccountScreen
import tbn.feature.account.LoginScreen
import tbn.feature.chat.ChatScreen
import tbn.feature.map.MapScreen
import tbn.core.ListKind
import tbn.feature.members.MembersScreen
import tbn.feature.members.PeopleScreen
import tbn.feature.profile.ProfileScreen
import tbn.feature.videos.VideosScreen
import tbn.site.Site

private enum class Tab(val label: String, val icon: ImageVector) {
    Members("Members", Icons.Filled.Person),
    Map("Map", Icons.Filled.Place),
    Chats("Chats", Icons.Filled.Email),
    Videos("Videos", Icons.Filled.PlayArrow),
    Me("Me", Icons.Filled.AccountCircle),
}

private sealed interface Start {
    data object Loading : Start
    data object Login : Start
    data object Ready : Start
    class Failed(val message: String?) : Start
}

class MainActivity : ComponentActivity() {
    private val pendingChat = mutableStateOf<String?>(null)
    private val pendingShare = mutableStateOf<String?>(null)

    private fun read(intent: Intent) {
        pendingChat.value = intent.getStringExtra("chat_with")
        if (intent.action == Intent.ACTION_SEND) pendingShare.value = intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        read(intent)
        val site = (application as App).site
        setContent { TbnTheme { Root(site, pendingChat, pendingShare) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }
}

@Composable
private fun Root(site: Site, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>) {
    var start by remember { mutableStateOf<Start>(Start.Loading) }
    LaunchedEffect(Unit) {
        start = try {
            if (site.resume()) Start.Ready else Start.Login
        } catch (e: Exception) {
            Start.Failed(e.toString())
        }
    }
    when (val s = start) {
        Start.Loading -> Box(Modifier.fillMaxSize().background(LocalPalette.current.background), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        Start.Login -> LoginScreen(site) { start = Start.Ready }
        is Start.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(s.message ?: "error") }
        Start.Ready -> Main(site, pendingChat, pendingShare)
    }
}

@Composable
private fun Main(site: Site, pendingChat: MutableState<String?>, pendingShare: MutableState<String?>) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var unread by remember { mutableIntStateOf(0) }
    var profile by rememberSaveable { mutableStateOf<String?>(null) }
    var chatWith by remember { mutableStateOf<String?>(null) }
    var peopleList by rememberSaveable { mutableStateOf<ListKind?>(null) }
    val openProfile = { uid: String -> profile = uid }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(pendingShare.value) {
        if (pendingShare.value != null) tab = Tab.Chats.ordinal
    }
    LaunchedEffect(pendingChat.value) {
        pendingChat.value?.let {
            chatWith = it
            tab = Tab.Chats.ordinal
            pendingChat.value = null
        }
    }
    LaunchedEffect(Unit) {
        site.socket.start()
        merge(flowOf(Unit), site.chat.notifications()).collect {
            unread = runCatching { site.chat.counters().chat }.getOrDefault(unread)
        }
    }
    Scaffold(
        bottomBar = {
            NavigationBar(Modifier.layer(Level.Raised, RectangleShape), containerColor = LocalPalette.current.surface2, tonalElevation = 0.dp) {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it.ordinal,
                        onClick = { tab = it.ordinal },
                        icon = {
                            if (it == Tab.Chats && unread > 0) BadgedBox({ Badge { Text("$unread") } }) { Icon(it.icon, null) }
                            else Icon(it.icon, null)
                        },
                        label = { Text(it.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = LocalPalette.current.accent,
                            selectedTextColor = LocalPalette.current.text,
                            indicatorColor = LocalPalette.current.surface3,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (Tab.entries[tab]) {
                Tab.Members -> MembersScreen(site.members, openProfile)
                Tab.Chats -> ChatScreen(site.chat, chatWith, pendingShare.value, { pendingShare.value = null }, openProfile)
                Tab.Map -> MapScreen(site.map, openProfile)
                Tab.Me -> AccountScreen(site, site.albums, { profile = site.session.myUid }) { peopleList = it }
                Tab.Videos -> VideosScreen(site.videos, (LocalContext.current.applicationContext as App).mediaSourceFactory, openProfile)
            }
            peopleList?.let { k -> PeopleScreen(site.people, k, onBack = { peopleList = null }, onOpen = openProfile) }
            profile?.let { uid ->
                ProfileScreen(site.profiles, uid, onBack = { profile = null }) { user ->
                    profile = null
                    chatWith = user
                    tab = Tab.Chats.ordinal
                }
            }
        }
    }
}
