package tbn.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Process
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob

/** Live messages: keeps the connection up in the background, behind its ongoing notification. */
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
            .setContentText(if (paused != null) "${paused.replaceFirstChar { it.uppercase() }}: checks every 10 min" else if (connected) "Connected" else "Reconnecting")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(PendingIntent.getActivity(this, LIVE_ID, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(NotificationCompat.Action.Builder(IconCompat.createWithResource(this, R.drawable.ic_close), "Turn off", off).build())
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as App
        val connected = app.site.socket.connected
        try {
            ServiceCompat.startForeground(this, LIVE_ID, status(connected.value, app.thrifty.value), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0)
        } catch (e: IllegalStateException) {
            // A background restart may not start a foreground service (API 31+).
            stopSelf()
            return
        }
        // Below startForeground: a service stopped before it crashes the app (Android 8+).
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            stopSelf()
            return
        }
        app.serviceRunning.value = true
        // Re-posted only when the connection or the power-saving state changes.
        scope.launch {
            combine(connected, app.thrifty) { c, t -> c to t }.drop(1).distinctUntilChanged()
                .collect { (c, t) -> NotificationManagerCompat.from(this@LiveService).notify(LIVE_ID, status(c, t)) }
        }
    }

    /** Swiped from recents: the app quits, Live with it; Live starts again when the app is next opened (it stays on). */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // A closed bubble is a task too: only the app's own window ends it all.
        if (rootIntent?.component?.className == BubbleActivity::class.java.name) return
        // Stopped first, so Android does not restart it as a sticky service.
        stopSelf()
        Process.killProcess(Process.myPid())
    }

    override fun onDestroy() {
        (application as App).serviceRunning.value = false
        scope.cancel()
        super.onDestroy()
    }
}
