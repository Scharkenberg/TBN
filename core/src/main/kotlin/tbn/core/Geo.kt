package tbn.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Great-circle distance in km. */
fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val rad = Math.PI / 180
    val a = sin((lat2 - lat1) * rad / 2).pow(2) + cos(lat1 * rad) * cos(lat2 * rad) * sin((lng2 - lng1) * rad / 2).pow(2)
    return 12_742 * asin(sqrt(a))
}

/** As the site shows it: "< 1 km", then whole kilometres. */
fun distanceLabel(km: Double) = if (km < 1) "< 1 km" else "${km.roundToInt()} km"