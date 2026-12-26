package com.evofactory.homeboard

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardReadingTest {
    @Test fun currencyUsesMinorUnitsAndLeavesOtherReadingsAlone() {
        fun reading(value: String, unit: String) =
            HaEntity("sensor.example", value, JSONObject().put("unit_of_measurement", unit)).reading
        assertEquals("£3.50", reading("3.5", "GBP"))
        assertEquals("-£1.25", reading("-1.25", "GBP"))
        assertEquals("—", reading("unavailable", "GBP"))
        assertEquals("400 PPM", reading("400", "PPM"))
        assertEquals("7 kWh", reading("7", "kWh"))
    }

    @Test fun conditionalCardKeepsSubscriptionsAndStableNeighbourKeys() {
        val board = parseDashboard(JSONObject("""
            {"views":[{"cards":[
              {"type":"conditional","conditions":[{"condition":"state","entity":"binary_sensor.busy","state":"on"}],
               "card":{"type":"entity","entity":"sensor.duration"}},
              {"type":"entity","entity":"sensor.total"}
            ]}]}
        """))!!
        assertEquals(setOf("binary_sensor.busy", "sensor.duration", "sensor.total"), board.entityIds.toSet())
        val hidden = board.visible(emptyMap()).views.single().cards.single()
        assertEquals(listOf("sensor.total"), hidden.ids)
        val shown = board.visible(mapOf("binary_sensor.busy" to "on")).views.single().cards
        assertEquals(listOf("sensor.duration"), shown.first().ids)
        assertEquals(hidden.key, shown.last().key)
        assertEquals(hidden.ids, board.visible(mapOf("binary_sensor.busy" to "off")).views.single().cards.single().ids)
    }

    @Test fun visibilityInsideSectionRequiresEveryCondition() {
        val board = parseDashboard(JSONObject("""
            {"views":[{"sections":[{"cards":[
              {"type":"tile","entity":"sensor.example","visibility":[
                {"condition":"state","entity":"sensor.mode","state":["active","busy",1],"attribute":null,"state_not":null},
                {"condition":"state","entity":"sensor.example","state_not":["unknown","unavailable"]}
              ]}
            ]}]}]}
        """))!!
        fun count(mode: String, value: String) =
            board.visible(mapOf("sensor.mode" to mode, "sensor.example" to value)).cardCount
        assertEquals(0, count("idle", "12"))
        assertEquals(0, count("busy", "unavailable"))
        assertEquals(1, count("active", "12"))
        assertEquals(1, count("1", "12"))
    }

    @Test fun tileFollowsSeparateModeWithoutReplacingTheActionAboveIt() {
        val board = parseDashboard(JSONObject("""
            {"views":[{"sections":[{"cards":[
              {"type":"button","entity":"script.example"},
              {"type":"tile","entity":"sensor.duration","icon":"mdi:timer","visibility":[
                {"condition":"state","entity":"sensor.mode","state":"run"}
              ]}
            ]}]}]}
        """))!!
        assertEquals(setOf("script.example", "sensor.duration", "sensor.mode"), board.entityIds.toSet())
        fun card(mode: String) = board.visible(mapOf("sensor.mode" to mode)).views.single().cards.single()
        assertEquals(listOf("script.example", "sensor.duration"), card("run").ids)
        for (mode in listOf("inactive", "pause", "unavailable", "unknown")) {
            assertEquals(listOf("script.example"), card(mode).ids)
        }
        val running = card("run")
        val heading = CardTitle("Example", "hass:timer")
        assertEquals(null, running.readingIcon(1, 1..1, heading, "mdi:clock"))
        assertEquals("mdi:timer", running.readingIcon(1, 0..1, heading, "mdi:clock"))
        assertEquals("mdi:timer", running.readingIcon(1, 1..1, null, "mdi:clock"))
    }

    @Test fun splitHeadingsKeepTheirOwnControlsInOneColumn() {
        val board = parseDashboard(JSONObject("""
            {"views":[{"sections":[{"cards":[
              {"type":"heading","heading":"Controls"},
              {"type":"tile","entity":"switch.example"},
              {"type":"heading","heading":"[Readings]"},
              {"type":"tile","entity":"sensor.example"},
              {"type":"heading","heading":"[Actions]"},
              {"type":"button","entity":"script.example"},
              {"type":"button","entity":"script.second"}
            ]}]}]}
        """))!!
        val card = board.views.single().cards.single()
        assertEquals(listOf("Controls", "Readings", "Actions"), card.parts.map { it.heading?.text })
        assertEquals(3, card.parts.map { it.key }.distinct().size)
        assertEquals(listOf(listOf(0), emptyList(), listOf(2, 3)), card.parts.map { card.buttons(it, emptyMap()) })
    }
}
