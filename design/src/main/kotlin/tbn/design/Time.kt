package tbn.design

import android.content.Context
import android.text.format.DateUtils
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