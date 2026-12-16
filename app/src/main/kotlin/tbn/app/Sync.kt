package tbn.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.os.bundleOf
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.workDataOf
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import coil3.request.allowHardware
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.SingletonImageLoader
import coil3.toBitmap
import coil3.transform.CircleCropTransformation
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tbn.core.ChatEvent
import tbn.core.Event
import tbn.core.reactions
import tbn.design.attempt
import tbn.design.launchAccent
import tbn.design.NotificationTag
import tbn.feature.chat.ChatDb
import tbn.feature.chat.ConversationEntity
import tbn.feature.chat.summary
import tbn.feature.chat.toEntity

private const val CH_MESSAGES = "messages_private"
private const val CH_FLASHES = "flashes"
private const val CH_VISITS = "visits_min"
private const val CH_COMMENTS = "comments"
private const val CH_LIVE = "live"
/** Channels of earlier versions, deleted where the current ones are created. */
// A channel keeps its importance once created: a new id is the only way to change it.
private val RETIRED_CHANNELS = listOf("messages", "activity", "visits")
private const val KEY_REPLY = "reply"
private const val READ = "read"
private const val LIVE_OFF = "live_off"
const val BURST = "burst"
const val SYNC_PREFS = "sync"
private const val PERIODIC = "periodic"
private const val LIVE_ID = 1
private const val PRUNE_AFTER_MS = 30L * 86_400_000
private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
private val checking = Mutex()

/** Which periodic check is scheduled, and when the app was last in the foreground. */
private const val WORK_PREFS = "work"
private const val SCHEDULED = "scheduled"
private const val LAST_OPEN = "last_open"
/** The install time last seen, to notice an update. */
private const val INSTALLED = "installed"
private const val SHOWN = "shown"
/** Chat notifications fold into one group under a summary, as messengers do. */
private const val GROUP_CHATS = "chats"
private const val SUMMARY = "chats_summary"
private const val COUNT = "tbn.count"
/** A reaction's notification tag: this, then the conversation uid. */
private const val REACT_TAG = "react:"
private const val SYNC_FAST = "sync15"
private const val SYNC_IDLE = "sync60"
private const val RETIRED_SYNC = "sync"
private const val IDLE_AFTER_MS = 86_400_000L

fun createChannels(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = context.getSystemService(NotificationManager::class.java)
    RETIRED_CHANNELS.forEach(manager::deleteNotificationChannel)
    manager.createNotificationChannels(
        listOf(
            NotificationChannel(CH_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE },
            NotificationChannel(CH_FLASHES, "Flashes", NotificationManager.IMPORTANCE_DEFAULT),
            // Silent and folded away among the minimized notifications.
            NotificationChannel(CH_VISITS, "Visits", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
            NotificationChannel(CH_COMMENTS, "Testimonials and comments", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_LIVE, "Live messages", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
        )
    )
}

/**
 * After an app update: some systems clear the app's notifications when it is replaced, so what is still unread comes
 * back, silently, unless it is still shown. Runs once per installed version.
 */
suspend fun restoreAfterUpdate(app: App) {
    val prefs = app.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE)
    val installed = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
    val known = prefs.getLong(INSTALLED, 0)
    if (known == installed) return
    prefs.edit().putLong(INSTALLED, installed).apply()
    if (known == 0L || !NotificationManagerCompat.from(app).areNotificationsEnabled()) return
    if (app.site.session.myUid.isEmpty() && !app.site.cachedUid()) return
    try {
        checkAndNotify(app, notify = true, restore = true)
    } catch (e: IOException) {
    } catch (e: IllegalStateException) {
        // SiteError or SessionExpired: the next check shows what is new.
    }
}

/** The app came to the foreground: the periodic check returns to every 15 min. */
fun markOpened(app: App) {
    app.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE).edit().putLong(LAST_OPEN, System.currentTimeMillis()).apply()
    scheduleSync(app)
}

/**
 * The periodic check: every 15 min (5 min flex, so the system can batch it), hourly once the app has not been opened for a day,
 * none while signed out or with notifications off. WorkManager is touched only when that choice changes.
 */
