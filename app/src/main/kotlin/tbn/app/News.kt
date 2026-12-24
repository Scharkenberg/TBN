package tbn.app

import kotlinx.coroutines.awaitCancellation
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull
import tbn.feature.shared.locationOn
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import tbn.core.ChatEvent
import tbn.core.Conversation
import tbn.core.Event
import tbn.core.favoriteChanged
import tbn.core.reactions
import tbn.core.Unread
import tbn.design.*
import tbn.feature.chat.ChatDb
import tbn.feature.chat.latest
import tbn.feature.chat.listEvents
import tbn.feature.chat.summary

/** A toast, given how to open a member's chat and a notification tag's place. */
typealias News = (openChat: (String) -> Unit, open: (String) -> Unit) -> Toast

/**
 * What the socket hears, what the status found ([App.missed]) and what is sent from here, once for everyone. A changed chat is read again, that one alone, into the
 * cache the list and the marks show. What is new becomes a toast in front, a notification behind; with "Notify while the app is
 * open" both. Reconnects and the counts (visits, comments) go through [checkAndNotify], so nothing sent during a gap is missed.
 */
@OptIn(FlowPreview::class)
fun watchNews(app: App) {
    val chat = app.site.chat
    val scope = app.scope
    val due = HashMap<String, Job>()
    val unseen = HashSet<String>()
    scope.launch {
        merge(chat.events.filter { it.type in listEvents }.map { it.userUid to (it.type == Event.MESSAGE || it.type == Event.FLASH) }, chat.touched.map { it to false }, app.missed).collect { (user, new) ->
            if (new) unseen += user
            // Several in a row make one; the site also needs a moment to list what it announced.
            due.remove(user)?.cancel()
            due[user] = launch {
                for (wait in listOf(300L, 1_500L, 5_000L, 30_000L)) {
                    delay(wait)
                    if (chatChanged(app, user, unseen)) break
                }
            }
        }
    }
    // At once; the card read again then has the last word.
    scope.launch { chat.events.filter { it.type == Event.READ }.collect { ChatDb.get(app).dao().markListRead(it.userUid) } }
    scope.launch { unblurred.collect { ChatDb.get(app).dao().deleteCensored() } }
    scope.launch { favoriteChanged.collect { (user, on) -> ChatDb.get(app).dao().setFavorite(user, on) } }
    scope.launch {
        chat.events.filter { it.type == Event.BLOCKED || it.type == Event.UNBLOCKED }.collect { e ->
            val dao = ChatDb.get(app).dao()
            if (e.type == Event.BLOCKED) dao.conversationWith(e.userUid)?.let {
                dao.deleteConversation(it.uid)
                forgetChat(app, it.uid)
            }
            attempt({}) { chat.refreshBlocked() }
        }
    }
    scope.launch { chat.events.filter { it.type == Event.REACT }.collect { e -> attempt({}) { reactionNews(app, e)?.let { (c, text) -> reacted(app, c, text) } } } }
    scope.launch { chat.events.filter { (it.type == Event.COMMENT || it.type == Event.VIDEO_COMMENT) && app.toasting() }.collect { e -> launch { attempt({}) { commented(app, e) } } } }
    val counts = setOf(Event.VISIT, Event.COMMENT, Event.VIDEO_COMMENT)
    scope.launch {
        merge(chat.events.filter { it.type in counts }.map { }, app.site.socket.connected.drop(1).filter { it }.map { }).debounce(1_500)
            .collect { if (app.notifying()) attempt({}) { checkAndNotify(app, notify = true) } }
    }
}

private fun App.toasting() = mainFront.value && !lock.locked

private fun App.notifying() = (!mainFront.value || uiPrefs.notifyOpen.on) && NotificationManagerCompat.from(this).areNotificationsEnabled()

/** Discreet mode: only what kind it is, as in the notifications. */
private fun App.toast(tag: String, icon: ImageVector, kind: String, name: String, text: String, avatar: String, count: Int, onOpen: () -> Unit) =
    if (uiPrefs.discreet.on) Toast(tag, icon, kind, "", null, 1, onOpen) else Toast(tag, icon, name, text, avatar, count, onOpen)

/** The chat with [user] read again and, when [unseen] holds them, announced; false when that has to be tried again. */
private suspend fun chatChanged(app: App, user: String, unseen: MutableSet<String>): Boolean {
    var done = false
    attempt({}) {
        val dao = ChatDb.get(app).dao()
        val before = dao.conversationWith(user)?.lastDate
        val c = latest(app.site.chat, dao, user)
        // Announced, but not listed yet.
        if (user in unseen && (c == null || c.unread == 0 && c.lastDate == before)) return@attempt
        done = true
        if (c != null && c.uid in inView) dao.clearUnread(c.uid)
        if (unseen.remove(user) && c != null && c.unread > 0 && c.uid !in inView) messaged(app, c)
    }
    return done
}

