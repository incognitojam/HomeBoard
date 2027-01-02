package com.evofactory.homeboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal val OverviewColors = AppColorScheme.copy(
    surface = Color(0xFF132234), surfaceVariant = Color(0xFF223346),
    onSurface = Color(0xFFF3F6FC), onSurfaceVariant = Color(0xFFB6C6D5),
)
internal val OverviewAccent = Color(0xFF9FCEFF)
internal val OverviewButton = Color(0xFF314459)
internal val OverviewButtonFocused = Color(0xFF435E79)
internal val OverviewDetail = HomeBody.copy(fontSize = 14.sp, lineHeight = 18.sp)

/** The colour a sensor asks for in homeboard_icon_color, or [neutral] when it asks for none */
internal fun readingIconColor(entity: HaEntity?, neutral: Color = OverviewColors.onSurface): Color {
    if (entity == null || entity.state in setOf("unknown", "unavailable", "")) return neutral
    val color = entity.attributes.optString("homeboard_icon_color")
    return if (color.length == 7 && color.startsWith('#')) haColor(color) ?: neutral else neutral
}

internal class Reading(val id: String, val name: String?, val icon: String?) {
    fun value(connection: HaConnection) = connection.entities[id]?.reading ?: "—"
    /** What the sensor asks to be called for now in homeboard_title, such as a room with its temperature */
    fun title(connection: HaConnection) = (connection.entities[id]?.attributes?.opt("homeboard_title") as? String)?.ifBlank { null }
    fun symbol(connection: HaConnection) = icon ?: connection.entities[id]?.icon.orEmpty()
    fun color(connection: HaConnection, neutral: Color = OverviewColors.onSurface) = readingIconColor(connection.entities[id], neutral)
}

/** A sensor tile among the indoor readings whose OK runs an action, such as a timed warm-up */
internal class HeatingButton(val reading: Reading, val tap: HaTap, val tapKey: String)

/** Between the heating button, the energy card and the tiles below them: focus search on its own would go to the lights */
internal class OverviewFocus {
    val button = FocusRequester()
    val energy = FocusRequester()
    val tiles = FocusRequester()
    /** While a map has the energy card's place */
    var energyHidden by mutableStateOf(false)
}

internal class DashboardOverview(
    val weather: String,
    val rainEntity: String?,
    val energyEntity: String?,
    val gasEntity: String?,
    val wayEntity: String?,
    val wayMap: JSONObject?,
    val liveChannels: List<LiveChannel>,
    val indoor: List<Reading>,
    val heating: HeatingButton?,
    val summary: Reading?,
    val costs: List<Reading>,
    val notices: List<Reading>,
    val actions: SensorCard,
    val switches: SensorCard,
)

// Keep dashboard order and choose the least crowded split, wherever the longest alert is.
internal fun noticeRows(widths: List<Int>, available: Int, gap: Int): List<IntRange> {
    if (widths.isEmpty()) return emptyList()
    val total = widths.sum() + gap * widths.lastIndex
    if (widths.size == 1 || total <= available) return listOf(widths.indices)
    val ends = widths.runningFold(-gap) { sum, width -> sum + gap + width }
    val split = (1..widths.lastIndex).minBy { maxOf(ends[it], total - ends[it] - gap) }
    if (widths.size > 2 && (ends[split] > available || total - ends[split] - gap > available)) {
        // A long notice between two groups may need a line of its own.
        val left = ends.indexOfLast { it <= available }.coerceIn(1, widths.size - 2)
        val right = ends.indexOfFirst { total - it - gap <= available }.coerceIn(left + 1, widths.lastIndex)
        return listOf(0 until left, left until right, right..widths.lastIndex)
    }
    return listOf(0 until split, split..widths.lastIndex)
}