fun scheduleSync(app: App) {
    val prefs = app.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val wanted = when {
        app.site.session.myUid.isEmpty() && !app.site.cachedUid() -> ""
        !NotificationManagerCompat.from(app).areNotificationsEnabled() -> ""
        now - prefs.getLong(LAST_OPEN, now) > IDLE_AFTER_MS -> SYNC_IDLE
        else -> SYNC_FAST
    }
    val current = prefs.getString(SCHEDULED, null)
    if (wanted == current) return
    val work = WorkManager.getInstance(app)
    if (current == null) work.cancelUniqueWork(RETIRED_SYNC)
    listOf(SYNC_FAST, SYNC_IDLE).filter { it != wanted }.forEach(work::cancelUniqueWork)
    // Off: when notifications come back, the first check sets a fresh baseline instead of announcing old unread.
    if (wanted.isEmpty()) app.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    else work.enqueueUniquePeriodicWork(
        wanted, ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<SyncWorker>(if (wanted == SYNC_FAST) 15L else 60L, TimeUnit.MINUTES, 5, TimeUnit.MINUTES)
            .setConstraints(network).setInputData(workDataOf(PERIODIC to true)).build(),
    )
    prefs.edit().putString(SCHEDULED, wanted).apply()
}

/** Three checks after leaving the app: +2, +6, +14 min; restart = false keeps a running chain. Callers have checked notifications are on. */
fun scheduleBurst(context: Context, restart: Boolean = true) {
    val step = { minutes: Long -> OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(minutes, TimeUnit.MINUTES).setConstraints(network).build() }
    WorkManager.getInstance(context).beginUniqueWork(BURST, if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, step(2)).then(step(4)).then(step(8)).enqueue()
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val periodic = inputData.getBoolean(PERIODIC, false)
        if (periodic) ChatDb.get(app).dao().pruneMessages(System.currentTimeMillis() - PRUNE_AFTER_MS)
        val runs = NotificationManagerCompat.from(app).areNotificationsEnabled() && !app.foreground.value &&
            !(app.serviceRunning && app.site.socket.connected.value) && (app.site.session.myUid.isNotEmpty() || app.site.cachedUid())
        if (runs) {
            try {
                checkAndNotify(app, notify = true)
            } catch (e: IOException) {
            } catch (e: IllegalStateException) {
                // SiteError or SessionExpired: the next run tries again.
            }
        }
        // Last, as it may replace this very work: hourly after a day away, none with notifications off.
        if (periodic) scheduleSync(app)
        return Result.success()
    }
}

/**
 * notify = false rewrites the unread baseline from the server without showing anything; callers pass true only with
 * notifications on. restore puts back, silently, what is still unread but no longer shown (after an app update).
 */
suspend fun checkAndNotify(app: App, notify: Boolean, restore: Boolean = false) = checking.withLock {
    val site = app.site
    val prefs = app.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
    val show = notify
    val unread = site.chat.unread(active = false)
    val first = !prefs.contains("init")
    val shown = if (restore) shownTags(app) else emptySet()
    // Only what was on screen before the update comes back: not what had been dismissed.
    val before = if (restore) app.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE).getStringSet(SHOWN, emptySet()).orEmpty() else emptySet()
    val fresh = when {
        first -> emptyMap()
        restore -> unread.byConversation.filter { (uid, n) -> n > 0 && uid in before && uid !in shown }
        else -> unread.byConversation.filter { (uid, n) -> n > prefs.getInt(uid, 0) }
    }
    if (show && fresh.isNotEmpty()) {
        val cards = site.chat.cards(site.chat.heads().filter { it.uid in fresh })
        ChatDb.get(app).dao().upsertConversations(cards.map { it.toEntity() })
        cards.forEach { showMessage(app, it.toEntity(), fresh.getValue(it.uid), restore) }
    }
    // The count notifications: the tag is also the prefs key of the last count seen.
    val counts = listOf(
        Count(NotificationTag.VISITS, unread.visits, "visit", "visits"),
        Count(NotificationTag.COMMENTS, unread.comments, "testimonial", "testimonials"),
        Count(NotificationTag.VIDEO_COMMENTS, unread.videoComments, "video comment", "video comments"),
    )
    if (show && !first) counts.filter { if (restore) it.n > 0 && it.tag in before && it.tag !in shown else it.n > prefs.getInt(it.tag, 0) }.forEach { showCount(app, it.tag, it.n, it.title, restore) }
    prefs.edit().clear().putBoolean("init", true)
        .apply { counts.forEach { putInt(it.tag, it.n) } }
        .apply { unread.byConversation.forEach { (uid, n) -> putInt(uid, n) } }.apply()
    if (show && fresh.isNotEmpty() && !app.serviceRunning) scheduleBurst(app, restart = false)
    rememberShown(app)
}

