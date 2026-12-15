package tbn.design

import android.content.Context
import android.text.format.DateUtils
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.Locale

/** Always 24-hour, ASCII digits. */
fun hhmm(t: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = t }
    return "%02d:%02d".format(Locale.ROOT, c[Calendar.HOUR_OF_DAY], c[Calendar.MINUTE])
}

fun dateTime(context: Context, t: Long): String =
    DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_WEEKDAY) + ", " + hhmm(t)

fun formatTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}
/**
 * A count for a badge: up to 9999 in full, then three significant digits with K, M or G in the device's number format
 * (38,5K, 1,24M, 999G); more than that is "***".
 */
fun countLabel(n: Long): String {
    if (n < 10_000) return n.toString()
    var v = BigDecimal(n)
    for (unit in "KMG") {
        v = v.divide(BigDecimal(1000))
        val decimals = if (v >= BigDecimal(100)) 0 else if (v >= BigDecimal(10)) 1 else 2
        // Rounding can reach 1000 (999,95K): then the next unit shows it (1,00M).
        val shown = v.setScale(decimals, RoundingMode.HALF_UP)
        if (shown < BigDecimal(1000)) return String.format(Locale.getDefault(), "%.${decimals}f", shown) + unit
    }
    return "***"
}