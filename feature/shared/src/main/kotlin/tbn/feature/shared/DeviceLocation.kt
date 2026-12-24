package tbn.feature.shared

import tbn.design.*
import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** What came of sending the device's position. [note]: why the site still has the old one, where a new one was expected. */
sealed class Located(val note: String? = null) {
    class Sent(val at: Location) : Located()
    /** Sent less than 15 min ago, and not asked for now. */
    data object Recent : Located()
    /** The user set the position by hand. */
    data object Fixed : Located()
    data object Hidden : Located()
    data object Denied : Located("Location access needed")
    data object Off : Located("Location is off on the phone")
    data object NoFix : Located("No location yet")
    class Failed(message: String) : Located(message)
}

/** Whether the phone's location is switched on at all. */
fun Context.locationOn() = LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))

/** Some access to the location granted, precise or approximate. */
fun Context.locationGranted() = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** Precise location granted; with approximate only, Android hands out a new position at most every 10 min. */
fun Context.preciseLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/**
 * Asks for precise location (Android's dialog offers approximate too) unless it is granted: the action runs with either,
 * [onDenied] with neither. Android itself stops asking once the user declined twice.
 */
@Composable
fun rememberLocationPermission(onDenied: () -> Unit): (onGranted: () -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<() -> Unit>(1) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it } || context.locationGranted()) pending[0]?.invoke()
        else onDenied()
        pending[0] = null
    }
    return remember {
        { onGranted ->
            if (context.preciseLocation()) onGranted()
            else {
                pending[0] = onGranted
                ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
    }
}

/**
 * The device's position. A fix the phone already holds that is younger than [maxAgeMs], else a fresh one: every enabled
 * provider (fused, GPS, network) streams fixes at high accuracy, and a fix older than 10 s (a cache replay) is dropped with
 * precise access. While GPS is available a GPS fix within 50 m wins at once; else the best one after 6 s, a GPS fix beating
 * any other, or the first one within 30 s. Without GPS (off, or approximate access) the first fix wins. Null when none comes
 * or location is off. Callers hold a location permission.
 */
@SuppressLint("MissingPermission")
suspend fun deviceLocation(context: Context, maxAgeMs: Long): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    if (!context.locationOn()) return null
    val precise = context.preciseLocation()
    val providers = listOfNotNull(
        LocationManager.FUSED_PROVIDER.takeIf { Build.VERSION.SDK_INT >= 31 },
        LocationManager.GPS_PROVIDER.takeIf { precise },
        LocationManager.NETWORK_PROVIDER,
    ).filter { it in lm.allProviders && lm.isProviderEnabled(it) }
    val gpsOn = LocationManager.GPS_PROVIDER in providers
    fun ageMs(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
    providers.mapNotNull { lm.getLastKnownLocation(it) }.filter { ageMs(it) < maxAgeMs }.minByOrNull { it.accuracy }?.let { return it }
    val fixes = Channel<Location>(Channel.UNLIMITED)
    val listener = LocationListenerCompat { fixes.trySend(it) }
    val request = LocationRequestCompat.Builder(1_000).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
    val executor = ContextCompat.getMainExecutor(context)
    providers.forEach { LocationManagerCompat.requestLocationUpdates(lm, it, request, executor, listener) }
    try {
        var best: Location? = null
        val start = SystemClock.elapsedRealtime()
        withTimeoutOrNull(30_000) {
            while (true) {
                val waitMs = if (best == null) Long.MAX_VALUE else 6_000 - (SystemClock.elapsedRealtime() - start)
                val l = withTimeoutOrNull(waitMs) { fixes.receive() } ?: break
                if (precise && ageMs(l) > 10_000) continue
                val gps = l.provider == LocationManager.GPS_PROVIDER
                val bestGps = best?.provider == LocationManager.GPS_PROVIDER
                if (best == null || (gps && !bestGps) || (gps == bestGps && l.accuracy <= best!!.accuracy)) best = l
                if (!gpsOn || (gps && l.accuracy <= 50f)) break
            }
        }
        return best
    } finally {
        LocationManagerCompat.removeUpdates(lm, listener)
    }
}
