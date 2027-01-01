package tbn.feature.map

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import tbn.core.MapStatus
import tbn.core.MapUser
import tbn.design.*

// The members as MapLibre draws them: clusters with their number, faces in a ring of the status, dots without a picture. iOS draws the same (Map.swift).

/** A face with its ring, in dp. */
internal const val FACE = 32
/** Members that touch gather in a cluster down to here; those still together are on one spot, and a tap lists them. */
internal const val CLUSTER_ZOOM = 17

/** A feature names its avatar image only when the style holds it. rank: who lies on top where two meet. */
internal fun features(users: List<MapUser>, held: Set<String>) = FeatureCollection.fromFeatures(users.map {
    Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)).apply {
        addStringProperty("uid", it.uid)
        addNumberProperty("status", it.status.ordinal)
        addNumberProperty("rank", when (it.status) {
            MapStatus.Self -> 4
            MapStatus.Boosted -> 3
            MapStatus.Online -> 2
            MapStatus.Today -> 1
            MapStatus.Offline -> 0
        })
        imageId(it).let { id -> if (id in held) addStringProperty("img", id) }
    }
})

/** The style image of a member's avatar: uid and status, as the status ring is part of the picture. */
internal fun imageId(u: MapUser) = u.uid + "|" + u.status

internal fun Palette.ring(s: MapStatus) = when (s) {
    MapStatus.Online -> online
    MapStatus.Today -> recent
    MapStatus.Self, MapStatus.Boosted -> accent
    MapStatus.Offline -> offline
}.toArgb()

internal fun ringed(src: Bitmap, px: Int, ring: Int): Bitmap {
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = ring
    c.drawCircle(px / 2f, px / 2f, px / 2f, paint)
    val inner = px / 2f - px * 2.5f / FACE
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

/** Before a cluster's number in the name of its image. */
internal const val CLUSTER = "cluster-"

/** A cluster of [n], made when the map first asks for that number. A picture, not text: that would wait for the style's font, and all members with it. */
internal fun Palette.cluster(n: Int, density: Float): Bitmap {
    val px = (density * when { n < 20 -> 28; n < 100 -> 34; n < 500 -> 40; else -> 46 }).toInt()
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val mid = px / 2f
    // The accent, like every highlight in the app; a ring of the background lifts it off the tiles.
    paint.color = background.toArgb()
    c.drawCircle(mid, mid, mid, paint)
    paint.color = accent.toArgb()
    c.drawCircle(mid, mid, mid - 2 * density, paint)
    paint.color = onAccent.toArgb()
    paint.typeface = Typeface.DEFAULT_BOLD
    paint.textSize = 13 * density
    paint.textAlign = Paint.Align.CENTER
    c.drawText(countLabel(n.toLong()), mid, mid - (paint.ascent() + paint.descent()) / 2, paint)
    return out
}

internal const val USERS = "users"
/** The user, and the favorites when the setting is on: never in a cluster, above everyone. */
internal const val FRONT = "front"

internal fun addLayers(style: Style, palette: Palette) {
    style.addSource(GeoJsonSource(USERS, GeoJsonOptions().withCluster(true).withClusterRadius(40).withClusterMaxZoom(CLUSTER_ZOOM)))
    style.addSource(GeoJsonSource(FRONT))
    style.addLayer(
        SymbolLayer("clusters", USERS).withFilter(has("point_count")).withProperties(
            iconImage(concat(literal(CLUSTER), toString(get("point_count")))),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
        )
    )
    for (source in listOf(USERS, FRONT)) {
        // Under every face too: what is on screen is found by it.
        style.addLayer(
            CircleLayer("$source-dots", source).withFilter(not(has("point_count"))).withProperties(
                circleRadius(4.5f),
                circleSortKey(get("rank")),
                circleColor(match(get("status"), color(palette.ring(MapStatus.Offline)), *MapStatus.entries.map { stop(literal(it.ordinal), color(palette.ring(it))) }.toTypedArray())),
                circleStrokeWidth(1.5f),
                circleStrokeColor(palette.background.toArgb()),
            )
        )
        style.addLayer(
            SymbolLayer("$source-faces", source).withFilter(has("img")).withProperties(
                iconImage(get("img")),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
                symbolSortKey(get("rank")),
            )
        )
    }
}
