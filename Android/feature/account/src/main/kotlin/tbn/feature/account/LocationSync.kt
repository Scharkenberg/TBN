package tbn.feature.account

import tbn.feature.shared.locationGranted
import tbn.feature.shared.deviceFixes
import tbn.feature.shared.Located
import tbn.feature.shared.locationOn
import android.content.Context
import android.content.SharedPreferences
import android.location.Location
import java.io.IOException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.design.attempt

private const val DISPLAY_EVERY_MS = 60 * 60_000L

/** The location preferences file; the app clears it on sign-out. */
const val LOCATION_PREFS = "location"

class LocationPrefs(context: Context) {
    private val prefs = context.getSharedPreferences(LOCATION_PREFS, Context.MODE_PRIVATE)
    /** Off until the user picks the device location. */
    var system: Boolean
        get() = prefs.getBoolean("system", false)
        set(v) = prefs.edit().putBoolean("system", v).apply()
    var city: String
        get() = prefs.getString("city", "")!!
        set(v) = prefs.edit().putString("city", v).apply()
    var updated: Long
        get() = prefs.getLong("updated", 0)
        set(v) = prefs.edit().putLong("updated", v).apply()
    /** Where the last one sent was, "lat,lng". */
    private var place: String
        get() = prefs.getString("place", "")!!
        set(v) = prefs.edit().putString("place", v).apply()
    fun sent(l: Location) {
        place = "${l.latitude},${l.longitude}"
        updated = System.currentTimeMillis()
    }
    /** Within 200 m of the last one sent, less than a day ago: the lists do not search again for less either. */
    fun near(l: Location): Boolean {
        if (place.isEmpty() || System.currentTimeMillis() - updated > 24 * 60 * 60_000L) return false
        val (lat, lng) = place.split(',').map { it.toDouble() }
        val meters = FloatArray(1).also { Location.distanceBetween(lat, lng, l.latitude, l.longitude, it) }
        return meters[0] < 200
    }
    /** The last sent fix's source and accuracy, e.g. "gps ±12 m". */
    var fix: String
        get() = prefs.getString("fix", "")!!
        set(v) = prefs.edit().putString("fix", v).apply()
    /** The last six attempts to send, newest first: when, and what asked with what came of it, e.g. "pull · gps ±12 m · sent". */
    val attempts get() = prefs.getString("attempts", "")!!.lines().filter { it.isNotEmpty() }.map { it.substringBefore(' ').toLong() to it.substringAfter(' ') }
    fun log(line: String) = prefs.edit().putString("attempts", (listOf(System.currentTimeMillis() to line) + attempts).take(6).joinToString("\n") { (at, l) -> "$at $l" }).apply()
    /** Last known map display mode; "ghost" means the location is never sent. */
    var display: String
        get() = prefs.getString("display", "")!!
        set(v) = prefs.edit().putString("display", v).apply()
    /** When [display] was last read from the site. */
    var displayRead: Long
        get() = prefs.getLong("display_read", 0)
        set(v) = prefs.edit().putLong("display_read", v).apply()
    /** Fires at every change: a position sent while its page shows. */
    val changes = callbackFlow {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(l)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(l) }
    }
}

/**
 * Sends the device's position, always a fresh fix; [by]: what asked, for [LocationPrefs.log]. [onFirst] gets what came of the first one, sent or not; the attempt
 * then goes on for a better one by GPS, sent as well, but not when the app was merely opened and the phone is where it was. The result is what came of it all. No fix: nothing is sent, and the site keeps the last position.
 * Not while the map shows the user as hidden ("ghost"), a mode read again from the site at most hourly, beside the fix (it can
 * change in a browser). A network failure is retried twice (2 s, then 6 s).
 */
suspend fun syncDeviceLocation(context: Context, account: Account, by: String, onFirst: (Located) -> Unit): Located = coroutineScope {
    val prefs = LocationPrefs(context)
    fun ended(r: Located, outcome: String) = r.also { prefs.log("$by · $outcome") }
    if (!prefs.system) return@coroutineScope Located.Fixed
    if (!context.locationGranted()) return@coroutineScope ended(Located.Denied, "no access")
    if (!context.locationOn()) return@coroutineScope ended(Located.Off, "location off")
    var result: Located? = null
    val mode = if (prefs.display.isNotEmpty() && System.currentTimeMillis() - prefs.displayRead < DISPLAY_EVERY_MS) null else launch {
        // The mode last known holds when the site does not answer; without one nothing is sent.
        attempt({ if (prefs.display.isEmpty()) result = ended(Located.Failed(it), "not sent: ${it.lowercase()}") }) {
            prefs.display = account.locationDisplay()
            prefs.displayRead = System.currentTimeMillis()
        }
    }
    if (prefs.display == "ghost") mode?.join()
    if (prefs.display != "ghost") deviceFixes(context).takeWhile {
        mode?.join()
        prefs.display !in listOf("", "ghost")
    }.firstOrNull { l ->
        val stayed = by == "open" && result !is Located.Sent && l.accuracy <= 100 && prefs.near(l)
        val fix = "${l.provider} ±${l.accuracy.toInt()} m"
        attempt({ e -> ended(Located.Failed(e), "$fix · not sent: ${e.lowercase()}").let { if (result !is Located.Sent) result = it.also(onFirst) } }) {
            suspend fun send() = account.updateGeoloc(l.latitude, l.longitude, l.accuracy)
            prefs.city = listOf(2_000L, 6_000L).firstNotNullOfOrNull { wait ->
                try {
                    send()
                } catch (e: IOException) {
                    delay(wait)
                    null
                }
            } ?: send()
            prefs.sent(l)
            prefs.fix = fix
            result = ended(Located.Sent(l), if (stayed) "$fix · sent, not moved" else "$fix · sent").also(onFirst)
        }
        stayed && result is Located.Sent
    }
    result ?: if (prefs.display == "ghost") ended(Located.Hidden, "hidden, not sent") else ended(Located.NoFix, "no fix in 30 s")
}
