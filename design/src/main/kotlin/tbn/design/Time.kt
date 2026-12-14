package tbn.design

import android.content.Context
import android.text.format.DateUtils
import java.util.Calendar

/** Times are always 24-hour HH:mm with ASCII digits, whatever the locale or the device's 12/24 h setting. */
fun hhmm(t: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = t }
    val h = c.get(Calendar.HOUR_OF_DAY)
    val m = c.get(Calendar.MINUTE)
    return "${if (h < 10) "0" else ""}$h:${if (m < 10) "0" else ""}$m"
}

/** Locale date (weekday, day, month, year) followed by the 24-hour time. */
fun dateTime(context: Context, t: Long): String =
    DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_WEEKDAY) + ", " + hhmm(t)
