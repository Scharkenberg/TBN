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
     * Distances in km by uid, worked out here from the own location and the members' map positions (the site's cards carry
     * none). The map is learned outward from the own location until [wanted] are placed (within a few hundred km); kept
     * for the session, [refresh] starts over. [quick]: only the nearest ring (about 55 km), for a first page. Each call has a request budget; what it could not cover, the next call continues.
     * Not sorted by the site nearest first: every member within the rings learned is placed.
     */
    /** The own location if a search already gave it; never asks the site. */
    fun knownCenter(): Pair<Double, Double>?

    suspend fun distances(refresh: Boolean = false, wanted: Collection<String> = emptyList(), quick: Boolean = false): Map<String, Double>
    suspend fun info(uid: String): Member
}