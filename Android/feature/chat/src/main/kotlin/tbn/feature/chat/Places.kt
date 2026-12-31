package tbn.feature.chat

import tbn.core.distanceLabel
import tbn.core.MemberMap
import tbn.core.Members
import tbn.design.attempt

/**
 * Chat partners' cities, for the chat rows and the thread's header: kept in the chat cache, and with [ask] read again from
 * the members' cards (40 a request) when a partner was active since (a move comes with activity; at most every 15 min),
 * else daily. Without a city, the distance where already known
 * (without [ask] from memory alone, which waits for nothing). [active]: each partner's last activity, now if online; the first are asked for first.
 */
suspend fun places(dao: ChatDao, members: Members, map: MemberMap, active: Map<String, Long>, ask: Boolean): Map<String, String> {
    var known = dao.places().associateBy { it.userUid }
    val now = System.currentTimeMillis()
    val due = if (!ask) emptyList() else active.filter { (uid, seen) ->
        val at = known[uid]?.at ?: 0
        now - at > 86_400_000L || (seen > at && now - at > 900_000L)
    }.keys.take(40)
    // One request a pass: a first open with many partners catches up over the list's next refreshes, not in a burst.
    if (due.isNotEmpty()) {
        attempt({}) {
            val found = members.cards(due, keep = false).associate { it.uid to it.city }
            dao.upsertPlaces(due.map { PlaceEntity(it, found[it].orEmpty(), now) })
        }
        known = dao.places().associateBy { it.userUid }
    }
    val far: (String) -> Double? = if (ask) map.knownCenter()?.let { map.distances() }.orEmpty()::get else map::knownDistance
    return active.keys.associateWith { known[it]?.city.orEmpty().ifEmpty { far(it)?.let(::distanceLabel).orEmpty() } }.filterValues { it.isNotEmpty() }
}
