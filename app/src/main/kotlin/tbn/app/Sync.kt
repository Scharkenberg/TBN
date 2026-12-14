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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.toBitmap
import coil3.transform.CircleCropTransformation
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tbn.core.Event
import tbn.core.SessionExpired
import tbn.core.SiteError
import tbn.design.hhmm
import tbn.feature.chat.ChatDb
import tbn.feature.chat.ConversationEntity
import tbn.feature.chat.toEntity

private const val MESSAGES = "messages_private"
private const val OLD_MESSAGES = "messages"
private const val ACTIVITY = "activity"
private const val SERVICE = "live"
private const val KEY_REPLY = "reply"
const val BURST = "burst"
const val SYNC_PREFS = "sync"
private const val PERIODIC = "periodic"
private const val LIVE_ID = 1
private const val PRUNE_AFTER_MS = 30L * 86_400_000
private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
private val checking = Mutex()

fun createChannels(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.deleteNotificationChannel(OLD_MESSAGES)
    manager.createNotificationChannels(
        listOf(
            NotificationChannel(MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE },
            NotificationChannel(ACTIVITY, "Visits and comments", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(SERVICE, "Live messages", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
        )
    )
}

fun scheduleSync(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "sync", ExistingPeriodicWorkPolicy.UPDATE,
        PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).setInputData(workDataOf(PERIODIC to true)).build(),
    )
}

/** Three checks after leaving the app: +2, +6, +14 min; restart = false keeps a running chain. */
fun scheduleBurst(context: Context, restart: Boolean = true) {
    val step = { minutes: Long -> OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(minutes, TimeUnit.MINUTES).setConstraints(network).build() }
    WorkManager.getInstance(context).beginUniqueWork(BURST, if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, step(2)).then(step(4)).then(step(8)).enqueue()
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        if (inputData.getBoolean(PERIODIC, false)) ChatDb.get(app).dao().pruneMessages(System.currentTimeMillis() - PRUNE_AFTER_MS)
        if (app.foreground.value || (app.serviceRunning && app.site.socket.connected.value)) return Result.success()
        if (app.site.session.myUid.isEmpty() && !app.site.cachedUid()) return Result.success()
        try {
            checkAndNotify(app, notify = true)
        } catch (e: SessionExpired) {
            return Result.success()
        } catch (e: IOException) {
            return Result.success()
        }
        return Result.success()
    }
}

/** notify = false rewrites the unread baseline from the server without showing anything. */
suspend fun checkAndNotify(app: App, notify: Boolean) = checking.withLock {
    val site = app.site
    val prefs = app.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
    val show = notify && NotificationManagerCompat.from(app).areNotificationsEnabled()
    val unread = site.chat.unread(active = false)
    val first = !prefs.contains("init")
    val fresh = if (first) emptyMap() else unread.byConversation.filter { (uid, n) -> n > prefs.getInt(uid, 0) }
    if (show && fresh.isNotEmpty()) {
        val cards = site.chat.cards(site.chat.heads().filter { it.uid in fresh })
        ChatDb.get(app).dao().upsertConversations(cards.map { it.toEntity() })
        cards.forEach { showMessage(app, it.toEntity(), fresh.getValue(it.uid)) }
    }
    if (show && !first) {
        if (unread.visits > prefs.getInt("visits", 0)) showCount(app, "visits", count(unread.visits, "visit", "visits"))
        if (unread.comments > prefs.getInt("comments", 0)) showCount(app, "comments", count(unread.comments, "testimonial", "testimonials"))
        if (unread.videoComments > prefs.getInt("vcomments", 0)) showCount(app, "vcomments", count(unread.videoComments, "video comment", "video comments"))
    }
    prefs.edit().clear().putBoolean("init", true).putInt("visits", unread.visits).putInt("comments", unread.comments).putInt("vcomments", unread.videoComments)
        .apply { unread.byConversation.forEach { (uid, n) -> putInt(uid, n) } }.apply()
    if (show && fresh.isNotEmpty() && !app.serviceRunning) scheduleBurst(app, restart = false)
}

private fun count(n: Int, one: String, many: String) = if (n == 1) "1 new $one" else "$n new $many"

