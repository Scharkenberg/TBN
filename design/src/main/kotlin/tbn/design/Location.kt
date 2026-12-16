package tbn.design

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Whether the phone's location is switched on at all. */
fun Context.locationOn() = LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))

/**
 * The device's position: a fix younger than [maxAgeMs] from any enabled provider (fused, network, and GPS where precise
 * location is allowed); else a fresh one, each provider given 20 s; else the newest known fix, however old. null when
 * location is off or the phone knows none. Callers hold the coarse permission.
 */
@SuppressLint("MissingPermission")
suspend fun deviceLocation(context: Context, maxAgeMs: Long): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    if (!context.locationOn()) return null
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (fine) add(LocationManager.GPS_PROVIDER)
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