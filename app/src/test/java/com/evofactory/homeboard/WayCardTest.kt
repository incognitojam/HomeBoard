package com.evofactory.homeboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WayCardTest {
    private val now = 1893455400L

    private fun person(name: String = "Alex", minutes: Int? = 14, edit: JSONObject.() -> Unit = {}) = JSONObject(
        """{"name":"$name","with":[],"stage":"route","route":"M99","text":"$name is heading this way","eta":${minutes?.let { now + it * 60 }},
            "eta_to":"home","seen":${now - 20},"latitude":50.1,"longitude":-1.2,"route_ahead":[[50.1,-1.2],[50.2,-1.4]]}""",
    ).apply(edit)

    private fun read(vararg people: JSONObject, state: String = "1") =
        seenLately(travellers(HaEntity("sensor.way", state, JSONObject().put("travellers", JSONArray(people.toList())))), now)

    private fun map(edit: JSONObject.() -> Unit = {}) = JSONObject(
        """{"version":1,"width":1000,"height":600,"lon0":-1.5,"lat0":50.3,"x_per_degree_lon":1800,"y_per_degree_lat":3000,
            "land":"M0 0L1000 0L1000 600Z","water":"","rail":"M0 0L9 9","roads":{"motorway":"M0 1L5 5","secondary":"M1 1L2 2","track":"M0 0"},
            "home":[150,262],"labels":[{"text":"J3","x":575,"y":302,"kind":"junction"}],"attribution":"Example"}""",
    ).apply(edit)

    private fun clock(time: Long) = "%02d:%02d".format(time / 3600 % 24, time / 60 % 60)
    private fun arrival(edit: JSONObject.() -> Unit) = arrival(read(person(edit = edit)).single(), now, ::clock)

    @Test fun onlyPeopleSeenLatelyAreShown() {
        assertEquals(listOf("Alex", "Sam"), read(person(), person("Sam")).map { it.name })
        assertEquals(emptyList<Traveller>(), travellers(null))
        assertEquals(emptyList<Traveller>(), travellers(HaEntity("sensor.way", "0", JSONObject())))
        assertEquals(emptyList<Traveller>(), read())
        assertEquals(emptyList<Traveller>(), read(person(), state = "unavailable"))
        assertEquals(1, read(person { put("seen", now - 900) }).size)
        assertEquals(emptyList<Traveller>(), read(person { put("seen", now - 901) }))
        for (key in listOf("name", "text", "seen", "latitude", "longitude")) {
            assertEquals(key, listOf("Sam"), read(person { put(key, JSONObject.NULL) }, person("Sam")).map { it.name })
        }
    }

    @Test fun theTimeSaysHowSureItIs() {
        // 23:50 now
        assertEquals("~00:05" to "about 14 min", arrival {})
        assertEquals("7 min" to "around 23:57", arrival { put("stage", "near").put("eta", now + 420) })
        assertEquals("18 min" to "to Example North", arrival { put("route", "train").put("eta", now + 1080).put("eta_to", "Example North") })
        assertNull(arrival { put("eta", JSONObject.NULL).put("eta_to", JSONObject.NULL) })
        // Overdue: never less than a minute away, nor a time that has gone
        assertEquals("1 min" to "around 23:51", arrival { put("stage", "near").put("eta", now - 300) })
        assertEquals("~23:50" to "about 1 min", arrival { put("eta", now - 1800) })
    }

    @Test fun theSmallLineOnlySaysWhatIsKnown() {
        fun line(edit: JSONObject.() -> Unit) = whereabouts(read(person(edit = edit)).single(), now)
        assertEquals("On the M99", line {})
        assertNull(line { put("route", "train") })
        assertNull(line { put("route", "ferry") })
        assertNull(line { put("stage", "near").put("route", JSONObject.NULL) })
        assertEquals("With the car", line { put("stage", "near").put("with", JSONArray(listOf("Car"))) })
        assertEquals("On the M99", line { put("seen", now - 179) })
        assertEquals("Last seen 3 min ago", line { put("seen", now - 180) })
        assertEquals("Last seen 6 min ago", line { put("seen", now - 375) })
    }

    @Test fun theHeadlineOnlyMovesToSomeoneWellAhead() {
        fun lead(current: String?, alex: Int?, sam: Int?) = listOf(read(person("Alex", alex), person("Sam", sam)), read(person("Sam", sam), person("Alex", alex)))
            .map { leadTraveller(it, current).name }.distinct().single()
        assertEquals("Sam", lead(null, 12, 11))
        assertEquals("Alex", lead("Alex", 12, 11))
        assertEquals("Sam", lead("Alex", 12, 10))
        assertEquals("Sam", lead("Someone gone", 12, 11))
        assertEquals("Sam", lead("Alex", null, 30))
        assertEquals("Sam", lead("Sam", null, null))
        assertEquals("Alex", lead(null, null, null))
    }

    @Test fun aMapThatCannotBeReadIsNoMap() {
        val read = WayMap.of(map())!!
        assertEquals(listOf("secondary", "motorway"), read.roads.keys.toList())
        assertNull(read.station)
        assertNull(WayMap.of(null))
        for (version in listOf(2, "1", JSONObject.NULL)) assertNull(WayMap.of(map { put("version", version) }))
        for (key in listOf("width", "lon0", "land", "roads", "home", "labels")) assertNull(key, WayMap.of(map { remove(key) }))
        assertNull(WayMap.of(map { put("land", "nonsense") }))
        for (key in listOf("width", "height", "x_per_degree_lon", "y_per_degree_lat")) for (size in listOf(0, -5, "NaN", "1e99")) assertNull(key, WayMap.of(map { put(key, size) }))
        for (key in listOf("lon0", "lat0")) assertNull(key, WayMap.of(map { put(key, "NaN") }))
        for (key in listOf("home", "station")) assertNull(key, WayMap.of(map { put(key, JSONArray(listOf("NaN", 1))) }))
    }

    @Test fun placesLandWhereTheMapHasThem() {
        val at = WayMap.of(map())!!.place(WayPoint(50.1, -1.2))
        assertEquals(540f, at.x, 0.01f)
        assertEquals(600f, at.y, 0.01f)
    }

    @Test fun theViewFitsEveryoneWithoutLeavingTheMap() {
        val size = Size(1000f, 600f)
        val points = listOf(Offset(300f, 200f), Offset(700f, 300f))
        val both = wayFrame(points, size, 500f, 300f, 50f)
        assertEquals(1f, both.scale, 0.001f)
        assertEquals(Offset(500f, 250f), both.centre)
        // One place alone isn't enlarged without end, and by an edge the view stops once its marker fits
        val corner = wayFrame(listOf(Offset(10f, 590f)), size, 380f, 190f, 50f)
        assertEquals(2f, corner.scale, 0.001f)
        assertEquals(Offset(80f, 567.5f), corner.centre)
        // Someone past the edge still shows, with the same room around them
        val outside = wayFrame(listOf(Offset(900f, 300f), Offset(1200f, 300f)), size, 400f, 200f, 50f)
        assertEquals(1200f + 50f / outside.scale, outside.centre.x + 200f / outside.scale, 0.01f)
    }

    @Test fun aDashboardNamesTheSensorAndHoldsTheMap() {
        fun view(options: String) = parseDashboard(JSONObject("""{"views":[{"homeboard":$options,"cards":[{"type":"tile","entity":"light.example"}]}]}"""))!!
        val board = view("""{"way_entity":"sensor.way","way_map":${map()}}""")
        assertTrue("sensor.way" in board.entityIds)
        assertNotNull(WayMap.of(board.views.single().wayMap))
        assertFalse("sensor.way" in view("""{"way_entity":"sensor.way"}""").entityIds)
        val plain = view("""{"way_entity":"person.alex","way_map":"none"}""")
        assertEquals(listOf("light.example"), plain.entityIds)
        assertNull(plain.views.single().wayMap)
    }

    @Test fun whereaboutsAreNotSavedForTheNextStart() {
        val entities = listOf(HaEntity("sensor.way", "1", JSONObject().put("travellers", JSONArray(listOf(person())))), HaEntity("light.example", "on", JSONObject()))
        val saved = savedDashboards(emptyMap(), entities.associateBy { it.id }, emptyMap(), emptyMap())
        assertEquals(setOf("light.example"), saved.getJSONObject("entities").keys().asSequence().toSet())
    }
}
