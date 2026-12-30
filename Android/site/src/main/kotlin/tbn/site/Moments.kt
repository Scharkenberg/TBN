package tbn.site

import java.io.File
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tbn.core.Moment

private val ago = Regex("(\\d+) (second|minute|hour|day|week|month|year)s? ago")
private val units = mapOf(
    "second" to 1_000L, "minute" to 60_000L, "hour" to 3_600_000L, "day" to DAY_MS, "week" to 7 * DAY_MS,
    "month" to DAY_MS * 30_437 / 1000, "year" to DAY_MS * 365,
)

/** The window the site's words stand for when read at [now]; null when they tell no time. */
fun moment(words: String, now: Long = System.currentTimeMillis()): Moment? {
    ago.find(words)?.let { m ->
        val (n, unit) = m.groupValues[1].toLong() to units.getValue(m.groupValues[2])
        // Calendar months and years are not all as long as the average.
        val slack = if (unit > 7 * DAY_MS) 2 * DAY_MS else 0
        return Moment(now - (n + 1) * unit - slack, now - n * unit + slack)
    }
    val today = parisCalendar.get()!!.run {
        timeInMillis = now
        listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND).forEach { set(it, 0) }
        timeInMillis
    }
    return when {
        words.contains("yesterday", true) -> Moment(today - DAY_MS, today)
        words.contains("today", true) -> Moment(today, now)
        words.contains("now", true) -> Moment(now, now)
        else -> null
    }
}

/**
 * The times of visits, comments and videos, kept by id: each look at one narrows its window, and one seen within the hour
 * stays exact to the minute for good.
 */
class Moments(private val file: File) {
    private val lock = Mutex()
    private var known: LinkedHashMap<String, Moment>? = null
    private var dirty = false
    private var written = 0L

    /** Runs [parse] with a reader of (id, the site's words), the words read at [now]. */
    suspend fun <T> read(now: Long = System.currentTimeMillis(), parse: ((String, String) -> Moment?) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            val all = known ?: load().also { known = it }
            parse { id, words ->
                moment(words, now)?.let { m ->
                    (all[id]?.and(m) ?: m).also { if (all.put(id, it) != it) dirty = true }
                }
            }.also { if (System.currentTimeMillis() - written > 60_000) write() }
        }
    }

    /** What [read] learned since it last wrote (it writes once a minute at most). */
    suspend fun save() = withContext(Dispatchers.IO) { lock.withLock { write() } }

    private fun write() {
        if (!dirty) return
        // Written beside and renamed: this runs as the app is left, when a kill could cut the file short.
        val part = File(file.path + ".part")
        part.writeText(known!!.entries.joinToString("\n") { (id, m) -> "$id ${m.from} ${m.to}" })
        if (!part.renameTo(file)) return
        dirty = false
        written = System.currentTimeMillis()
    }

    suspend fun reset() = lock.withLock {
        known = null
        dirty = false
        file.delete()
    }

    private fun load() = object : LinkedHashMap<String, Moment>() {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Moment>) = size > 3000
    }.also { all ->
        if (file.exists()) file.forEachLine { l -> l.split(' ').takeIf { it.size == 3 }?.let { (id, from, to) -> all[id] = Moment(from.toLong(), to.toLong()) } }
    }
}
