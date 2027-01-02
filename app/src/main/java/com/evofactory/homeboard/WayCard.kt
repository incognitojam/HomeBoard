package com.evofactory.homeboard

import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.util.Date
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

internal class WayPoint(val latitude: Double, val longitude: Double)

/** Someone on the way here. [eta] and [seen] are in Unix seconds, and [ahead] is the line they have left to travel. */
internal class Traveller(
    val name: String, val text: String, val near: Boolean, val route: String?, val withCar: Boolean,
    val eta: Long?, val etaTo: String?, val seen: Long, val at: WayPoint, val ahead: List<WayPoint>,
)

/** Everyone in the travellers attribute of a sensor a dashboard view names in way_entity */
internal fun travellers(sensor: HaEntity?): List<Traveller> {
    val list = sensor?.takeIf { it.state != "unavailable" }?.attributes?.optJSONArray("travellers") ?: return emptyList()
    fun point(latitude: Double, longitude: Double) =
        WayPoint(latitude, longitude).takeIf { latitude.isFinite() && longitude.isFinite() }
    return List(list.length()) { list.optJSONObject(it) }.filterNotNull().mapNotNull { entry ->
        fun text(key: String) = (entry.opt(key) as? String)?.ifBlank { null }
        fun seconds(key: String) = entry.optDouble(key).takeIf { it.isFinite() }?.roundToLong()
        val ahead = entry.optJSONArray("route_ahead") ?: JSONArray()
        Traveller(
            name = text("name") ?: return@mapNotNull null,
            text = text("text") ?: return@mapNotNull null,
            near = text("stage") == "near",
            route = text("route"),
            withCar = (entry.optJSONArray("with")?.length() ?: 0) > 0,
            eta = seconds("eta"),
            etaTo = text("eta_to"),
            seen = seconds("seen") ?: return@mapNotNull null,
            at = point(entry.optDouble("latitude"), entry.optDouble("longitude")) ?: return@mapNotNull null,
            ahead = List(ahead.length()) { ahead.optJSONArray(it) }.filterNotNull().mapNotNull { point(it.optDouble(0), it.optDouble(1)) },
        )
    }
}

internal fun seenLately(all: List<Traveller>, now: Long) = all.filter { now - it.seen <= GONE_QUIET }

/** Who the card is about: the first to arrive, but [current] until someone is well ahead, as estimates move about */
internal fun leadTraveller(all: List<Traveller>, current: String?): Traveller {
    val first = all.minWith(compareBy(nullsLast<Long>()) { it: Traveller -> it.eta }.thenBy { it.name })
    val eta = first.eta ?: return all.find { it.name == current } ?: first
    return all.find { it.name == current && it.eta != null && it.eta - eta < CLEARLY_AHEAD } ?: first
}

internal fun minutesLeft(eta: Long, now: Long) = ((eta - now) / 60.0).roundToInt().coerceAtLeast(1)

/** The arrival time to show large, and what goes under it; [clock] writes a time of day */
internal fun arrival(traveller: Traveller, now: Long, clock: (Long) -> String): Pair<String, String>? {
    val eta = traveller.eta ?: return null
    val minutes = minutesLeft(eta, now)
    // An estimate that has passed would otherwise name a time before now
    val due = maxOf(eta, now + 60)
    return when {
        traveller.etaTo != null && traveller.etaTo != "home" -> "$minutes min" to "to ${traveller.etaTo}"
        traveller.near -> "$minutes min" to "around ${clock(due)}"
        else -> "~${clock((due / 300.0).roundToLong() * 300)}" to "about $minutes min"
    }
}

/** Null when there is nothing certain to add to the headline */
internal fun whereabouts(traveller: Traveller, now: Long): String? = when {
    isStale(traveller, now) -> "Last seen ${(now - traveller.seen) / 60} min ago"
    traveller.near -> "With the car".takeIf { traveller.withCar }
    else -> traveller.route?.takeIf(RoadNumber::matches)?.let { "On the $it" }
}

internal fun isStale(traveller: Traveller, now: Long) = now - traveller.seen >= STALE

/** A map a dashboard view holds in way_map: flat, in units of its own, with its shapes as SVG paths */
internal class WayMap private constructor(json: JSONObject) {
    class Label(val text: String, val at: Offset, val kind: String)

    val size = Size(json.getDouble("width").toFloat(), json.getDouble("height").toFloat())
    private val west = json.getDouble("lon0")
    private val north = json.getDouble("lat0")
    private val perLongitude = json.getDouble("x_per_degree_lon")
    private val perLatitude = json.getDouble("y_per_degree_lat")

