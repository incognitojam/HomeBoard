package com.evofactory.homeboard

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

class ArtScreensaverTest {
    private val now = ZonedDateTime.parse("2026-01-05T18:05:00Z")
    private val clock = DateTimeFormatter.ofPattern("HH:mm")

    @Test fun everyPictureHasATitleACreditAndACropInsideIt() {
        val art = parseArtworks(File("src/main/assets/screensaver_art.tsv").readText())
        assertTrue(art.size > 50)
        assertEquals(art.size, art.map { it.id }.toSet().size)
        for (picture in art) {
            assertTrue(picture.id, picture.title.isNotBlank() && picture.credit.isNotBlank())
            assertTrue(picture.id, picture.id.matches(Regex("""\d{4}\.\d+""")))
            val (left, top, width, height) = picture.crop
            assertTrue(picture.id, left >= 0 && top >= 0 && width > 0.5f && height > 0.4f && left + width <= 1 && top + height <= 1)
        }
    }

    @Test fun onlyTheCornerBehindTheTitleDecidesItsColour() {
        assertTrue(hasPaleCorner(2080, 1170) { x, y -> if (x < 700 && y < 160) 0.6f else 0f })
        assertFalse(hasPaleCorner(2080, 1170) { x, y -> if (x < 700 && y < 160) 0.1f else 1f })
        assertFalse(hasPaleCorner(640, 360) { x, y -> check(x < 640 && y < 360); 0f })
    }

    private fun weather(state: String) = HaEntity("weather.example", state, JSONObject().put("temperature", 10))
    private fun rain(vararg rates: Pair<Int, Double>): HaEntity {
        val list = rates.flatMap { (minutes, rate) -> List(minutes) { rate } }
        return HaEntity("sensor.rain", "wet", JSONObject().put("start", now.toOffsetDateTime().toString())
            .put("intensity", JSONArray(list)).put("probability", JSONArray(List(60) { 0.8 })))
    }
    private fun hour(ahead: Long, condition: String) = HaForecast(JSONObject()
        .put("datetime", now.withMinute(0).plusHours(ahead).toOffsetDateTime().toString()).put("condition", condition).put("precipitation_probability", 70))

    @Test fun theNearestRainIsNamedFirst() {
        val hourly = listOf(hour(1, "cloudy"), hour(2, "rainy"))
        assertEquals("Rain in 12 min", skyLine(weather("cloudy"), hourly, rain(12 to 0.0, 48 to 2.0), now, clock))
        assertEquals("Rain ends in 20 min", skyLine(weather("rainy"), hourly, rain(20 to 2.0, 40 to 0.0), now, clock))
        assertEquals("Rain ends in 33 min", skyLine(weather("rainy"), hourly, rain(20 to 2.0, 3 to 0.0, 10 to 2.0, 27 to 0.0), now, clock))
        assertEquals("Rain around 20:00", skyLine(weather("cloudy"), hourly, null, now, clock))
        assertEquals("Rain easing around 19:00", skyLine(weather("rainy"), hourly, rain(60 to 2.0), now, clock))
        assertEquals(weatherLabel("sunny"), skyLine(weather("sunny"), emptyList(), null, now, clock))
    }

    @Test fun heatingShowsOnlyWhileLitAndTheSummaryOnlyWhileTheDashboardShowsIt() {
        fun tile(id: String, role: String, rule: String = "") = """{"type":"tile","entity":"sensor.$id","name":"${id.replaceFirstChar(Char::uppercase)}","icon":"mdi:clock","homeboard_role":"$role"$rule}"""
        fun rule(id: String) = ""","visibility":[{"condition":"state","entity":"$id","state":"on"}]"""
        fun action(id: String) = """{"type":"tile","entity":"$id","name":"Warm-up","icon":"mdi:heating-coil","tap_action":{"action":"perform-action","perform_action":"script.go"}}"""
        val source = parseDashboard(JSONObject("""{"views":[{"homeboard":{"layout":"combined"},"sections":[
            {"cards":[{"type":"weather-forecast","entity":"weather.example"}]},
            {"cards":[${(1..4).joinToString { action("script.demo_$it") }}]},
            {"cards":[${tile("inside", "indoor")},${tile("target", "indoor")},${action("sensor.floor")}]},
            {"cards":[{"type":"tile","entity":"light.demo"}]},
            {"cards":[${tile("bins", "summary", rule("binary_sensor.due"))},${tile("power", "cost")},${tile("gas", "cost")},${tile("washer", "notice", rule("binary_sensor.washing"))}]}
        ]}]}"""))!!
        val connection = HaConnection()
        fun state(id: String, value: String, color: String? = null) {
            connection.entities[id] = HaEntity(id, value, JSONObject().apply { if (color != null) put("homeboard_icon_color", color) })
        }
        fun notices(due: String, washing: String) = screensaverNotices(
            source.visible(mapOf("binary_sensor.due" to due, "binary_sensor.washing" to washing)).views.single().overview()!!, connection,
        ).map { it.text }
        state("sensor.bins", "Paper · Tomorrow"); state("sensor.washer", "35 min")
        state("sensor.floor", "Off · 19°C", "")
        assertEquals(emptyList<String>(), notices("off", "off"))
        state("sensor.floor", "On until 18:30", "#FFAD77")
        assertEquals(listOf("Washer  35 min", "Warm-up  On until 18:30", "Paper · Tomorrow"), notices("on", "on"))
    }
}
