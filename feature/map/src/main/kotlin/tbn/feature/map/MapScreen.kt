package tbn.feature.map

import tbn.design.Space
import tbn.design.Radius
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import kotlinx.coroutines.sync.Semaphore
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.foundation.shape.CircleShape
import tbn.core.friendly
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.not
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.toString
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleSortKey
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import tbn.core.MapUser
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPadding
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import tbn.core.Member
import tbn.core.MemberMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import tbn.design.Avatar
import tbn.design.IconAction
import tbn.design.LocalBottomInset
import tbn.design.NameAge
import tbn.design.glass
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.layer
import tbn.design.label

class MapViewModel(private val map: MemberMap) : ViewModel() {
    val center = MutableStateFlow<Pair<Double, Double>?>(null)
    val users = MutableStateFlow<List<MapUser>>(emptyList())
    val selected = MutableStateFlow<Member?>(null)
    val error = MutableStateFlow<String?>(null)
    private var job: Job? = null

    init {
        // Started offline: keep trying (5 s doubling to 1 min) so the map appears once the network is back.
        viewModelScope.launch(Dispatchers.Default) {
            var wait = 5_000L
            while (center.value == null) {
                guarded { center.value = map.center() }.join()
                if (center.value == null) { delay(wait); wait = (wait * 2).coerceAtMost(60_000) }
            }
        }
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.Default) {
        try {
            block()
            error.value = null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error.value = e.friendly()
        }
    }

    fun load(b: LatLngBounds) {
        job?.cancel()
        job = guarded { users.value = map.users(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast) }
    }

    fun select(uid: String?) {
        selected.value = null
        if (uid != null) guarded { selected.value = map.info(uid) }
    }
}

private const val PHOTO_ZOOM = 11.0
private const val MAX_IMAGES = 240

/** Bumped by the app on onTrimMemory; the map drops its avatar bitmaps. */
val trimSignal = kotlinx.coroutines.flow.MutableStateFlow(0)

private fun FeatureCollection(users: List<MapUser>, images: Set<String>) = FeatureCollection.fromFeatures(users.map {
    Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)).apply {
        addStringProperty("uid", it.uid)
        addStringProperty("icon", it.icon)
        if (it.uid in images) addStringProperty("img", it.uid)
    }
})