// Only replace the standard renderer when every visible item fits the requested layout.
internal fun DashboardView.overview(): DashboardOverview? {
    if (!combined) return null
    val groups = mutableMapOf<String, MutableList<Reading>>()
    val weather = mutableListOf<String>()
    val actions = mutableListOf<SensorCard>()
    val switches = mutableListOf<SensorCard>()
    val heating = mutableListOf<HeatingButton>()
    for (card in cards) {
        for ((i, id) in card.ids.withIndex()) {
            val role = card.roles[i]
            when {
                role != null -> {
                    if (role !in setOf("indoor", "summary", "cost", "notice") || !id.startsWith("sensor.") || i in card.taps) return null
                    groups.getOrPut(role) { mutableListOf() }.add(Reading(id, card.labels[i], card.icons[i]))
                }
                isHaWeather(id) -> weather.add(id)
                isHaAction(id) -> actions.add(card)
                isHaToggle(id) && i !in card.taps -> switches.add(card)
                id.startsWith("sensor.") && "indoor" in card.roles.values -> {
                    val tap = card.taps[i] ?: return null
                    heating.add(HeatingButton(Reading(id, card.labels[i], card.icons[i]), tap, "${card.key}:$i"))
                }
                else -> return null
            }
        }
    }
    // Controls precede any passive rows in each section, preserving original tap indices.
    val grid = actions.distinct().singleOrNull() ?: return null
    val list = switches.distinct().singleOrNull() ?: return null
    if (grid === list || actions.size !in 4..5 || !grid.ids.take(actions.size).all(::isHaAction)) return null
    if (switches.size !in 1..5 || !list.ids.take(switches.size).all(::isHaToggle)) return null
    if (groups["indoor"]?.size != 2 || groups["cost"]?.size != 2 || heating.size > 1 || groups["summary"].orEmpty().size > 1) return null
    return DashboardOverview(
        weather.singleOrNull() ?: return null, rainEntity, energyEntity, gasEntity, wayEntity, wayMap, liveChannels, groups.getValue("indoor"), heating.singleOrNull(),
        groups["summary"]?.single(), groups.getValue("cost"),
        groups["notice"].orEmpty(), grid, list,
    )
}

// The display sensors append a reporting date. Suppliers can update at different times.
internal fun sharedCostDay(values: List<String>): String? {
    val date = values.map { it.substringAfterLast(" · ", "") }.distinct().singleOrNull()?.ifBlank { null } ?: return null
    val day = DayOfWeek.values().find { it.getDisplayName(TextStyle.SHORT, Locale.UK) == date }
    return day?.getDisplayName(TextStyle.FULL, Locale.UK) ?: date
}

