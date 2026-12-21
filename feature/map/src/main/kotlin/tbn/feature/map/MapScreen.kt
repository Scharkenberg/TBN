package tbn.feature.map

import android.app.ActivityManager
import android.location.Location
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.imageLoader
import coil3.request.allowHardware
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlin.math.floor
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.AttributionDialogManager
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.not
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.subtract
import org.maplibre.android.style.expressions.Expression.toString
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleSortKey
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPadding
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import tbn.core.distanceKm
import tbn.core.distanceLabel
import tbn.core.MapStatus
import tbn.core.MapUser
import tbn.core.favoriteChanged
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMap
import tbn.core.MemberMode
import tbn.core.Photo
import tbn.design.*

/** A location to fly to; a new instance flies again even to the same place. */
class MapFocus(val lat: Double, val lng: Double)

class MapViewModel(private val map: MemberMap) : ViewModel() {
    /** The own location: null until loaded ([centerLoaded]) and when the account has none. */
    val center = MutableStateFlow<Pair<Double, Double>?>(null)
    val centerLoaded = MutableStateFlow(false)
    val users = MutableStateFlow<List<MapUser>>(emptyList())
    val selected = MutableStateFlow<Member?>(null)
    val error = MutableStateFlow<String?>(null)
    private var loadJob: Job? = null
    private var selectJob: Job? = null

    init {
        viewModelScope.launch { favoriteChanged.collect { (uid, on) -> selected.value?.takeIf { it.uid == uid }?.let { selected.value = it.copy(favorite = on) } } }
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
        bounds?.let { load(it, regionZoom.toDouble(), force = true) }
    }

    /** The own position changed: the centre read again and the shown area asked again. */
    suspend fun recenter() {
        centerLoaded.value = false
        loadCenter()
        reloadArea()
    }

    suspend fun loadCenter() {
        if (centerLoaded.value) return
        attempt({ error.value = it }) {
            center.value = map.center()
            centerLoaded.value = true
            error.value = null
        }
    }

    suspend fun style(dark: Boolean) = map.style(dark)

    /** Whether the last answer was cut at the site's cap (about 570 an area): zooming in then shows members it left out. */
    private var capped = false

    /** When the shown area was last asked for. */
    private var loadedAt = 0L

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
        if (!force && !again && inside && (zoom.toInt() <= regionZoom || !capped)) return
        loadedAt = System.currentTimeMillis()
        val dLat = (b.latitudeNorth - b.latitudeSouth) / 4
        val dLng = (b.longitudeEast - b.longitudeWest) / 4
        val next = doubleArrayOf(b.latitudeSouth - dLat, b.longitudeWest - dLng, b.latitudeNorth + dLat, b.longitudeEast + dLng)
        region = next
        regionZoom = zoom.toInt()
        loadJob?.cancel()
        val f = filter
        val keepOld = !force
        loadJob = guarded(error) {
            val all = map.users(next[0], next[1], next[2], next[3], f)
            capped = all.size >= CAP_NEAR
            val fresh = if (f.mode != MemberMode.Favorites) all else favoritesOf(f.favoritesOf).let { keep -> all.filter { it.uid in keep || it.status == MapStatus.Self } }
            users.value = if (!keepOld) fresh else withContext(Dispatchers.Default) { merged(users.value, fresh, next) }
        }
    }

    /** The open card's member again (status, last seen), when it is still the one open. */
    suspend fun refreshSelected() {
        val uid = selected.value?.uid ?: return
        map.info(uid).let { m -> if (selected.value?.uid == uid) selected.value = m }
    }

    fun select(uid: String?) {
        selectJob?.cancel()
        selected.value = null
        if (uid != null) selectJob = guarded(error) { selected.value = map.info(uid) }
    }
}

private const val PHOTO_ZOOM = 11.0

