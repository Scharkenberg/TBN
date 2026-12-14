package tbn.feature.map

import androidx.compose.foundation.background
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
import org.maplibre.android.style.expressions.Expression.color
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
import tbn.design.Avatar
import tbn.design.LocalPalette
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
fun MapScreen(memberMap: MemberMap) {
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
            map.cameraPosition = CameraPosition.Builder().target(LatLng(c.first, c.second)).zoom(11.0).build()
            map.setStyle(Style.Builder().fromUri(memberMap.styleUrl(dark))) { style ->
                val src = GeoJsonSource("users")
                style.addSource(src)
                style.addLayer(
                    CircleLayer("users", "users").withProperties(
                        circleRadius(7f),
                        circleSortKey(match(get("icon"), literal(0f), stop(literal("offline24Icon"), literal(1f)), stop(literal("onlineIcon"), literal(2f)), stop(literal("boostedIcon"), literal(3f)))),
                        circleColor(match(get("icon"), color(palette.offline.toArgb()),
                            stop(literal("onlineIcon"), color(palette.online.toArgb())),
                            stop(literal("offline24Icon"), color(palette.recent.toArgb())),
                            stop(literal("boostedIcon"), color(palette.accent.toArgb())))),
                        circleOpacity(match(get("icon"), literal(1f), stop(literal("offlineIcon"), literal(0f)))),
                        circleStrokeWidth(2f),
                        circleStrokeColor(match(get("icon"), color(palette.surface1.toArgb()), stop(literal("offlineIcon"), color(palette.offline.toArgb())))),
                    )
                )
                source = src
                vm.load(map.projection.visibleRegion.latLngBounds)
            }
            map.addOnCameraIdleListener { vm.load(map.projection.visibleRegion.latLngBounds) }
            map.addOnMapClickListener { p ->
                val f = map.queryRenderedFeatures(map.projection.toScreenLocation(p), "users").firstOrNull()
                vm.select(f?.getStringProperty("uid"))
                true
            }
        }
    }

    LaunchedEffect(source, users) { source?.setGeoJson(FeatureCollection(users)) }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ mapView }, Modifier.fillMaxSize())
        error?.let { Text(it, Modifier.align(Alignment.TopCenter).padding(16.dp), color = MaterialTheme.colorScheme.error) }
        selected?.let { m ->
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp)
                    .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
                    .padding(12.dp)
                    .clearAndSetSemantics { contentDescription = "${m.name}, ${m.age}, ${m.city}, ${m.presence.label()}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(m.avatar, m.presence, 64.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("${m.name} ${m.age}", style = MaterialTheme.typography.titleMedium)
                    Text(m.city, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(listOf(m.pumping, m.mobility).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
