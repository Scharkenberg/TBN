package tbn.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import tbn.feature.chat.ChatDb
import tbn.feature.chat.entity
import java.util.concurrent.TimeUnit

private const val CHANNEL = "messages"
private const val KEY_REPLY = "reply"

fun scheduleSync(context: Context) {
    if (Build.VERSION.SDK_INT >= 26) context.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH))
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "sync",
        ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build(),
    )
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val site = (applicationContext as App).site
        if (site.session.myUid.isEmpty() && !site.resume()) return Result.success()
        val prefs = applicationContext.getSharedPreferences("sync", Context.MODE_PRIVATE)
        val dao = ChatDb.get(applicationContext).dao()
        val unread = site.chat.counters().unread
        val fresh = if (!prefs.contains("init")) emptyMap() else unread.filter { (uid, n) -> n > prefs.getInt(uid, 0) }
        if (fresh.isNotEmpty()) {
            val heads = site.chat.heads().filter { it.uid in fresh }
            dao.upsertConversations(site.chat.cards(heads).map { it.entity() })
            heads.forEach { h -> notifyMessage(applicationContext, h.uid, h.userUid, dao.conversation(h.uid).name, fresh.getValue(h.uid)) }
        }
        prefs.edit().clear().putBoolean("init", true).apply { unread.forEach { (uid, n) -> putInt(uid, n) } }.apply()
        return Result.success()
    }
}

fun notifyMessage(context: Context, conversationUid: String, userUid: String, name: String, count: Int) {
    val id = conversationUid.hashCode()
    val open = PendingIntent.getActivity(
        context, id,
        Intent(context, MainActivity::class.java).putExtra("chat_with", userUid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val reply = PendingIntent.getBroadcast(
        context, id,
        Intent(context, ReplyReceiver::class.java).putExtra("conversation", conversationUid).putExtra("user", userUid),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )
    val notification = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(name)
        .setContentText(if (count == 1) "New message" else "$count new messages")
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(open)
        .addAction(
            NotificationCompat.Action.Builder(android.R.drawable.ic_menu_send, "Reply", reply)
                .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Reply").build())
                .setAllowGeneratedReplies(true)
                .build()
        )
        .build()
    if (NotificationManagerCompat.from(context).areNotificationsEnabled()) NotificationManagerCompat.from(context).notify(id, notification)
}

class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)!!.getCharSequence(KEY_REPLY).toString()
        val conversation = intent.getStringExtra("conversation")!!
        val user = intent.getStringExtra("user")!!
        val site = (context.applicationContext as App).site
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            if (site.session.myUid.isEmpty()) site.resume()
            site.socket.start()
            site.chat.send(conversation, user, text, null)
            NotificationManagerCompat.from(context).cancel(conversation.hashCode())
            pending.finish()
        }
    }
}