/** The first view: the own area close up, or the whole country without a known location. */
private fun startZoom(center: Pair<Double, Double>?) = if (center == null) 5.5 else 12.5
private const val MAX_IMAGES = 320
private const val REFRESH_MS = 60_000L
private val FRANCE = 46.6 to 2.4

/**
 * A feature names its avatar image only when the style holds it. rank decides who keeps the space where avatars
 * collide: [first] (favorites, when the setting is on), then online, active today, the rest.
 */
private fun features(users: List<MapUser>, held: Set<String>, first: Set<String>) = FeatureCollection.fromFeatures(users.map {
    Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)).apply {
        addStringProperty("uid", it.uid)
        addNumberProperty("status", it.status.ordinal)
        addNumberProperty("rank", when {
            it.uid in first -> -1
            it.status == MapStatus.Online -> 0
            it.status == MapStatus.Today -> 1
            else -> 2
        })
        imageId(it).let { id -> if (id in held) addStringProperty("img", id) }
    }
})

/**
 * Members by map cell (0.1° squares). The members in a view come from the cells it covers; a view wider than the cells
 * held (zoomed far out) or across the date line is tested member by member instead.
 */
private class Cells(private val users: List<MapUser>) {
    private val cells = HashMap<Long, MutableList<MapUser>>().apply { users.forEach { getOrPut(key(cell(it.lat), cell(it.lng))) { ArrayList() }.add(it) } }

    fun within(b: LatLngBounds): List<MapUser> {
        val (s, n) = cell(b.latitudeSouth) to cell(b.latitudeNorth)
        val (w, e) = cell(b.longitudeWest) to cell(b.longitudeEast)
        if (e < w || (n - s + 1).toLong() * (e - w + 1) > cells.size) return users.filter { b.contains(LatLng(it.lat, it.lng)) }
        val out = ArrayList<MapUser>()
        for (y in s..n) for (x in w..e) cells[key(y, x)]?.forEach { if (b.contains(LatLng(it.lat, it.lng))) out += it }
        return out
    }

    private fun cell(d: Double) = floor(d * 10).toInt()
    private fun key(y: Int, x: Int) = (y.toLong() shl 32) or (x.toLong() and 0xffffffffL)
}

/** The style image of a member's avatar: uid and status, as the status ring is part of the picture. */
private fun imageId(u: MapUser) = u.uid + "|" + u.status

private fun ringed(src: Bitmap, px: Int, ring: Int): Bitmap {
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = ring
    c.drawCircle(px / 2f, px / 2f, px / 2f, paint)
    val inner = px / 2f - px * 0.08f
    val scale = 2 * inner / minOf(src.width, src.height)
    paint.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply {
            postScale(scale, scale)
            postTranslate(px / 2f - src.width * scale / 2, px / 2f - src.height * scale / 2)
        })
    }
    c.drawCircle(px / 2f, px / 2f, inner, paint)
    return out
}

/** The camera to [to]: flown there, or at once with Effects off. */
private fun MapLibreMap.fly(effects: Boolean, to: CameraUpdate) = if (effects) animateCamera(to) else moveCamera(to)

