package tbn.core

/**
 * When something was, as the window it fell in: the site only says "2 hours ago", rounded down, for all but messages.
 * A window of a minute or two is as good as exact.
 */
data class Moment(val from: Long, val to: Long) {
    val at get() = (from + to) / 2

    /** What two readings of the same event leave possible; null when they contradict each other (it happened again). */
    fun and(o: Moment): Moment? = Moment(maxOf(from, o.from), minOf(to, o.to)).takeIf { it.from <= it.to }
}
