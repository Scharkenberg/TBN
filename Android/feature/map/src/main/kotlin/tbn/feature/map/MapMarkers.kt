package tbn.feature.map

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import kotlin.math.floor
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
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
import tbn.core.MapStatus
import tbn.core.MapUser
import tbn.design.*

// The members as MapLibre draws them: features, ringed avatars, layers.

/** Avatars from this zoom on; dots and clusters before. */
internal const val PHOTO_ZOOM = 11.0

/**
 * A feature names its avatar image only when the style holds it. rank decides who keeps the space where avatars
 * collide: [first] (favorites, when the setting is on) and the boosted, then online, active today, the rest.
 */
internal fun features(users: List<MapUser>, held: Set<String>, first: Set<String>) = FeatureCollection.fromFeatures(users.map {
    Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)).apply {
        addStringProperty("uid", it.uid)
        addNumberProperty("status", it.status.ordinal)
        addNumberProperty("rank", when {
            it.uid in first || it.status == MapStatus.Boosted -> -1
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
internal class Cells(private val users: List<MapUser>) {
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
internal fun imageId(u: MapUser) = u.uid + "|" + u.status

internal fun ringed(src: Bitmap, px: Int, ring: Int): Bitmap {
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

/** The own marker's source: never clustered, drawn above everyone, never hidden by another avatar. */
internal const val SELF = "self"

internal fun addLayers(style: Style, palette: Palette, onReady: (GeoJsonSource) -> Unit) {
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
                    stop(literal(MapStatus.Boosted.ordinal), color(palette.accent.toArgb())),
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
