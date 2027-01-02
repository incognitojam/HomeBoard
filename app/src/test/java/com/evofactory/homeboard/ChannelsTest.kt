package com.evofactory.homeboard

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.KeyEvent.*
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.core.view.descendants
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.ZonedDateTime

private val fixture = ForecastData(
    "Test", "°C", ForecastReading("rainy", 12),
    List(6) { ForecastReading("cloudy", 15 + it, 5) },
    List(6) { ForecastReading("cloudy", 12) }, 4.0, "",
)

internal fun testChannels(loader: suspend () -> List<ForecastData> = {
    globeCities.map { fixture.copy(place = it.name) }
}) = Robolectric.buildActivity(MainActivity::class.java).apply {
    ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(500, 0) }
    LauncherPrefs(get()).channels = true
    get().loadForecasts = loader
}.setup()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChannelsTest {
    private val main = shadowOf(Looper.getMainLooper())
    private fun advance(ms: Long) = main.idleFor(Duration.ofMillis(ms))
    private fun applyWeather() = repeat(5) {
        Snapshot.sendApplyNotifications()
        advance(40)
    }

    private fun MainActivity.remote(code: Int) {
        dispatchKeyEvent(KeyEvent(ACTION_DOWN, code))
        dispatchKeyEvent(KeyEvent(ACTION_UP, code))
    }

    @Test fun menuDefersArtOnlyWhileFocusedAndWithinTheTvStandbyLimit() {
        Settings.Secure.putLong(RuntimeEnvironment.getApplication().contentResolver, "sleep_timeout", 600_000L)
        testChannels().use { controller ->
            controller.windowFocusChanged(true)
            val lock = checkNotNull(ShadowPowerManager.getLatestWakeLock())
            assertEquals("HomeBoard:ChannelsDim", shadowOf(lock).tag)
            assertTrue(lock.isHeld)
            controller.windowFocusChanged(false)
            assertFalse(lock.isHeld)
            controller.windowFocusChanged(true)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(301))
            assertTrue(lock.isHeld)
            controller.get().remote(KEYCODE_DPAD_CENTER)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(500))
            controller.windowFocusChanged(false)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(99))
            controller.windowFocusChanged(true)
            assertTrue(lock.isHeld)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
            assertFalse(lock.isHeld)
            controller.get().remote(KEYCODE_DPAD_CENTER)
            assertTrue(lock.isHeld)
            controller.pause()
            assertFalse(lock.isHeld)
        }
    }

    @Test fun idleMenuFadesAfterFiveMinutesAndConsumesTheEntireWakePress() {
        testChannels().use { controller ->
            val activity = controller.get()
            advance(100)
            val board = activity.findViewById<ViewGroup>(android.R.id.content)
                .descendants.filterIsInstance<ChannelView>().single()
            val frame = Bitmap.createBitmap(board.width, board.height, Bitmap.Config.ARGB_8888)
            fun brightness(): Int {
                board.draw(Canvas(frame))
                return Color.green(frame.getPixel(frame.width / 2, frame.height / 20))
            }
            fun idle(ms: Long) = ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
            board.draw(Canvas(frame))
            board.wake()
            idle(299_999)
            val bright = brightness()
            assertTrue("Expected a bright menu before timeout, got $bright", bright > 150)
            idle(751)
            val halfway = brightness()
            idle(750)
            val dim = brightness()
            assertTrue(halfway in (dim + 1) until bright)
            assertTrue(dim in 1 until bright / 2)
            val selected = board.menu.selected
            activity.dispatchKeyEvent(KeyEvent(ACTION_DOWN, KEYCODE_DPAD_RIGHT))
            activity.dispatchKeyEvent(KeyEvent(0, 0, ACTION_DOWN, KEYCODE_DPAD_RIGHT, 1))
            activity.dispatchKeyEvent(KeyEvent(ACTION_UP, KEYCODE_DPAD_RIGHT))
            assertEquals(selected, board.menu.selected)
            assertEquals(bright, brightness())
            idle(302_000)
            activity.remote(KEYCODE_DPAD_CENTER)
            assertFalse(board.menu.opening)
            activity.remote(KEYCODE_DPAD_CENTER)
            assertTrue(board.menu.opening)
            idle(302_000)
            activity.remote(KEYCODE_BACK)
            assertTrue(board.menu.opening)
            activity.onWindowFocusChanged(false)
            idle(302_000)
            activity.onWindowFocusChanged(true)
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(board.menu.opening)
        }
    }

    @Test fun locationChooserNavigatesPagesCancelsAndRestoresDefault() {
        val menu = ChannelMenu()
        menu.openForecast(0)
        val forecast = menu.forecast!!
        fun key(code: Int) = menu.press(code, 1000)
        key(KEYCODE_DPAD_RIGHT)
        val london = forecast.locations!!.choice
        key(KEYCODE_DPAD_RIGHT)
        assertNotEquals(london, forecast.locations!!.choice)
        key(KEYCODE_DPAD_LEFT)
        assertEquals(london, forecast.locations!!.choice)
        key(KEYCODE_DPAD_LEFT)
        val other = forecast.locations!!.choice
        key(KEYCODE_BACK)
        assertNull(menu.forecastCity.value)
        key(KEYCODE_DPAD_RIGHT)
        key(KEYCODE_DPAD_LEFT)
        key(KEYCODE_DPAD_CENTER)
        assertEquals(other, menu.forecastCity.value)
        menu.openForecast(2000)
        menu.press(KEYCODE_DPAD_RIGHT, 2050)
        assertEquals(other, menu.forecast!!.locations!!.choice)
        repeat(5) { menu.press(KEYCODE_DPAD_UP, 2150) }
        menu.press(KEYCODE_DPAD_LEFT, 2200)
        menu.press(KEYCODE_DPAD_CENTER, 2250)
        assertNull(menu.forecastCity.value)
    }

    @Config(sdk = [36])
    @Test fun offlineColdStartLeavesTheForecastAndGlobeEmpty() {
        testChannels { throw java.io.IOException() }.use { controller ->
            val activity = controller.get()
            applyWeather()
            val menu = activity.findViewById<ViewGroup>(android.R.id.content)
                .descendants.filterIsInstance<ChannelView>().single().menu
            assertEquals("Offline", menu.weather.status)
            assertNull(menu.weather.current.temperature)
            menu.openForecast(android.os.SystemClock.uptimeMillis())
            activity.remote(KEYCODE_DPAD_CENTER)
            applyWeather()
            val globe = menu.forecast!!.globe!!
            assertTrue(globe.readings.all { it.status == "Offline" && it.days.isEmpty() })
        }
    }

    @Test fun installedAppReturnsToItsOwnPage() {
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        val apps = List(10) { ComponentName("example.app$it", "TvActivity") }
        for (app in apps) {
            packages.addActivityIfNotPresent(app).apply {
                nonLocalizedLabel = app.packageName
                exported = true
            }
            packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            })
        }
        testChannels().use { controller ->
            val activity = controller.get()
            advance(100)
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            val board = root.descendants.filterIsInstance<ChannelView>().single()
            val menu = board.menu
            assertEquals(17, menu.size)
            repeat(4) { activity.remote(KEYCODE_DPAD_RIGHT) }
            advance(PAGE_SLIDE_MS + 1)
            activity.remote(KEYCODE_DPAD_RIGHT)
            assertEquals(13, menu.selected)
            activity.remote(KEYCODE_DPAD_CENTER)
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(OPEN_MS)
            assertNull(shadowOf(activity).nextStartedActivity)
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(START_MS + 1)
            val intent = shadowOf(activity).nextStartedActivity
            assertEquals(apps[6], intent.component)
            assertTrue(intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))
            controller.pause().stop().restart().start().resume()
            advance(150)
            assertEquals(1, menu.page)
            assertEquals(13, menu.selected)
            assertEquals(apps[6].packageName, menu.key())
            assertFalse(menu.opening)
            assertFalse(activity.isFinishing)
        }
    }

    @Test fun backBeforeThePlayerWindowOpensStaysOnTheGrid() {
        testChannels().use { controller ->
            val activity = controller.get()
            LivePlayback.open(LiveChannel.NHK)
            activity.onBackPressedDispatcher.onBackPressed()
            assertNull(LivePlayback.session)
            assertFalse(activity.isFinishing)
        }
    }

    @Test fun homeDuringStartCancelsPlayback() {
        testChannels().use { controller ->
            val activity = controller.get()
            activity.remote(KEYCODE_DPAD_RIGHT)
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(OPEN_MS + 10)
            activity.remote(KEYCODE_DPAD_CENTER)
            controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            advance(START_MS + 10)
            assertNull(LivePlayback.session)
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(activity.isFinishing)
        }
    }

    @Test fun backDuringTheFinalFadeCancelsTheHandoffAndAllowsRetry() {
        testChannels().use { controller ->
            val activity = controller.get()
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            val menu = root.descendants.filterIsInstance<ChannelView>().single().menu
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(OPEN_MS)
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(START_MS - 100)
            assertTrue(menu.opening)
            assertNull(menu.forecast)
            val now = android.os.SystemClock.uptimeMillis()
            val fade = menu.startFade(now)
            assertEquals(.70f, fade, .02f)
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(fade, menu.startFade(now), .001f)
            assertEquals(fade / 2, menu.startFade(now + OPEN_MS / 2), .001f)
            advance(OPEN_MS + 10)
            assertNull(menu.forecast)
            assertEquals(FORECAST, menu.selected)
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(OPEN_MS)
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(START_MS)
            assertEquals(Outlook.Current, menu.forecast?.page)
        }
    }

    @Test fun browsingPreviewsCanCrossAPageAndSurviveAnAppListChange() {
        val menu = ChannelMenu()
        val apps = List(10) { InstalledApp("App $it", ComponentName("example.app$it", "Main"), true) }
        menu.refresh(apps, 0, apps[4].key)
        menu.press(KEYCODE_ENTER, 10) {}
        menu.press(KEYCODE_DPAD_RIGHT, 500) {}
        assertEquals(1, menu.page)
        assertEquals(apps[5].key, menu.key())
        menu.refresh(apps.drop(1), 510)
        assertEquals(0, menu.page)
        assertEquals(apps[5].key, menu.key())
        assertTrue(menu.opening)
        menu.refresh(emptyList(), 530)
        assertFalse(menu.opening)
        assertEquals(6, menu.selected)
    }

    @Test fun cachedGridTracksTheAppListWeatherAndClock() {
        val menu = ChannelMenu()
        val app = InstalledApp("Video", ComponentName("example.video", "Player"), true)
        menu.refresh(listOf(app), 0)
        val renderer = ChannelRenderer(RuntimeEnvironment.getApplication())
        val bitmap = Bitmap.createBitmap(854, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        fun draw(time: Long = 0) = renderer.draw(canvas, 854, 480, menu, 5000, time)
        renderer.draw(canvas, 854, 480, menu, 0, 0)
        draw()
        val icon = Bitmap.createBitmap(bitmap, 620, 155, 145, 60)
        menu.refresh(emptyList(), 0)
        draw()
        assertFalse(icon.sameAs(Bitmap.createBitmap(bitmap, 620, 155, 145, 60)))
        menu.refresh(listOf(app), 0)
        draw()
        assertTrue(icon.sameAs(Bitmap.createBitmap(bitmap, 620, 155, 145, 60)))
        val forecast = Bitmap.createBitmap(bitmap, 80, 60, 145, 60)
        menu.weather = fixture
        draw()
        assertFalse(forecast.sameAs(Bitmap.createBitmap(bitmap, 80, 60, 145, 60)))
        val clock = Bitmap.createBitmap(bitmap, 350, 345, 160, 50)
        draw(60_000)
        assertFalse(clock.sameAs(Bitmap.createBitmap(bitmap, 350, 345, 160, 50)))
    }

    @Test fun previewsRunOnceAndSkipDirectlyToTheNewChannel() {
        val menu = ChannelMenu()
        val renderer = ChannelRenderer(RuntimeEnvironment.getApplication())
        val bitmap = Bitmap.createBitmap(854, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        fun frame(now: Long): Bitmap {
            renderer.draw(canvas, bitmap.width, bitmap.height, menu, now, 0)
            return Bitmap.createBitmap(bitmap, 80, 25, 694, 307)
        }
        menu.refresh(listOf(InstalledApp("iPlayer", ComponentName("bbc.iplayer.android", "Main"), true)), 0)
        frame(0)
        menu.press(KEYCODE_DPAD_RIGHT, 500)
        menu.press(KEYCODE_ENTER, 700)
        val first = 700 + OPEN_MS
        for (i in 0..LiveChannel.entries.size) {
            val start = first + i * 5000L
            if (i > 0) menu.press(KEYCODE_DPAD_RIGHT, start)
            assertEquals(1f, menu.progress(start))
            assertEquals(0L, menu.bannerAge(start))
            val early = frame(start + 100)
            val settled = frame(start + 1000)
            assertFalse("Missing opening for ${menu.key()}", early.sameAs(settled))
            assertTrue("Loop on ${menu.key()}", settled.sameAs(frame(start + 4000)))
        }

        val skip = first + 30000
        menu.press(KEYCODE_PAGE_UP, skip)
        menu.press(KEYCODE_PAGE_DOWN, skip + 65)
        assertEquals("bbc.iplayer.android", menu.key())
        assertEquals(35L, menu.bannerAge(skip + 100))
        menu.back(skip + 100)
        assertEquals(35L, menu.bannerAge(skip + 300))
        menu.press(KEYCODE_ENTER, skip + 600)
        var launches = 0
        menu.press(KEYCODE_ENTER, skip + 600 + OPEN_MS) { launches++ }
        assertEquals(1, launches)
    }

    @Test fun interruptedPreviewAndStartCanBothBeCancelled() {
        val menu = ChannelMenu()
        menu.press(KEYCODE_DPAD_RIGHT, 0)
        fun ok(at: Long, repeat: Boolean = false) = menu.press(KEYCODE_DPAD_CENTER, at, repeat) {}
        ok(10)
        assertTrue(menu.back(160))
        assertEquals(0f, menu.progress(310))
        ok(350)
        ok(900, repeat = true)
        assertNull(menu.startingAt)
        ok(910)
        assertEquals(910L, menu.startingAt)
        assertTrue(menu.back(1000))
        assertNull(menu.startingAt)
        assertEquals(0f, menu.progress(1500))
        assertEquals(LiveChannel.NHK, menu.station(menu.selected))
    }

    @Test fun weatherReturnsFromHourlyToTheSamePageThenTheTile() {
        testChannels().use { controller ->
            val activity = controller.get()
            advance(100)
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            val menu = root.descendants.filterIsInstance<ChannelView>().single().menu
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(OPEN_MS + 5)
            activity.remote(KEYCODE_DPAD_CENTER)
            advance(START_MS + 10)
            val screen = checkNotNull(menu.forecast)
            menu.weather = fixture
            assertEquals(Outlook.Current, screen.page)
            activity.remote(KEYCODE_DPAD_UP)
            assertEquals(Outlook.UV, screen.page)
            repeat(5) { activity.remote(KEYCODE_DPAD_DOWN) }
            assertEquals(Outlook.Week, screen.page)
            activity.remote(KEYCODE_DPAD_LEFT)
            assertEquals(Outlook.Hourly, screen.page)
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(Outlook.Week, screen.page)
            activity.onBackPressedDispatcher.onBackPressed()
            advance(OPEN_MS + 5)
            assertNull(menu.forecast)
            assertEquals(FORECAST, menu.selected)
            assertNull(LivePlayback.session)
            assertFalse(activity.isFinishing)
            activity.remote(KEYCODE_DPAD_RIGHT)
            assertEquals(LiveChannel.NHK, menu.station(menu.selected))
        }
    }

    @Config(sdk = [33])
    @Test fun globeHandlesRemoteInterruptionsAndKeepsTheForecastAndMapPositions() {
        testChannels().use { controller ->
            val activity = controller.get()
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            val menu = root.descendants.filterIsInstance<ChannelView>().single().menu
            advance(100)
            menu.openForecast(android.os.SystemClock.uptimeMillis())
            val screen = checkNotNull(menu.forecast)
            menu.weather = fixture
            fun back() = activity.onBackPressedDispatcher.onBackPressed()
            activity.remote(KEYCODE_DPAD_DOWN)
            activity.remote(KEYCODE_DPAD_CENTER)
            activity.remote(KEYCODE_DPAD_CENTER)
            activity.remote(KEYCODE_DPAD_DOWN)
            val globe = checkNotNull(screen.globe)
            assertEquals(CLOSE, globe.zoom)
            assertEquals(GlobeAction.Out, globe.focus)
            advance(1700)
            assertTrue(globe.moving)
            back()
            repeat(CLOSE + 2) { activity.remote(KEYCODE_DPAD_CENTER) }
            assertEquals(0, globe.zoom)
            activity.remote(KEYCODE_DPAD_RIGHT)
            activity.remote(KEYCODE_ENTER)
            assertEquals(GlobeLayer.High, globe.layer)
            activity.remote(KEYCODE_DPAD_LEFT)
            activity.remote(KEYCODE_DPAD_DOWN)
            activity.remote(KEYCODE_DPAD_CENTER)
            assertTrue(globe.moving)
            globe.readings = globeCities.map { fixture.copy(place = it.name) }
            activity.remote(KEYCODE_DPAD_RIGHT)
            val city = globe.selected
            assertNotEquals(0, city)
            activity.remote(KEYCODE_ENTER)
            assertEquals(Outlook.Today, globe.detail?.page)
            activity.remote(KEYCODE_DPAD_DOWN)
            assertEquals(Outlook.Tomorrow, globe.detail?.page)
            controller.pause().stop().restart().start().resume()
            advance(150)
            back()
            assertNull(globe.detail)
            assertEquals(city, globe.selected)
            assertEquals(0, globe.zoom)
            back()
            assertFalse(globe.moving)
            back()
            assertNull(screen.globe)
            assertEquals(Outlook.Today, screen.page)
            activity.remote(KEYCODE_DPAD_CENTER)
            controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            assertNull(menu.forecast)
            assertEquals(FORECAST, menu.selected)
            assertNull(LivePlayback.session)
        }
    }

    @Test fun providerDataUsesLocalDatesAndPreservesMissingReadings() {
        val now = ZonedDateTime.now().withHour(15).withMinute(30)
        val id = "weather.bay"
        val connection = HaConnection()
        connection.status = HaStatus.Connected
        val attributes = JSONObject().put("temperature", 54.7).put("temperature_unit", "°F")
            .put("wind_bearing", 313).put("wind_speed", 11).put("wind_speed_unit", "mph")
        connection.entities[id] = HaEntity(id, "rainy", attributes, "Bay")
        fun forecast(time: ZonedDateTime, temp: Int) = HaForecast(
            JSONObject().put("datetime", time.toOffsetDateTime().toString()).put("temperature", temp)
                .put("condition", "sunny").put("templow", 40).put("precipitation_probability", 55)
        )
        connection.daily[id] = listOf(forecast(now.minusDays(1), 56), forecast(now.plusDays(1), 61))
        connection.hourly[id] = listOf(forecast(now.plusHours(1), 58), forecast(now.minusHours(2), 57))
        val data = ForecastData.from(connection, id, now)
        assertEquals("Bay", data.place)
        assertEquals("°F", data.unit)
        assertEquals(55, data.current.temperature)
        assertEquals("NW 11 mph", data.current.wind)
        assertNull(data.days[0])
        assertEquals(61, data.days[1]?.temperature)
        assertEquals(40, data.days[1]?.low)
        assertEquals(58, data.hours.single().temperature)
        assertEquals("55%", data.hours.single().precipitation)
        val screen = ForecastScreen(0)
        assertNull(screen.neighbour(-1, data))
        assertEquals(Outlook.Tomorrow, screen.neighbour(1, data))
        connection.status = HaStatus.Offline
        val offline = ForecastData.from(connection, id, now)
        assertEquals("Offline", offline.status)
        assertEquals(55, offline.current.temperature)
        assertEquals(61, offline.days[1]?.temperature)
        connection.status = HaStatus.TokenRejected
        assertNull(ForecastData.from(connection, id, now).current.temperature)
        connection.status = HaStatus.Connected
        connection.entities[id] = HaEntity(id, "unavailable", attributes)
        assertEquals("Unavailable", ForecastData.from(connection, id, now).status)
    }

    @Test fun calendarLabelsSurviveMidnightAndDuplicateOrInvalidDates() {
        val id = "weather.bay"
        val connection = HaConnection()
        val now = ZonedDateTime.parse("2026-05-03T23:30:00-07:00")
        connection.entities[id] = HaEntity(id, "cloudy", JSONObject().put("precipitation_unit", "mm"))
        fun forecast(date: String, high: Int) = HaForecast(
            JSONObject().put("datetime", date).put("temperature", high).put("precipitation", 1.5)
        )
        connection.daily[id] = listOf(
            forecast("2026-05-03T00:00:00Z", 12),
            forecast("2026-05-04", 14),
            forecast("2026-05-04", 20),
            forecast("invalid", 0),
        )
        connection.hourly[id] = listOf(forecast("2026-05-04T00:00:00", 8), forecast("2026-05-04T12:00:00", 19))
        val tonight = ForecastData.from(connection, id, now)
        assertEquals(12, tonight.days.first()?.temperature)
        assertEquals("00:00", tonight.hours.single().hour)
        assertEquals("1.5 mm", tonight.hours.single().precipitation)
        assertEquals(listOf(14, null, null, null, null), tonight.outlook.map { it?.temperature })
        val tomorrow = ForecastData.from(connection, id, now.plusHours(1))
        assertEquals(14, tomorrow.days.first()?.temperature)
        assertTrue(tomorrow.hours.isEmpty())
        assertFalse(tomorrow.hasOutlook)
        assertEquals(5, fixture.outlook.size)
        assertEquals(fixture.days[1], fixture.outlook.first())
    }

    @Test fun holdingLeftDoesNotExitBothHourlyAndTheForecast() {
        val menu = ChannelMenu()
        menu.weather = fixture
        menu.openForecast(0L)
        menu.press(KEYCODE_DPAD_LEFT, 500)
        menu.press(KEYCODE_DPAD_LEFT, 800)
        menu.press(KEYCODE_DPAD_LEFT, 900, repeat = true)
        assertEquals(Outlook.Current, menu.forecast?.page)
    }

    @Test fun forecastRetargetsAnUnfinishedSlideAndReturnsFromHourlyWithoutPressingUp() {
        val screen = ForecastScreen(0)
        val data = fixture
        val weekday = screen.titleCycle(4700)
        assertTrue(weekday >= 256f)
        screen.press(KEYCODE_DPAD_DOWN, false, 4700, data)
        assertEquals(weekday, screen.titleCycle(4700))
        val incoming = screen.offset(screen.ticks(4750))
        screen.press(KEYCODE_DPAD_DOWN, false, 4750, data)
        assertEquals(Outlook.Tomorrow, screen.page)
        assertEquals(incoming, screen.offset(screen.ticks(4750)))
        screen.press(KEYCODE_DPAD_LEFT, false, 4760, data)
        assertEquals(Outlook.Hourly, screen.page)
        assertTrue(screen.back(5700))
        assertEquals(Outlook.Tomorrow, screen.page)
        assertEquals(0f, screen.dip(0f))
    }

    @Test fun adaptiveBannersKeepTheirCorners() {
        val background = android.graphics.drawable.ColorDrawable(0xff102030.toInt())
        val banner = android.graphics.drawable.AdaptiveIconDrawable(background, null).bannerBitmap(320, 180)
        for (x in listOf(0, 319)) for (y in listOf(0, 90, 179)) assertEquals(0xff102030.toInt(), banner.getPixel(x, y))
    }
}