private fun shownTags(context: Context) =
    context.getSystemService(NotificationManager::class.java).activeNotifications.mapNotNull { it.tag }.toSet()

/** Which notifications are on screen: after an update, only these are put back. Kept at every check and every exit from the app. */
fun rememberShown(context: Context) {
    context.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE).edit().putStringSet(SHOWN, shownTags(context)).apply()
}

/**
 * A reaction by the other member to one of the user's messages, in words ("Rafa reacted 🔥 to "See you""), with its
 * conversation; null for anything else. The cache takes the new reactions either way, open thread or not.
 */
suspend fun reactionNews(app: App, e: ChatEvent): Pair<ConversationEntity, String>? {
    if (e.type != Event.REACT || e.postId.isEmpty()) return null
    val dao = ChatDb.get(app).dao()
    dao.setReacts(e.postId, e.reacts.takeIf { it != "0,0" }.orEmpty())
    val m = dao.message(e.postId) ?: return null
    if (m.senderUid != app.site.session.myUid) return null
    // "sender,receiver": on the user's own message, the other member's reaction is the second.
    val emoji = reactions.firstOrNull { it.first == e.reacts.split(',').getOrNull(1)?.toIntOrNull() }?.second ?: return null
    val c = dao.conversation(m.conversationUid) ?: return null
    return c to "${c.name} reacted $emoji to “${m.summary().take(40)}”"
}

/** A reaction as a notification in the chats' group; it goes when the chat is opened. */
fun showReaction(context: Context, c: ConversationEntity, text: String) {
    val open = PendingIntent.getActivity(context, ("react" + c.uid).hashCode(), openChat(context, c.userUid), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    NotificationManagerCompat.from(context).notify(
        REACT_TAG + c.uid, 0,
        base(context, CH_MESSAGES, "New reaction", System.currentTimeMillis())
            .setContentTitle(c.name).setContentText(text).setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(GROUP_CHATS).addExtras(bundleOf(COUNT to 0)).setContentIntent(open).build(),
    )
    updateSummary(context)
}

/** The user opened what [tag] is about. Visits are then read on the site too, so new ones count from zero. */
fun clearNotification(context: Context, tag: String) {
    NotificationManagerCompat.from(context).cancel(tag, 0)
    NotificationManagerCompat.from(context).cancel(REACT_TAG + tag, 0)
    // A conversation's shortcut goes with its notification: read or deleted, it is not pushed any more.
    ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(tag))
    updateSummary(context)
    if (tag == NotificationTag.VISITS) context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE).edit().putInt(tag, 0).apply()
}

private class Count(val tag: String, val n: Int, one: String, many: String) {
    val title = if (n == 1) "1 new $one" else "$n new $many"
}

private suspend fun avatar(context: Context, url: String): IconCompat? {
    val r = SingletonImageLoader.get(context).execute(
        ImageRequest.Builder(context).data(url).size(144).transformations(CircleCropTransformation()).allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED).build()
    )
    return (r as? SuccessResult)?.image?.toBitmap()?.let { IconCompat.createWithBitmap(it) }
}