    init {
        val sizes = listOf(size.width, size.height, perLongitude.toFloat(), perLatitude.toFloat())
        require(sizes.all { it > 0 && it.isFinite() } && west.isFinite() && north.isFinite())
    }

    val land = shape(json.getString("land"))
    val water = shape(json.getString("water"))
    val rail = shape(json.getString("rail"))
    /** Each class of road, the smallest first */
    val roads = json.getJSONObject("roads").let { roads -> RoadWidths.keys.filter(roads::has).associateWith { shape(roads.getString(it)) } }
    val home = json.getJSONArray("home").let(::offset)
    val station = json.optJSONArray("station")?.let(::offset)
    val labels = json.getJSONArray("labels").let { list ->
        List(list.length()) { list.getJSONObject(it) }.map {
            Label(it.getString("text"), offset(it.getDouble("x"), it.getDouble("y")), it.optString("kind"))
        }
    }
    val attribution: String = json.getString("attribution")

    fun place(point: WayPoint) = Offset(((point.longitude - west) * perLongitude).toFloat(), ((north - point.latitude) * perLatitude).toFloat())

    private fun offset(pair: JSONArray) = offset(pair.getDouble(0), pair.getDouble(1))
    private fun offset(x: Double, y: Double) = Offset(x.toFloat(), y.toFloat()).also { require(it.x.isFinite() && it.y.isFinite()) }
    private fun shape(path: String): List<PathNode> = PathParser().parsePathString(path).toNodes()

    companion object {
        /** Null for a map that's missing, broken or of another version */
        fun of(json: JSONObject?): WayMap? =
            if (json == null || json.opt("version") != 1) null else runCatching { WayMap(json) }.getOrNull()
    }
}

/** What a view [width] by [height] pixels shows of a map: its [centre], at [scale] pixels to a unit */
internal class WayFrame(val centre: Offset, val scale: Float)

/** Fits [points] with [margin] pixels around them, without going in too close or past the edges of a map of [size] for no reason */
internal fun wayFrame(points: List<Offset>, size: Size, width: Float, height: Float, margin: Float): WayFrame {
    val box = Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
    val scale = minOf(
        (width - margin * 2).coerceAtLeast(1f) / box.width.coerceAtLeast(1f),
        (height - margin * 2).coerceAtLeast(1f) / box.height.coerceAtLeast(1f),
        width / CLOSEST,
    )
    fun centre(from: Float, to: Float, end: Float, shown: Float): Float {
        val low = minOf(0f, from - margin / scale) + shown / 2
        val high = maxOf(end, to + margin / scale) - shown / 2
        return if (low > high) (low + high) / 2 else ((from + to) / 2).coerceIn(low, high)
    }
    return WayFrame(Offset(centre(box.left, box.right, size.width, width / scale), centre(box.top, box.bottom, size.height, height / scale)), scale)
}

/** The time in Unix seconds, kept up to date while any of [all] is on the way */
@Composable
internal fun rememberNow(all: List<Traveller>): Long {
    fun time() = System.currentTimeMillis() / 1000
    val now = remember(all) { mutableLongStateOf(time()) }
    LaunchedEffect(now) {
        while (seenLately(all, now.longValue).isNotEmpty()) {
            delay(5_000)
            now.longValue = time()
        }
    }
    return now.longValue
}

/** Where everyone in [all] is on [map], with who it is and when they arrive. Only to look at: the remote passes it by. */
@Composable
internal fun WayCard(map: WayMap, all: List<Traveller>, now: Long, modifier: Modifier) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var current by remember { mutableStateOf<String?>(null) }
    val lead = leadTraveller(all, current)
    SideEffect { current = lead.name }
    val others = (all - lead).sortedWith(compareBy(nullsLast<Long>()) { it.eta })
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant)) {
        Map(map, all, lead, Modifier.weight(1f).fillMaxWidth())
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            val format = DateFormat.getTimeFormat(context)
            val time = arrival(lead, now) { format.format(Date(it * 1000)) }
            Text(lead.text, style = HomeBody.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (time != null) Text(time.first, style = HomeHeading, color = if (isStale(lead, now)) colors.onSurfaceVariant else colors.onSurface, maxLines = 1)
                Column { listOfNotNull(time?.second, whereabouts(lead, now)).forEach { Detail(it) } }
            }
            if (others.isNotEmpty()) Detail(others.joinToString(" · ") { other -> other.name + other.eta?.let { ", about ${minutesLeft(it, now)} min" }.orEmpty() })
        }
    }
}

