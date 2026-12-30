package tbn.design

import androidx.compose.runtime.Composable
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import tbn.core.Member
import tbn.core.Moment
import tbn.core.Presence

/** Always 24-hour, ASCII digits; cheap enough for lists. */
fun hhmm(t: Long): String {
    val m = ((t + TimeZone.getDefault().getOffset(t)) / 60_000 % 1440).toInt()
    return "${m / 600}${m / 60 % 10}:${m % 60 / 10}${m % 10}"
}

/** The local day number of [t]. */
fun dayOf(t: Long) = ((t + TimeZone.getDefault().getOffset(t)) / 86_400_000L).toInt()

/** The day in words: "Today", "Yesterday", "Mon", "14 Dec", "14 Dec 2025". */
private fun day(t: Long, weekday: String = "EEE"): String {
    val now = System.currentTimeMillis()
    return when (dayOf(now) - dayOf(t)) {
        0 -> "Today"
        1 -> "Yesterday"
        in 2..6 -> format(weekday, t)
        else -> format(if (year(now) == year(t)) "d MMM" else "d MMM yyyy", t)
    }
}

/** A day on its own, the weekday in full. */
fun dayLabel(t: Long) = day(t, "EEEE")

/** [at] in a sentence: "Seen today 13:27". */
fun seen(at: String) = "Seen " + at.replace("Today", "today").replace("Yesterday", "yesterday")

/** Day and time: "Today 13:27", "Yesterday 23:10", "Mon 09:12", "14 Dec 09:12", "14 Dec 2025 09:12". */
fun seenTime(t: Long) = "${day(t)} ${hhmm(t)}"

/**
 * A moment as day and time, never as "ago"; "~" before what the site leaves open: the time to the nearest 5 min where it
 * counts hours, the day where it counts days, weeks or months, the year where it counts years. [short]: today's day left out.
 */
fun Moment.label(short: Boolean = false): String {
    val width = to - from
    val exact = width <= 2 * 60_000
    val t = if (exact) at else at - at % 300_000
    return when {
        width > 60 * 86_400_000L -> "~" + format("yyyy", t)
        width > 12 * 3_600_000L -> (if (dayOf(from) == dayOf(to - 1)) "" else "~") + day(t)
        else -> (if (exact) "" else "~") + if (short && dayOf(t) == dayOf(System.currentTimeMillis())) hhmm(t) else seenTime(t)
    }
}

/** Date formats by pattern, one per thread (not thread-safe, costly to build); in English, as every other word of the app. */
private val formats = ThreadLocal.withInitial { HashMap<String, SimpleDateFormat>() }

private fun format(pattern: String, t: Long): String = formats.get()!!.getOrPut(pattern) { SimpleDateFormat(pattern, Locale.ENGLISH) }.format(t)

private val calendars = ThreadLocal.withInitial { Calendar.getInstance() }

private fun year(t: Long) = calendars.get()!!.run {
    timeInMillis = t
    get(Calendar.YEAR)
}

/** Last online: a chat partner's exact time when it fits what the site says now (it may have moved on since), else the site's. */
private fun seenAt(m: Member, chatSeen: Long?): Moment? {
    val site = m.seen
    if (m.presence == Presence.Online || chatSeen == null) return site
    return if (site == null || chatSeen in site.from - (site.to - site.from) / 2..site.to + 60_000) Moment(chatSeen, chatSeen) else site
}

/** Last online, one way everywhere: "Online", else day and time ([short]: "13:27" today). */
@Composable
fun seenLabel(m: Member, short: Boolean = false): String {
    val at = seenAt(m, chatHints().seen[m.uid]) ?: return if (m.presence == Presence.Online) "Online" else ""
    return if (short) at.label(true) else seen(at.label())
}

fun dateTime(t: Long) = format("EEE d MMM yyyy", t) + ", " + hhmm(t)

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