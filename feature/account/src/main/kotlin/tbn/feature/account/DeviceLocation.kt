package tbn.feature.account

import android.content.Context
import android.content.pm.PackageManager
import android.Manifest
import androidx.core.content.ContextCompat
import tbn.core.Account
import tbn.design.deviceLocation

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
    /** Last known map display mode; "ghost" means the location is never sent. */
    var display: String
        get() = prefs.getString("display", "")!!
        set(v) = prefs.edit().putString("display", v).apply()
    /** When [display] was last read from the site. */
    var displayRead: Long
        get() = prefs.getLong("display_read", 0)
        set(v) = prefs.edit().putLong("display_read", v).apply()
}

fun hasLocationPermission(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/**
 * Sends the device location, at most every 15 min unless [force]; true when sent. Not while the map shows the user as
 * hidden ("ghost"), a mode read again from the site at most hourly (it can change in a browser). A network failure is
 * retried twice (2 s, then 6 s); the next call tries again otherwise.
 */
suspend fun syncDeviceLocation(context: Context, account: Account, force: Boolean = false): Boolean {
    val prefs = LocationPrefs(context)
    if (!prefs.system || !hasLocationPermission(context)) return false
    if (!force && System.currentTimeMillis() - prefs.updated < SYNC_EVERY_MS) return false
    if (prefs.display.isEmpty() || System.currentTimeMillis() - prefs.displayRead > DISPLAY_EVERY_MS) {
        prefs.display = account.locationDisplay()
        prefs.displayRead = System.currentTimeMillis()
    }
    if (prefs.display == "ghost") return false
    // On demand (Update now, location switched on) a fix at most 30 s old: an older one is what the user wants replaced.
    val l = deviceLocation(context, if (force) 30_000 else FIX_MAX_AGE_MS) ?: return false
    for (wait in longArrayOf(2_000, 6_000, 0)) {
        try {
            prefs.city = account.updateGeoloc(l.latitude, l.longitude, l.accuracy)
            prefs.updated = System.currentTimeMillis()
            return true
        } catch (e: java.io.IOException) {
            if (wait == 0L) throw e
            kotlinx.coroutines.delay(wait)
        }
    }
    return false
}
