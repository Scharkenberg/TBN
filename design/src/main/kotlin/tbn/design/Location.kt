package tbn.design

import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** Whether the phone's location is switched on at all. */
fun Context.locationOn() = LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))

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
        if (result.values.any { it } || context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) pending[0]?.invoke()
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
 * The device's position. A fix younger than [maxAgeMs] that the phone already holds, else a fresh one: every enabled
 * provider (fused, GPS with precise access, network) asked at once at high accuracy, as some phones' fused provider stays
 * silent. The first fix within 50 m wins, else the best one after 8 s, or the first after that, all within 30 s. Never an older fix: null
 * when none comes, or when location is off. Callers hold a location permission.
 */
@SuppressLint("MissingPermission")
suspend fun deviceLocation(context: Context, maxAgeMs: Long): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    if (!context.locationOn()) return null
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
        if (context.preciseLocation()) add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }.filter { lm.allProviders.contains(it) && lm.isProviderEnabled(it) }
    fun ageMs(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
    providers.mapNotNull { lm.getLastKnownLocation(it) }.filter { ageMs(it) < maxAgeMs }.minByOrNull { it.accuracy }?.let { return it }
    if (providers.isEmpty()) return null
    // One answer per provider: a fix, or null when it has none.
    val answers = Channel<Location?>(Channel.UNLIMITED)
    val signals = providers.map { provider ->
        CancellationSignal().also { signal ->
            val executor = ContextCompat.getMainExecutor(context)
            if (Build.VERSION.SDK_INT >= 31) lm.getCurrentLocation(
                provider, LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setDurationMillis(30_000).build(),
                signal, executor,
            ) { answers.trySend(it) }
            else LocationManagerCompat.getCurrentLocation(lm, provider, signal, executor) { answers.trySend(it) }
        }
    }
    try {
        var best: Location? = null
        var left = providers.size
        val start = SystemClock.elapsedRealtime()
        withTimeoutOrNull(30_000) {
            while (left > 0) {
                val waitMs = if (best == null) Long.MAX_VALUE else 8_000 - (SystemClock.elapsedRealtime() - start)
                if (waitMs <= 0) break
                // Wrapped: a provider's null answer must not read as the wait running out.
                val l = (withTimeoutOrNull(waitMs) { listOf(answers.receive()) } ?: break).single()
                left--
                if (l != null && (best == null || l.accuracy < best!!.accuracy)) best = l
                if ((best?.accuracy ?: Float.MAX_VALUE) <= 50f) break
            }
        }
        return best
    } finally {
        signals.forEach { it.cancel() }
    }
}
