// Modified for HomeBoard One: adaptive outlook and a forecast-based rain summary.
package com.evofactory.homeboard

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

private const val HOURS_SHOWN = 6

internal fun forecastHours(hourly: List<HaForecast>, now: ZonedDateTime): List<HaForecast> {
    val start = now.truncatedTo(ChronoUnit.HOURS)
    val end = now.plusHours(HOURS_SHOWN.toLong())
    return hourly.filter { it.time != null && !it.time.isBefore(start) && !it.time.isAfter(end) }
        .sortedBy { it.time }.take(HOURS_SHOWN)
}

// Use local clock times so an overnight clock change doesn't shift tomorrow's outlook.
internal fun outlookPeriods(hourly: List<HaForecast>, now: ZonedDateTime): List<HaForecast> {
    val today = now.toLocalDate()
    val tomorrow = today.plusDays(1)
    val targets = listOf(8, 12, 15, 19, 23).map { today.atTime(it, 0) } +
        listOf(8, 12, 16, 20).map { tomorrow.atTime(it, 0) }
    val future = hourly.filter { it.time?.isAfter(now) == true }
    return targets.filter { it.isAfter(now.toLocalDateTime()) }.mapNotNull { target ->
        future.filter { it.time!!.toLocalDate() == target.toLocalDate() }
            .minByOrNull { kotlin.math.abs(it.time!!.hour - target.hour) }
            ?.takeIf { kotlin.math.abs(it.time!!.hour - target.hour) <= 1 }
    }.take(4)
}

private val RainConditions = setOf("rainy", "pouring", "lightning-rainy")
private val DryConditions = setOf("clear-night", "cloudy", "fog", "partlycloudy", "sunny", "windy", "windy-variant")

internal fun rainOutlook(
    hours: List<HaForecast>,
    now: ZonedDateTime,
    format: DateTimeFormatter,
    current: String? = null,
): String? {
    if (current in RainConditions) {
        val change = hours.firstOrNull { it.time?.isAfter(now) == true && it.condition !in RainConditions }
        return if (change?.condition in DryConditions) "Rain easing around ${change?.time?.format(format)}" else null
    }
    val next = hours.firstOrNull {
        it.time?.isAfter(now) == true && it.condition in RainConditions
    } ?: return null
    val label = when (next.condition) {
        "pouring" -> "Heavy rain"
        "lightning-rainy" -> "Thunderstorms"
        else -> "Rain"
    }
    val chance = next.rainPercent()?.let { " · $it%" }.orEmpty()
    return "$label around ${next.time?.format(format)}$chance"
}

private fun HaForecast.rainPercent() = rainChance?.takeIf { it in 0.5..100.0 }?.roundToInt()

internal fun dailyOutlook(today: HaForecast, unit: String): String {
    val range = listOfNotNull(today.temperature, today.lowTemperature).joinToString("/", transform = ::degrees)
    val rain = today.rainPercent()?.let { "$it% rain" }
        ?: today.rain?.takeIf { it >= 0.05 }?.let { "${(if (it < 9.95) "%.1f" else "%.0f").format(it)} $unit rain" }
    return listOfNotNull(range.ifEmpty { null }, rain).joinToString(" · ")
}

