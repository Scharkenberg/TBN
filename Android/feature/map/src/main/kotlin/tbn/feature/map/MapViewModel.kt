package tbn.feature.map

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.zoom
import tbn.core.favoriteChanged
import tbn.core.MapStatus
import tbn.core.MapUser
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMap
import tbn.core.MemberMode
import tbn.design.*

class MapViewModel(private val map: MemberMap, private val member: suspend (String) -> Member) : ViewModel() {
    /** The own location: null until loaded ([centerLoaded]) and when the account has none. */
    val center = MutableStateFlow<Pair<Double, Double>?>(null)
    val centerLoaded = MutableStateFlow(false)
    val users = MutableStateFlow<List<MapUser>>(emptyList())
    val selected = MutableStateFlow<Member?>(null)
    val error = MutableStateFlow<String?>(null)
    private var loadJob: Job? = null
    private var selectJob: Job? = null

    init {
        viewModelScope.launch {
            favoriteChanged.collect { (uid, on) ->
                selected.value?.takeIf { it.uid == uid }?.let { selected.value = it.copy(favorite = on) }
                favorites.value = favorites.value.run { if (on) plus(uid) else minus(uid) }
                favoriteSets.computeIfPresent(false) { _, set -> if (on) set + uid else set - uid }
            }
        }
    }
    /** south, west, north, east of the last request, and its whole zoom level. */
    private var region: DoubleArray? = null
    private var regionZoom = -1
    private var bounds: LatLngBounds? = null
    private var filter = MemberFilter()
    val favorites = MutableStateFlow<Set<String>>(emptySet())
    /** Favorites lists by direction, fetched once per filter choice instead of once per region. */
    private val favoriteSets = HashMap<Boolean, Set<String>>()

    private suspend fun favoritesOf(of: Boolean) = favoriteSets.getOrPut(of) { map.favorites(of) }

    fun loadFavorites() = guarded(error) { favorites.value = favoritesOf(false) }

    fun filter(f: MemberFilter) {
        if (f == filter) return
        filter = f
        favoriteSets.clear()
        renew()
    }

    /** The area last in view, asked for anew in place of all that is shown. Not the map's own bounds: hidden, it has none. */
    fun renew() {
        bounds?.let { load(it, regionZoom.toDouble(), force = true) }
    }

    /** The own position changed: the centre read again; the next look at the area, there or here, asks the site. */
    suspend fun recenter() {
        loadedAt = 0
        loadCenter(again = true)
    }

    suspend fun loadCenter(again: Boolean = false) {
        if (centerLoaded.value && !again) return
        attempt({ error.value = it }) {
            center.value = map.center()
            centerLoaded.value = true
            error.value = null
        }
    }

    suspend fun style(dark: Boolean) = map.style(dark)

    /** Whether the last answer was cut at the site's cap (about 570 an area): zooming in then shows members it left out. */
    private var capped = false

    /** When the shown area was last asked for; 0 after a failure, so the next move or the network's return asks again. */
    private var loadedAt = 0L

    /** The filter changed and its first answer is still to come: what is shown belongs to the old one. */
    private var stale = false

    /** The shown area again, merged like a pan, when what is shown is older than [age] ms: positions and status move on. */
    fun reloadArea(age: Long = 0) {
        val b = bounds ?: return
        if (System.currentTimeMillis() - loadedAt >= age) load(b, regionZoom.toDouble(), again = true)
    }

    /**
     * Requests 1.5× the visible area. A pan or zoom that stays inside it asks for nothing; zooming in asks again only
     * when the last answer was capped. Answers are merged, so markers outside the new area stay.
     */
    fun load(b: LatLngBounds, zoom: Double, force: Boolean = false, again: Boolean = false) {
        bounds = b
        val r = region
        val inside = r != null && b.latitudeSouth >= r[0] && b.longitudeWest >= r[1] && b.latitudeNorth <= r[2] && b.longitudeEast <= r[3]
        if (!force && !again && inside && loadedAt > 0 && (zoom.toInt() <= regionZoom || !capped)) return
        loadedAt = System.currentTimeMillis()
        val dLat = (b.latitudeNorth - b.latitudeSouth) / 4
        val dLng = (b.longitudeEast - b.longitudeWest) / 4
        val next = doubleArrayOf(b.latitudeSouth - dLat, b.longitudeWest - dLng, b.latitudeNorth + dLat, b.longitudeEast + dLng)
        region = next
        regionZoom = zoom.toInt()
        loadJob?.cancel()
        val f = filter
        if (force) stale = true
        loadJob = viewModelScope.launch {
            error.value = null
            attempt({
                loadedAt = 0
                error.value = it
            }) {
                val all = map.users(next[0], next[1], next[2], next[3], f)
                capped = all.size >= CAP_NEAR
                val fresh = if (f.mode != MemberMode.Favorites) all else favoritesOf(f.favoritesOf).let { keep -> all.filter { it.uid in keep || it.status == MapStatus.Self } }
                users.value = if (stale) fresh else withContext(Dispatchers.Default) { merged(users.value, fresh, next) }
                stale = false
            }
        }
    }

    /** The open card's member again (status, last seen), when it is still the one open. */
    suspend fun refreshSelected() {
        val uid = selected.value?.uid ?: return
        member(uid).let { m -> if (selected.value?.uid == uid) selected.value = m }
    }

    fun select(uid: String?) {
        selectJob?.cancel()
        selected.value = null
        if (uid != null) selectJob = guarded(error) { selected.value = member(uid) }
    }
}

/** Below the site's per-area cap (about 570): an answer this large is taken as cut short. */
private const val CAP_NEAR = 540
/** At most this many markers held; the farthest from the newest area go first. */
private const val HELD_MAX = 4000

/** The new answer for [area] (south, west, north, east) replaces what was there; markers elsewhere stay, up to [HELD_MAX]. */
private fun merged(old: List<MapUser>, fresh: List<MapUser>, area: DoubleArray): List<MapUser> {
    val ids = fresh.mapTo(HashSet()) { it.uid }
    val outside = old.filter { it.uid !in ids && (it.lat < area[0] || it.lng < area[1] || it.lat > area[2] || it.lng > area[3]) }
    if (outside.size + fresh.size <= HELD_MAX) return fresh + outside
    val cLat = (area[0] + area[2]) / 2
    val cLng = (area[1] + area[3]) / 2
    return fresh + outside.sortedBy { (it.lat - cLat) * (it.lat - cLat) + (it.lng - cLng) * (it.lng - cLng) }.take(HELD_MAX - fresh.size)
}
