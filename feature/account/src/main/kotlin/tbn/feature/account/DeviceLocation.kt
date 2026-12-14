package tbn.feature.account

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import tbn.core.Account

private const val FIX_MAX_AGE_MS = 10 * 60_000L
private const val SYNC_EVERY_MS = 15 * 60_000L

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
}

fun hasLocationPermission(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** null when the network provider is off. */
@SuppressLint("MissingPermission")
suspend fun deviceLocation(context: Context): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    if (!lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) return null
    lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.takeIf { System.currentTimeMillis() - it.time < FIX_MAX_AGE_MS }?.let { return it }
    return suspendCancellableCoroutine { cont ->
        val signal = CancellationSignal()
        cont.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(lm, LocationManager.NETWORK_PROVIDER, signal, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
    }
}

/** Sends the device location at most every 15 min unless [force]; true when sent. */
suspend fun syncDeviceLocation(context: Context, account: Account, force: Boolean = false): Boolean {
    val prefs = LocationPrefs(context)
    if (!prefs.system || !hasLocationPermission(context)) return false
    if (!force && System.currentTimeMillis() - prefs.updated < SYNC_EVERY_MS) return false
    if (prefs.display.isEmpty()) prefs.display = account.locationDisplay()
    if (prefs.display == "ghost") return false
    val l = deviceLocation(context) ?: return false
    prefs.city = account.updateGeoloc(l.latitude, l.longitude, l.accuracy)
    prefs.updated = System.currentTimeMillis()
    return true
}