private fun openChat(context: Context, userUid: String) =
    Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(CHAT_WITH, userUid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/**
 * What every notification shares: icon, the app's accent, the time as a 24-hour line, auto-cancel, and a lock-screen version
 * that only says what [kind] it is. [time] null leaves the time line out; a [count] above one joins it ("HH:mm · 6 new"),
 * the line Android 16 still shows on a conversation, whose title it replaces with the shortcut's name.
 */
private fun base(context: Context, channel: String, kind: String, time: Long?, count: Int = 1, quiet: Boolean = false): NotificationCompat.Builder {
    val app = context.applicationContext as App
    val accent = launchAccent(app.uiPrefs, app)
    return NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(accent)
        // The system's own timestamp in the header: shown in every layout (a conversation drops the subtext), relative
        // when recent, with the date when older, in the device's 12/24 h format.
        .apply { if (time != null && time > 0) setWhen(time).setShowWhen(true) else setShowWhen(false) }
        .apply { if (count > 1) setSubText("$count new") }
        .setAutoCancel(true)
        // Discreet mode, or a notification put back after an update: no sound, no vibration.
        .setSilent(quiet || app.uiPrefs.discreet.on || !app.uiPrefs.chatSound.on)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_notification).setColor(accent).setContentTitle(kind).build())
}

