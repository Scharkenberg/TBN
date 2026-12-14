package tbn.feature.map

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
        guarded { center.value = map.center() }
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
            error.value = null
        } catch (e: Exception) {
            error.value = e.toString()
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

private fun FeatureCollection(users: List<MapUser>) = FeatureCollection.fromFeatures(users.map {
    Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)).apply {
        addStringProperty("uid", it.uid)
        addStringProperty("icon", it.icon)
    }
})

@Composable
fun MapScreen(memberMap: MemberMap, canPlace: Boolean, onOpen: (String) -> Unit, onPlace: suspend (Double, Double) -> String) {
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
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(center) {
        val c = center ?: return@LaunchedEffect
        mapView.getMapAsync { map ->
            map.setMinZoomPreference(6.0)
            map.cameraPosition = CameraPosition.Builder().target(LatLng(c.first, c.second)).zoom(12.5).build()
            map.addOnCameraIdleListener { vm.load(map.projection.visibleRegion.latLngBounds) }
            map.addOnMapClickListener { p ->
                val at = map.projection.toScreenLocation(p)
                val cluster = map.queryRenderedFeatures(at, "clusters").firstOrNull()
                if (cluster != null) {
                    val zoom = source!!.getClusterExpansionZoom(cluster).toDouble()
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(p, zoom))
                } else vm.select(map.queryRenderedFeatures(at, "users").firstOrNull()?.getStringProperty("uid"))
                true
            }
            map.addOnMapLongClickListener { p ->
                if (canPlace) placing = p
                canPlace
            }
        }
    }

    LaunchedEffect(center, palette) {
        if (center == null) return@LaunchedEffect
        mapView.getMapAsync { map ->
            map.setStyle(Style.Builder().fromUri(memberMap.styleUrl(dark))) { style ->
                val src = GeoJsonSource("users", GeoJsonOptions().withCluster(true).withClusterRadius(60).withClusterMaxZoom(13))
                style.addSource(src)
                val dot = interpolate(linear(), zoom(), stop(10, 3.5f), stop(14, 5.5f), stop(17, 8f))
                style.addLayer(
                    CircleLayer("clusters", "users").withFilter(has("point_count")).withProperties(
                        circleRadius(step(get("point_count"), literal(13f), stop(20, 16f), stop(100, 20f), stop(500, 25f))),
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
                        circleSortKey(match(get("icon"), literal(0f), stop(literal("offline24Icon"), literal(1f)), stop(literal("onlineIcon"), literal(2f)), stop(literal("boostedIcon"), literal(3f)))),
                        circleColor(match(get("icon"), color(palette.surface1.toArgb()),
                            stop(literal("onlineIcon"), color(palette.online.toArgb())),
                            stop(literal("offline24Icon"), color(palette.recent.toArgb())),
                            stop(literal("boostedIcon"), color(palette.accent.toArgb())))),
                        circleStrokeWidth(match(get("icon"), literal(1.5f), stop(literal("offlineIcon"), literal(2f)))),
                        circleStrokeColor(match(get("icon"), color(palette.surface1.toArgb()), stop(literal("offlineIcon"), color(palette.offline.toArgb())))),
                    )
                )
                source = src
                vm.load(map.projection.visibleRegion.latLngBounds)
            }
        }
    }
    LaunchedEffect(source, users) { source?.setGeoJson(FeatureCollection(users)) }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ mapView }, Modifier.fillMaxSize())
        (error ?: placed)?.let { Text(it, Modifier.align(Alignment.TopCenter).padding(12.dp).glass(RoundedCornerShape(10.dp), hairlineBottom = false).padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall) }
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
                    .layer(Level.Overlay, RoundedCornerShape(14.dp))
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
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { placing = null },
                containerColor = palette.surface3,
                title = { Text("Set your position here?", style = MaterialTheme.typography.titleMedium) },
                confirmButton = {
                    androidx.compose.material3.TextButton({
                        placing = null
                        placeScope.launch { placed = try { "Position set: " + onPlace(pos.latitude, pos.longitude) } catch (e: Exception) { e.toString() } }
                    }) { Text("Set") }
                },
                dismissButton = { androidx.compose.material3.TextButton({ placing = null }) { Text("Cancel") } },
            )
        }
    }
}