/** [trimmed] changes when the app is asked to free memory; the map drops its avatar bitmaps. */
@Composable
fun MapScreen(
    memberMap: MemberMap,
    canPlace: Boolean,
    visible: Boolean,
    onOpen: (String) -> Unit,
    onPlace: suspend (Double, Double) -> String,
    focus: MapFocus?,
    trimmed: Int,
    filter: MemberFilter,
    favoritesFirst: Boolean,
    onFilter: (MemberFilter) -> Unit,
    card: MemberCardSource,
    moved: Int,
    /** A fresh device fix sent to the site, or null (fixed position, hidden, no fix). */
    locate: suspend () -> Location?,
    visits: () -> Int,
    onVisits: () -> Unit,
    onFilters: () -> Unit,
) {
    // MapLibre needs OpenGL ES 3.0; without it the native renderer crashes the process.
    val context = LocalContext.current
    val gles3 = remember { context.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= 0x30000 }
    if (!gles3) {
        Box(Modifier.fillMaxSize().padding(Space.xxl), contentAlignment = Alignment.Center) {
            Text("The map needs OpenGL ES 3", style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.textSecondary)
        }
        return
    }
    // Where the tapped marker sat, in root coordinates: the member card grows out of it.
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val origin = remember { floatArrayOf(0f, 0f) }
    val vm = viewModel { MapViewModel(memberMap) }
    val center by vm.center.collectAsStateWithLifecycle()
    val loaded by vm.centerLoaded.collectAsStateWithLifecycle()
    val users by vm.users.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val first = if (favoritesFirst) favorites else emptySet()
    val currentFirst by rememberUpdatedState(first)
    // Changed on Members: asked for once the map shows.
    LaunchedEffect(filter, visible) { if (visible) vm.filter(filter) }
    LaunchedEffect(favoritesFirst) { if (favoritesFirst) vm.loadFavorites() }
    val palette = LocalPalette.current
    // The map draws itself, outside Compose: its flights, flings and fading labels follow Effects by this.
    val effects by rememberUpdatedState(LocalEffects.current)
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val place by rememberUpdatedState(canPlace)
    var placing by remember { mutableStateOf<LatLng?>(null) }
    var placed by remember { mutableStateOf<String?>(null) }
    // A TextureView, not a SurfaceView: the card's scrim and morph fade over the map, and a separate surface flickers under them.
    val mapView = remember { MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply { onCreate(null) } }
    var source by remember { mutableStateOf<GeoJsonSource?>(null) }
    var mapStyle by remember { mutableStateOf<Style?>(null) }
    // Access-ordered: an LRU of the avatar images the style holds.
    val images = remember { LinkedHashMap<String, Unit>(256, 0.75f, true) }
    val loading = remember { HashSet<String>() }
    var imagesVersion by remember { mutableIntStateOf(0) }
    val gate = remember { Semaphore(8) }
    val discreet = LocalUiPrefs.current.discreet.on
    // Looked up per image request; a map, not a scan per id.
    val byUid by rememberUpdatedState(remember(users) { users.associateBy { it.uid } })
    // Who is on screen, found from the cells the view covers rather than by testing every member held.
    val cells by rememberUpdatedState(remember(users) { Cells(users) })
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    val currentPalette by rememberUpdatedState(palette)
    val photoPx = with(density) { 30.dp.roundToPx() }
    val slop = with(density) { 12.dp.toPx() }

    /**
     * One avatar into the style, 8 at a time, skipped when present or loading. Its image id carries the status, as the
     * ring is drawn into it: a member who comes online gets a new ringed image. Old images are dropped at the next
     * refresh, after the features stopped naming them, never while one is on screen.
     */
    fun loadAvatar(u: MapUser) {
        // Discreet mode: plain dots, no faces.
        if (discreet) return
        val st = mapStyle ?: return
        val id = imageId(u)
        if (u.avatar.isEmpty() || id in images || !loading.add(id)) return
        val p = currentPalette
        scope.launch {
            try {
                val bitmap = gate.withPermit {
                    val r = context.imageLoader.execute(ImageRequest.Builder(context).data(u.avatar).size(photoPx).allowHardware(false).build())
                    val ring = when (u.status) {
                        MapStatus.Online -> p.online
                        MapStatus.Today -> p.recent
                        MapStatus.Self -> p.accent
                        MapStatus.Offline -> p.surface3
                    }
                    val src = (r as? SuccessResult)?.image?.toBitmap() ?: return@withPermit null
                    withContext(Dispatchers.Default) { ringed(src, photoPx, ring.toArgb()) }
                } ?: return@launch
                if (st !== mapStyle) return@launch
                st.addImage(id, bitmap)
                images[id] = Unit
                imagesVersion++
            } finally {
                loading.remove(id)
            }
        }
    }

    // The map stays composed under other tabs: a card left open there would take their back gestures.
    LaunchedEffect(visible) { if (!visible) vm.select(null) }
    /** The avatars of the members on screen, at photo zoom. */
    fun loadVisible() {
        val map = mapRef ?: return
        if (map.cameraPosition.zoom < PHOTO_ZOOM) return
        cells.within(map.projection.visibleRegion.latLngBounds).forEach(::loadAvatar)
    }

    var seenMoves by remember { mutableIntStateOf(moved) }
    LaunchedEffect(moved, visible) {
        if (visible && moved != seenMoves) {
            seenMoves = moved
            vm.recenter()
        }
    }
    LaunchedEffect(vm) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.loadCenter() } }

    // The map stays composed while its tab is hidden (camera, style and sources survive); it renders only while shown and started.
    // Not collectAsStateWithLifecycle: that stops collecting below STARTED, so the map would never see the app leave.
    val life by lifecycle.currentStateFlow.collectAsState()
    val run = visible && life.isAtLeast(Lifecycle.State.STARTED)
    DisposableEffect(run) {
        if (run) {
            mapView.onStart()
            mapView.onResume()
        }
        onDispose {
            if (run) {
                mapView.onPause()
                mapView.onStop()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { mapView.onDestroy() } }
    // While shown: the area is asked again each minute (and at once on return when older), so members move and their
    // status rings change; nothing runs while the map is hidden or the app is in the background.
    LaunchedEffect(run) {
        if (!run) return@LaunchedEffect
        vm.reloadArea(REFRESH_MS)
        while (true) {
            delay(REFRESH_MS)
            vm.reloadArea()
        }
    }

    LaunchedEffect(loaded) {
        if (!loaded) return@LaunchedEffect
        val c = center ?: FRANCE
        mapView.getMapAsync { map ->
            map.setMinZoomPreference(5.0)
            map.uiSettings.isLogoEnabled = false
            map.uiSettings.isAttributionEnabled = false
            map.cameraPosition = CameraPosition.Builder().target(LatLng(c.first, c.second)).zoom(startZoom(center)).build()
            mapRef = map
            // Moving the map closes the card: it belongs to a spot on screen.
            map.addOnCameraMoveStartedListener { reason -> if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) vm.select(null) }
            map.addOnCameraIdleListener {
                val bounds = map.projection.visibleRegion.latLngBounds
                vm.load(bounds, map.cameraPosition.zoom)
                loadVisible()
            }
            map.addOnMapClickListener { p ->
                val at = map.projection.toScreenLocation(p)
                val box = RectF(at.x - slop, at.y - slop, at.x + slop, at.y + slop)
                val cluster = map.queryRenderedFeatures(box, "clusters").firstOrNull()
                if (cluster != null) map.fly(effects, CameraUpdateFactory.newLatLngZoom(p, source!!.getClusterExpansionZoom(cluster).toDouble()))
                else {
                    val hit = map.queryRenderedFeatures(box, "self-photo", "self-dot", "photos", "users").firstOrNull()
                    if (hit != null) {
                        val point = (hit.geometry() as? Point)?.let { map.projection.toScreenLocation(LatLng(it.latitude(), it.longitude())) } ?: at
                        anchor = Rect(Offset(origin[0] + point.x - photoPx / 2f, origin[1] + point.y - photoPx / 2f), Size(photoPx.toFloat(), photoPx.toFloat()))
                    }
                    vm.select(hit?.getStringProperty("uid"))
                }
                true
            }
            map.addOnMapLongClickListener { p ->
                if (place) placing = p
                place
            }
        }
    }

    // The site's avatars come censored or plain by discreet mode: the members in view are fetched again.
    OnDiscreetChange { mapRef?.let { vm.load(it.projection.visibleRegion.latLngBounds, it.cameraPosition.zoom, force = true) } }
    // Its tab button tapped again: back to the first view, filters untouched.
    OnTabReselect {
        val c = center ?: FRANCE
        if (loaded) mapView.getMapAsync { it.fly(effects, CameraUpdateFactory.newLatLngZoom(LatLng(c.first, c.second), startZoom(center))) }
    }
    LaunchedEffect(focus, loaded) {
        val f = focus ?: return@LaunchedEffect
        if (loaded) mapView.getMapAsync { it.fly(effects, CameraUpdateFactory.newLatLngZoom(LatLng(f.lat, f.lng), 15.0)) }
    }

    LaunchedEffect(loaded, palette) {
        if (!loaded) return@LaunchedEffect
        var json: String? = null
        attempt({ vm.error.value = it }) { json = vm.style(palette.dark) }
        val styleJson = json ?: return@LaunchedEffect
        mapView.getMapAsync { map -> map.setStyle(Style.Builder().fromJson(styleJson)) { style -> addLayers(style, palette) { src ->
            images.clear()
            loading.clear()
            source = src
            mapStyle = style
            vm.load(map.projection.visibleRegion.latLngBounds, map.cameraPosition.zoom)
        } } }
    }
    // Flings and the fading of labels and markers, on each new style and each change of Effects.
    LaunchedEffect(mapStyle, effects) {
        mapRef?.uiSettings?.setAllVelocityAnimationsEnabled(effects)
        mapStyle?.transition = if (effects) TransitionOptions(300, 0) else TransitionOptions(0, 0, false)
    }
    /** The markers to MapLibre; the JSON is made off the main thread (handed the collection, MapLibre serialises it on main). */
    suspend fun publish(src: GeoJsonSource, list: List<MapUser>) {
        val held = images.keys.toSet()
        val ranked = currentFirst
        val (own, others) = list.partition { it.status == MapStatus.Self }
        src.setGeoJson(withContext(Dispatchers.Default) { features(others, held, ranked).toJson() })
        mapStyle?.getSourceAs<GeoJsonSource>(SELF)?.setGeoJson(features(own, held, emptySet()))
    }
    LaunchedEffect(source, users, first) {
        val src = source ?: return@LaunchedEffect
        publish(src, users)
        // A new list arrives after the camera went idle; load its visible avatars now.
        loadVisible()
    }
    // A feature names its image only once the style has it (MapLibre does not redraw a symbol for a late image); one refresh per batch.
    LaunchedEffect(source) {
        val src = source ?: return@LaunchedEffect
        snapshotFlow { imagesVersion }.collect {
            if (it == 0) return@collect
            // Avatars arriving during the wait ride along: a pan costs one or two refreshes.
            delay(600)
            val list = byUid.values.toList()
            // Over the cap, old-status images go first, then the oldest off screen: features drop them before the style does.
            val wanted = list.mapTo(HashSet(), ::imageId)
            val bounds = mapRef?.projection?.visibleRegion?.latLngBounds
            val onScreen = if (bounds == null) emptySet() else cells.within(bounds).mapTo(HashSet(), ::imageId)
            val dropped = images.keys.filterTo(LinkedHashSet()) { it !in wanted }
            for (k in images.keys) {
                if (images.size - dropped.size <= MAX_IMAGES) break
                if (k !in onScreen) dropped += k
            }
            dropped.forEach(images::remove)
            publish(src, list)
            mapStyle?.let { st -> dropped.forEach(st::removeImage) }
        }
    }
    // Low memory drops the avatars and the renderer's caches; discreet mode drops the avatars, so only dots remain.
    OnChange(trimmed to discreet) {
        mapStyle?.let { st -> images.keys.forEach(st::removeImage) }
        images.clear()
        imagesVersion++
        // The faces on screen come back at once, not at the next pan or zoom.
        loadVisible()
    }
    OnChange(trimmed) { mapView.onLowMemory() }

    // In and out as every tab is, though it stays composed underneath.
    Box(Modifier.fillMaxSize().tabFade(visible)) {
        // Gone while another tab shows: the GL surface is released, camera, style and sources stay.
        // Left: still shown while the next tab fades in over it (the tab switch's 180 ms), not the bare page for that time.
        var shown by remember { mutableStateOf(visible) }
        LaunchedEffect(visible) {
            if (!visible) delay(200)
            shown = visible
        }
        AndroidView(
            { mapView },
            Modifier.fillMaxSize().onPlaced { val o = it.positionInRoot(); origin[0] = o.x; origin[1] = o.y },
            update = { it.visibility = if (shown || visible) View.VISIBLE else View.GONE },
        )
        // The same head as Members (the filter is one): search, filters, visits and modes, in the same place.
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            MemberHeader(filter, onFilter, visits, onVisits, onFilters)
            Notice(error, error = true)
            Notice(placed) { placed = null }
            if (loaded && center == null) Text(
                if (canPlace) "Long press the map to set your location" else "Set your location",
                Modifier.align(Alignment.CenterHorizontally).padding(Space.md).background(palette.surface3, CardShape).border(Hairline, palette.border, CardShape).padding(horizontal = 10.dp, vertical = Space.sm),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val lift = Space.md + LocalBottomInset.current
        // At once to the known position; then, while a fresh fix is sought (searching icon, accent), to that fix if it moved.
        var locating by remember { mutableStateOf(false) }
        IconAction(
            if (locating) Icons.Rounded.LocationSearching else Icons.Rounded.MyLocation, if (locating) "Locating" else "My location", {
                val me = users.firstOrNull { it.status == MapStatus.Self }?.let { LatLng(it.lat, it.lng) } ?: center?.let { LatLng(it.first, it.second) }
                if (me != null) mapView.getMapAsync { it.fly(effects, CameraUpdateFactory.newLatLngZoom(me, 14.0)) }
                if (!locating) scope.launch {
                    locating = true
                    val l = try { locate() } finally { locating = false }
                    val fix = l?.let { LatLng(it.latitude, it.longitude) } ?: return@launch
                    if (me == null || me.distanceTo(fix) > 50) mapView.getMapAsync { it.fly(effects, CameraUpdateFactory.newLatLngZoom(fix, 14.0)) }
                }
            },
            Modifier.align(Alignment.BottomEnd).padding(end = Space.md, bottom = lift), filled = true, active = locating,
        )
        // The map data's credits, in place of MapLibre's logo and its larger "i": the same dialog, behind a small control.
        IconAction(
            Icons.Rounded.Info, "Map credits", { mapRef?.let { AttributionDialogManager(context, it).onClick(mapView) } },
            Modifier.align(Alignment.BottomStart).padding(start = Space.md, bottom = lift), filled = true, small = true,
        )
        // The same card as on the members grid, growing out of the tapped marker; the map underneath stays put.
        val cardPhotos by produceState(emptyList<Photo>(), selected?.uid) {
            value = emptyList()
            selected?.let { s -> attempt({}) { value = card.photos(s.uid) } }
        }
        val thumb = gridTile(LocalConfiguration.current.screenWidthDp.dp)
        DetailsOverlay(selected?.let { it to anchor }, { vm.select(null) }) { m ->
            // The distance from the own position, as on the members' cards.
            val u = byUid[m.uid]
            val c = center
            val far = if (u != null && c != null) distanceLabel(distanceKm(c.first, c.second, u.lat, u.lng)) else null
            // Every action closes the card first: left open under a profile or another tab, it would take the next back.
            MemberDetails(
                m, far, cardPhotos, thumb, card.videoUrl, card.mediaSources(true),
                { vm.select(null); onOpen(m.uid) }, { vm.select(null); card.onHashtag(it) }, { vm.select(null); card.onMessage(m.uid) }, card.toggleFavorite, vm::refreshSelected, fresh = true,
            )
        }
        placing?.let { pos ->
            TbnDialog("Set your location here?", { placing = null }, confirm = "Set", onConfirm = {
                placing = null
                scope.launch { attempt({ placed = it }) { placed = onPlace(pos.latitude, pos.longitude) } }
            })
        }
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

/** The own marker's source: never clustered, drawn above everyone, never hidden by another avatar. */
private const val SELF = "self"

private fun addLayers(style: Style, palette: Palette, onReady: (GeoJsonSource) -> Unit) {
    val src = GeoJsonSource("users", GeoJsonOptions().withCluster(true).withClusterRadius(44).withClusterMaxZoom(10))
    style.addSource(src)
    style.addLayer(
        CircleLayer("clusters", "users").withFilter(has("point_count")).withProperties(
            circleRadius(step(get("point_count"), literal(11f), stop(20, 13f), stop(100, 16f), stop(500, 20f))),
            // Clusters carry the accent, like every highlight in the app; a background ring lifts them off the tiles.
            circleColor(color(palette.accent.toArgb())),
            circleOpacity(0.9f),
            circleStrokeWidth(2f),
            circleStrokeColor(color(palette.background.toArgb())),
        )
    )
    style.addLayer(
        SymbolLayer("cluster-count", "users").withFilter(has("point_count")).withProperties(
            textField(toString(get("point_count_abbreviated"))),
            textFont(arrayOf("Noto Sans Bold")),
            textSize(13f),
            textColor(color(palette.onAccent.toArgb())),
            textAllowOverlap(true),
            textIgnorePlacement(true),
        )
    )
    style.addLayer(
        CircleLayer("users", "users").withFilter(not(has("point_count"))).withProperties(
            circleRadius(interpolate(linear(), zoom(), stop(8, 2f), stop(12, 3f), stop(16, 4.5f))),
            circleSortKey(subtract(literal(2f), get("rank"))),
            circleColor(
                match(
                    get("status"), color(palette.offline.toArgb()),
                    stop(literal(MapStatus.Online.ordinal), color(palette.online.toArgb())),
                    stop(literal(MapStatus.Today.ordinal), color(palette.recent.toArgb())),
                    stop(literal(MapStatus.Self.ordinal), color(palette.accent.toArgb())),
                )
            ),
            circleStrokeWidth(match(get("status"), literal(1f), stop(literal(MapStatus.Self.ordinal), literal(3f)))),
            circleStrokeColor(match(get("status"), color(palette.background.toArgb()), stop(literal(MapStatus.Self.ordinal), color(palette.onAccent.toArgb())))),
        )
    )
    style.addLayer(
        SymbolLayer("photos", "users").withFilter(has("img")).withProperties(
            iconImage(get("img")),
            iconAllowOverlap(false),
            iconIgnorePlacement(false),
            iconPadding(1f),
            iconSize(interpolate(linear(), zoom(), stop(11, 0.8f), stop(15, 1f), stop(18, 1.25f))),
            symbolSortKey(get("rank")),
        ).apply { minZoom = PHOTO_ZOOM.toFloat() }
    )
    style.addSource(GeoJsonSource(SELF))
    style.addLayer(
        CircleLayer("self-dot", SELF).withProperties(
            circleRadius(interpolate(linear(), zoom(), stop(8, 4f), stop(12, 5f), stop(16, 6f))),
            circleColor(color(palette.accent.toArgb())),
            circleStrokeWidth(3f),
            circleStrokeColor(color(palette.onAccent.toArgb())),
        )
    )
    style.addLayer(
        SymbolLayer("self-photo", SELF).withFilter(has("img")).withProperties(
            iconImage(get("img")),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            iconSize(interpolate(linear(), zoom(), stop(11, 0.8f), stop(15, 1f), stop(18, 1.25f))),
        ).apply { minZoom = PHOTO_ZOOM.toFloat() }
    )
    onReady(src)
}