@Composable
private fun Detail(text: String) =
    Text(text, style = OverviewDetail, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun Map(map: WayMap, all: List<Traveller>, lead: Traveller, modifier: Modifier) = BoxWithConstraints(modifier) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val shapes = remember(map) { Shapes(map) }
    val labels = remember(map, measurer) {
        val small = OverviewDetail.copy(fontSize = 12.sp, lineHeight = 14.sp)
        map.labels.map { it to measurer.measure(it.text, when (it.kind) { "place" -> OverviewDetail; "road" -> small.copy(fontWeight = FontWeight.Bold); else -> small }) }
    }
    val credit = remember(map, measurer) { measurer.measure(map.attribution, OverviewDetail.copy(fontSize = 10.sp, lineHeight = 12.sp)) }
    val byTrain = all.any { it.route == TRAIN }
    val points = all.flatMap { one -> (one.ahead + one.at).map(map::place) } + map.home + listOfNotNull(map.station.takeIf { byTrain })
    val frame = wayFrame(points, map.size, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), with(LocalDensity.current) { 24.dp.toPx() })
    // Read only while drawing, so a move redraws the map and nothing else
    val x = animateFloatAsState(frame.centre.x, tween(GLIDE))
    val y = animateFloatAsState(frame.centre.y, tween(GLIDE))
    // Map units to a pixel, not pixels to a unit: along with the centre, that keeps the markers' margin all the way
    val unit = animateFloatAsState(1 / frame.scale, tween(GLIDE))
    val markers = all.sortedBy { it === lead }.map { one ->
        key(one.name) {
            val initial = remember(measurer) { measurer.measure(one.name.take(1).uppercase(), HomeBody.copy(fontWeight = FontWeight.Bold)) }
            Marker(animateOffsetAsState(map.place(one.at), tween(GLIDE)), one.ahead.drop(1).map(map::place), one.route, initial, one === lead)
        }
    }
    Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))) {
        val zoom = 1 / unit.value
        val corner = Offset(x.value - size.width / 2 / zoom, y.value - size.height / 2 / zoom)
        fun onScreen(at: Offset) = (at - corner) * zoom
        drawRect(SeaColor)
        withTransform({
            scale(zoom, zoom, Offset.Zero)
            translate(-corner.x, -corner.y)
        }) {
            drawPath(shapes.land, LandColor)
            drawPath(shapes.water, SeaColor)
            for ((road, path) in shapes.roads) drawPath(path, if (road == "motorway") MotorwayColor else OverviewButtonFocused, style = line(RoadWidths.getValue(road), zoom))
            val dash = 5.dp.toPx() / zoom
            drawPath(shapes.rail, colors.onSurfaceVariant, 0.5f, Stroke(1.5.dp.toPx() / zoom, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))))
            for (marker in markers) if (marker.ahead.isNotEmpty()) {
                val route = Path().apply {
                    moveTo(marker.at.value.x, marker.at.value.y)
                    marker.ahead.forEach { lineTo(it.x, it.y) }
                }
                drawPath(route, OverviewAccent, style = line(4f, zoom))
            }
        }
        val radius = 13.dp.toPx()
        val station = map.station.takeIf { byTrain }?.let(::onScreen)
        val taken = (markers.map { it.at.value } + map.home).mapTo(mutableListOf()) { Rect(onScreen(it), radius) }
        if (station != null) taken += Rect(station, 8.dp.toPx())
        taken += Rect(Offset(size.width - credit.size.width, size.height - credit.size.height), size.run { Offset(width, height) })
        val way = mutableListOf<Pair<String?, Rect>>()
        for (marker in markers) (listOf(marker.at.value) + marker.ahead).map(::onScreen).zipWithNext { from, to ->
            val steps = ((to - from).getDistance() / 6.dp.toPx()).toInt() + 1
            for (step in 0..steps) way += marker.route to Rect(from + (to - from) * (step / steps.toFloat()), 4.dp.toPx())
        }
        val named = mutableSetOf<String>()
        for ((label, text) in labels) {
            if (label.text in named) continue
            // A road's number is a sign on the road, over the way ahead only for someone on that road
            val road = label.kind == "road"
            val edge = if (road) Offset(4.dp.toPx(), 1.dp.toPx()) else Offset.Zero
            val room = Size(text.size.width + edge.x * 2, text.size.height + edge.y * 2)
            val middle = onScreen(label.at) - Offset(room.width / 2, room.height / 2)
            val box = when (label.kind) { "place" -> PlaceSpots; "road" -> RoadSpots; else -> JunctionSpots }.map { Rect(middle + Offset(it.x * room.width, it.y * room.height), room) }
                .find { it.left >= 0 && it.top >= 0 && it.right <= size.width && it.bottom <= size.height && taken.none(it::overlaps) && way.none { (route, spot) -> route != label.text && it.overlaps(spot) } } ?: continue
            taken += box
            named += label.text
            if (road) {
                drawRoundRect(RoadSignColor, box.topLeft, box.size, CornerRadius(3.dp.toPx()))
                drawText(text, Color.White, box.topLeft + edge)
                continue
            }
            drawText(text, LandColor, box.topLeft, drawStyle = Stroke(4.dp.toPx(), join = StrokeJoin.Round))
            drawText(text, colors.onSurfaceVariant, box.topLeft, drawStyle = Fill)
        }
        if (station != null) {
            drawCircle(colors.surface, 6.dp.toPx(), station)
            drawCircle(OverviewAccent, 6.dp.toPx(), station, style = Stroke(3.dp.toPx()))
        }
        drawHouse(onScreen(map.home), radius, SunYellow, colors.surface)
        for (marker in markers) {
            val at = onScreen(marker.at.value)
            drawCircle(colors.surface, radius + 2.dp.toPx(), at)
            drawCircle(if (marker.lead) OverviewAccent else colors.onSurfaceVariant, radius, at)
            drawText(marker.initial, colors.surface, at - Offset(marker.initial.size.width / 2f, marker.initial.size.height / 2f))
        }
        drawText(credit, colors.onSurfaceVariant, Offset(size.width - credit.size.width - 4.dp.toPx(), size.height - credit.size.height - 2.dp.toPx()), 0.8f)
    }
}

