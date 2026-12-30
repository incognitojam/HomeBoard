package com.evofactory.homeboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Electricity or gas, with the past week's [days] and its symbol and columns in [color] */
internal class Fuel(val name: String, val icon: Int, val color: Color, val days: List<EnergyDay>)

/** A day of half-hourly costs in pounds. [cost] includes [standingCharge]; [halfHours] don't. [unitRate] is for a kWh. */
internal class EnergyDay(
    val date: LocalDate, val kwh: Double, val cost: Double, val unitRate: Double?, val standingCharge: Double,
    val halfHours: List<Double>, val baseLoad: BaseLoad?,
)

/** The average power in a day's quietest half hours, with what it costs over a whole day and in half an hour */
internal class BaseLoad(val watts: Double, val dayCost: Double, val halfHourCost: Double)

/** The past week, oldest first, from a sensor a dashboard view names in energy_entity or gas_entity */
internal fun energyDays(sensor: HaEntity?): List<EnergyDay> {
    val list = sensor?.attributes?.optJSONArray("homeboard_days") ?: return emptyList()
    return List(list.length()) { list.optJSONObject(it) }.filterNotNull().mapNotNull { day ->
        fun number(key: String) = day.optDouble(key).takeIf { it.isFinite() && it >= 0 }
        val rate = number("unit_rate")
        val watts = number("base_load_w")
        val baseCost = number("base_load_cost")
        EnergyDay(
            date = runCatching { LocalDate.parse(day.getString("date")) }.getOrNull() ?: return@mapNotNull null,
            kwh = number("kwh") ?: return@mapNotNull null,
            cost = number("cost") ?: return@mapNotNull null,
            unitRate = rate,
            standingCharge = number("standing_charge") ?: return@mapNotNull null,
            halfHours = halfHourCosts(day.optJSONArray("half_hours")) ?: return@mapNotNull null,
            baseLoad = if (rate == null || watts == null || baseCost == null) null else BaseLoad(watts, baseCost, watts / 2000 * rate),
        )
    }.distinctBy { it.date }.sortedBy { it.date }.takeLast(WEEK)
}

/** What the energy card opens: [board]'s electricity and gas, each only once it has days */
@Composable
internal fun rememberFuels(board: DashboardOverview?, connection: HaConnection): List<Fuel> = listOf(
    Fuel("Electricity", R.drawable.ic_energy_bolt, SunYellow, rememberEnergyDays(board?.energyEntity, connection)),
    Fuel("Gas", R.drawable.ic_gas_flame, GasBlue, rememberEnergyDays(board?.gasEntity, connection)),
).filter { it.days.isNotEmpty() }

/** The days of [entity], kept while Home Assistant restarts and the dashboard is read again: without any, the card would lose the selection */
@Composable
private fun rememberEnergyDays(entity: String?, connection: HaConnection): List<EnergyDay> {
    val sensor = entity?.let { connection.entities[it] }
    val days = remember(sensor) { energyDays(sensor) }
    var last by remember(connection, entity) { mutableStateOf(days) }
    SideEffect { if (days.isNotEmpty()) last = days }
    return days.ifEmpty { last }
}

/** Round prices for an axis, from nothing to the first at or above [peak] */
internal fun axisPrices(peak: Double): List<Double> {
    val step = listOf(0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0).firstOrNull { peak / it <= 5 } ?: ceil(peak / 5)
    return List(ceil(peak / step).toInt().coerceAtLeast(1) + 1) { it * step }
}

internal fun axisPrice(pounds: Double): String {
    val pence = (pounds * 100).roundToInt()
    return if (pence < 100) "${pence}p" else if (pence % 100 == 0) "£${pence / 100}" else pounds(pounds)
}

private fun pounds(amount: Double) = "£%.2f".format(Locale.UK, amount)

private const val WEEK = 7
private val BaseLoadAmber = Color(0xFFA87C2A)
private val LongDate = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
private val ShortDate = DateTimeFormatter.ofPattern("EEE d", Locale.UK)

