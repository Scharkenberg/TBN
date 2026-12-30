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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull

/** What came of sending the device's position. [note]: why the site still has the old one, where a new one was expected. */
sealed class Located(val note: String? = null) {
    class Sent(val at: Location) : Located()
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

/** How long the first answer may take while GPS is still searching, and when the search ends. */
private const val FIRST_MS = 4_000L
private const val LAST_MS = 30_000L

/**
 * The device's position, always fresh: at most two, the second better than the first. Every enabled provider (fused, GPS, network)
 * streams fixes at high accuracy; one older than 10 s (a cache replay) is dropped with precise access. A GPS fix within 50 m or a fused
 * one within 20 m is the only answer; else the best so far after 4 s (GPS before any other), and a GPS fix within 50 m that still
 * comes within 30 s of the start. Without GPS (off, or approximate access) the first fix is the answer. None when none comes in that time.
 * Callers hold a location permission.
 */
@SuppressLint("MissingPermission")
fun deviceFixes(context: Context): Flow<Location> = flow {
    val lm = context.getSystemService(LocationManager::class.java)
    val precise = context.preciseLocation()
    val providers = listOfNotNull(
        LocationManager.FUSED_PROVIDER.takeIf { Build.VERSION.SDK_INT >= 31 },
        LocationManager.GPS_PROVIDER.takeIf { precise },
        LocationManager.NETWORK_PROVIDER,
    ).filter { it in lm.allProviders && lm.isProviderEnabled(it) }
    val gpsOn = LocationManager.GPS_PROVIDER in providers
    val fixes = Channel<Location>(Channel.UNLIMITED)
    val listener = LocationListenerCompat { fixes.trySend(it) }
    val request = LocationRequestCompat.Builder(1_000).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
    val executor = ContextCompat.getMainExecutor(context)
    try {
        providers.forEach { LocationManagerCompat.requestLocationUpdates(lm, it, request, executor, listener) }
        var best: Location? = null
        var given = false
        val start = SystemClock.elapsedRealtime()
        while (true) {
            val until = if (best == null || given) LAST_MS else FIRST_MS
            val l = withTimeoutOrNull(until - (SystemClock.elapsedRealtime() - start)) { fixes.receive() }
            if (l == null) {
                if (best == null || given) break
                emit(best)
                given = true
                continue
            }
            if (precise && SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos > 10_000_000_000) continue
            val gps = l.provider == LocationManager.GPS_PROVIDER
            if (!gpsOn || gps && l.accuracy <= 50f || !given && l.provider == LocationManager.FUSED_PROVIDER && l.accuracy <= 20f) {
                emit(l)
                break
            }
            val bestGps = best?.provider == LocationManager.GPS_PROVIDER
            if (best == null || gps && !bestGps || gps == bestGps && l.accuracy <= best.accuracy) best = l
        }
    } finally {
        LocationManagerCompat.removeUpdates(lm, listener)
    }
}
