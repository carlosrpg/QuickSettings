package com.carlosrpg.cherry.quicksettings.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.BuildConfig
import com.carlosrpg.cherry.quicksettings.trip.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/** One map tile: zoom, column, row. */
data class TileKey(val z: Int, val x: Int, val y: Int)

/**
 * Web Mercator in "world pixels": at zoom z the world is 2^z tiles of [tile] pixels a side.
 * Pure maths, unit-tested.
 */
object Mercator {
    fun x(lon: Double, z: Int, tile: Double): Double = (lon + 180.0) / 360.0 * tile * 2.0.pow(z)

    fun y(lat: Double, z: Int, tile: Double): Double {
        val l = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(l) + 1.0 / kotlin.math.cos(l)) / PI) / 2.0 * tile * 2.0.pow(z)
    }

    /** The deepest zoom (at most [maxZoom]) at which the route fits inside width × height with [pad] around it. */
    fun fitZoom(path: List<GeoPoint>, width: Double, height: Double, pad: Double, tile: Double, maxZoom: Int = 17): Int {
        if (path.size < 2) return maxZoom - 2
        for (z in maxZoom downTo 1) {
            val xs = path.map { x(it.lon, z, tile) }
            val ys = path.map { y(it.lat, z, tile) }
            if (xs.max() - xs.min() <= width - 2 * pad && ys.max() - ys.min() <= height - 2 * pad) return z
        }
        return 1
    }
}

/**
 * Map tiles: OpenStreetMap's standard map, which needs no key, drawn dark ([DarkMap]) to suit the
 * drawer's night glass. (CARTO's dark basemap, used before, now answers every request without an API key
 * with a picture saying so.) Kept in memory for the session and on disk in the app's cache, as the tile
 * policy asks, so a trip opened again (or one in the same area) draws offline; with no tile at all the
 * route still draws on a plain background.
 */
object MapTiles {
    private const val TAG = "QsTiles"
    private const val DIR = "osm-tiles"
    private val memory = LruCache<TileKey, ImageBitmap>(96)
    private val fetching = Mutex()
    @Volatile private var cleaned = false

    suspend fun load(context: Context, key: TileKey): ImageBitmap? {
        memory.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            // The CARTO tiles cached before are "API key required" pictures: drop them once.
            if (!cleaned) { File(context.cacheDir, "tiles").deleteRecursively(); cleaned = true }
            val file = File(context.cacheDir, "$DIR/${key.z}_${key.x}_${key.y}.png")
            val bytes = if (file.exists()) file.readBytes() else fetch(key)?.also { b ->
                file.parentFile?.mkdirs()
                runCatching { file.writeBytes(b) }
            }
            bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()?.also { memory.put(key, it) }
        }
    }

    /** One download at a time, named by the app: a map is a dozen tiles, and the tile policy asks clients to go easy. */
    private suspend fun fetch(key: TileKey): ByteArray? = fetching.withLock {
        runCatching {
            val url = URL("https://tile.openstreetmap.org/${key.z}/${key.x}/${key.y}.png")
            (url.openConnection() as HttpURLConnection).run {
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "QuickSettings/${BuildConfig.VERSION_NAME} (Android Automotive)")
                try {
                    if (responseCode == 200) inputStream.use { it.readBytes() } else null
                } finally {
                    disconnect()
                }
            }
        }.onFailure { Log.d(TAG, "tile $key: ${it.message}") }.getOrNull()
    }
}

private val MapBackground = Color(0xFF1A1D24)

/**
 * OpenStreetMap's light map turned into the drawer's dark one: inverted to grey and squeezed into a dark range
 * with a cool tint. Land comes out near the card's background, roads a shade darker with lighter edges, labels
 * light; water ends up a muted grey, lighter than land (one linear filter can't keep it both blue and dark).
 */
private val DarkMap = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.299f * 0.68f, -0.587f * 0.68f, -0.114f * 0.68f, 0f, 0.68f * 255 + 16f,
            -0.299f * 0.70f, -0.587f * 0.70f, -0.114f * 0.70f, 0f, 0.70f * 255 + 18f,
            -0.299f * 0.76f, -0.587f * 0.76f, -0.114f * 0.76f, 0f, 0.76f * 255 + 24f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)
private const val TILE_DP = 256

