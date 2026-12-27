package com.evofactory.homeboard

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DashboardOverviewTest {
    @Test fun sharedCostDateRequiresBothReadingsToAgree() {
        assertEquals("Wednesday", sharedCostDay(listOf("£3.20 · Wed", "£0.75 · Wed")))
        assertEquals("9 Mar", sharedCostDay(listOf("£3.20 · 9 Mar", "£0.75 · 9 Mar")))
        assertNull(sharedCostDay(listOf("£3.20 · Wed", "£0.75 · Tue")))
        assertNull(sharedCostDay(listOf("£3.20 · Wed", "No data yet")))
        assertNull(sharedCostDay(listOf("—", "—")))
    }

    @Test fun artworkStaysWithItsActionWhenAnotherTileDisappears() {
        val config = JSONObject("""{"views":[{"sections":[{"cards":[
            {"type":"tile","entity":"sensor.status","visibility":[{"entity":"sensor.status","state":"on"}]},
            {"type":"tile","entity":"script.example","name":"Example","icon":"mdi:play","homeboard_image":"YWJj",
             "tap_action":{"action":"perform-action","perform_action":"script.example"}},
            {"type":"tile","entity":"script.other","homeboard_image":"${"x".repeat(131073)}"}
        ]},{"cards":[{"type":"tile","entity":"script.next"}]}]}]}""")
        val source = parseDashboard(config)!!
        for (state in listOf("on", "off")) {
            val cards = source.visible(mapOf("sensor.status" to state)).views.single().cards
            val card = cards.first()
            val index = card.ids.indexOf("script.example")
            assertEquals(mapOf(index to "YWJj"), card.images)
            assertEquals("example", card.taps[index]?.service)
            assertEquals("mdi:play", card.icons[index])
            assertEquals("Example", card.labels[index])
            assertTrue(cards.last().images.isEmpty())
        }
    }

    private fun config(): JSONObject {
        fun reading(role: String, index: Int, conditional: Boolean = false): String {
            val id = "sensor.${role}_$index"
            val rule = if (conditional) ""","visibility":[{"condition":"state","entity":"$id","state_not":["idle","unknown","unavailable"]}]""" else ""
            return """{"type":"tile","entity":"$id","homeboard_role":"$role","name":"Item $index","icon":"mdi:clock"$rule}"""
        }
        val actions = (1..4).joinToString { """{"type":"tile","entity":"script.demo_$it","tap_action":{"action":"perform-action","perform_action":"script.demo_$it"}}""" }
        val switches = (1..5).joinToString { """{"type":"tile","entity":"switch.demo_$it"}""" }
        return JSONObject("""{"views":[{"homeboard":{"layout":"combined"},"sections":[
            {"cards":[{"type":"weather-forecast","entity":"weather.example"}]},
            {"cards":[{"type":"heading","heading":"Actions"},$actions,${reading("notice", 1, true)},
              {"type":"heading","heading":"[Room]"},${reading("indoor", 1)},${reading("indoor", 2)}]},
            {"cards":[{"type":"heading","heading":"Devices"},$switches,
              {"type":"heading","heading":"[Info]"},${reading("summary", 1)}]},
            {"cards":[${reading("cost", 1)},${reading("cost", 2)},${(2..4).joinToString { reading("notice", it, true) }}]}
        ]}]}""")
    }

    @Test fun noticesChangeWithoutMovingControlsOrDroppingSubscriptions() {
        val source = parseDashboard(config())!!
        fun layout(vararg readings: String) = source.visible(readings.mapIndexed { i, state ->
            "sensor.notice_${i + 1}" to state
        }.toMap()).views.single().overview()!!
        val quiet = layout("idle", "unknown", "unavailable")
        assertTrue(quiet.notices.isEmpty())
        assertEquals(4, source.conditionIds.size)
        assertEquals(listOf("sensor.indoor_1", "sensor.indoor_2"), quiet.indoor.map { it.id })
        assertEquals("sensor.summary_1", quiet.summary.id)
        assertEquals(listOf("Item 1", "Item 2"), quiet.costs.map { it.name })
        val busy = layout("35 min", "idle", "Today 14:00–15:00")
        assertEquals(listOf("Item 1", "Item 3"), busy.notices.map { it.name })
        assertEquals("mdi:clock", busy.notices.first().icon)
        val full = layout("Finished", "Now", "Later", "Tomorrow")
        assertEquals(4, full.notices.size)
        assertEquals(quiet.actions.parts.first().key, full.actions.parts.first().key)
        assertEquals("demo_4", full.actions.taps[3]?.service)
        assertEquals(5, full.switches.buttons(full.switches.parts.first(), emptyMap()).size)
    }

    @Test fun overflowFallsBackEvenWhileTheExtraNoticeIsHidden() {
        val config = config()
        val cards = config.getJSONArray("views").getJSONObject(0).getJSONArray("sections").getJSONObject(3).getJSONArray("cards")
        cards.put(JSONObject(cards.getJSONObject(2).toString()))
        val board = parseDashboard(config)!!
        val source = board.views.single()
        assertNull(source.overview())
        assertNull(board.visible(emptyMap()).views.single().overview(source))
    }

    @Test fun incompleteOrUnmarkedViewsKeepTheStandardRenderer() {
        val config = config()
        val view = config.getJSONArray("views").getJSONObject(0)
        view.remove("homeboard")
        assertNull(parseDashboard(config)!!.views.single().overview())
        view.put("homeboard", JSONObject().put("layout", "combined"))
        view.getJSONArray("sections").getJSONObject(2).getJSONArray("cards").remove(1)
        assertEquals(4, parseDashboard(config)!!.views.single().overview()!!.switches.ids.count(::isHaToggle))
        view.getJSONArray("sections").getJSONObject(1).getJSONArray("cards").remove(1)
        assertNull(parseDashboard(config)!!.views.single().overview())
    }
}
