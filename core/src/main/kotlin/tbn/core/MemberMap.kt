package tbn.core

data class MapUser(val uid: String, val icon: String, val lat: Double, val lng: Double, val avatar: String)

interface MemberMap {
    /** Cached for a day. */
    suspend fun style(dark: Boolean): String
    /** Own location from the last member search; null when not set. */
    suspend fun center(): Pair<Double, Double>?
    /** Online/active/new mode, age, role and mobility of [filter] apply; favorites, keyword, username and city do not. */
    suspend fun users(south: Double, west: Double, north: Double, east: Double, filter: MemberFilter): List<MapUser>
    suspend fun favorites(of: Boolean = false): Set<String>
    /**
     * Distance labels by uid, worked out here from the own location and the members' map positions (the site's cards carry
     * none). The map gives positions nearest first, about 570 at most, so farther members have none. The positions are kept
     * for the session; [refresh] fetches them again.
     */
    suspend fun distances(refresh: Boolean = false): Map<String, String>
    suspend fun info(uid: String): Member
}