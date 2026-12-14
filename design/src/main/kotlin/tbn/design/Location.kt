package tbn.design

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** The network fix if younger than [maxAgeMs], else a fresh one; null when location is off. Callers hold the permission. */
@SuppressLint("MissingPermission")
suspend fun deviceLocation(context: Context, maxAgeMs: Long): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    if (!lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) return null
    lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.takeIf { System.currentTimeMillis() - it.time < maxAgeMs }?.let { return it }
    return suspendCancellableCoroutine { cont ->
        val signal = CancellationSignal()
        cont.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(lm, LocationManager.NETWORK_PROVIDER, signal, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
    }
}