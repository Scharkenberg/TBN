package tbn.design

import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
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
 * The device's position: a fix younger than [maxAgeMs] from any enabled provider (fused, network, and GPS before Android 12
 * with precise access); else a fresh one, each provider given 20 s; else the newest known fix, however old. null when
 * location is off or the phone knows none. Callers hold a location permission.
 */
@SuppressLint("MissingPermission")
suspend fun deviceLocation(context: Context, maxAgeMs: Long): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    if (!context.locationOn()) return null
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT < 31 && context.preciseLocation()) add(LocationManager.GPS_PROVIDER)
    }.filter { lm.allProviders.contains(it) && lm.isProviderEnabled(it) }
    val known = providers.mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
    if (known != null && System.currentTimeMillis() - known.time < maxAgeMs) return known
    for (provider in providers) {
        withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                LocationManagerCompat.getCurrentLocation(lm, provider, signal, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
            }
        }?.let { return it }
    }
    return known
}
