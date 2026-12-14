package tbn.core

data class MapUser(val uid: String, val icon: String, val lat: Double, val lng: Double, val avatar: String)

interface MemberMap {
    fun styleUrl(dark: Boolean): String
    /** Style JSON, fetched once and kept for a day (the server marks it expired, so MapLibre would refetch it with backoff). */
    suspend fun style(dark: Boolean): String
    suspend fun center(): Pair<Double, Double>
    suspend fun users(south: Double, west: Double, north: Double, east: Double): List<MapUser>
    suspend fun info(uid: String): Member
}