private suspend fun messaged(app: App, c: Conversation) {
    if (app.toasting() && NotificationTag.CHATS !in inView) app.toasts.emit { openChat, _ ->
        app.toast(
            c.uid, if (c.flash) Icons.Rounded.Bolt else Icons.AutoMirrored.Rounded.Chat, if (c.flash) "New flash" else "New message",
            c.name, c.preview.smileysAsText(), c.avatar, c.unread,
        ) { openChat(c.userUid) }
    }
    if (!app.notifying() || c.uid in app.bubblesOpen) return
    val open = app.mainFront.value
    checking.withLock {
        // With the app open its toast is what catches the eye: the notification only joins the shade.
        showMessage(app, c, c.unread, quiet = open)
        app.prefs(SYNC_PREFS).edit().putInt(c.uid, c.unread).apply()
        rememberShown(app)
    }
    if (!app.serviceRunning.value && !open) scheduleBurst(app, restart = false)
}

private suspend fun reacted(app: App, c: Conversation, text: String) {
    if (c.uid in inView) return
    if (app.toasting()) app.toasts.emit { openChat, _ ->
        app.toast(c.uid, Icons.Rounded.AddReaction, "New reaction", c.name, text.removePrefix(c.name).trim().replaceFirstChar { it.uppercase() }, c.avatar, 1) { openChat(c.userUid) }
    }
    if (app.notifying() && c.uid !in app.bubblesOpen) showReaction(app, c, text, quiet = app.mainFront.value)
}

private suspend fun commented(app: App, e: ChatEvent) {
    val video = e.type == Event.VIDEO_COMMENT
    val tag = if (video) NotificationTag.VIDEO_COMMENTS else NotificationTag.COMMENTS
    val m = app.site.members.card(e.userUid)
    if (app.toasting()) app.toasts.emit { _, open ->
        app.toast(tag, Icons.Rounded.FormatQuote, if (video) "New video comment" else "New testimonial", m.name, if (video) "Commented on your video" else "Wrote you a testimonial", m.avatar, 1) { open(tag) }
    }
}

/**
 * A reaction by the other member to one of the user's messages, in words ("Rafa reacted 🔥 to "See you""), with its
 * conversation; null for anything else. The cache takes the new reactions either way, open thread or not.
 */
private suspend fun reactionNews(app: App, e: ChatEvent): Pair<Conversation, String>? {
    if (e.type != Event.REACT || e.postId.isEmpty()) return null
    val dao = ChatDb.get(app).dao()
    dao.setReacts(e.postId, e.reacts.takeIf { it != "0,0" }.orEmpty())
    val m = dao.message(e.postId) ?: return null
    if (m.senderUid != app.site.session.uid.value) return null
    // "sender,receiver": on the user's own message, the other member's reaction is the second.
    val emoji = reactions.firstOrNull { it.first == e.reacts.split(',').getOrNull(1)?.toIntOrNull() }?.second ?: return null
    val c = dao.conversation(m.conversationUid) ?: return null
    return c to "${c.name} reacted $emoji to “${m.summary().take(40)}”"
}

/**
 * What the status says and no event told: a message sent without a connection, a chat read or written in elsewhere. A few chats are read again and
 * announced like any news; many, or the [first] look on coming to the front, quietly.
 */
private suspend fun compare(app: App, status: Unread, first: Boolean) {
    val dao = ChatDb.get(app).dao()
    val known = dao.all().associateBy { it.uid }
    val unread = status.chats.mapTo(HashSet()) { it.uid }
    known.values.forEach { if (it.unread > 0 && it.uid !in unread) dao.clearUnread(it.uid) }
    val changed = status.chats.filter { s -> known[s.uid].let { it == null || it.lastDate != s.lastDate || it.unread != s.n } }
    if (first || changed.size > 4) chatsOf(app, changed.mapTo(HashSet()) { it.uid })
    else changed.forEach { app.missed.emit(it.userUid to (it.lastDate > (known[it.uid]?.lastDate ?: 0))) }
}

/** Away this long, the user may be somewhere else. */
private const val AWAY_MS = 5 * 60_000L

/** While the app is in front: unread counts, the device's position, and the position again when location is switched on. */
@OptIn(FlowPreview::class)
@Composable
internal fun ForegroundSync(app: App, tab: () -> Tab, unread: MutableIntState, visits: MutableIntState) {
    val site = app.site
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // When the app was left. A new window (also after a swipe from recents while Live kept the process), or a return after a while: a fresh fix at once.
    val left = remember { longArrayOf(-AWAY_MS) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var first = true
            suspend fun look() = attempt({}) {
                val u = site.chat.unread(active = true)
                visits.intValue = u.visits
                compare(app, u, first)
                first = false
            }
            launch { ChatDb.get(context).dao().unreadTotal().collect { unread.intValue = it } }
            launch { app.locate(force = SystemClock.elapsedRealtime() - left[0] >= AWAY_MS) }
            launch {
                try {
                    awaitCancellation()
                } finally {
                    left[0] = SystemClock.elapsedRealtime()
                }
            }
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
            launch { site.chat.events.filter { it.type == Event.VISIT }.debounce(1_000).collect { look() } }
            // Coming to the front once the connection stands, a moment away, not before it and after it; then at every reconnect, and
            // as the site's own page does every 2 min, 35 s without the connection: events come from the sender's device, which may
            // send none, and the site shows the user online only while it is asked.
            withTimeoutOrNull(1_500) { site.socket.connected.first { it } }
            while (true) {
                app.online.first { it }
                look()
                withTimeoutOrNull(if (site.socket.connected.value) 120_000L else 35_000L) { site.socket.connected.drop(1).first { it } }
            }
        }
    }
}
