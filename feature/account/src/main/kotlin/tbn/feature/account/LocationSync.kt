package tbn.feature.account

import tbn.feature.shared.locationGranted
import tbn.feature.shared.deviceLocation
import tbn.feature.shared.Located
import tbn.feature.shared.locationOn
import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import tbn.core.Account

private const val FIX_MAX_AGE_MS = 10 * 60_000L
private const val SYNC_EVERY_MS = 15 * 60_000L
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
    /** The last sent fix's source and accuracy, e.g. "gps ±12 m". */
    var fix: String
        get() = prefs.getString("fix", "")!!
        set(v) = prefs.edit().putString("fix", v).apply()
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
 * Sends the device location, at most every 15 min unless [force]. Not while the map shows the user
 * as hidden ("ghost"), a mode read again from the site at most hourly (it can change in a browser). A network failure is
 * retried twice (2 s, then 6 s); the next call tries again otherwise.
 */
suspend fun syncDeviceLocation(context: Context, account: Account, force: Boolean): Located {
    val prefs = LocationPrefs(context)
    if (!prefs.system) return Located.Fixed
    if (!force && System.currentTimeMillis() - prefs.updated < SYNC_EVERY_MS) return Located.Recent
    if (!context.locationGranted()) return Located.Denied
    if (!context.locationOn()) return Located.Off
    if (prefs.display.isEmpty() || System.currentTimeMillis() - prefs.displayRead > DISPLAY_EVERY_MS) {
        prefs.display = account.locationDisplay()
        prefs.displayRead = System.currentTimeMillis()
    }
    if (prefs.display == "ghost") return Located.Hidden
    // On demand (Update now, a pull, My location, app start) always a fresh fix, never one the phone already holds.
    // No fix: nothing is sent, and the site keeps the last position rather than getting an old one again.
    val l = deviceLocation(context, if (force) 0 else FIX_MAX_AGE_MS) ?: return Located.NoFix
    suspend fun send() = account.updateGeoloc(l.latitude, l.longitude, l.accuracy)
    prefs.city = listOf(2_000L, 6_000L).firstNotNullOfOrNull { wait ->
        try {
            send()
        } catch (e: IOException) {
            delay(wait)
            null
        }
    } ?: send()
    prefs.updated = System.currentTimeMillis()
    prefs.fix = "${l.provider} ±${l.accuracy.toInt()} m"
    return Located.Sent(l)
}
