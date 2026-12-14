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
import kotlinx.coroutines.suspendCancellableCoroutine
import tbn.core.Account
import kotlin.coroutines.resume

class LocationPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("location", Context.MODE_PRIVATE)
    var system: Boolean
        get() = prefs.getBoolean("system", true)
        set(v) = prefs.edit().putBoolean("system", v).apply()
    var city: String
        get() = prefs.getString("city", "")!!
        set(v) = prefs.edit().putString("city", v).apply()
    var updated: Long
        get() = prefs.getLong("updated", 0)
        set(v) = prefs.edit().putLong("updated", v).apply()
    /** Last known map display mode; "ghost" means the position is never sent. */
    var display: String
        get() = prefs.getString("display", "")!!
        set(v) = prefs.edit().putString("display", v).apply()
}

fun hasLocationPermission(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
suspend fun deviceLocation(context: Context): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val provider = when {
        lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
        fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
        else -> LocationManager.PASSIVE_PROVIDER
    }
    lm.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000 }?.let { return it }
    return suspendCancellableCoroutine { cont ->
        val signal = CancellationSignal()
        cont.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(lm, provider, signal, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
    }
}

suspend fun syncDeviceLocation(context: Context, account: Account, force: Boolean = false) {
    val prefs = LocationPrefs(context)
    if (!prefs.system || prefs.display == "ghost" || !hasLocationPermission(context)) return
    if (!force && System.currentTimeMillis() - prefs.updated < 15 * 60_000) return
    val l = deviceLocation(context) ?: return
    if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) android.util.Log.d("TBN", "LOCATION sent (foreground start, ≥15 min since last)")
    prefs.city = account.updateGeoloc(l.latitude, l.longitude, l.accuracy)
    prefs.updated = System.currentTimeMillis()
}
