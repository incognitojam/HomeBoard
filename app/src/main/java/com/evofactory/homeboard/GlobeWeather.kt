package com.evofactory.homeboard

import android.os.SystemClock.elapsedRealtime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt

private fun condition(code: Int, night: Boolean = false) = when (code) {
    0, 1 -> if (night) "clear-night" else "sunny"
    2 -> "partlycloudy"
    3 -> "cloudy"
    45, 48 -> "fog"
    51, 53, 55, 61, 63, 80, 81 -> "rainy"
    65, 82 -> "pouring"
    56, 57, 66, 67 -> "snowy-rainy"
    71, 73, 75, 77, 85, 86 -> "snowy"
    95, 96, 99 -> "lightning-rainy"
    else -> null
}

internal fun GlobeCity.report(json: JSONObject): ForecastData {
    val current = json.getJSONObject("current")
    val daily = json.optJSONObject("daily")
    val day = LocalDateTime.parse(current.getString("time"))
    val bearing = current.optDouble("wind_direction_10m")
    val speed = current.optDouble("wind_speed_10m")
    val wind = if (bearing.isFinite() && speed.isFinite()) {
        val direction = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(bearing / 45).roundToInt().mod(8)]
        "$direction  ${speed.roundToInt()} km/h"
    } else null
    val reading = ForecastReading(condition(current.getInt("weather_code"), current.optInt("is_day") == 0),
        current.getDouble("temperature_2m").roundToInt(), wind = wind)
    val days = List(6) { i ->
        if (daily == null || daily.optJSONArray("time")?.optString(i) != day.toLocalDate().plusDays(i.toLong()).toString()) {
            return@List null
        }
        val precipitation = daily.optJSONArray("precipitation_probability_max")?.optInt(i, -1)
        val high = daily.optJSONArray("temperature_2m_max")?.optDouble(i)?.takeIf { it.isFinite() } ?: return@List null
        ForecastReading(condition(daily.optJSONArray("weather_code")?.optInt(i, -1) ?: -1),
            high.roundToInt(), daily.optJSONArray("temperature_2m_min")?.optDouble(i)?.takeIf { it.isFinite() }?.roundToInt(),
            precipitation?.takeIf { it in 0..100 }?.let { "$it%" })
    }
    val uv = daily?.optJSONArray("uv_index_max")?.optDouble(0)?.takeIf { days.first() != null && it.isFinite() && it >= 0 }
    val zone = try {
        ZoneId.of(json.optString("timezone"))
    } catch (_: java.time.DateTimeException) {
        ZoneOffset.ofTotalSeconds(json.optInt("utc_offset_seconds", 0))
    }
    return ForecastData(name, "°C", reading, days, emptyList(), uv, "", day, zone = zone)
}

internal val loadingForecasts = globeCities.map {
    ForecastData(it.name, "°C", ForecastReading(null, null), emptyList(), emptyList(), null,
        "Loading…", openMeteo = true)
}

// Request the same public catalogue regardless of the viewer,
// selected city or Home Assistant settings. Reopening the map reuses the batch.
internal object GlobeWeather {
    private val mutex = Mutex()
    private var cache: List<ForecastData>? = null
    private var expires = 0L
    private var retryAfter = 0L

    suspend fun load(): List<ForecastData> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val now = elapsedRealtime()
            if (now < expires) return@withLock checkNotNull(cache)
            if (now < retryAfter) throw IOException("Weather unavailable")
            val result = try {
                fetch()
            } catch (failure: Exception) {
                ensureActive()
                retryAfter = elapsedRealtime() + 60000
                throw failure
            }
            expires = now + 3600000
            cache = result
            result
        }
    }

    private suspend fun fetch() = globeCities.chunked(80).flatMap { batch ->
        val url = "https://api.open-meteo.com/v1/forecast?latitude=" + batch.joinToString(",") { it.lat.toString() } +
            "&longitude=" + batch.joinToString(",") { it.lon.toString() } +
            "&current=weather_code,temperature_2m,wind_speed_10m,wind_direction_10m,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,uv_index_max" +
            "&forecast_days=6&timezone=auto"
        currentCoroutineContext().ensureActive()
        val data = suspendCancellableCoroutine<JSONArray> { continuation ->
            val call = httpClient.newCall(Request.Builder().url(url).build())
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(runCatching {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Weather unavailable")
                    JSONArray(response.body.string())
                }
            })
        }
        require(data.length() == batch.size)
        batch.mapIndexed { i, city ->
            try {
                val json = data.getJSONObject(i)
                require(json.optInt("location_id", 0) == i)
                city.report(json)
            } catch (e: Exception) {
                if (e !is org.json.JSONException && e !is DateTimeParseException && e !is IllegalArgumentException) throw e
                ForecastData(city.name, "°C", ForecastReading(null, null), emptyList(), emptyList(), null,
                    "Unavailable", openMeteo = true)
            }
        }
    }
}
