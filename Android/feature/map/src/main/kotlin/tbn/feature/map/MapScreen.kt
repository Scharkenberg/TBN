package tbn.feature.map

import tbn.feature.shared.Located
import tbn.feature.shared.DetailsOverlay
import tbn.feature.shared.MemberDetails
import tbn.feature.shared.MemberCardSource
import android.app.ActivityManager
import android.graphics.RectF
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
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.imageLoader
import coil3.request.allowHardware
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.AttributionDialogManager
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.not
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point
import tbn.core.distanceKm
import tbn.core.distanceLabel
import tbn.core.MapStatus
import tbn.core.MapUser
import tbn.core.MemberFilter
import tbn.core.MemberMap
import tbn.core.Photo
import tbn.design.*

/** A location to fly to; a new instance flies again even to the same place. */
class MapFocus(val lat: Double, val lng: Double)

/** The first view: the own area close up, or the whole country without a known location. */
private fun startZoom(center: Pair<Double, Double>?) = if (center == null) 5.5 else 12.5
private const val MAX_IMAGES = 320
private const val REFRESH_MS = 60_000L
private val FRANCE = 46.6 to 2.4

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
    /** Sends a fresh device fix to the site. */
    locate: suspend () -> Located,
    visits: () -> Int,
    onVisits: () -> Unit,
    onFilters: () -> Unit,
) {
    // MapLibre needs OpenGL ES 3.0; without it the native renderer crashes the process.
    val context = LocalContext.current
    val gles3 = remember { context.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= 0x30000 }
    if (!gles3) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyState("No map on this phone", icon = Icons.Rounded.Map) }
        return
    }
    // Where the tapped marker sat, in root coordinates: the member card grows out of it.
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val origin = remember { floatArrayOf(0f, 0f) }
    val vm = viewModel { MapViewModel(memberMap, card.member) }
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
    val mapView = remember { MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).foregroundLoadColor(palette.background.toArgb())).apply { onCreate(null) } }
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
                        MapStatus.Self, MapStatus.Boosted -> p.accent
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

    /** Where the own marker stands. */
    fun own() = users.firstOrNull { it.status == MapStatus.Self }?.let { LatLng(it.lat, it.lng) } ?: center?.let { LatLng(it.first, it.second) }
    var seenMoves by remember { mutableIntStateOf(moved) }
    LaunchedEffect(moved, visible) {
        if (visible && moved != seenMoves) {
            seenMoves = moved
            val was = own()
            val before = vm.center.value
            vm.recenter()
            val to = vm.center.value?.let { LatLng(it.first, it.second) }
            val map = mapRef
            // Followed only where the own marker was in view, and only to a new centre (none when the site did not answer): its idle asks for the area there. Else only the marker moves.
            if (map != null && was != null && to != null && vm.center.value != before && map.projection.visibleRegion.latLngBounds.contains(was)) map.fly(effects, CameraUpdateFactory.newLatLng(to))
            else vm.reloadArea()
        }
    }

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
    // status rings change; nothing runs while the map is hidden or the app is in the background. A first load that failed
    // is tried again with it, and as soon as the network is back.
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(run, LocalOnline.current) {
        if (!run) return@LaunchedEffect
        vm.loadCenter()
        vm.reloadArea(REFRESH_MS)
        while (true) {
            delay(REFRESH_MS)
            vm.loadCenter()
            tries++
            vm.reloadArea()
        }
    }

    // Once: a later move of the own position goes through the effect above.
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

    // Once per palette; a failed one with the next try.
    var styled by remember { mutableStateOf<Palette?>(null) }
    LaunchedEffect(loaded, palette, LocalOnline.current, tries) {
        if (!loaded || styled === palette) return@LaunchedEffect
        var json: String? = null
        attempt({ vm.error.value = it }) { json = vm.style(palette.dark) }
        val styleJson = json ?: return@LaunchedEffect
        styled = palette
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
        if (mapStyle == null && error == null) LoadingState()
        // The same head as Members (the filter is one): search, filters, visits and modes, in the same place.
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            MemberHeader(filter, onFilter, visits, onVisits, onFilters)
            // Its tint is thin: on the map itself the words would drown.
            Column(Modifier.background(palette.background)) {
                Notice(error, error = true)
                Notice(placed) { placed = null }
            }
            if (loaded && center == null) Text(
                if (canPlace) "Long press the map to set your location" else "No location yet",
                Modifier.align(Alignment.CenterHorizontally).padding(Space.md).background(palette.surface3, CardShape).border(Hairline, palette.border, CardShape).padding(horizontal = 10.dp, vertical = Space.sm),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val lift = Space.md + LocalBottomInset.current
        // At once to the known position; then, while a fresh fix is sought (searching icon, accent), to that fix if it moved.
        var locating by remember { mutableStateOf(false) }
        IconAction(
            if (locating) Icons.Rounded.LocationSearching else Icons.Rounded.MyLocation, if (locating) "Locating" else "My location", {
                val me = own()
                if (me != null) mapView.getMapAsync { it.fly(effects, CameraUpdateFactory.newLatLngZoom(me, 14.0)) }
                if (!locating) scope.launch {
                    locating = true
                    val r = try { locate() } finally { locating = false }
                    if (r.note != null) vm.error.value = r.note
                    val fix = (r as? Located.Sent)?.run { LatLng(at.latitude, at.longitude) } ?: return@launch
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
                scope.launch { attempt({ vm.error.value = it }) { placed = onPlace(pos.latitude, pos.longitude) } }
            })
        }
    }
}
