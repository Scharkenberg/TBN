package tbn.app

import tbn.design.LocalNotifyError
import tbn.core.SessionExpired
import tbn.feature.shared.MemberCardSource
import tbn.feature.shared.MemberCardHost
import tbn.feature.account.LockGate
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tbn.core.distanceKm
import tbn.core.distanceLabel
import tbn.core.friendly
import tbn.design.*
import tbn.feature.account.LoginScreen
import tbn.feature.chat.ChatDb
import tbn.feature.chat.MemberPrompt
import tbn.feature.chat.PlaceEntity
import tbn.feature.profile.MemberActions
import tbn.feature.profile.MemberAsk
import tbn.feature.profile.MemberPrompts

// What the app's window and a chat's bubble share: theme, lock and session around them, and what their screens ask of the app.

fun App.launchStyle() = when (launchTheme(uiPrefs, this)) {
    ThemeChoice.System, ThemeChoice.LightColorful -> R.style.Theme_TBN_LightColorful
    ThemeChoice.LightPlain -> R.style.Theme_TBN_LightPlain
    ThemeChoice.LightSolarized -> R.style.Theme_TBN_LightSolarized
    ThemeChoice.DarkSolarized -> R.style.Theme_TBN_DarkSolarized
    ThemeChoice.DarkColorful -> R.style.Theme_TBN_DarkColorful
    ThemeChoice.DarkAmoled -> R.style.Theme_TBN_DarkAmoled
}

/** A window of the app: theme, media and notification access, the lock, then the session; [content] once signed in. */
@Composable
fun AppWindow(app: App, clear: (String) -> Unit, pip: PipState, content: @Composable (onSignOut: () -> Unit) -> Unit) = TbnTheme(app.uiPrefs) {
    CompositionLocalProvider(
        LocalSaveMedia provides app::saveMedia, LocalFetchOnce provides app::fetchOnce, LocalClearNotification provides clear,
        LocalForgetChat provides { forgetChat(app, it) }, LocalPip provides pip,
    ) { LockGate(app.lock) { Root(app, content) } }
}

private sealed interface Start {
    data object Loading : Start
    /** [message]: why, when the user did not sign out themself. */
    class Login(val message: String? = null) : Start
    data object Ready : Start
    class Failed(val message: String) : Start
}

private val SIGNED_OUT = SessionExpired().friendly()

@Composable
private fun Root(app: App, content: @Composable (onSignOut: () -> Unit) -> Unit) {
    var start by remember { mutableStateOf<Start>(Start.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    val expired by app.site.session.expired.collectAsState()
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as ComponentActivity
    // Once, and wiped before the login shows: a wipe still running would take the next session with it.
    fun signedOut(message: String? = null) {
        if (start != Start.Ready) return
        start = Start.Loading
        scope.launch {
            app.wipe()
            activity.viewModelStore.clear()
            start = Start.Login(message)
        }
    }
    LaunchedEffect(attempt) {
        // Stored session: show cached screens, verify behind them.
        if (attempt == 0 && app.site.cachedUid()) {
            start = Start.Ready
            // A bubble over the open app: the app's own window has verified the session.
            if (activity is BubbleActivity && app.mainFront.value) return@LaunchedEffect
            attempt({}) {
                if (!app.site.resume()) signedOut(SIGNED_OUT)
            }
            return@LaunchedEffect
        }
        start = Start.Loading
        start = try {
            if (app.site.resume()) Start.Ready else Start.Login()
        } catch (e: Exception) {
            Start.Failed(e.friendly())
        }
    }
    LaunchedEffect(expired) { if (expired) signedOut(SIGNED_OUT) }
    val p = LocalPalette.current
    val online by app.online.collectAsState()
    CompositionLocalProvider(LocalOnline provides online) {
        when (val s = start) {
            Start.Loading -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { Progress() }
            is Start.Login -> LoginScreen(app.site, s.message) {
                start = Start.Ready
                scheduleSync(app)
            }
            is Start.Failed -> Box(Modifier.fillMaxSize().background(p.background), contentAlignment = Alignment.Center) { ErrorState(s.message, { attempt++ }) }
            Start.Ready -> content { signedOut() }
        }
    }
}

/**
 * What every screen may use: distances and places, chat hints, the press-and-hold preview, the notice bar and the member
 * card, which goes when [place] (what the window shows) changes. [content] gets the card's source, a member's distance, and the thread's block and report dialogs.
 */
@Composable
fun Shell(
    app: App, navHidden: MutableIntState, bottomInset: Dp, openProfile: (String) -> Unit, openChat: (String) -> Unit, onHashtag: (String) -> Unit,
    place: Any = Unit, content: @Composable (MemberCardSource, suspend (String) -> String?, MemberPrompt) -> Unit,
) {
    val site = app.site
    val context = LocalContext.current
    // The thread's block and report: the member actions of the profile module, results in the notice bar.
    val memberPrompt: MemberPrompt = { uid, name, report, onDone, onBlocked ->
        val notify = LocalNotify.current
        val fail = LocalNotifyError.current
        val scope = rememberCoroutineScope()
        val actions = remember(uid) { MemberActions(site.profiles, uid, { block -> scope.launch { attempt(fail) { block() } } }, notify) }
        MemberPrompts(actions, name, if (report) MemberAsk.Report else MemberAsk.Block, onDone, onBlocked)
    }
    // The member card, from the map's markers and from profile pictures anywhere: one source for both.
    val cardSource = remember { MemberCardSource(site.members::photos, site.profiles::videoUrl, app::mediaSources, site.profiles::toggleFavorite, openChat, onHashtag) }
    // From the member's own position when it has one, so any member, however far, gets a distance.
    // Positions already learned first; the member's own location popin otherwise. Only with the own location known already: a
    // search just for a chip is not worth it.
    val distanceOf: suspend (String) -> String? = { uid ->
        site.map.knownCenter()?.let { me ->
            site.map.distances()[uid] ?: site.profiles.location(uid)?.let { at -> distanceKm(me.first, me.second, at.first, at.second) }
        }?.let(::distanceLabel)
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
        val dao = ChatDb.get(context).dao()
        dao.conversations().combine(dao.socials()) { list, socials ->
            ChatHints(
                list.filter { it.lastSeen > 0 }.associate { it.userUid to it.lastSeen },
                list.filter { it.unread > 0 }.associate { it.userUid to it.unread },
                socials.groupBy({ it.userUid }, { it.social }),
            )
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(ChatHints())
    val myUid by site.session.uid.collectAsState()
    CompositionLocalProvider(
        LocalNavHidden provides navHidden, LocalBottomInset provides bottomInset, LocalOpenProfile provides openProfile, LocalChatHints provides hints,
        LocalMyUid provides myUid, LocalPlaces provides places,
    ) {
        PeekHost { NoticeHost { MemberCardHost(cardSource, site.map::info, distanceOf, openProfile, place) { content(cardSource, distanceOf, memberPrompt) } } }
    }
}
