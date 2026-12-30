package tbn.app

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import tbn.core.SiteError
import tbn.design.attempt
import tbn.site.PUSH_KEY
import tbn.site.pushToken
import tbn.site.PushToken

private const val PUSH_PREFS = "push"
private const val GMS = "com.google.android.gms"
private const val RENEW_MS = 7 * 86_400_000L
private const val WORKS_MS = 86_400_000L

/**
 * The site's own pushes, through the connection Google Play services holds anyway: no socket and no server of ours. A push shows nothing by itself;
 * it only has the site asked what is new, as the periodic check does.
 */
class Push(private val app: App) {
    private val prefs = app.prefs(PUSH_PREFS)
    private val changing = Mutex()
    private var asked: Pair<String, CompletableDeferred<String>>? = null
    private var token: PushToken?
        get() = prefs.getString("token", null)?.let(::pushToken)
        set(t) = prefs.edit().putString("token", t?.stored()).putLong("renewed", System.currentTimeMillis()).apply()
    val on = MutableStateFlow(prefs.contains("token"))
    /** The last push: when it came, and what was new then. */
    val last = MutableStateFlow(prefs.getLong("at", 0) to prefs.getString("what", "")!!)

    val available get() = try {
        app.packageManager.getPackageInfo(GMS, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** They do come: one in the last day. Until then, and whenever they stop, the periodic check goes on as without them. */
    val works get() = on.value && System.currentTimeMillis() - last.value.first < WORKS_MS

    suspend fun set(on: Boolean) = changing.withLock {
        if (on) {
            val id = UUID.randomUUID().toString()
            token = app.site.push.register(endpoint(id))
            prefs.edit().putString("id", id).apply()
        } else {
            // Refused: Google knows it no more.
            token?.let { try { app.site.push.drop(it) } catch (e: SiteError) { } }
            prefs.edit().clear().apply()
            last.value = 0L to ""
        }
        this.on.value = on
        scheduleSync(app)
    }

    /** Weekly, as the site's page does; one that cannot be renewed is made anew. */
    suspend fun renew() {
        val t = token ?: return
        if (System.currentTimeMillis() - prefs.getLong("renewed", 0) < RENEW_MS) return
        attempt({}) {
            try {
                changing.withLock { token = app.site.push.renew(t) }
            } catch (e: SiteError) {
                set(true)
            }
        }
    }

    /** Signed out: nothing more comes, also when the site or Google cannot be told just now. */
    suspend fun forget() {
        withTimeoutOrNull(8_000) { attempt({}) { if (on.value) set(false) } }
        prefs.edit().clear().apply()
        on.value = false
        last.value = 0L to ""
    }

    /** A push address for the site's key, from Play services; its answer comes as a broadcast, late on a phone just started. */
    private suspend fun endpoint(id: String): String {
        val answer = CompletableDeferred<String>().also { asked = id to it }
        app.sendBroadcast(
            Intent("com.google.iid.TOKEN_REQUEST").setPackage(GMS).putExtra("scope", "GCM").putExtra("kid", "0:$id")
                .putExtra("sender", PUSH_KEY).putExtra("subscription", PUSH_KEY).putExtra("X-subscription", PUSH_KEY)
                .putExtra("subtype", "wp:$id").putExtra("X-subtype", "wp:$id")
                .putExtra("app", PendingIntent.getBroadcast(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)),
        )
        return "https://fcm.googleapis.com/fcm/send/" + (withTimeoutOrNull(60_000) { answer.await() } ?: throw SiteError("No answer from Google Play services"))
    }

    /** [answer]: "0:id:token". */
    fun answered(answer: String?) {
        val (_, id, address) = answer?.split(':', limit = 3)?.takeIf { it.size == 3 } ?: return
        asked?.takeIf { it.first == id }?.second?.complete(address)
    }

    /** One of ours, by the id it was asked for with. */
    fun isOurs(subtype: String?) = on.value && subtype == "wp:" + prefs.getString("id", null)

    suspend fun came() {
        val at = System.currentTimeMillis()
        fun note(what: String) {
            last.value = at to what
            prefs.edit().putLong("at", at).putString("what", what).apply()
        }
        if (!mayCheck(app)) return note(if (app.mainFront.value) "app open" else "notifications off")
        note("checking")
        scheduleSync(app)
        val done = withTimeoutOrNull(8_000) { attempt({ note("no connection") }) { note(if (checkAndNotify(app, notify = true)) "message" else "no new message") } }
        // A broadcast has seconds: a slow network goes on in a worker.
        if (done == null) {
            note("slow connection")
            WorkManager.getInstance(app).enqueueUniqueWork(PUSH_PREFS, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SyncWorker>().build())
        }
    }
}

/** From Google Play services alone (its permission): the address asked for, and the pushes. */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val push = context.app.push
        if (intent.action == "com.google.android.c2dm.intent.REGISTRATION") return push.answered(intent.getStringExtra("registration_id"))
        if (!push.isOurs(intent.getStringExtra("subtype"))) return
        // Received: Play services asks.
        resultCode = Activity.RESULT_OK
        val done = goAsync()
        context.app.scope.launch {
            try {
                push.came()
            } finally {
                done.finish()
            }
        }
    }
}
