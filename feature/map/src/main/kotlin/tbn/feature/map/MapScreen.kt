package tbn.feature.map

import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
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
import tbn.core.MapUser
import tbn.core.Member
import tbn.core.MemberMap
import tbn.core.friendly
import tbn.design.Avatar
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.NameAge
import tbn.design.Notice
import tbn.design.Radius
import tbn.design.Space
import tbn.design.TbnDialog
import tbn.design.bar
import tbn.design.description
import tbn.design.guarded
import tbn.design.layer

/** A location to fly to; a new instance flies again even to the same place. */
class MapFocus(val lat: Double, val lng: Double)

class MapViewModel(private val map: MemberMap) : ViewModel() {
    /** null until asked; the inner value is null when the account has no location. */
    val center = MutableStateFlow<Pair<Double, Double>?>(null)
    val centerLoaded = MutableStateFlow(false)
    val users = MutableStateFlow<List<MapUser>>(emptyList())
    val selected = MutableStateFlow<Member?>(null)
    val error = MutableStateFlow<String?>(null)
    private var loadJob: Job? = null
    private var selectJob: Job? = null

    suspend fun loadCenter() {
        if (centerLoaded.value) return
        try {
            center.value = map.center()
            centerLoaded.value = true
            error.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error.value = e.friendly()
        }
    }

    suspend fun style(dark: Boolean) = map.style(dark)

    fun load(b: LatLngBounds) {
        loadJob?.cancel()
        loadJob = guarded(error) { users.value = map.users(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast) }
    }

    fun select(uid: String?) {
        selectJob?.cancel()
        selected.value = null
        if (uid != null) selectJob = guarded(error) { selected.value = map.info(uid) }
    }
}

private const val PHOTO_ZOOM = 11.0
private const val MAX_IMAGES = 240
private val FRANCE = 46.6 to 2.4

private fun features(users: List<MapUser>, images: Set<String>) = FeatureCollection.fromFeatures(users.map {
    Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)).apply {
        addStringProperty("uid", it.uid)
        addStringProperty("icon", it.icon)
        if (it.uid in images) addStringProperty("img", it.uid)
    }
})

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

private val priority = match(get("icon"), literal(2f), stop(literal("onlineIcon"), literal(0f)), stop(literal("boostedIcon"), literal(0f)), stop(literal("offline24Icon"), literal(1f)))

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
) {
    // MapLibre needs OpenGL ES 3.0; without it the native renderer crashes the process.
    val gles3 = LocalContext.current.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= 0x30000
    if (!gles3) {
        Box(Modifier.fillMaxSize().padding(Space.xxl), contentAlignment = Alignment.Center) {
            Text("The map needs OpenGL ES 3", style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.textSecondary)
        }
        return
    }
    MapContent(memberMap, canPlace, visible, onOpen, onPlace, focus, trimmed)
}