@Composable
internal fun Overview(
    board: DashboardOverview, connection: HaConnection, up: FocusRequester,
    entry: FocusRequester, overviewFocus: OverviewFocus, modifier: Modifier,
) {
    // The energy card opens once there are days to show
    val fuels = rememberFuels(board, connection)
    var energyOpen by remember { mutableStateOf(false) }
    if (energyOpen && fuels.isNotEmpty()) EnergyDialog(fuels) { energyOpen = false }
    val heatingButton = overviewFocus.button.takeIf { board.heating != null }
    // The dashboard is read again for every change of a condition, but its map stays the same object
    val map = remember(board.wayMap) { WayMap.of(board.wayMap) }
    val waySensor = board.wayEntity?.takeIf { map != null && connection.status == HaStatus.Connected }?.let { connection.entities[it] }
    val known = remember(waySensor) { travellers(waySensor) }
    val now = rememberNow(known)
    val travellers = seenLately(known, now)
    val wayWanted = map != null && travellers.isNotEmpty() && !energyOpen
    var energyFocused by remember { mutableStateOf(false) }
    LaunchedEffect(wayWanted) {
        // Before the card goes, or the selection would go with it
        if (wayWanted && energyFocused) overviewFocus.tiles.requestFocus()
        overviewFocus.energyHidden = wayWanted
    }
    val wayShown = wayWanted && overviewFocus.energyHidden
    val energyOpens = fuels.isNotEmpty() && !wayShown
    Column(modifier) {
        val panel = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(42f).fillMaxHeight().then(panel).padding(horizontal = 14.dp), verticalArrangement = Arrangement.Center) {
                val id = board.weather
                WeatherReading(connection.entities[id], connection.hourly[id], connection.daily[id], board.rainEntity?.let { connection.entities[it] }) {
                    if (board.heating != null) {
                        HeatingRow(board.indoor, board.heating, connection, Modifier.focusRequester(overviewFocus.button).focusProperties {
                            this.up = up
                            down = overviewFocus.tiles
                            left = FocusRequester.Cancel
                            right = if (energyOpens) overviewFocus.energy else entry
                        })
                    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MdiIcon(board.indoor.first().symbol(connection), size = 24.dp, color = board.indoor.last().color(connection))
                        Text(board.indoor.joinToString(" · ") { it.value(connection) }, style = HomeBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (map != null && wayShown) WayCard(map, travellers, now, Modifier.weight(30f).fillMaxHeight())
            else Column(Modifier.weight(25f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val size = Modifier.weight(3f).fillMaxWidth()
                if (fuels.isEmpty()) EnergyCard(board.costs, connection, size.then(panel))
                else Surface(
                    onClick = { energyOpen = true },
                    modifier = size.onFocusChanged { energyFocused = it.isFocused }.focusRequester(overviewFocus.energy).focusProperties {
                        this.up = up
                        down = overviewFocus.tiles
                        left = heatingButton ?: FocusRequester.Cancel
                        right = entry
                    },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    colors = MaterialTheme.colorScheme.run {
                        ClickableSurfaceDefaults.colors(surfaceVariant, onSurface, surfaceVariant, onSurface, surfaceVariant, onSurface)
                    },
                    border = ClickableSurfaceDefaults.border(focusedBorder = HomeFocusBorder, pressedBorder = HomeFocusBorder),
                ) { EnergyCard(board.costs, connection, Modifier.fillMaxSize()) }
                // Energy takes the whole column while the dashboard hides the summary
                if (board.summary != null) CollectionCard(board.summary, connection, Modifier.weight(2f).fillMaxWidth().then(panel))
            }
            Box(Modifier.weight(if (wayShown) 26f else 31f)) { OverviewLights(board.switches, connection, up, entry, if (energyOpens) overviewFocus.energy else heatingButton) }
        }
        // The tiles' room above is part of the gap this is in the middle of
        Box(Modifier.fillMaxWidth().heightIn(min = 40.dp, max = 60.dp).offset(y = TileGrowRoom / 2), contentAlignment = Alignment.Center) {
            val status = haStatusMessage(connection)
            if (status != null) {
                Text(status, style = HomeBody)
            } else if (board.notices.isNotEmpty()) {
                NoticeStrip(board.notices, connection)
            }
        }
    }
}

@Composable
private fun HeatingRow(indoor: List<Reading>, heating: HeatingButton, connection: HaConnection, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val reading = heating.reading
    val ready = connection.looksReady && connection.runningAction == null
    val content = colors.onSurface.copy(alpha = if (ready) 1f else 0.5f)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // The thermometer takes the thermostat's colour, and its title if it has one
        IconLines(
            indoor.first().symbol(connection), indoor.last().color(connection),
            indoor.last().title(connection) ?: indoor.first().value(connection), indoor.last().value(connection), Modifier.weight(1f),
        )
        Surface(
            onClick = { connection.runTap(heating.tapKey, heating.tap, scope, context) },
            modifier = modifier,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = OverviewButton, contentColor = content,
                focusedContainerColor = OverviewButtonFocused, focusedContentColor = colors.onSurface,
                pressedContainerColor = OverviewButtonFocused, pressedContentColor = colors.onSurface,
            ),
            border = ClickableSurfaceDefaults.border(focusedBorder = HomeFocusBorder, pressedBorder = HomeFocusBorder),
        ) {
            IconLines(
                reading.symbol(connection), reading.color(connection),
                reading.title(connection) ?: reading.name ?: connection.entities[reading.id]?.name.orEmpty(),
                if (connection.runningAction == heating.tapKey) "Running…" else reading.value(connection),
                Modifier.width(HeatingButtonWidth).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

// Steady while its text changes, and wide enough for "Offline · will turn off"
private val HeatingButtonWidth = 176.dp

@Composable
private fun IconLines(symbol: String, color: Color, first: String, second: String, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MdiIcon(symbol, size = 24.dp, color = color.copy(alpha = LocalContentColor.current.alpha))
        Column {
            Text(first, style = HomeBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(second, style = OverviewDetail, color = LocalContentColor.current.copy(alpha = LocalContentColor.current.alpha * 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun NoticeStrip(notices: List<Reading>, connection: HaConnection) {
    val measurer = rememberTextMeasurer()
    val labels = notices.map { notice ->
        val name = notice.name ?: connection.entities[notice.id]?.name.orEmpty()
        "$name  ${notice.value(connection)}"
    }
    val icon = 20.dp
    val space = 8.dp
    val gap = 24.dp
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val widths = labels.map {
            measurer.measure(it, HomeBody, maxLines = 1).size.width + with(density) { icon.roundToPx() + space.roundToPx() }
        }
        val rows = noticeRows(widths, constraints.maxWidth, with(density) { gap.roundToPx() })
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { i ->
                        Row(
                            Modifier.weight(widths[i].toFloat(), fill = false),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(space),
                        ) {
                            MdiIcon(notices[i].symbol(connection), size = icon, color = notices[i].color(connection, OverviewAccent))
                            Text(labels[i], style = HomeBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

internal val GasBlue = Color(0xFF82D5FF)

private fun energyIcon(symbol: String): Pair<Int?, Color> = when (symbol.substringAfter(':')) {
    "flash" -> R.drawable.ic_energy_bolt to SunYellow
    "fire", "gas-burner", "meter-gas" -> R.drawable.ic_gas_flame to GasBlue
    else -> null to Color(0xFFFFAD77)
}

@Composable
private fun EnergyIcon(symbol: String, drawable: Int?, tint: Color) {
    if (drawable == null) return MdiIcon(symbol, size = 26.dp, color = tint)
    Icon(
        painterResource(drawable), contentDescription = null, tint = tint,
        modifier = Modifier.size(32.dp).background(tint.copy(alpha = 0.15f), CircleShape).padding(5.dp),
    )
}

@Composable
private fun EnergyCard(costs: List<Reading>, connection: HaConnection, modifier: Modifier) {
    val values = costs.map { it.value(connection) }
    val day = sharedCostDay(values)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.padding(horizontal = 12.dp).padding(top = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Energy", style = HomeHeading)
            if (day != null) Text(day, style = OverviewDetail, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // The heading stays level with the other cards' when this one is tall
        BoxWithConstraints(Modifier.weight(1f)) {
            val charts = costs.map { cost -> if (maxHeight >= 150.dp) dayCosts(connection.entities[cost.id]) else null }
            // One scale, so a taller bar always cost more, even with nothing to show on it
            val peak = charts.filterNotNull().maxOfOrNull { it.max() }?.coerceAtLeast(0.01)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
                costs.forEachIndexed { index, cost ->
                    val (icon, tint) = energyIcon(cost.symbol(connection))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            EnergyIcon(cost.symbol(connection), icon, tint)
                            val label = cost.name ?: connection.entities[cost.id]?.name.orEmpty()
                            val date = values[index].substringAfterLast(" · ", "")
                            Column(Modifier.weight(1f)) {
                                Text(label, style = HomeBody, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (day == null && date.isNotBlank()) Text(date, style = OverviewDetail, color = dim, maxLines = 1)
                            }
                            Text(values[index].substringBeforeLast(" · "), style = HomeHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        charts[index]?.let { DayChart(it, checkNotNull(peak), tint) }
                    }
                }
                charts.firstNotNullOfOrNull { it }?.let { day ->
                    AxisLabels(day.size, listOf(0 to "00") + listOf(6, 12, 18, 24).map { halfHours(it, day.size) to "%02d".format(it) })
                }
            }
        }
    }
}

/** A day's cost by half hour, from midnight, when the sensor lists it in homeboard_half_hours */
internal fun dayCosts(entity: HaEntity?) = halfHourCosts(entity?.attributes?.optJSONArray("homeboard_half_hours"))

internal fun halfHourCosts(list: JSONArray?): List<Double>? {
    if (list == null) return null
    // Two more or fewer when the clocks change
    if (list.length() !in setOf(46, 48, 50)) return null
    return List(list.length()) { i -> list.optDouble(i).takeIf { it.isFinite() && it >= 0 } ?: return null }
}

/** Half hours from midnight to [hour], counted back from the end of the day because the clocks change before 03:00 */
internal fun halfHours(hour: Int, count: Int) = count - (24 - hour) * 2

@Composable
private fun DayChart(costs: List<Double>, peak: Double, color: Color) {
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val mark = scaleMark(peak)
    Canvas(Modifier.fillMaxWidth().height(30.dp + TickRoom)) {
        val base = size.height - TickRoom.toPx()
        val step = size.width / costs.size
        if (mark != null) {
            val y = base * (1 - mark / peak).toFloat()
            drawLine(axis, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), alpha = 0.3f)
            val text = measurer.measure(axisPrice(mark), OverviewDetail.copy(fontSize = 12.sp, lineHeight = 14.sp))
            // At whichever end the columns leave room for it, the night first
            val columns = (text.size.width / step).toInt() + 1
            val x = when {
                costs.take(columns).max() <= mark -> 0f
                costs.takeLast(columns).max() <= mark -> size.width - text.size.width
                else -> null
            }
            if (x != null) drawText(text, axis, Offset(x, y - text.size.height))
        }
        costs.forEachIndexed { i, cost ->
            val x = step * (i + 0.5f)
            drawLine(color, Offset(x, base), Offset(x, base * (1 - cost / peak).toFloat()), step * 0.75f)
        }
        // A tick each hour, so two columns between ticks
        val long = listOf(0) + listOf(6, 12, 18, 24).map { halfHours(it, costs.size) }
        drawAxis(axis, costs.size, 2) { it in long }
    }
}

/** The largest round amount that leaves the top half of a chart reaching [peak] for its label */
internal fun scaleMark(peak: Double) = listOf(5.0, 2.0, 1.0, 0.5, 0.2, 0.1, 0.05, 0.02, 0.01).firstOrNull { it <= peak / 2 }

internal val TickRoom = 6.dp

/** A line [TickRoom] above the bottom, with a tick below it at every [every]th of [count] columns */
internal fun DrawScope.drawAxis(color: Color, count: Int, every: Int, long: (Int) -> Boolean) {
    val line = 1.dp.toPx()
    val base = size.height - TickRoom.toPx()
    drawLine(color, Offset(0f, base), Offset(size.width, base), line, alpha = 0.5f)
    for (i in 0..count step every) {
        val x = (size.width * i / count).coerceIn(line / 2, size.width - line / 2)
        drawLine(color, Offset(x, base), Offset(x, base + (if (long(i)) TickRoom else TickRoom / 2).toPx()), line, alpha = 0.5f)
    }
}

/** Labels centred under their ticks, except at either end, where they stay inside the chart */
@Composable
internal fun AxisLabels(count: Int, labels: List<Pair<Int, String>>) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val width = 48.dp
    for ((at, text) in labels) Text(
        text, Modifier.offset(x = (maxWidth * at / count - width / 2).coerceIn(0.dp, maxWidth - width)).width(width),
        style = OverviewDetail, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        textAlign = when (at) { 0 -> TextAlign.Start; count -> TextAlign.End; else -> TextAlign.Center },
    )
}

@Composable
private fun CollectionCard(summary: Reading, connection: HaConnection, modifier: Modifier) {
    val value = summary.value(connection)
    val parts = value.split(" · ", ", ", limit = 2)
    Row(modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MdiIcon(summary.symbol(connection), size = 24.dp, color = summary.color(connection))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (parts.size == 2) Text(parts.first(), style = HomeHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(parts.last(), style = HomeBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
