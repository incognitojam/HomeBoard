package com.evofactory.homeboard

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt

internal data class ForecastReading(
    val condition: String?,
    val temperature: Int?,
    val low: Int? = null,
    val precipitation: String? = null,
    val wind: String? = null,
    val hour: String? = null,
)

internal data class ForecastData(
    val place: String,
    val unit: String,
    val current: ForecastReading,
    val days: List<ForecastReading?>,
    val hours: List<ForecastReading>,
    val uv: Double?,
    val status: String,
    val observedAt: LocalDateTime? = null,
    val openMeteo: Boolean = observedAt != null,
    val zone: ZoneId? = null,
    val forecastDate: LocalDate? = observedAt?.toLocalDate(),
) {
    // Today has its own page. The five columns on the UK channel start tomorrow.
    val outlook = days.drop(1)
    val hasOutlook = outlook.any { it != null }

    fun forTime(now: ZonedDateTime): ForecastData {
        if (zone == null || forecastDate == null) return this
        val today = now.withZoneSameInstant(zone).toLocalDate()
        if (today == forecastDate) return this
        val shift = (today.toEpochDay() - forecastDate.toEpochDay()).toInt()
        return copy(days = List(days.size) { days.getOrNull(it + shift) }, uv = null, forecastDate = today)
    }

    companion object {
        fun from(connection: HaConnection, id: String, now: ZonedDateTime): ForecastData {
            val entity = connection.entities[id]
            val status = when (connection.status) {
                HaStatus.Connecting -> "Connecting…"
                HaStatus.TokenRejected -> "Log in again"
                HaStatus.Offline -> "Offline"
                HaStatus.Connected -> when {
                    !entity.available -> "Unavailable"
                    connection.session == null -> "Reconnecting…"
                    else -> ""
                }
            }
            val place = entity?.name ?: "Home Assistant"
            if (entity == null || !entity.available || connection.status == HaStatus.TokenRejected) {
                return ForecastData(place, "", ForecastReading(null, null), emptyList(), emptyList(), null, status)
            }
            val attributes = entity.attributes
            fun wind(json: JSONObject): String? {
                val speed = json.optDouble("wind_speed").takeIf { it.isFinite() } ?: return null
                val bearing = json.optDouble("wind_bearing")
                val direction = if (bearing.isFinite()) {
                    listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(bearing / 45).roundToInt().mod(8)]
                } else json.opt("wind_bearing") as? String
                val unit = attributes.opt("wind_speed_unit") as? String
                return listOfNotNull(direction, speed.roundToInt(), unit).joinToString(" ")
            }
            fun HaForecast.reading(hour: String? = null): ForecastReading {
                val rainUnit = attributes.opt("precipitation_unit") as? String
                val amount = rainChance?.let { "${it.roundToInt()}%" }
                    ?: rain?.let { if (rainUnit != null) "$it $rainUnit" else null }
                return ForecastReading(condition, temperature?.roundToInt(), lowTemperature?.roundToInt(),
                    amount, wind(json), hour)
            }
            val daily = mutableMapOf<LocalDate, ForecastReading>()
            for (forecast in connection.daily[id].orEmpty()) {
                val utc = forecast.time?.withZoneSameInstant(ZoneOffset.UTC)
                // Some providers use a date or midnight UTC as a calendar label.
                val date = when {
                    utc == null -> try {
                        LocalDate.parse(forecast.json.optString("datetime").substringBefore('T'))
                    } catch (_: DateTimeParseException) { continue }
                    utc.toLocalTime() == LocalTime.MIDNIGHT -> utc.toLocalDate()
                    else -> utc.withZoneSameInstant(now.zone).toLocalDate()
                }
                daily.putIfAbsent(date, forecast.reading())
            }
            val days = List(6) { daily[now.toLocalDate().plusDays(it.toLong())] }
            val hours = connection.hourly[id].orEmpty().mapNotNull { forecast ->
                val local = forecast.time?.withZoneSameInstant(now.zone) ?: try {
                    LocalDateTime.parse(forecast.json.optString("datetime")).atZone(now.zone)
                } catch (_: DateTimeParseException) { return@mapNotNull null }
                if (local.isAfter(now) && !local.isAfter(now.plusHours(6))) local to forecast else null
            }.sortedBy { it.first }.take(6).map { (local, forecast) -> forecast.reading(local.format(hourFormat)) }
            return ForecastData(
                place, entity.temperatureUnit ?: "°",
                ForecastReading(entity.state, entity.temperature?.roundToInt(), wind = wind(attributes)),
                days, hours, attributes.optDouble("uv_index").takeIf { it.isFinite() && it >= 0 }, status,
            )
        }

        private val hourFormat = DateTimeFormatter.ofPattern("HH:mm")
    }
}

private val HaEntity?.available get() = this != null && state != "unknown" && state != "unavailable" && state.isNotEmpty()

@Composable
internal fun ForecastSource(
    menu: ChannelMenu,
    loadForecasts: suspend () -> List<ForecastData>,
    connection: HaConnection,
    id: String?,
) {
    val context = LocalContext.current
    val city = menu.forecastCity.value
    val screen = menu.forecast
    val globe = screen?.globe
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(ZonedDateTime.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = ZonedDateTime.now()
                delay(60000L - System.currentTimeMillis() % 60000L)
            }
        }
    }
    var raw by remember { mutableStateOf(loadingForecasts) }
    val reports = remember(raw, now) { raw.map { it.forTime(now) } }
    val useAssistant = city == null && id != null
    if (!useAssistant || globe != null) {
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val retry = try {
                        raw = loadForecasts()
                        false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        raw = raw.map { it.copy(status = "Offline") }
                        true
                    }
                    delay(if (retry) 60_000 else 600_000)
                }
            }
        }
    }
    val data = if (useAssistant) {
        ForecastData.from(connection, id, now)
    } else reports[city ?: 0]
    SideEffect {
        menu.weather = data
        globe?.readings = reports
    }

    if (screen != null) {
        LaunchedEffect(screen, globe) {
            if (globe != null) {
                screen.earth = withContext(Dispatchers.Default) { GlobeTextures(context.resources) }
            } else {
                // Keep the textures through the closing transition only.
                delay(200)
                screen.earth = null
                screen.map = null
            }
        }
    }
}