private class Marker(val at: State<Offset>, val ahead: List<Offset>, val route: String?, val initial: TextLayoutResult, val lead: Boolean)

private class Shapes(map: WayMap) {
    val land = map.land.toPath()
    val water = map.water.toPath()
    val rail = map.rail.toPath()
    val roads = map.roads.mapValues { it.value.toPath() }
}

/** A line [width] dp wide on screen, however far the map is zoomed */
private fun DrawScope.line(width: Float, zoom: Float) = Stroke(width.dp.toPx() / zoom, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.drawHouse(at: Offset, radius: Float, color: Color, edge: Color) {
    val house = Path().apply {
        moveTo(at.x, at.y - radius * 0.85f)
        lineTo(at.x + radius * 0.9f, at.y)
        lineTo(at.x + radius * 0.6f, at.y)
        lineTo(at.x + radius * 0.6f, at.y + radius * 0.75f)
        lineTo(at.x - radius * 0.6f, at.y + radius * 0.75f)
        lineTo(at.x - radius * 0.6f, at.y)
        lineTo(at.x - radius * 0.9f, at.y)
        close()
    }
    drawPath(house, edge, style = Stroke(4.dp.toPx(), join = StrokeJoin.Round))
    drawPath(house, color)
}

private val SeaColor = Color(0xFF17405E)
private val LandColor = Color(0xFF1B2C3E)
private val MotorwayColor = Color(0xFF6C8CAB)
private val RoadSignColor = Color(0xFF1F64B4)
private val RoadWidths = mapOf("secondary" to 1f, "primary" to 1.5f, "trunk" to 2f, "motorway" to 3f)
private val RoadNumber = Regex("[AM]\\d+")
private const val TRAIN = "train"

// Where a name may go, in its own widths and heights from its place, the best first. With room in none, it's left out.
// A junction is on its road, so its name is never right on it.
private val JunctionSpots = listOf(Offset(0f, -1f), Offset(0f, 1f))
private val RoadSpots = listOf(Offset.Zero)
private val PlaceSpots = listOf(Offset.Zero) + JunctionSpots + listOf(Offset(0.8f, 0f), Offset(-0.8f, 0f))

// In seconds
private const val GONE_QUIET = 15 * 60L
private const val STALE = 3 * 60L
private const val CLEARLY_AHEAD = 2 * 60L

private const val GLIDE = 1000

/** The fewest units of a map to show across */
private const val CLOSEST = 190f
