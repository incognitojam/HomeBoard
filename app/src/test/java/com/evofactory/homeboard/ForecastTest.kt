package com.evofactory.homeboard

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForecastTest {
    private val now = ZonedDateTime.of(2026, 1, 15, 22, 35, 0, 0, java.time.ZoneId.systemDefault())
    private val format = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

    private fun hour(offset: Long, condition: String, chance: Int? = null) = HaForecast(
        JSONObject().put("datetime", now.plusHours(offset).withMinute(0).toOffsetDateTime().toString())
            .put("condition", condition).put("precipitation_probability", chance),
    )

    @Test fun showsFirstUpcomingWetHourAcrossMidnight() {
        val hours = forecastHours(listOf(hour(3, "pouring"), hour(1, "cloudy", 10), hour(2, "rainy", 65)), now)
        assertEquals("Rain around 00:00 · 65%", rainOutlook(hours, now, format))
        assertEquals("Heavy rain around 1AM", rainOutlook(hours, now.plusHours(2), DateTimeFormatter.ofPattern("ha", Locale.US)))
    }

    @Test fun ignoresStaleUnknownAndOutOfWindowHours() {
        val hours = forecastHours(listOf(hour(-1, "rainy"), HaForecast(JSONObject()), hour(0, "rainy"),
            hour(1, "snowy"), hour(2, "cloudy", 15), hour(7, "rainy")), now)
        assertEquals(3, hours.size)
        assertNull(rainOutlook(hours, now, format))
        assertNull(rainOutlook(emptyList(), now, format))
    }

    @Test fun includesSixthSlotWhenProviderStartsNextHour() {
        val entries = (1L..5L).map { hour(it, "cloudy") } + hour(6, "rainy", 0)
        val hours = forecastHours(entries, now)
        assertEquals(6, hours.size)
        assertEquals("Rain around 04:00", rainOutlook(hours, now, format))
    }

    @Test fun dryDaysKeepTemperaturesWithoutZeroRainLabels() {
        val day = JSONObject().put("temperature", 14).put("templow", 6).put("precipitation", 0)
        assertEquals("14° / 6°", dailyOutlook(HaForecast(day), "mm"))
        day.put("precipitation_probability", 0)
        assertEquals("14° / 6°", dailyOutlook(HaForecast(day), "mm"))
        day.put("precipitation_probability", 35)
        assertEquals("14° / 6° · 35% rain", dailyOutlook(HaForecast(day), "mm"))
    }

    @Test fun ongoingRainUsesFirstDryHourRatherThanAnnouncingMoreRain() {
        val wet = listOf(hour(1, "rainy"), hour(2, "pouring"))
        assertNull(rainOutlook(wet, now, format, "rainy"))
        assertNull(rainOutlook(wet + hour(3, "snowy"), now, format, "rainy"))
        assertEquals("Rain easing around 01:00", rainOutlook(wet + hour(3, "cloudy"), now, format, "rainy"))
    }
}