private suspend fun avatar(context: Context, url: String): IconCompat? {
    val r = SingletonImageLoader.get(context).execute(
        ImageRequest.Builder(context).data(url).size(144).transformations(CircleCropTransformation()).allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED).build()
    )
    return (r as? SuccessResult)?.image?.toBitmap()?.let { IconCompat.createWithBitmap(it) }
}

private fun openChat(context: Context, userUid: String) =
    Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(CHAT_WITH, userUid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

private suspend fun showMessage(context: Context, c: ConversationEntity, count: Int) {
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
    val text = (if (c.flash) "Flash: " else "") + c.preview
    val style = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
        .addMessage(if (count > 1) "$text (+${count - 1})" else text, c.lastDate, sender)
    val open = PendingIntent.getActivity(context, id, openChat(context, c.userUid), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val n = NotificationCompat.Builder(context, MESSAGES)
        .setSmallIcon(R.drawable.ic_notification)
        .setStyle(style)
        // System time would follow the 12/24 h setting.
        .setShowWhen(false)
        .setSubText(hhmm(c.lastDate))
        .setShortcutId(c.uid)
        .setLocusId(LocusIdCompat(c.uid))
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(NotificationCompat.Builder(context, MESSAGES).setSmallIcon(R.drawable.ic_notification).setContentTitle("New message").build())
        .setAutoCancel(true)
        .setContentIntent(open)
        .addAction(
            NotificationCompat.Action.Builder(IconCompat.createWithResource(context, android.R.drawable.ic_menu_send), "Reply", broadcast(KEY_REPLY, true))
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
    NotificationManagerCompat.from(context).notify(c.uid, 0, n)
}

/** One per kind, replaced on change. */
private fun showCount(context: Context, kind: String, title: String) {
    NotificationManagerCompat.from(context).notify(
        kind, 0,
        NotificationCompat.Builder(context, ACTIVITY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setShowWhen(false)
            .setSubText(hhmm(System.currentTimeMillis()))
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, kind.hashCode(), Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build(),
    )
}

/** Hands the action to a worker: a broadcast has seconds, a send may need longer and must survive failures. */
class ChatActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val data = workDataOf(
            "conversation" to intent.getStringExtra("conversation"),
            "user" to intent.getStringExtra("user"),
            "text" to RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString(),
        )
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
        return try {
            if (site.session.myUid.isEmpty() && !(site.cachedUid() && site.resume(active = false))) return Result.success()
            val incoming = site.chat.base(conversation).messages.filter { it.senderUid != site.session.myUid }
            if (incoming.isNotEmpty()) site.chat.markRead(user, incoming.maxOf { it.id })
            if (text != null) site.chat.send(conversation, user, text, null)
            NotificationManagerCompat.from(app).cancel(conversation, 0)
            checkAndNotify(app, notify = false)
            Result.success()
        } catch (e: IOException) {
            Result.retry()
        } catch (e: SiteError) {
            Result.failure()
        } catch (e: SessionExpired) {
            Result.failure()
        }
    }

    override suspend fun getForegroundInfo() = ForegroundInfo(
        LIVE_ID + 1, NotificationCompat.Builder(applicationContext, SERVICE).setSmallIcon(R.drawable.ic_notification).setContentTitle("Sending").build(),
    )
}

class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        val app = application as App
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            stopSelf()
            return
        }
        val n = NotificationCompat.Builder(this, SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Live messages")
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, LIVE_ID, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        try {
            ServiceCompat.startForeground(this, LIVE_ID, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0)
        } catch (e: IllegalStateException) {
            // A background restart may not start a foreground service (API 31+).
            stopSelf()
            return
        }
        app.serviceRunning = true
        val events = setOf(Event.MESSAGE, Event.FLASH, Event.VISIT, Event.COMMENT, Event.VIDEO_COMMENT)
        scope.launch {
            // Socket events, and every reconnect so nothing sent during a gap is missed.
            merge(app.site.chat.events.filter { it.type in events }.map { }, app.site.socket.connected.drop(1).filter { it }.map { })
                .debounce(1500)
                .collect {
                    try {
                        checkAndNotify(app, notify = true)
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