private suspend fun showMessage(context: Context, c: ConversationEntity, count: Int, quiet: Boolean) {
    val id = c.uid.hashCode()
    val kind = if (c.flash) "New flash" else "New message"
    val open = PendingIntent.getActivity(context, id, openChat(context, c.userUid), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    // Discreet mode: no name, picture, preview or shortcut; only what kind it is, and silent.
    if ((context.applicationContext as App).uiPrefs.discreet.on) {
        NotificationManagerCompat.from(context).notify(
            c.uid, 0,
            base(context, if (c.flash) CH_FLASHES else CH_MESSAGES, kind, c.lastDate, count, quiet)
                .setContentTitle(if (count > 1) "$count new ${if (c.flash) "flashes" else "messages"}" else kind)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE).setContentIntent(open)
                .setGroup(GROUP_CHATS).addExtras(bundleOf(COUNT to count)).build(),
        )
        updateSummary(context)
        return
    }
    val icon = avatar(context, c.avatar)
    val sender = Person.Builder().setName(c.name).setKey(c.userUid).setIcon(icon).build()
    ShortcutManagerCompat.pushDynamicShortcut(
        context,
        ShortcutInfoCompat.Builder(context, c.uid)
            .setShortLabel(c.name).setPerson(sender).setLongLived(true).setIcon(icon ?: IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setLocusId(LocusIdCompat(c.uid)).setCategories(setOf("android.shortcut.conversation"))
            .setIntent(openChat(context, c.userUid))
            .build(),
    )
    fun broadcast(action: String, mutable: Boolean) = PendingIntent.getBroadcast(
        context, id + action.hashCode(),
        Intent(context, ChatActionReceiver::class.java).setAction(action).putExtra("conversation", c.uid).putExtra("user", c.userUid),
        PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
    )
    // Every unread message when this phone has them all (a thread opened before); else the newest alone. The count goes
    // on the notification only when it shows that many messages, so the system's count never promises more than it holds.
    val cached = ChatDb.get(context).dao().messages(c.uid, count).first().takeWhile { it.senderUid == c.userUid }
    val shown = if (count > 1 && cached.size == count && cached.first().date >= c.lastDate - 60_000) cached.asReversed() else emptyList()
    val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
    if (shown.isEmpty()) style.addMessage(c.preview, c.lastDate, sender)
    else shown.forEach { m -> style.addMessage(m.summary(), m.date, sender) }
    val n = base(context, if (c.flash) CH_FLASHES else CH_MESSAGES, kind, c.lastDate, count, quiet)
        .setStyle(style)
        .apply { if (shown.isNotEmpty()) setNumber(count) }
        .setShortcutId(c.uid)
        .setLocusId(LocusIdCompat(c.uid))
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setPriority(if (c.flash) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(open)
        .setGroup(GROUP_CHATS)
        .addExtras(bundleOf(COUNT to count))
        .addAction(
            NotificationCompat.Action.Builder(IconCompat.createWithResource(context, R.drawable.ic_reply), "Reply", broadcast(KEY_REPLY, true))
                // Reply chips: the system adds its own suggestions where it can; these come everywhere, fitting a question or not.
                .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Reply").setChoices(quickReplies(shown.lastOrNull()?.text ?: c.preview)).build())
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setShowsUserInterface(false).setAllowGeneratedReplies(true)
                .build()
        )
        .addAction(
            NotificationCompat.Action.Builder(IconCompat.createWithResource(context, R.drawable.ic_mark_read), "Mark read", broadcast(READ, false))
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false)
                .build()
        )
        .build()
    NotificationManagerCompat.from(context).notify(c.uid, 0, n)
    updateSummary(context)
}

/**
 * The summary over the chat notifications: the system folds them beneath it, so thirty chats take one place in the shade
 * ("12 new messages in 5 chats", the latest lines listed), as WhatsApp and Telegram do. Silent: the chats alert, it never
 * does. Gone with the last chat notification.
 */
fun updateSummary(context: Context) {
    val manager = NotificationManagerCompat.from(context)
    val chats = context.getSystemService(NotificationManager::class.java).activeNotifications
        .filter { it.notification.group == GROUP_CHATS && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
    if (chats.isEmpty()) {
        manager.cancel(SUMMARY, 0)
        return
    }
    val messages = chats.sumOf { it.notification.extras.getInt(COUNT, 1) }
    val talks = chats.count { it.tag?.startsWith(REACT_TAG) != true }
    val title = if (messages == 0) "New reactions" else "$messages new ${if (messages == 1) "message" else "messages"}" + if (talks > 1) " in $talks chats" else ""
    val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
    // Discreet mode: the count alone, no names or text.
    if (!(context.applicationContext as App).uiPrefs.discreet.on) chats.sortedByDescending { it.notification.`when` }.take(6).forEach { s ->
        val e = s.notification.extras
        val who = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: e.getCharSequence(Notification.EXTRA_TITLE)
        style.addLine(listOfNotNull(who, e.getCharSequence(Notification.EXTRA_TEXT)).joinToString(": "))
    }
    val open = PendingIntent.getActivity(
        context, SUMMARY.hashCode(),
        Intent(context, MainActivity::class.java).putExtra(OPEN, NotificationTag.CHATS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    manager.notify(
        SUMMARY, 0,
        base(context, CH_MESSAGES, "New messages", chats.maxOf { it.notification.`when` }, quiet = true)
            .setContentTitle(title).setStyle(style).setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(GROUP_CHATS).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(open).build(),
    )
}

/** Three short answers for the reply chips: to a question yes, no, later; else a thumbs-up, OK, later. */
private fun quickReplies(last: String): Array<CharSequence> =
    if (last.trimEnd().endsWith('?')) arrayOf("Yes", "No", "Later") else arrayOf("\uD83D\uDC4D", "OK", "Talk later")


/** One per kind, replaced on change; opens the place it is about. */
private fun showCount(context: Context, tag: String, n: Int, title: String, quiet: Boolean) {
    val (channel, kind) = when (tag) {
        NotificationTag.VISITS -> CH_VISITS to "New visit"
        NotificationTag.COMMENTS -> CH_COMMENTS to "New testimonial"
        else -> CH_COMMENTS to "New video comment"
    }
    val open = Intent(context, MainActivity::class.java).putExtra(OPEN, tag).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    NotificationManagerCompat.from(context).notify(
        tag, 0,
        base(context, channel, kind, System.currentTimeMillis(), quiet = quiet)
            .setContentTitle(title)
            .setNumber(n)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setContentIntent(PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build(),
    )
}

/** The shown notification of a conversation, rebuilt with [change] and posted silently; nothing when it is gone. */
private fun repost(context: Context, conversation: String, change: Notification.Builder.() -> Unit) {
    val manager = context.getSystemService(NotificationManager::class.java)
    val shown = manager.activeNotifications.firstOrNull { it.tag == conversation && it.id == 0 } ?: return
    manager.notify(conversation, 0, Notification.Builder.recoverBuilder(context, shown.notification).setOnlyAlertOnce(true).apply(change).build())
}

/** Hands the action to a worker: a broadcast has seconds, a send may need longer and must survive failures. */
class ChatActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == LIVE_OFF) {
            (context.applicationContext as App).setLive(false)
            return
        }
        val conversation = intent.getStringExtra("conversation")!!
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
        // The shade shows the reply at once instead of a spinner until the send finishes.
        if (text != null) repost(context, conversation) { setRemoteInputHistory(arrayOf(text)) }
        val data = workDataOf("conversation" to conversation, "user" to intent.getStringExtra("user"), "text" to text)
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<ReplyWorker>().setInputData(data)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        )
    }
}

class ReplyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val conversation = inputData.getString("conversation")!!
        val user = inputData.getString("user")!!
        val text = inputData.getString("text")
        val site = app.site
        // A reply that will not be sent: the message stays unread in the shade, with a line saying so.
        fun notSent(): Result {
            if (text != null) repost(app, conversation) {
                setRemoteInputHistory(null)
                setSubText("Not sent")
            }
            return Result.failure()
        }
        return try {
            if (site.session.myUid.isEmpty() && !(site.cachedUid() && site.resume(active = false))) return notSent()
            val incoming = site.chat.base(conversation).messages.filter { it.senderUid != site.session.myUid }
            if (incoming.isNotEmpty()) site.chat.markRead(user, incoming.maxOf { it.id })
            if (text != null) site.chat.send(conversation, user, text, null)
            NotificationManagerCompat.from(app).cancel(conversation, 0)
            updateSummary(app)
            checkAndNotify(app, notify = false)
            Result.success()
        } catch (e: IOException) {
            if (runAttemptCount < 2) Result.retry() else notSent()
        } catch (e: IllegalStateException) {
            // SiteError or SessionExpired.
            notSent()
        }
    }

    override suspend fun getForegroundInfo() = ForegroundInfo(LIVE_ID + 1, base(applicationContext, CH_LIVE, "Sending", null).setContentTitle("Sending").build())
}