@Composable
fun WeatherReading(
    entity: HaEntity?,
    hourly: List<HaForecast>?,
    daily: List<HaForecast>?,
    rainEntity: HaEntity? = null,
    indoor: (@Composable () -> Unit)? = null,
) {
    val now by produceState(ZonedDateTime.now()) {
        while (true) {
            value = ZonedDateTime.now()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    val periods = if (indoor != null) outlookPeriods(hourly.orEmpty(), now) else emptyList()
    val tomorrow = now.toLocalDate().plusDays(1)
    val useTomorrow = indoor != null && now.hour >= 15
    val day = daily?.firstOrNull { useTomorrow && it.time?.toLocalDate() == tomorrow }
        ?: daily?.firstOrNull { it.time?.toLocalDate() == now.toLocalDate() }
    val hours = forecastHours(hourly.orEmpty(), now)
    val format = DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "ha")
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val rain = minuteRain(rainEntity, now.toInstant())
    val summary = rain?.summary ?: rainOutlook(hours, now, format, entity?.state) ?: day?.let {
        val detail = dailyOutlook(it, entity?.attributes?.optString("precipitation_unit").orEmpty().ifEmpty { "mm" })
        if (it.time?.toLocalDate() == tomorrow && detail.isNotBlank()) "Tomorrow $detail" else detail
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (indoor != null) 12.dp else 6.dp)) {
        val condition = weatherLabel(entity?.state) ?: entity?.name.orEmpty()
        val temperature = entity?.temperature?.let(::degrees) ?: "—"
        if (indoor == null) {
            Text("$temperature  $condition", style = HomeHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!summary.isNullOrBlank()) {
                Text(summary, style = HomeBody, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OverviewWeatherIcon(entity?.state, 48.dp)
                Text(temperature, style = HomeHeading.copy(fontSize = 42.sp, lineHeight = 48.sp), maxLines = 1)
                Column(Modifier.weight(1f)) {
                    Text(condition, style = HomeBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(summary.orEmpty(), style = OverviewDetail, color = dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (rain != null) {
            RainChart(rain)
        } else if (indoor != null && (periods.size >= 3 || hours.isNotEmpty())) {
            val outlook = if (periods.size >= 3) periods else hours.take(4)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                outlook.groupBy { it.time!!.toLocalDate() }.forEach { (date, entries) ->
                    Column(Modifier.weight(entries.size.toFloat()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (date == tomorrow) "Tomorrow" else "Today", style = HomeBody, color = OverviewAccent)
                        Row {
                            entries.forEach { forecast ->
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    val time = checkNotNull(forecast.time)
                                    Text(if (time.isAfter(now)) time.format(format) else "Now", style = HomeBody, color = dim)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        OverviewWeatherIcon(forecast.condition, 28.dp)
                                        Text(forecast.temperature?.let(::degrees) ?: "—", style = HomeBody, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (hours.isNotEmpty()) {
            val labels = hours.map { hour ->
                val time = checkNotNull(hour.time)
                if (time.isAfter(now)) time.format(format) else "Now"
            }
            val labelStyle = HomeBody
            val measurer = rememberTextMeasurer()
            val labelWidth = labels.maxOf { measurer.measure(it, labelStyle).size.width }
            val iconSize = 22.dp
            val slotWidth = with(LocalDensity.current) { maxOf(labelWidth, iconSize.roundToPx()) + 6.dp.roundToPx() }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val count = (constraints.maxWidth / slotWidth).coerceIn(1, hours.size)
                Row(Modifier.fillMaxWidth()) {
                    repeat(count) { index ->
                        Column(
                            Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Top,
                        ) {
                            MdiIcon(weatherIcon(hours[index].condition), size = iconSize)
                            Text(labels[index], style = labelStyle, maxLines = 1)
                        }
                    }
                }
            }
        }
        indoor?.invoke()
    }
}

internal class MinuteRain(val rates: List<Double>, val chances: List<Double>) {
    val summary: String
        get() {
            val first = rates.indexOfFirst { it > 0 }
            val end = rates.indexOfFirst { it == 0.0 }
            val timing = when {
                first > 0 -> "In $first min"
                end > 0 -> "Ends in $end min"
                else -> "Precipitation"
            }
            val peak = rates.indices.maxOf { if (rates[it] > 0) chances[it] else 0.0 }
            return "$timing · ${(peak * 100).roundToInt()}%"
        }
}

internal fun minuteRain(sensor: HaEntity?, now: Instant): MinuteRain? {
    if (sensor?.state != "wet") return null
    val data = sensor.attributes
    val start = runCatching { OffsetDateTime.parse(data.getString("start")).toInstant() }.getOrNull() ?: return null
    val elapsed = now.epochSecond / 60 - start.epochSecond / 60
    if (elapsed !in -1L..10L) return null
    val age = elapsed.toInt().coerceAtLeast(0)
    val intensity = data.optJSONArray("intensity") ?: return null
    val probability = data.optJSONArray("probability") ?: return null
    if (intensity.length() != 60 || probability.length() != 60) return null
    val chances = (age until 60).map { i ->
        probability.optDouble(i).takeIf { it in 0.0..1.0 } ?: return null
    }
    val rates = chances.mapIndexed { index, chance ->
        val rate = intensity.optDouble(index + age)
        if (!rate.isFinite() || rate < 0) return null
        if (chance >= 0.3) rate else 0.0
    }
    return if (rates.any { it > 0 }) MinuteRain(rates, chances) else null
}

@Composable
private fun RainChart(rain: MinuteRain) {
    val baseline = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val step = size.width / rain.rates.size
            val scale = maxOf(4.0, rain.rates.max())
            drawLine(baseline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            rain.rates.forEachIndexed { i, rate ->
                if (rate > 0) {
                    val x = step * (i + 0.5f)
                    val height = maxOf(3.dp.toPx(), (size.height * rate / scale).toFloat())
                    drawLine(RainBlue.copy(alpha = 0.4f + 0.6f * rain.chances[i].toFloat()),
                        Offset(x, size.height), Offset(x, size.height - height), step * 0.85f)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            repeat(5) { i ->
                Text(if (i == 0) "Now" else "+${(rain.rates.size * i / 4f).roundToInt()}m", style = OverviewDetail)
            }
        }
    }
}

private fun degrees(value: Double) = "${value.roundToInt()}°"

internal val SunYellow = Color(0xFFFFCE55)
private val RainBlue = Color(0xFF63BCFF)
private val CloudWhite = Color(0xFFF1F6FF)
private val cloud by lazy {
    PathParser().parsePathString("M13 38a11 11 0 0 1 0-22 15 15 0 0 1 29 4 9 9 0 0 1 1 18Z").toPath()
}

@Composable
internal fun OverviewWeatherIcon(condition: String?, iconSize: Dp) {
    when (condition) {
        "sunny" -> MdiIcon(weatherIcon(condition), size = iconSize, color = SunYellow)
        "rainy" -> MdiIcon("mdi:water", size = iconSize, color = RainBlue)
        "cloudy", "partlycloudy", "pouring" -> Canvas(Modifier.size(iconSize)) {
            val factor = size.width / 56f
            withTransform({ scale(factor, factor, Offset.Zero) }) {
                when (condition) {
                    "cloudy" -> withTransform({ translate(1f, 4f) }) { drawPath(cloud, Color(0xFFC3D2DF)) }
                    "partlycloudy" -> {
                        drawCircle(SunYellow, 14f, Offset(36f, 17f))
                        withTransform({ translate(0f, 18f); scale(.82f, .82f, Offset.Zero) }) {
                            drawPath(cloud, OverviewColors.surface, style = Stroke(4f))
                            drawPath(cloud, CloudWhite)
                        }
                    }
                    "pouring" -> {
                        withTransform({ translate(2f, -5f); scale(.94f, .94f, Offset.Zero) }) { drawPath(cloud, CloudWhite) }
                        for (x in 15..43 step 14) {
                            drawLine(RainBlue, Offset(x.toFloat(), 36f), Offset(x - 5f, 49f), 6f, StrokeCap.Round)
                        }
                    }
                }
            }
        }
        else -> MdiIcon(weatherIcon(condition), size = iconSize, color = CloudWhite)
    }
}