private fun ringed(src: Bitmap, px: Int, ring: Int): Bitmap {
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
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

@Composable
fun MapScreen(memberMap: MemberMap, canPlace: Boolean, visible: Boolean, onOpen: (String) -> Unit, onPlace: suspend (Double, Double) -> String, focus: Pair<Double, Double>? = null) {
    // MapLibre needs OpenGL ES 3.0; without it the native renderer crashes the process.
    val gles3 = LocalContext.current.getSystemService(android.app.ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= 0x30000
    if (!gles3) {
        Box(Modifier.fillMaxSize().padding(Space.xxl), contentAlignment = Alignment.Center) {
            Text("The map needs OpenGL ES 3.0, which this device does not offer.", style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.textSecondary)
        }
        return
    }
    MapContent(memberMap, canPlace, visible, onOpen, onPlace, focus)
}

@Composable
private fun MapContent(memberMap: MemberMap, canPlace: Boolean, visible: Boolean, onOpen: (String) -> Unit, onPlace: suspend (Double, Double) -> String, focus: Pair<Double, Double>?) {
    var placing by remember { mutableStateOf<LatLng?>(null) }
    var placed by remember { mutableStateOf<String?>(null) }
    val placeScope = androidx.compose.runtime.rememberCoroutineScope()
    val vm = viewModel { MapViewModel(memberMap) }
    val center by vm.center.collectAsStateWithLifecycle()
    val users by vm.users.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val palette = LocalPalette.current
    val dark = palette.dark
    val context = LocalContext.current
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    var source by remember { mutableStateOf<GeoJsonSource?>(null) }
    var mapStyle by remember { mutableStateOf<Style?>(null) }
    // Access-ordered map = LRU of avatar images held by the style.
    val images = remember { LinkedHashMap<String, Unit>(256, 0.75f, true) }
    val gate = remember { Semaphore(8) }
    var imagesVersion by remember { mutableIntStateOf(0) }
    var zoomLevel by remember { mutableDoubleStateOf(0.0) }
    val photoPx = with(LocalDensity.current) { 30.dp.roundToPx() }
    val debuggable = remember { (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // The map stays composed while its tab is hidden (camera, style and sources survive);
    // it renders only while visible and the activity is started.
    val life by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val running = remember { booleanArrayOf(false) }
    LaunchedEffect(visible, life) {
        val run = visible && life.isAtLeast(Lifecycle.State.STARTED)
        if (run && !running[0]) {
            mapView.onStart()
            mapView.onResume()
        } else if (!run && running[0]) {
            mapView.onPause()
            mapView.onStop()
        }
        running[0] = run
    }
    DisposableEffect(Unit) {
        onDispose {
            if (running[0]) {
                mapView.onPause()
                mapView.onStop()
            }
            mapView.onDestroy()
        }
    }
    LaunchedEffect(center) {
        val c = center ?: return@LaunchedEffect
        mapView.getMapAsync { map ->
            map.setMinZoomPreference(6.0)
            map.cameraPosition = CameraPosition.Builder().target(LatLng(c.first, c.second)).zoom(12.5).build()
            map.addOnCameraIdleListener {
                zoomLevel = map.cameraPosition.zoom
                vm.load(map.projection.visibleRegion.latLngBounds)
            }
            map.addOnMapClickListener { p ->
                val at = map.projection.toScreenLocation(p)
                val cluster = map.queryRenderedFeatures(at, "clusters").firstOrNull()
                if (cluster != null) {
                    val zoom = source!!.getClusterExpansionZoom(cluster).toDouble()
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(p, zoom))
                } else vm.select(map.queryRenderedFeatures(at, "photos", "users").firstOrNull()?.getStringProperty("uid"))
                true
            }
            map.addOnMapLongClickListener { p ->
                if (canPlace) placing = p
                canPlace
            }
        }
    }

    // A member's position from their profile: fly there once the map has its first camera.
    LaunchedEffect(focus, center) {
        val f = focus ?: return@LaunchedEffect
        if (center == null) return@LaunchedEffect
        mapView.getMapAsync { it.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(f.first, f.second), 15.0)) }
    }

    LaunchedEffect(center, palette) {
        if (center == null) return@LaunchedEffect
        val json = runCatching { memberMap.style(dark) }.getOrNull()
        mapView.getMapAsync { map ->
            map.setStyle(if (json != null) Style.Builder().fromJson(json) else Style.Builder().fromUri(memberMap.styleUrl(dark))) { style ->
                images.clear()
                val src = GeoJsonSource("users", GeoJsonOptions().withCluster(true).withClusterRadius(44).withClusterMaxZoom(10))
                style.addSource(src)
                val dot = interpolate(linear(), zoom(), stop(8, 2f), stop(12, 3f), stop(16, 4.5f))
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
                        circleRadius(dot),
                        circleSortKey(org.maplibre.android.style.expressions.Expression.subtract(literal(2f), priority)),
                        circleColor(match(get("icon"), color(palette.offline.toArgb()),
                            stop(literal("onlineIcon"), color(palette.online.toArgb())),
                            stop(literal("offline24Icon"), color(palette.recent.toArgb())),
                            stop(literal("boostedIcon"), color(palette.online.toArgb())),
                            stop(literal("selfIcon"), color(palette.accent.toArgb())))),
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
                source = src
                mapStyle = style
                vm.load(map.projection.visibleRegion.latLngBounds)
            }
        }
    }
    LaunchedEffect(source, users, imagesVersion) { source?.setGeoJson(FeatureCollection(users, images.keys)) }
    val photos = zoomLevel >= PHOTO_ZOOM
    LaunchedEffect(mapStyle, users, photos) {
        val st = mapStyle ?: return@LaunchedEffect
        if (!photos) return@LaunchedEffect
        users.forEach { if (it.uid in images) images[it.uid] }
        val todo = users.filter { it.avatar.isNotEmpty() && it.uid !in images }.take(MAX_IMAGES / 2)
        if (todo.isEmpty()) return@LaunchedEffect
        val loader = context.imageLoader
        val loaded = withContext(Dispatchers.IO) {
            todo.map { u ->
                async(start = kotlinx.coroutines.CoroutineStart.DEFAULT) {
                    gate.acquire()
                    if (debuggable) android.util.Log.d("TBN", "MAP avatar loads in flight: ${8 - gate.availablePermits}")
                    try {
                    val r = loader.execute(ImageRequest.Builder(context).data(u.avatar).size(photoPx).allowHardware(false).build())
                    (r as? SuccessResult)?.image?.toBitmap()?.let { b ->
                        val ring = when (u.icon) { "onlineIcon", "boostedIcon" -> palette.online; "offline24Icon" -> palette.recent; "selfIcon" -> palette.accent; else -> palette.surface3 }
                        u.uid to ringed(b, photoPx, ring.toArgb())
                    }
                    } finally {
                        gate.release()
                    }
                }
            }.awaitAll().filterNotNull()
        }
        loaded.forEach { (uid, b) ->
            st.addImage(uid, b)
            images[uid] = Unit
        }
        if (debuggable) android.util.Log.d("TBN", "MAP style images: ${images.size + loaded.size} before trim, cap $MAX_IMAGES")
        while (images.size > MAX_IMAGES) {
            val oldest = images.keys.first()
            images.remove(oldest)
            st.removeImage(oldest)
        }
        imagesVersion++
    }
    trimSignal.collectAsStateWithLifecycle().value.let { n ->
        LaunchedEffect(n) {
            if (n == 0) return@LaunchedEffect
            mapStyle?.let { st -> images.keys.forEach(st::removeImage) }
            images.clear()
            imagesVersion++
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ mapView }, Modifier.fillMaxSize())
        IconAction(
            Icons.Rounded.MyLocation, "Show my position", {
                val me = users.firstOrNull { it.icon == "selfIcon" }?.let { LatLng(it.lat, it.lng) } ?: center?.let { LatLng(it.first, it.second) }
                if (me != null) mapView.getMapAsync { it.animateCamera(CameraUpdateFactory.newLatLngZoom(me, 14.0)) }
            },
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp + LocalBottomInset.current + if (selected != null) 96.dp else 0.dp)
                .glass(CircleShape, hairlineBottom = false),
        )
        (error ?: placed)?.let { Text(it, Modifier.align(Alignment.TopCenter).padding(Space.lg).glass(RoundedCornerShape(Radius.md), hairlineBottom = false).padding(horizontal = 10.dp, vertical = Space.sm), style = MaterialTheme.typography.bodySmall) }
        androidx.compose.animation.AnimatedVisibility(
            selected != null, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBottomInset.current),
            enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
        ) {
            val m = selected ?: return@AnimatedVisibility
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(10.dp)
                    .layer(Level.Overlay, RoundedCornerShape(Radius.lg))
                    .clickable { onOpen(m.uid) }
                    .padding(10.dp)
                    .clearAndSetSemantics { contentDescription = "${m.name}, ${m.age}, ${m.city}, ${m.presence.label()}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(m.avatar, m.presence, 52.dp)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    NameAge(m.name, m.age)
                    Text(listOf(m.city, m.lastSeen).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary, maxLines = 1)
                    Text(listOf(m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                IconAction(Icons.Rounded.Close, "Close", { vm.select(null) }, tint = palette.textSecondary)
            }
        }
        placing?.let { pos ->
            TbnDialog(
                onDismissRequest = { placing = null },
                title = { Text("Set your position here?", style = MaterialTheme.typography.titleMedium) },
                confirmButton = {
                    TbnTextButton({
                        placing = null
                        placeScope.launch { placed = try { "Position set: " + onPlace(pos.latitude, pos.longitude) } catch (e: Exception) { e.friendly() } }
                    }) { Text("Set") }
                },
                dismissButton = { TbnTextButton({ placing = null }) { Text("Cancel") } },
            )
        }
    }
}