class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    /** The ongoing notification: its state from the socket and one action that turns Live off. */
    private fun status(connected: Boolean, paused: String?): Notification {
        val off = PendingIntent.getBroadcast(this, LIVE_ID, Intent(this, ChatActionReceiver::class.java).setAction(LIVE_OFF), PendingIntent.FLAG_IMMUTABLE)
        return base(this, CH_LIVE, "Live messages", null)
            .setAutoCancel(false)
            .setOngoing(true)
            .setContentTitle("Live messages")
            .setContentText(if (paused != null) "Paused: $paused" else if (connected) "Connected" else "Reconnecting")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(PendingIntent.getActivity(this, LIVE_ID, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(NotificationCompat.Action.Builder(IconCompat.createWithResource(this, R.drawable.ic_close), "Turn off", off).build())
            .build()
    }

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        val app = application as App
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            stopSelf()
            return
        }
        val connected = app.site.socket.connected
        try {
            ServiceCompat.startForeground(this, LIVE_ID, status(connected.value, app.thrifty.value), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0)
        } catch (e: IllegalStateException) {
            // A background restart may not start a foreground service (API 31+).
            stopSelf()
            return
        }
        app.serviceRunning = true
        // Re-posted only when the connection or the power-saving state changes.
        scope.launch {
            combine(connected, app.thrifty) { c, t -> c to t }.drop(1).distinctUntilChanged()
                .collect { (c, t) -> NotificationManagerCompat.from(this@LiveService).notify(LIVE_ID, status(c, t)) }
        }
        // Reactions change no count, so only the socket hears them: notified here while the app is in the background.
        scope.launch {
            app.site.chat.events.filter { it.type == Event.REACT }.collect { e ->
                attempt({}) { reactionNews(app, e)?.let { (c, text) -> if (!app.foreground.value) showReaction(this@LiveService, c, text) } }
            }
        }
        val events = setOf(Event.MESSAGE, Event.FLASH, Event.VISIT, Event.COMMENT, Event.VIDEO_COMMENT)
        scope.launch {
            // Socket events, and every reconnect so nothing sent during a gap is missed.
            merge(app.site.chat.events.filter { it.type in events }.map { }, connected.drop(1).filter { it }.map { })
                .debounce(1500)
                .collect {
                    try {
                        // In front, the app shows it itself; leaving it rewrites the baseline.
                        if (!app.foreground.value) checkAndNotify(app, notify = true)
                    } catch (e: IOException) {
                    } catch (e: IllegalStateException) {
                        // SiteError or SessionExpired: the next event tries again.
                    }
                }
        }
    }

    override fun onDestroy() {
        (application as App).serviceRunning = false
        scope.cancel()
        super.onDestroy()
    }
}