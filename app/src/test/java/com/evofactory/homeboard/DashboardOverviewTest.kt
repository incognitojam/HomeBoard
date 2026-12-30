package com.evofactory.homeboard

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DashboardOverviewTest {
    @Test fun iconColourFollowsTheSensorEvenWhenTheLabelIsUnchanged() {
        fun color(value: String, state: String = "Next") = readingIconColor(
            HaEntity("sensor.example", state, JSONObject().put("homeboard_icon_color", value))
        )
        assertEquals(haColor("#55cc88"), color("#55CC88"))
        assertEquals(haColor("#eeaa44"), color("#eeaa44"))
        assertEquals(OverviewColors.onSurface, readingIconColor(null))
        assertEquals(OverviewAccent, readingIconColor(null, OverviewAccent))
        for (invalid in listOf("", "#xxxxxx", "#1234", "#ffffffff")) {
            assertEquals(OverviewColors.onSurface, color(invalid))
        }
        for (state in listOf("unavailable", "unknown", "")) {
            assertEquals(OverviewColors.onSurface, color("#55CC88", state))
        }
    }

    @Test fun aSensorCanChangeItsTitleWithItsReading() {
        val connection = HaConnection()
        val reading = Reading("sensor.example", "Tile name", null)
        fun title(attributes: String): String? {
            connection.entities["sensor.example"] = HaEntity("sensor.example", "Off", JSONObject(attributes))
            return reading.title(connection)
        }
        assertNull(reading.title(connection))
        assertEquals("Room 19°C", title("""{"homeboard_title":"Room 19°C"}"""))
        for (none in listOf("{}", """{"homeboard_title":null}""", """{"homeboard_title":" "}""", """{"homeboard_title":19}""")) assertNull(title(none))
    }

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

    private fun config(actionCount: Int = 4): JSONObject {
        fun reading(role: String, index: Int, conditional: Boolean = false): String {
            val id = "sensor.${role}_$index"
            val rule = if (conditional) ""","visibility":[{"condition":"state","entity":"$id","state_not":["idle","unknown","unavailable"]}]""" else ""
            return """{"type":"tile","entity":"$id","homeboard_role":"$role","name":"Item $index","icon":"mdi:clock"$rule}"""
        }
        val actions = (1..actionCount).joinToString { """{"type":"tile","entity":"script.demo_$it","tap_action":{"action":"perform-action","perform_action":"script.demo_$it"}}""" }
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

    @Test fun fiveActionsKeepTheOverviewAndSubscribeToTheOptionalForecast() {
        val config = config(5)
        config.getJSONArray("views").getJSONObject(0).getJSONObject("homeboard").put("rain_entity", "sensor.forecast").put("energy_entity", "sensor.week").put("gas_entity", "sensor.gas_week")
        val board = parseDashboard(config)!!
        assertTrue(board.entityIds.containsAll(listOf("sensor.forecast", "sensor.week", "sensor.gas_week")))
        val layout = board.visible(emptyMap()).views.single().overview()!!
        assertEquals("sensor.forecast", layout.rainEntity)
        assertEquals("sensor.week", layout.energyEntity)
        assertEquals("sensor.gas_week", layout.gasEntity)
        assertEquals("demo_5", layout.actions.taps[4]?.service)
        assertNull(parseDashboard(config(6))!!.views.single().overview())
    }

    @Test fun theNextStartOpensOnTheSavedLayoutAndReadings() {
        val config = config(5)
        val before = HaConnection()
        before.setDashboard("tv", parseDashboard(config))
        fun put(id: String, state: String, attributes: String = "{}", area: String? = null) {
            before.entities[id] = HaEntity(id, state, JSONObject(attributes), area?.let { "Named" }, area)
        }
        put("sensor.cost_1", "3.20", """{"homeboard_half_hours":[0.1,0.25],"friendly_name":"Cost"}""")
        put("sensor.notice_2", "On", area = "Room")
        put("sensor.notice_3", "idle")
        val hour = JSONObject("""{"datetime":"2030-01-02T15:00:00+00:00","condition":"rainy","temperature":4.5}""")
        before.hourly["weather.example"] = listOf(HaForecast(hour))

        val text = savedDashboards(mapOf("tv" to config), before.entities, before.hourly, before.daily).toString()
        val next = HaConnection()
        assertNull(next.overview(HaDisplay("tv")))
        next.restore(JSONObject(text))

        val layout = next.overview(HaDisplay("tv"))!!
        assertEquals(before.overview(HaDisplay("tv"))!!.channelKeys(), layout.channelKeys())
        assertEquals(listOf("sensor.notice_2"), layout.notices.map { it.id })
        assertEquals("Room", next.entities["sensor.notice_2"]?.area)
        assertEquals("Named", next.entities["sensor.notice_2"]?.entityName)
        assertNull(next.entities["sensor.notice_3"]?.entityName)
        assertEquals(0.25, next.entities["sensor.cost_1"]!!.attributes.getJSONArray("homeboard_half_hours").getDouble(1), 0.0)
        assertEquals(before.hourly.getValue("weather.example").single().time, next.hourly.getValue("weather.example").single().time)
        assertNull(next.overview(HaDisplay("other")))
    }

    @Test fun oneSensorWithAnActionCanJoinTheIndoorReadings() {
        val button = """{"type":"tile","entity":"sensor.warm_up","name":"Warm up","icon":"mdi:heating-coil",
            "tap_action":{"action":"perform-action","perform_action":"script.warm_up"}}"""
        fun layout(section: Int, vararg tiles: String): DashboardOverview? {
            val config = config(5)
            val cards = config.getJSONArray("views").getJSONObject(0).getJSONArray("sections").getJSONObject(section).getJSONArray("cards")
            tiles.forEach { cards.put(JSONObject(it)) }
            val board = parseDashboard(config)!!
            if (tiles.isNotEmpty()) assertTrue("sensor.warm_up" in board.entityIds)
            return board.visible(emptyMap()).views.single().overview()
        }
        val plain = layout(1)!!
        assertNull(plain.heating)
        val heated = layout(1, button)!!
        assertEquals("sensor.warm_up", heated.heating!!.reading.id)
        assertEquals("Warm up", heated.heating.reading.name)
        assertEquals("mdi:heating-coil", heated.heating.reading.icon)
        assertEquals("script.warm_up", "${heated.heating.tap.domain}.${heated.heating.tap.service}")
        assertEquals(plain.indoor.map { it.id }, heated.indoor.map { it.id })
        assertEquals(plain.channelKeys(), heated.channelKeys())
        assertEquals(plain.switches.ids, heated.switches.ids)
        // Only one, only beside the indoor readings, and only with something to run
        assertNull(layout(1, button, button))
        assertNull(layout(3, button))
        assertNull(layout(1, """{"type":"tile","entity":"sensor.warm_up"}"""))
    }

    @Test fun liveTilesFollowTheConfiguredOrderOncePerKnownChannel() {
        val config = config(5)
        val options = config.getJSONArray("views").getJSONObject(0).getJSONObject("homeboard")
        fun keys() = parseDashboard(config)!!.visible(emptyMap()).views.single().overview()!!.channelKeys()
        val actions = keys()
        options.put("live_channel", "other")
        assertEquals(actions, keys())
        options.put("live_channel", "nhk_world")
        assertEquals(actions.take(2) + "channel:nhk" + actions.drop(2), keys())
        options.put("live_channel", org.json.JSONArray(listOf("rt", "other", "nhk_world", "rt")))
        assertEquals(actions.take(2) + listOf("channel:rt", "channel:nhk") + actions.drop(2), keys())
    }

    @Test fun anActionTileCanNameAStreamWithoutLosingItsAction() {
        fun actions(live: String): SensorCard {
            val tile = """"entity":"script.demo_2""""
            val config = JSONObject(config(5).toString().replace(tile, """$tile,"homeboard_live":"$live""""))
            return parseDashboard(config)!!.views.single().overview()!!.actions
        }
        val plain = actions("other")
        assertEquals(emptyMap<Int, LiveChannel>(), plain.live)
        val live = actions("sky_news")
        assertEquals(mapOf(1 to LiveChannel.SKY), live.live)
        assertEquals("demo_2", live.taps[1]?.service)
        assertEquals(plain.ids, live.ids)
    }

    @Test fun liveTimeSaysHowFarBehindOnceItMatters() {
        assertEquals("Live", liveTime(-12_000))
        assertEquals("Live", liveTime(3_999))
        assertEquals("0:05 behind live", liveTime(5_400))
        assertEquals("12:07 behind live", liveTime(727_000))
    }

    @Test fun liveLinksSelectOnlyKnownStreams() {
        assertEquals(LiveChannel.NHK, LiveChannel.fromLink("homeboard://live/nhk_world"))
        assertEquals(LiveChannel.RT, LiveChannel.fromLink("homeboard://live/rt"))
        assertEquals(LiveChannel.SKY, LiveChannel.fromLink("homeboard://live/sky_news"))
        assertNull(LiveChannel.fromLink("homeboard://live/other"))
        assertNull(LiveChannel.fromLink("https://example.invalid/rt"))
    }

    @Test fun rainMovesWithTheClockAndFallsBackAfterTheShower() {
        val start = java.time.Instant.parse("2026-06-01T12:00:00Z")
        val data = JSONObject().put("start", start.toString())
            .put("intensity", org.json.JSONArray(List(60) { if (it in 3..6) 2.0 else 0.0 }))
            .put("probability", org.json.JSONArray(List(60) { if (it == 3) 0.1 else 0.8 }))
        val sensor = HaEntity("sensor.forecast", "wet", data)
        assertEquals("In 4 min · 80%", minuteRain(sensor, start)!!.summary)
        assertEquals("Ends in 2 min · 80%", minuteRain(sensor, start.plusSeconds(300))!!.summary)
        assertNull(minuteRain(sensor, start.plusSeconds(420)))
        assertNotNull(minuteRain(sensor, start.minusSeconds(60)))
        assertNull(minuteRain(sensor, start.minusSeconds(120)))
        assertNull(minuteRain(HaEntity(sensor.id, "dry", data), start))
        assertNull(minuteRain(null, start))
        data.getJSONArray("intensity").put(45, 2.0)
        data.put("start", "2026-06-01T12:00:00+00:00")
        data.getJSONArray("probability").put(11, 1.0)
        assertEquals("Ends in 2 min · 80%", minuteRain(sensor, start.plusSeconds(300))!!.summary)
        assertNull(minuteRain(sensor, start.plusSeconds(660)))
        data.getJSONArray("probability").put(6, 1.2)
        assertNull(minuteRain(sensor, start))
        data.put("probability", org.json.JSONArray())
        assertNull(minuteRain(sensor, start))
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
        assertEquals("sensor.summary_1", quiet.summary?.id)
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

    @Test fun hoursStayInPlaceWhenTheClocksChange() {
        assertEquals(listOf(12, 24, 48), listOf(6, 12, 24).map { halfHours(it, 48) })
        assertEquals(listOf(10, 22, 46), listOf(6, 12, 24).map { halfHours(it, 46) })
        assertEquals(listOf(14, 26, 50), listOf(6, 12, 24).map { halfHours(it, 50) })
    }

    @Test fun thePriceLineLeavesRoomForItsLabel() {
        assertEquals(0.2, scaleMark(0.43)!!, 0.0)
        assertEquals(0.1, scaleMark(0.39)!!, 0.0)
        assertEquals(1.0, scaleMark(2.0)!!, 0.0)
        assertNull(scaleMark(0.01))
    }

    @Test fun energyDaysAreWholeOnesOldestFirst() {
        fun day(date: String, count: Int = 48, extra: String = "") = """{"date":"$date","kwh":9.6,"cost":2.9,"unit_rate":0.25,"standing_charge":0.5,
            "base_load_w":200,"base_load_cost":1.2,"half_hours":${List(count) { 0.05 }}$extra}"""
        fun days(vararg list: String) = energyDays(HaEntity("sensor.week", "2030-01-02", JSONObject("""{"homeboard_days":[${list.joinToString()}]}""")))
        val week = days(day("2030-01-02"), day("2030-01-01"), day("2030-01-03", 12), day("soon"), "null")
        assertEquals(listOf("2030-01-01", "2030-01-02"), week.map { it.date.toString() })
        // 200 W for half an hour is 0.1 kWh
        assertEquals(0.025, week.last().baseLoad!!.halfHourCost, 1e-9)
        // Never the overnight average in its place
        assertNull(days(day("2030-01-02", extra = ""","overnight_w":200,"always_on_cost":1.2""").replaceFirst(""""base_load_w":200,""", "")).single().baseLoad)
        assertEquals(0.25, week.last().unitRate!!, 0.0)
        assertNull(days(day("2030-01-02").replace(""""unit_rate":0.25,""", "")).single().unitRate)
        assertEquals(7, days(*Array(9) { day("2030-01-0${it + 1}") }).size)
        assertEquals(emptyList<EnergyDay>(), energyDays(HaEntity("sensor.week", "No data yet", JSONObject())))
        assertEquals(emptyList<EnergyDay>(), energyDays(null))
    }

    @Test fun axisPricesAreRoundAndReachThePeak() {
        assertEquals(listOf("0p", "10p", "20p", "30p", "40p"), axisPrices(0.39).map(::axisPrice))
        assertEquals(listOf("0p", "10p", "20p", "30p", "40p", "50p"), axisPrices(0.5).map(::axisPrice))
        assertEquals(listOf("0p", "50p", "£1", "£1.50"), axisPrices(1.2).map(::axisPrice))
        assertEquals(listOf("0p", "1p"), axisPrices(0.0).map(::axisPrice))
    }

    @Test fun halfHourlyCostsNeedAWholeDayOfNumbers() {
        fun costs(json: String) = dayCosts(HaEntity("sensor.cost_1", "£1.20 · Mon", JSONObject("""{"homeboard_half_hours":$json}""")))
        fun list(count: Int, last: String = "0.05") = (List(count - 1) { "0.02" } + last).toString()
        // 46 or 50 when the clocks change
        for (count in listOf(46, 48, 50)) assertEquals(count, costs(list(count))?.size)
        assertEquals(0.05, costs(list(48))!!.last(), 0.0)
        // A day without any gas
        assertEquals(List(48) { 0.0 }, costs(List(48) { 0 }.toString()))
        for (bad in listOf("[]", list(24), list(45), list(51), list(48, "null"), list(48, "-0.01"), list(48, "\"unknown\""), "\"${list(48)}\"", "null")) {
            assertNull(bad, costs(bad))
        }
        assertNull(dayCosts(HaEntity("sensor.cost_1", "£1.20 · Mon", JSONObject())))
        assertNull(dayCosts(null))
    }

    @Test fun theSummaryCanBeHiddenWithoutLosingTheLayout() {
        val config = config(5)
        val cards = config.getJSONArray("views").getJSONObject(0).getJSONArray("sections").getJSONObject(2).getJSONArray("cards")
        val summary = (0 until cards.length()).map(cards::getJSONObject).single { it.optString("homeboard_role") == "summary" }
        summary.put("visibility", org.json.JSONArray("""[{"condition":"state","entity":"binary_sensor.due","state":"on"}]"""))
        val board = parseDashboard(config)!!
        assertTrue("binary_sensor.due" in board.entityIds)
        fun layout(due: String?) = board.visible(mapOf("binary_sensor.due" to due)).views.single().overview()!!
        val shown = layout("on")
        assertEquals("sensor.summary_1", shown.summary?.id)
        for (state in listOf("off", "unavailable", null)) {
            val hidden = layout(state)
            assertNull(hidden.summary)
            assertEquals(shown.costs.map { it.id }, hidden.costs.map { it.id })
            assertEquals(shown.switches.ids.filter(::isHaToggle), hidden.switches.ids.filter(::isHaToggle))
        }
        // Two would leave no room for either
        cards.put(JSONObject(summary.toString()).put("entity", "sensor.summary_2"))
        assertNull(parseDashboard(config)!!.visible(mapOf("binary_sensor.due" to "on")).views.single().overview())
    }

    @Test fun everyCombinationOfFiveNoticesFitsTwoRowsInDashboardOrder() {
        val config = config(5)
        val cards = config.getJSONArray("views").getJSONObject(0).getJSONArray("sections").getJSONObject(3).getJSONArray("cards")
        val extra = JSONObject(cards.getJSONObject(2).toString()).put("entity", "sensor.extra")
        extra.getJSONArray("visibility").getJSONObject(0).put("entity", "sensor.extra")
        cards.put(extra)
        val board = parseDashboard(config)!!
        val source = board.views.single()
        val full = source.overview()!!
        assertEquals(5, full.notices.size)
        for (mask in 0 until 32) {
            val expected = full.notices.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.map { it.id }
            val visible = board.visible(expected.associateWith { "active" }).views.single().overview()!!
            val rows = noticeRows(visible.notices.map { 200 }, 872, 24)
            assertEquals(expected, rows.flatMap { row -> row.map { visible.notices[it].id } })
            assertTrue(rows.size <= 2)
            assertEquals("demo_5", visible.actions.taps[4]?.service)
            assertEquals(full.switches.ids.take(5), visible.switches.ids.take(5))
        }
    }

    @Test fun longAlertsKeepRoomAtEitherEndOfTheStrip() {
        val widths = listOf(550, 190, 220, 150, 160)
        assertEquals(listOf(0..1, 2..4), noticeRows(widths, 872, 24))
        assertEquals(listOf(0..2, 3..4), noticeRows(widths.reversed(), 872, 24))
        assertEquals(listOf(0..1), noticeRows(listOf(550, 298), 872, 24))
        assertEquals(listOf(0..0, 1..1), noticeRows(listOf(550, 299), 872, 24))
    }

    @Test fun longMiddleAlertCanUseItsOwnLineWithoutReordering() {
        val widths = listOf(190, 220, 550, 150, 160)
        assertEquals(listOf(0..1, 2..2, 3..4), noticeRows(widths, 872, 24))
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
