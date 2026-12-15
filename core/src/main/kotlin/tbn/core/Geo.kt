package tbn.core

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Great-circle distance in km. */
fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val rad = Math.PI / 180
    val a = sin((lat2 - lat1) * rad / 2).pow(2) + cos(lat1 * rad) * cos(lat2 * rad) * sin((lng2 - lng1) * rad / 2).pow(2)
    return 12_742 * asin(sqrt(a))
}

/** Three significant figures in the device's number format: 0.43 km, 4.27 km, 42.7 km, 223 km. */
fun distanceLabel(km: Double): String {
    val decimals = when {
        km >= 100 -> 0
        km >= 10 -> 1
        else -> 2
    }
    return String.format(Locale.getDefault(), "%.${decimals}f km", km)
}