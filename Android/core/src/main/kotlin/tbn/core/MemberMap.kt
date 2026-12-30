package tbn.core

/** A marker's status: the ring and dot colours, and who keeps the space where avatars collide. */
enum class MapStatus { Online, Today, Offline, Self, Boosted }

data class MapUser(val uid: String, val status: MapStatus, val lat: Double, val lng: Double, val avatar: String)

interface MemberMap {
    /** Cached for a day. */
    suspend fun style(dark: Boolean): String
    /** Own location from the last member search; null when not set. */
    suspend fun center(): Pair<Double, Double>?
    /** Online/active/new mode, age, role and mobility of [filter] apply; favorites, keyword, username and city do not. */
    suspend fun users(south: Double, west: Double, north: Double, east: Double, filter: MemberFilter): List<MapUser>
    suspend fun favorites(of: Boolean = false): Set<String>
    /** The own location if a search already gave it; never asks the site. */
    fun knownCenter(): Pair<Double, Double>?
    /** How far a member is in km, from what [distances] learned so far; never waits or asks. */
    fun knownDistance(uid: String): Double?

    /** Distances in km by uid from map positions, learned outward until [wanted] are placed; [quick]: the nearest ring only. */
    suspend fun distances(refresh: Boolean = false, wanted: Collection<String> = emptyList(), quick: Boolean = false): Map<String, Double>
}