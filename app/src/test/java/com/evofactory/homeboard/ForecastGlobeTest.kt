package com.evofactory.homeboard

import android.view.KeyEvent.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ForecastGlobeTest {
    @Test fun closeZoomMovesBetweenNearbyTownsBeforeSkippingToADistantCity() {
        val west = globeCities.indexOfFirst { it.name == "Blackpool" }
        val east = globeCities.indexOfFirst { it.name == "Preston" }
        val globe = ForecastGlobe(0, Outlook.Current, west)
        globe.press(KEYCODE_DPAD_RIGHT, false, 2000)
        assertEquals(east, globe.selected)
        globe.press(KEYCODE_DPAD_LEFT, false, 2500)
        assertEquals(west, globe.selected)
        assertEquals(CLOSE, globe.zoom)
    }

    @Test fun optionsAcceptOkUntilCompletelyHidden() {
        val globe = ForecastGlobe(0, Outlook.Current)
        assertTrue(globe.back(1800))
        globe.press(KEYCODE_ENTER, true, 6300)
        assertEquals(CLOSE - 1, globe.zoom)
        globe.press(KEYCODE_ENTER, true, 12000)
        assertEquals(CLOSE - 1, globe.zoom)
        globe.press(KEYCODE_ENTER, true, 12200)
        assertEquals(CLOSE - 2, globe.zoom)
    }

    @Test fun arrowsMoveImmediatelyAndRightInDetailMakesThatCityHome() {
        val menu = ChannelMenu()
        menu.openForecast(0)
        menu.press(KEYCODE_DPAD_CENTER, 1000)
        val globe = menu.forecast!!.globe!!
        menu.press(KEYCODE_DPAD_LEFT, 1500)
        assertNotEquals(0, globe.selected)
        menu.press(KEYCODE_DPAD_CENTER, 2800)
        assertNotNull(globe.detail)
        menu.press(KEYCODE_DPAD_RIGHT, 3100)
        assertNull(menu.forecast!!.globe)
        assertEquals(globe.selected, menu.forecastCity.value)
        menu.press(KEYCODE_DPAD_CENTER, 3500)
        assertEquals(globe.selected, menu.forecast!!.globe!!.selected)
    }

    @Test fun musicFollowsTheTvClockAndMap() {
        assertEquals(ForecastTheme.LocalNight, ForecastTheme.at(5, false))
        assertEquals(ForecastTheme.LocalDay, ForecastTheme.at(6, false))
        assertEquals(ForecastTheme.GlobeDay, ForecastTheme.at(17, true))
        assertEquals(ForecastTheme.GlobeNight, ForecastTheme.at(18, true))
    }

    @Test fun incompleteDailyReportPreservesCurrentWeatherOtherDaysAndCityDate() {
        val json = JSONObject("""{
            "current":{"time":"2026-06-02T01:45","weather_code":0,"is_day":0,"temperature_2m":11.2},
            "daily":{"time":["2026-06-02","2026-06-03","2026-06-04"],"weather_code":[3,61,0],
                "temperature_2m_max":[15,null,19],"temperature_2m_min":[8,7,10]}
        }""")
        val data = globeCities.first().report(json)
        assertEquals(LocalDate.of(2026, 6, 2), data.observedAt?.toLocalDate())
        assertEquals("clear-night", data.current.condition)
        assertEquals(11, data.current.temperature)
        assertEquals(15, data.days.first()?.temperature)
        assertNull(data.days[1])
        assertEquals(19, data.days[2]?.temperature)
    }

    @Test fun cachedOutlookMovesAtCityMidnightEvenWhileOffline() {
        val json = JSONObject("""{
            "timezone":"Asia/Tokyo",
            "current":{"time":"2026-12-31T23:45","weather_code":3,"temperature_2m":4},
            "daily":{"time":["2026-12-31","2027-01-01","2027-01-02"],
                "temperature_2m_max":[5,6,8],"uv_index_max":[2,3,4]}
        }""")
        val data = globeCities.first { it.name == "Tokyo" }.report(json).copy(status = "Offline")
        val midnight = java.time.ZonedDateTime.parse("2026-12-31T15:00Z")
        assertEquals(5, data.forTime(midnight.minusMinutes(1)).days.first()?.temperature)
        val january = data.forTime(midnight)
        assertEquals(LocalDate.of(2027, 1, 1), january.forecastDate)
        assertEquals(6, january.days.first()?.temperature)
        assertEquals(8, january.outlook.first()?.temperature)
        assertNull(january.uv)
        assertEquals("Offline", january.status)
        assertFalse(data.forTime(midnight.plusDays(6)).hasOutlook)
    }

    @Test fun zoomRetargetsWithoutAPositionJumpAndSpinsThroughTheDateLine() {
        val globe = ForecastGlobe(0, Outlook.Current)
        assertTrue(globe.back(1800))
        fun press(code: Int, now: Long) = globe.press(code, code == KEYCODE_ENTER, now)
        press(KEYCODE_ENTER, 2000)
        val half = globe.camera(2100)
        assertEquals(.682, half.radius / globe.camera(2000).radius, .005)
        repeat(CLOSE - 1) { press(KEYCODE_ENTER, 2100) }
        assertEquals(half.radius, globe.camera(2100).radius, 1e-6)
        assertEquals(150.0, globe.camera(3500).radius, .001)
        press(KEYCODE_DPAD_DOWN, 3600)
        press(KEYCODE_ENTER, 3700)
        press(KEYCODE_DPAD_RIGHT, 3800)
        press(KEYCODE_DPAD_RIGHT, 4300)
        globe.press(KEYCODE_DPAD_RIGHT, false, 4900, held = true)
        assertTrue(globe.camera(5500).lon > 180)
        assertTrue(globe.camera(9900).lon < 0)
        val p = GlobeProjection(globe.camera(9900))
        val city = globeCities[globe.selected]
        p.project(city.lat, city.lon)
        assertEquals(427f, p.x, .01f)
        assertEquals(240f, p.y, .01f)
        p.project(-city.lat, city.lon + 180)
        assertTrue(p.depth < 0)
    }

    @Test fun noReadingsBeforeTheProviderResponds() {
        val globe = ForecastGlobe(0, Outlook.Current)
        assertEquals(globeCities.map { it.name }, globe.readings.map { it.place })
        assertTrue(globe.readings.all {
            it.current.temperature == null && it.current.condition == null && it.days.isEmpty() && it.uv == null
        })
    }
}