@Composable
private fun MapContent(
    memberMap: MemberMap,
    canPlace: Boolean,
    visible: Boolean,
    onOpen: (String) -> Unit,
    onPlace: suspend (Double, Double) -> String,
    focus: MapFocus?,
    trimmed: Int,
) {
    val vm = viewModel { MapViewModel(memberMap) }
    val center by vm.center.collectAsStateWithLifecycle()
    val loaded by vm.centerLoaded.collectAsStateWithLifecycle()
    val users by vm.users.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val palette = LocalPalette.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val place by rememberUpdatedState(canPlace)
    var placing by remember { mutableStateOf<LatLng?>(null) }
    var placed by remember { mutableStateOf<String?>(null) }
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    var source by remember { mutableStateOf<GeoJsonSource?>(null) }
    var mapStyle by remember { mutableStateOf<Style?>(null) }
    // Access-ordered: an LRU of the avatar images the style holds.
    val images = remember { LinkedHashMap<String, Unit>(256, 0.75f, true) }
    val gate = remember { Semaphore(8) }
    var imagesVersion by remember { mutableIntStateOf(0) }
    var zoomLevel by remember { mutableDoubleStateOf(0.0) }
    val photoPx = with(density) { 30.dp.roundToPx() }
    val slop = with(density) { 12.dp.toPx() }
    val bottom = with(density) { (LocalBottomInset.current + Space.sm).roundToPx() }
    val edge = with(density) { Space.md.roundToPx() }
    val attribution = with(density) { 96.dp.roundToPx() }

    LaunchedEffect(vm) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.loadCenter() } }

    // The map stays composed while its tab is hidden (camera, style and sources survive); it renders only while shown and started.
    val life by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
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

    LaunchedEffect(loaded) {
        if (!loaded) return@LaunchedEffect
        val c = center ?: FRANCE
        mapView.getMapAsync { map ->
            map.setMinZoomPreference(5.0)
            map.uiSettings.setLogoMargins(edge, 0, 0, bottom)
            map.uiSettings.setAttributionMargins(edge + attribution, 0, 0, bottom)
            map.cameraPosition = CameraPosition.Builder().target(LatLng(c.first, c.second)).zoom(if (center == null) 5.5 else 12.5).build()
            map.addOnCameraIdleListener {
                zoomLevel = map.cameraPosition.zoom
                vm.load(map.projection.visibleRegion.latLngBounds)
            }
            map.addOnMapClickListener { p ->
                val at = map.projection.toScreenLocation(p)
                val box = RectF(at.x - slop, at.y - slop, at.x + slop, at.y + slop)
                val cluster = map.queryRenderedFeatures(box, "clusters").firstOrNull()
                if (cluster != null) map.animateCamera(CameraUpdateFactory.newLatLngZoom(p, source!!.getClusterExpansionZoom(cluster).toDouble()))
                else vm.select(map.queryRenderedFeatures(box, "photos", "users").firstOrNull()?.getStringProperty("uid"))
                true
            }
            map.addOnMapLongClickListener { p ->
                if (place) placing = p
                place
            }
        }
    }

    LaunchedEffect(focus, loaded) {
        val f = focus ?: return@LaunchedEffect
        if (loaded) mapView.getMapAsync { it.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(f.lat, f.lng), 15.0)) }
    }

    LaunchedEffect(loaded, palette) {
        if (!loaded) return@LaunchedEffect
        val json = try {
            vm.style(palette.dark)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            vm.error.value = e.friendly()
            return@LaunchedEffect
        }
        mapView.getMapAsync { map -> map.setStyle(Style.Builder().fromJson(json)) { style -> addLayers(style, palette) { src ->
            images.clear()
            source = src
            mapStyle = style
            vm.load(map.projection.visibleRegion.latLngBounds)
        } } }
    }
    LaunchedEffect(source, users, imagesVersion) { source?.setGeoJson(features(users, images.keys)) }
    val photos = zoomLevel >= PHOTO_ZOOM
    LaunchedEffect(mapStyle, users, photos) {
        val st = mapStyle ?: return@LaunchedEffect
        if (!photos) return@LaunchedEffect
        users.forEach { if (it.uid in images) images[it.uid] }
        val loader = context.imageLoader
        users.filter { it.avatar.isNotEmpty() && it.uid !in images }.take(MAX_IMAGES / 2).forEach { u ->
            launch {
                val bitmap = gate.withPermit {
                    withContext(Dispatchers.IO) {
                        val r = loader.execute(ImageRequest.Builder(context).data(u.avatar).size(photoPx).allowHardware(false).build())
                        val ring = when (u.icon) {
                            "onlineIcon", "boostedIcon" -> palette.online
                            "offline24Icon" -> palette.recent
                            "selfIcon" -> palette.accent
                            else -> palette.surface3
                        }
                        (r as? SuccessResult)?.image?.toBitmap()?.let { ringed(it, photoPx, ring.toArgb()) }
                    }
                } ?: return@launch
                st.addImage(u.uid, bitmap)
                images[u.uid] = Unit
                while (images.size > MAX_IMAGES) {
                    val oldest = images.keys.first()
                    images.remove(oldest)
                    st.removeImage(oldest)
                }
                imagesVersion++
            }
        }
    }
    LaunchedEffect(trimmed) {
        mapStyle?.let { st -> images.keys.forEach(st::removeImage) }
        images.clear()
        imagesVersion++
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ mapView }, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.TopCenter).padding(Space.lg)) {
            Notice(error, error = true)
            Notice(placed) { placed = null }
            if (loaded && center == null) Text(
                if (canPlace) "Long press the map to set your location" else "Set your location",
                Modifier.bar(RoundedCornerShape(Radius.md), hairlineBottom = false).padding(horizontal = 10.dp, vertical = Space.sm),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        IconAction(
            Icons.Rounded.MyLocation, "My location", {
                val me = users.firstOrNull { it.icon == "selfIcon" }?.let { LatLng(it.lat, it.lng) } ?: center?.let { LatLng(it.first, it.second) }
                if (me != null) mapView.getMapAsync { it.animateCamera(CameraUpdateFactory.newLatLngZoom(me, 14.0)) }
            },
            Modifier.align(Alignment.BottomEnd).padding(end = Space.md, bottom = Space.md + LocalBottomInset.current + if (selected != null) 96.dp else 0.dp)
                .bar(CircleShape, hairlineBottom = false),
        )
        AnimatedVisibility(
            selected != null, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomInset.current),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            val m = selected ?: return@AnimatedVisibility
            SelectedCard(m, { onOpen(m.uid) }) { vm.select(null) }
        }
        placing?.let { pos ->
            TbnDialog("Set your location here?", { placing = null }, confirm = "Set", onConfirm = {
                placing = null
                scope.launch {
                    placed = try {
                        onPlace(pos.latitude, pos.longitude)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.friendly()
                    }
                }
            })
        }
    }
}

