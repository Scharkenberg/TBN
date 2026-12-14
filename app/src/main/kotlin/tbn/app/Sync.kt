package tbn.app

import java.io.File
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.toBitmap
import coil3.transform.CircleCropTransformation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tbn.feature.chat.ChatDb
import tbn.feature.chat.ConversationEntity
import tbn.feature.chat.entity
import tbn.site.Site
import java.util.concurrent.TimeUnit

private const val MESSAGES = "messages"
private const val SERVICE = "live"
private const val KEY_REPLY = "reply"
private const val GROUP = "chats"
private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
private val checking = Mutex()

fun scheduleSync(context: Context) {
    if (Build.VERSION.SDK_INT >= 26) context.getSystemService(NotificationManager::class.java).createNotificationChannels(
        listOf(
            NotificationChannel(MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(SERVICE, "Live connection", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
        )
    )
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "sync", ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build(),
    )
}

/** Checks 2, 4 and 8 minutes after leaving the app ([restart]) or after a new message (kept if a burst already runs, so chains never stack or re-arm endlessly). */
fun scheduleBurst(context: Context, restart: Boolean = true) {
    val step = { minutes: Long -> OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(minutes, TimeUnit.MINUTES).setConstraints(network).build() }
    WorkManager.getInstance(context).beginUniqueWork("burst", if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, step(2)).then(step(4)).then(step(8)).enqueue()
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        // Nothing to show when notifications are off; nothing to check when signed out.
        if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return Result.success()
        if (app.site.session.myUid.isEmpty() && (!File(app.filesDir, "uid").exists() || !app.site.resume(active = false))) return Result.success()
        checkAndNotify(app)
        return Result.success()
    }
}

suspend fun checkAndNotify(app: App) = checking.withLock {
    val site = app.site
    val prefs = app.getSharedPreferences("sync", Context.MODE_PRIVATE)
    val inForeground = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    val counters = site.chat.counters(active = inForeground)
    val first = !prefs.contains("init")
    val fresh = if (first) emptyMap() else counters.unread.filter { (uid, n) -> n > prefs.getInt(uid, 0) }
    if (fresh.isNotEmpty()) {
        val dao = ChatDb.get(app).dao()
        val heads = site.chat.heads().filter { it.uid in fresh }
        val cards = site.chat.cards(heads)
        dao.upsertConversations(cards.map { it.entity() })
        if (!inForeground) cards.forEach { c -> dao.conversation(c.uid)?.let { showMessage(app, it, fresh.getValue(c.uid)) } }
    }
    if (!first && !inForeground && counters.visits > prefs.getInt("visits", 0)) showVisits(app, counters.visits)
    if (!first && !inForeground && counters.comments > prefs.getInt("comments", 0)) showCount(app, "comments", if (counters.comments == 1) "New testimonial" else "${counters.comments} new testimonials")
    if (!first && !inForeground && counters.videoComments > prefs.getInt("vcomments", 0)) showCount(app, "vcomments", if (counters.videoComments == 1) "New comment on your video" else "${counters.videoComments} new comments on your videos")
    prefs.edit().clear().putBoolean("init", true).putInt("visits", counters.visits).putInt("comments", counters.comments).putInt("vcomments", counters.videoComments).apply { counters.unread.forEach { (uid, n) -> putInt(uid, n) } }.apply()
    if (fresh.isNotEmpty() && !app.live.value) scheduleBurst(app, restart = false)
}

private suspend fun avatar(context: Context, url: String): IconCompat? {
    val r = SingletonImageLoader.get(context).execute(
        ImageRequest.Builder(context).data(url).size(144).transformations(CircleCropTransformation()).allowHardware(false).build()
    )
    return (r as? SuccessResult)?.image?.toBitmap()?.let { IconCompat.createWithBitmap(it) }
}

private fun openChat(context: Context, userUid: String) =
    Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("chat_with", userUid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

private suspend fun showMessage(context: Context, c: ConversationEntity, count: Int) {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
    val id = c.uid.hashCode()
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
    val text = (if (c.flash) "⚡ Flash: " else "") + c.preview
    val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
        .addMessage(if (count > 1) "$text (+${count - 1})" else text, c.lastDate, sender)
    val n = NotificationCompat.Builder(context, MESSAGES)
        .setSmallIcon(R.drawable.ic_notification)
        .setStyle(style)
        // The system would print the time in the device's 12/24 h style; the app always shows 24-hour HH:mm.
        .setShowWhen(false)
        .setSubText(tbn.design.hhmm(c.lastDate))
        .setShortcutId(c.uid)
        .setLocusId(LocusIdCompat(c.uid))
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setGroup(GROUP)
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(context, id, openChat(context, c.userUid), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .addAction(
            NotificationCompat.Action.Builder(IconCompat.createWithResource(context, android.R.drawable.ic_menu_send), "Reply", broadcast("reply", true))
                .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Reply").build())
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setShowsUserInterface(false).setAllowGeneratedReplies(true)
                .build()
        )
        .addAction(
            NotificationCompat.Action.Builder(IconCompat.createWithResource(context, android.R.drawable.ic_menu_view), "Mark read", broadcast("read", false))
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false)
                .build()
        )
        .build()
    val manager = NotificationManagerCompat.from(context)
    manager.notify(id, n)
    manager.notify(
        GROUP.hashCode(),
        NotificationCompat.Builder(context, MESSAGES).setSmallIcon(R.drawable.ic_notification).setGroup(GROUP).setGroupSummary(true).setAutoCancel(true).build(),
    )
}

/** Debug builds only: shows the local summary notification without contacting the site (icon and shade checks). */
fun debugNotification(context: Context) {
    if (BuildConfig.DEBUG) showVisits(context, 3)
}

private fun showVisits(context: Context, visits: Int) = showCount(context, "visits", if (visits == 1) "1 new visit" else "$visits new visits")

/** One summary notification per kind (visits, testimonials, video comments), replaced on each change. */
private fun showCount(context: Context, kind: String, title: String) {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
    NotificationManagerCompat.from(context).notify(
        kind.hashCode(),
        NotificationCompat.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setShowWhen(false)
            .setSubText(tbn.design.hhmm(System.currentTimeMillis()))
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 7, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build(),
    )
}

class ChatActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val conversation = intent.getStringExtra("conversation")!!
        val user = intent.getStringExtra("user")!!
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
        val app = context.applicationContext as App
        val pending = goAsync()
        app.scope.launch(Dispatchers.IO) {
            runCatching {
                if (app.site.session.myUid.isEmpty()) app.site.resume()
                val incoming = app.site.chat.base(conversation).messages.filter { it.senderUid != app.site.session.myUid }
                if (incoming.isNotEmpty()) app.site.chat.markRead(user, incoming.maxOf { it.id })
                if (text != null) app.site.chat.send(conversation, user, text, null)
            }
            NotificationManagerCompat.from(context).cancel(conversation.hashCode())
            pending.finish()
        }
    }
}

class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        val n = NotificationCompat.Builder(this, SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Live messages on")
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        ServiceCompat.startForeground(this, 1, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0)
        val app = application as App
        scope.launch {
            if (app.site.session.myUid.isEmpty()) runCatching { app.site.resume(active = false) }
            app.site.socket.start()
            app.site.chat.notifications()
                .filter { it.type in setOf("chat_message_sent", "flash_sent", "visit", "comment_sent", "video_comment_sent") }
                .debounce(1500)
                .collect { runCatching { checkAndNotify(app) } }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