/** One day of one of [fuels], the latest first. Left and Right change the day, Up and Down the fuel; Up from the first goes to the X. */
@Composable
internal fun EnergyDialog(fuels: List<Fuel>, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    // Null on the latest, which moves on when a new day arrives
    var date by remember { mutableStateOf<LocalDate?>(null) }
    var fuelName by remember { mutableStateOf(fuels.first().name) }
    val fuelIndex = fuels.indexOfFirst { it.name == fuelName }.coerceAtLeast(0)
    val fuel = fuels[fuelIndex]
    val days = fuel.days
    // The nearest when this fuel doesn't have the day
    val index = date?.let { chosen -> days.indices.minBy { abs(days[it].date.toEpochDay() - chosen.toEpochDay()) } } ?: days.lastIndex
    val day = days[index]
    val colors = MaterialTheme.colorScheme
    // One scale for the week, so a taller column always cost more
    val prices = remember(days) { axisPrices(days.maxOf { it.halfHours.max() }) }
    // What the dialog's frame and top row leave
    val height = (LocalConfiguration.current.screenHeightDp - 160).coerceAtLeast(240).dp
    TopDialog(title = fuels.singleOrNull()?.name ?: "Energy", onDismiss = onDismiss, fullWidth = true, contentFocus = { focus }) {
        Column(
            Modifier.fillMaxWidth().height(height).padding(horizontal = 12.dp, vertical = 8.dp)
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    val pressed = event.type == KeyEventType.KeyDown
                    when (event.key) {
                        Key.DirectionLeft, Key.DirectionRight -> {
                            val to = (if (event.key == Key.DirectionLeft) index - 1 else index + 1).coerceIn(days.indices)
                            if (pressed && to != index) date = days[to].date.takeIf { to != days.lastIndex }
                            true
                        }
                        // One step at a time: holding the key would run past a fuel, or on from the X
                        Key.DirectionUp, Key.DirectionDown -> if (event.nativeKeyEvent.repeatCount > 0) true else {
                            val to = fuels.getOrNull(if (event.key == Key.DirectionUp) fuelIndex - 1 else fuelIndex + 1)
                            if (pressed && to != null) {
                                date = date ?: day.date
                                fuelName = to.name
                            }
                            to != null
                        }
                        else -> false
                    }
                }
                .focusable(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                if (fuels.size > 1) FuelList(fuels, fuel)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(day.date.format(LongDate), Modifier.weight(1f), style = HomeHeading, color = colors.onSurface, maxLines = 1)
                        Text("${"%.1f".format(Locale.UK, day.kwh)} kWh", style = HomeBody, color = colors.onSurfaceVariant)
                        day.unitRate?.let { Text("${"%.1f".format(Locale.UK, it * 100)}p/kWh", style = HomeBody, color = colors.onSurfaceVariant) }
                        Text("Standing charge ${axisPrice(day.standingCharge)}", style = HomeBody, color = colors.onSurfaceVariant)
                        Text(pounds(day.cost), style = HomeHeading, color = colors.onSurface)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Cost per half hour", Modifier.weight(1f), style = OverviewDetail, color = colors.onSurfaceVariant)
                        day.baseLoad?.let {
                            Box(Modifier.size(12.dp).background(BaseLoadAmber, RoundedCornerShape(2.dp)))
                            Text("Base load  ${it.watts.roundToInt()} W · ${pounds(it.dayCost)} a day", style = OverviewDetail)
                        }
                    }
                }
            }
            EnergyChart(day, prices, fuel.color, Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                days.forEachIndexed { i, other ->
                    val container = if (i != index) Color.Transparent else if (focused) colors.onSurface else OverviewButton
                    val content = if (i == index && focused) colors.surface else colors.onSurface
                    Column(
                        Modifier.weight(1f).background(container, RoundedCornerShape(8.dp)).padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(other.date.format(ShortDate), style = OverviewDetail, color = content.copy(alpha = 0.75f), maxLines = 1)
                        Text(pounds(other.cost), style = HomeBody, color = content, maxLines = 1)
                    }
                }
                repeat(WEEK - days.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** One above the other, as Up and Down go between them */
@Composable
private fun FuelList(fuels: List<Fuel>, selected: Fuel) = Column(Modifier.width(IntrinsicSize.Max)) {
    fuels.forEach { fuel ->
        val on = fuel === selected
        Row(
            Modifier.fillMaxWidth().background(if (on) OverviewButton else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(fuel.icon), contentDescription = null, tint = fuel.color, modifier = Modifier.size(20.dp))
            Text(fuel.name, style = HomeBody, color = MaterialTheme.colorScheme.run { if (on) onSurface else onSurfaceVariant }, maxLines = 1)
        }
    }
}

@Composable
private fun EnergyChart(day: EnergyDay, prices: List<Double>, columns: Color, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val labels = remember(prices) { prices.map { measurer.measure(axisPrice(it), OverviewDetail) } }
    val gap = 8.dp
    val gutter = with(LocalDensity.current) { labels.maxOf { it.size.width }.toDp() } + gap
    val count = day.halfHours.size
    val hours = listOf(0 to 0) + (3..24 step 3).map { halfHours(it, count) to it }
    Column(modifier) {
        Canvas(Modifier.weight(1f).fillMaxWidth()) {
            // Half of the top label stands above its line
            val top = labels.last().size.height / 2f
            inset(gutter.toPx(), top, 0f, 0f) {
                val base = size.height - TickRoom.toPx()
                fun y(price: Double) = base * (1 - price / prices.last()).toFloat()
                prices.forEachIndexed { i, price ->
                    val label = labels[i]
                    drawText(label, color, Offset(-gap.toPx() - label.size.width, y(price) - label.size.height / 2f))
                    if (i > 0) drawLine(color, Offset(0f, y(price)), Offset(size.width, y(price)), 1.dp.toPx(), alpha = 0.2f)
                }
                val step = size.width / count
                day.halfHours.forEachIndexed { i, cost ->
                    val x = step * (i + 0.5f)
                    // Only as much of the column as there is
                    val baseLoad = minOf(cost, day.baseLoad?.halfHourCost ?: 0.0)
                    drawLine(BaseLoadAmber, Offset(x, base), Offset(x, y(baseLoad)), step * 0.8f)
                    drawLine(columns, Offset(x, y(baseLoad)), Offset(x, y(cost)), step * 0.8f)
                }
                drawAxis(color, count, 2) { tick -> hours.any { it.first == tick } }
            }
        }
        Box(Modifier.padding(start = gutter)) { AxisLabels(count, hours.map { (at, hour) -> at to "%02d".format(hour) }) }
    }
}