/** The route on the map, fitted to the view: white start, red end; the line green on battery, amber on the engine, blue where not known. */
@Composable
fun TripMap(path: List<GeoPoint>, modifier: Modifier = Modifier, attribution: String) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    BoxWithConstraints(modifier.clip(RoundedCornerShape(18.dp)).background(MapBackground)) {
        val w = constraints.maxWidth.toDouble()
        val h = constraints.maxHeight.toDouble()
        val tile = TILE_DP * density.toDouble()
        val pad = 28 * density.toDouble()
        val z = remember(path, w, h) { Mercator.fitZoom(path, w, h, pad, tile) }
        val (originX, originY) = remember(path, z, w, h) {
            if (path.isEmpty()) 0.0 to 0.0 else {
                val xs = path.map { Mercator.x(it.lon, z, tile) }
                val ys = path.map { Mercator.y(it.lat, z, tile) }
                ((xs.min() + xs.max()) / 2 - w / 2) to ((ys.min() + ys.max()) / 2 - h / 2)
            }
        }
        val keys = remember(z, originX, originY, w, h) {
            if (path.isEmpty()) emptyList() else {
                val count = 1 shl z
                val x0 = floor(originX / tile).toInt()
                val x1 = floor((originX + w) / tile).toInt()
                val y0 = max(0, floor(originY / tile).toInt())
                val y1 = min(count - 1, floor((originY + h) / tile).toInt())
                (y0..y1).flatMap { y -> (x0..x1).map { x -> Triple(x, y, TileKey(z, Math.floorMod(x, count), y)) } }
            }
        }
        val images = remember(keys) { mutableStateMapOf<TileKey, ImageBitmap>() }
        LaunchedEffect(keys) {
            keys.forEach { (_, _, key) -> launch { MapTiles.load(context, key)?.let { images[key] = it } } }
        }
        Canvas(Modifier.fillMaxSize()) {
            val size = IntSize(tile.toInt() + 1, tile.toInt() + 1)
            keys.forEach { (x, y, key) ->
                images[key]?.let { img ->
                    drawImage(img, dstOffset = IntOffset((x * tile - originX).toInt(), (y * tile - originY).toInt()), dstSize = size, colorFilter = DarkMap)
                }
            }
            drawRoute(path.map { Offset((Mercator.x(it.lon, z, tile) - originX).toFloat(), (Mercator.y(it.lat, z, tile) - originY).toFloat()) }, path.map { it.engine }, 4.dp.toPx(), 7.dp.toPx())
        }
        Text(
            attribution, Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Qs.TextSoft, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 2,
        )
    }
}

/** The list row's small route, with no map behind it. */
@Composable
fun RouteThumb(path: List<GeoPoint>, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MapBackground)) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            if (path.isEmpty()) return@Canvas
            // Zoom 0 world pixels: only the shape matters, the scale is fitted below.
            val xs = path.map { Mercator.x(it.lon, 0, 1.0) }
            val ys = path.map { Mercator.y(it.lat, 0, 1.0) }
            val spanX = (xs.max() - xs.min()).coerceAtLeast(1e-9)
            val spanY = (ys.max() - ys.min()).coerceAtLeast(1e-9)
            val scale = min(size.width / spanX, size.height / spanY)
            val offX = (size.width - spanX * scale) / 2
            val offY = (size.height - spanY * scale) / 2
            val points = xs.indices.map { i -> Offset(((xs[i] - xs.min()) * scale + offX).toFloat(), ((ys[i] - ys.min()) * scale + offY).toFloat()) }
            drawRoute(points, path.map { it.engine }, 2.5.dp.toPx(), 4.dp.toPx())
        }
    }
}

/** The leg into each point takes that point's [engine] colour: one stroke per run of the same mode. */
private fun DrawScope.drawRoute(points: List<Offset>, engine: List<Boolean?>, width: Float, dot: Float) {
    if (points.isEmpty()) return
    val stroke = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    var from = 0
    for (i in 1..points.lastIndex) {
        if (i < points.lastIndex && engine[i + 1] == engine[i]) continue
        val line = Path().apply {
            moveTo(points[from].x, points[from].y)
            for (j in from + 1..i) lineTo(points[j].x, points[j].y)
        }
        drawPath(line, routeColor(engine[i]), style = stroke)
        from = i
    }
    drawCircle(Qs.Text, dot, points.first())
    drawCircle(Qs.EnergyCritical, dot, points.last())
}

fun routeColor(engine: Boolean?): Color = when (engine) {
    true -> Qs.Fuel
    false -> Qs.Energy
    null -> Qs.Route
}
