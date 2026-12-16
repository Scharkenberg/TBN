package tbn.design

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import tbn.core.Member
import tbn.core.Presence

/** Always 24-hour, ASCII digits; cheap enough for lists. */
fun hhmm(t: Long): String {
    val m = ((t + TimeZone.getDefault().getOffset(t)) / 60_000 % 1440).toInt()
    return "${m / 600}${m / 60 % 10}:${m % 60 / 10}${m % 10}"
}

/** The local day number of [t]. */
fun dayOf(t: Long) = ((t + TimeZone.getDefault().getOffset(t)) / 86_400_000L).toInt()

/** Day and time: "today 13:27", "yesterday 23:10", "Mon 09:12", "14 Dec 09:12", "14 Dec 2025 09:12". */
fun seenTime(t: Long): String {
    val now = System.currentTimeMillis()
    val back = dayOf(now) - dayOf(t)
    val sameYear = year(now) == year(t)
    val d = when {
        back == 0 -> "today"
        back == 1 -> "yesterday"
        back in 2..6 -> format("EEE", t)
        sameYear -> format("d MMM", t)
        else -> format("d MMM yyyy", t)
    }
    return "$d ${hhmm(t)}"
}

/** Date formats by pattern, one per thread and locale (not thread-safe, costly to build). */
private val formats = ThreadLocal.withInitial { HashMap<String, SimpleDateFormat>() }

private fun format(pattern: String, t: Long): String {
    val locale = Locale.getDefault()
    return formats.get()!!.getOrPut("$pattern|$locale") { SimpleDateFormat(pattern, locale) }.format(t)
}

private val calendars = ThreadLocal.withInitial { Calendar.getInstance() }

private fun year(t: Long) = calendars.get()!!.run {
    timeInMillis = t
    get(Calendar.YEAR)
}

/**
 * A chat partner's exact last connection, used when it fits what the site says now. The site rounds ("1 hour ago" from
 * about half an hour on), so n units ago means n - 1/2 to n + 1 back.
 */
private fun seenExact(m: Member, chatSeen: Long?): Long {
    if (m.seenAt > 0) return m.seenAt
    val t = chatSeen ?: return 0
    if (m.seenHours < 0) return if (m.presence == Presence.Online) 0 else t
    val unit = if (m.seenHours < 24) 3_600_000L else 86_400_000L
    val n = if (m.seenHours < 24) m.seenHours.toLong() else m.seenHours / 24L
    return if (System.currentTimeMillis() - t in n * unit - unit / 2 - 60_000..(n + 1) * unit + 60_000) t else 0
}

/** Last online, one way everywhere: "Online", the exact time where known (short: "13:27" today), else "n hours ago". */
@Composable
fun seenLabel(m: Member, short: Boolean = false): String {
    val exact = seenExact(m, chatHints().seen[m.uid])
    val days = m.seenHours / 24
    return when {
        exact > 0 -> if (short) (if (dayOf(exact) == dayOf(System.currentTimeMillis())) hhmm(exact) else seenTime(exact)) else "Seen " + seenTime(exact)
        m.seenHours >= 24 -> if (short) "$days d" else "Seen $days ${if (days == 1) "day" else "days"} ago"
        m.seenHours >= 0 -> if (short) "${m.seenHours} h" else "Seen ${m.seenHours} ${if (m.seenHours == 1) "hour" else "hours"} ago"
        m.presence == Presence.Online -> "Online"
        else -> ""
    }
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