@Composable
private fun SelectedCard(m: Member, onOpen: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(10.dp)
            .layer(Level.Overlay, RoundedCornerShape(Radius.lg))
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(m.avatar, m.presence, 52.dp)
        Column(Modifier.weight(1f).padding(start = 10.dp).clearAndSetSemantics { contentDescription = m.description() }) {
            NameAge(m.name, m.age)
            Text(listOf(m.city, m.lastSeen).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 1)
            Text(listOf(m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        IconAction(Icons.Rounded.Close, "Close", onClose, tint = p.textSecondary)
    }
}

private fun addLayers(style: Style, palette: tbn.design.Palette, onReady: (GeoJsonSource) -> Unit) {
    val src = GeoJsonSource("users", GeoJsonOptions().withCluster(true).withClusterRadius(44).withClusterMaxZoom(10))
    style.addSource(src)
    style.addLayer(
        CircleLayer("clusters", "users").withFilter(has("point_count")).withProperties(
            circleRadius(step(get("point_count"), literal(11f), stop(20, 13f), stop(100, 16f), stop(500, 20f))),
            circleColor(color(palette.surface2.toArgb())),
            circleOpacity(0.92f),
            circleStrokeWidth(1.5f),
            circleStrokeColor(color(palette.textSecondary.toArgb())),
        )
    )
    style.addLayer(
        SymbolLayer("cluster-count", "users").withFilter(has("point_count")).withProperties(
            textField(toString(get("point_count_abbreviated"))),
            textFont(arrayOf("Noto Sans Bold")),
            textSize(12f),
            textColor(color(palette.text.toArgb())),
            textAllowOverlap(true),
            textIgnorePlacement(true),
        )
    )
    style.addLayer(
        CircleLayer("users", "users").withFilter(not(has("point_count"))).withProperties(
            circleRadius(interpolate(linear(), zoom(), stop(8, 2f), stop(12, 3f), stop(16, 4.5f))),
            circleSortKey(subtract(literal(2f), priority)),
            circleColor(
                match(
                    get("icon"), color(palette.offline.toArgb()),
                    stop(literal("onlineIcon"), color(palette.online.toArgb())),
                    stop(literal("offline24Icon"), color(palette.recent.toArgb())),
                    stop(literal("boostedIcon"), color(palette.online.toArgb())),
                    stop(literal("selfIcon"), color(palette.accent.toArgb())),
                )
            ),
            circleStrokeWidth(match(get("icon"), literal(1f), stop(literal("selfIcon"), literal(3f)))),
            circleStrokeColor(match(get("icon"), color(palette.background.toArgb()), stop(literal("selfIcon"), color(palette.onAccent.toArgb())))),
        )
    )
    style.addLayer(
        SymbolLayer("photos", "users").withFilter(has("img")).withProperties(
            iconImage(get("img")),
            iconAllowOverlap(false),
            iconIgnorePlacement(false),
            iconPadding(1f),
            iconSize(interpolate(linear(), zoom(), stop(11, 0.8f), stop(15, 1f), stop(18, 1.25f))),
            symbolSortKey(priority),
        ).apply { minZoom = PHOTO_ZOOM.toFloat() }
    )
    onReady(src)
}
