package com.evofactory.homeboard

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
import android.media.SoundPool
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock.uptimeMillis
import android.provider.Settings
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.KeyEvent.*
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.core.view.descendants
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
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
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import org.robolectric.util.ReflectionHelpers.getField
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherLookTest {
    private val context = RuntimeEnvironment.getApplication()
    private val prefs = LauncherPrefs(context)
    private val app = ComponentName("example.video", "Player")
    private val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    private val link = Intent(Intent.ACTION_VIEW, Uri.parse("homeboard://live/sky_news"))

    // Let Compose release its frame callbacks before Robolectric resets the looper.
    @After fun drainFrames() = advance(150)

    @Before fun install() {
        LivePlayback.close()
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(500, 0) }
        installApp(app, "Example Video")
        prefs.installedApps = loadInstalledApps(context)
    }

    private fun installApp(app: ComponentName, label: String) {
        val packages = shadowOf(context.packageManager)
        packages.addActivityIfNotPresent(app).apply {
            nonLocalizedLabel = label
            exported = true
        }
        packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        })
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun start(intent: Intent = Intent(), state: Bundle? = null) = Robolectric.buildActivity(MainActivity::class.java, intent).apply {
        get().loadForecasts = { loadingForecasts }
        shadowOf(get().getSystemService(AudioManager::class.java))
            .setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        // Robolectric gives each test a new Choreographer. Compose otherwise keeps the first one.
        WindowRecomposerPolicy.withFactory({ view ->
            view.createLifecycleAwareWindowRecomposer(Dispatchers.Main.immediate + AndroidUiFrameClock(Choreographer.getInstance()))
        }) { if (state == null) setup() else setup(state) }
        windowFocusChanged(true)
        advance(500)
    }

    private fun advance(ms: Long) {
        var remaining = ms
        while (remaining > 0) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(minOf(remaining, 32)))
            remaining -= 32
        }
    }

    private val MainActivity.root get() = findViewById<ViewGroup>(android.R.id.content)
    private val MainActivity.board get() = root.descendants.filterIsInstance<ChannelView>().singleOrNull()

    private fun MainActivity.press(code: Int) {
        dispatchKeyEvent(KeyEvent(ACTION_DOWN, code).apply { source = InputDevice.SOURCE_DPAD })
        advance(32)
        dispatchKeyEvent(KeyEvent(ACTION_UP, code).apply { source = InputDevice.SOURCE_DPAD })
        advance(50)
    }

    private fun MainActivity.frame(): Bitmap {
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        return bitmap
    }

    @Test fun switchBothWaysAndReopenWithRemoteFocus() {
        start().use {
            val activity = it.get()
            assertNull(activity.board)
            activity.press(KEYCODE_DPAD_RIGHT)
            advance(400)
            val homeBoard = activity.frame()
            activity.press(KEYCODE_DPAD_CENTER)
            assertFalse(homeBoard.sameAs(activity.frame()))
            assertTrue(prefs.channels)
            assertFalse(MainActivity.dashboardVisible.value)
            assertEquals(FORECAST, activity.board!!.menu.selected)
        }
        start().use {
            val activity = it.get()
            assertEquals(FORECAST, activity.board!!.menu.selected)
            activity.frame()
            activity.press(KEYCODE_DPAD_RIGHT)
            activity.press(KEYCODE_DPAD_DOWN)
            activity.press(KEYCODE_DPAD_RIGHT)
            advance(500)
            val grid = activity.frame()
            assertEquals("channel:homeboard", activity.board!!.menu.key())
            activity.press(KEYCODE_DPAD_CENTER)
            assertFalse(grid.sameAs(activity.frame()))
            assertFalse(prefs.channels)
            assertTrue(MainActivity.dashboardVisible.value)
            assertNull(activity.board)
            activity.press(KEYCODE_DPAD_CENTER)
            assertEquals(app, shadowOf(activity).nextStartedActivity.component)
        }
        start().use { assertNull(it.get().board) }
    }

    private fun MainActivity.launchVideo() {
        press(KEYCODE_DPAD_RIGHT)
        press(KEYCODE_DPAD_DOWN)
        press(KEYCODE_DPAD_RIGHT)
        press(KEYCODE_DPAD_RIGHT)
        press(KEYCODE_DPAD_CENTER)
        advance(OPEN_MS)
        press(KEYCODE_DPAD_CENTER)
        advance(START_MS)
        assertEquals(app, shadowOf(this).nextStartedActivity.component)
    }

    private fun MainActivity.checkReturn(key: String, cue: String = "menu_back") {
        val look = channels!!
        val audio = getField<ChannelAudio>(look, "audio")
        val pool = getField<SoundPool?>(audio, "pool")?.let { shadowOf(it) }
        val id = resources.getIdentifier(cue, "raw", packageName)
        if (id != 0) pool!!.notifyResourceLoaded(id, true)
        val menu = board!!.menu
        frame()
        assertEquals(key, menu.key())
        if (key == app.packageName) {
            assertTrue(menu.holding)
            advance(60)
            assertEquals(1f, menu.progress(uptimeMillis()))
            assertEquals(0f, menu.startFade(uptimeMillis()))
            if (id != 0) assertFalse(pool!!.wasResourcePlayed(id))
            onEnterAnimationComplete()
            frame()
        }
        assertFalse(menu.holding)
        assertTrue(menu.returning)
        assertNull(prefs.channelReturn)
        advance(85)
        val early = frame()
        assertTrue(menu.progress(uptimeMillis()) > .5f)
        advance(135)
        val middle = frame()
        assertFalse(early.sameAs(middle))
        advance(250)
        assertFalse(middle.sameAs(frame()))
        assertEquals(0f, menu.progress(uptimeMillis()))
        if (id != 0) assertEquals(1, pool!!.getResourcePlaybacks(id).size)
        press(KEYCODE_DPAD_CENTER)
        assertTrue(menu.opening)
    }

    private fun installSettings() {
        val settings = ComponentName("example.controls", "Panel")
        installApp(settings, "Device options")
        shadowOf(context.packageManager).addIntentFilterForActivity(settings,
            IntentFilter(Settings.ACTION_SETTINGS).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        prefs.installedApps = loadInstalledApps(context)
        assertTrue(prefs.installedApps.any { it.component == settings })
        prefs.channels = true
    }

    @Test fun settingsButtonReplacesOnlyTheSystemHandler() {
        installSettings()
        start().use {
            val activity = it.get()
            val menu = activity.board!!.menu
            assertEquals(listOf(app), (0 until menu.size).mapNotNull { menu.app(it)?.component })
            activity.frame()
            advance(500)
            val grid = activity.frame()
            repeat(2) { activity.press(KEYCODE_DPAD_DOWN) }
            assertEquals(Shortcut.Settings, menu.shortcut)
            assertFalse(grid.sameAs(activity.frame()))
            activity.press(KEYCODE_DPAD_CENTER)
            assertEquals(Settings.ACTION_SETTINGS, shadowOf(activity).nextStartedActivity.action)
            assertFalse(menu.opening)
        }
        prefs.channels = false
        prefs.order = listOf("example.controls", app.packageName)
        start().use {
            it.get().press(KEYCODE_DPAD_CENTER)
            assertEquals("example.controls", shadowOf(it.get()).nextStartedActivity.component?.packageName)
        }
    }

    @Test fun settingsAndMessagesAreReachableWithoutAnyApps() {
        installSettings()
        prefs.hidden = listOf(app.packageName)
        start().use {
            val activity = it.get()
            val menu = activity.board!!.menu
            assertEquals(menu.homeBoard + 1, menu.size)
            repeat(2) { activity.press(KEYCODE_DPAD_DOWN) }
            assertEquals(Shortcut.Settings, menu.shortcut)
            activity.press(KEYCODE_DPAD_RIGHT)
            assertEquals(Shortcut.Messages, menu.shortcut)
            activity.press(KEYCODE_DPAD_LEFT)
            assertEquals(Shortcut.Settings, menu.shortcut)
        }
    }

    private fun MainActivity.openSettingsFromPageTwo() {
        press(KEYCODE_PAGE_DOWN)
        advance(PAGE_SLIDE_MS)
        press(KEYCODE_DPAD_DOWN)
        val menu = board!!.menu
        assertEquals(1, menu.page)
        assertEquals(Shortcut.Settings, menu.shortcut)
        press(KEYCODE_DPAD_CENTER)
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(this).nextStartedActivity.action)
    }

    private fun MainActivity.checkSettingsReturn(boot: Boolean) {
        val menu = board!!.menu
        val audio = getField<ChannelAudio>(channels!!, "audio")
        val pool = getField<SoundPool?>(audio, "pool")?.let { shadowOf(it) }
        val id = resources.getIdentifier(if (boot) "menu_start" else "menu_back", "raw", packageName)
        if (id != 0) pool!!.notifyResourceLoaded(id, true)
        val held = frame()
        advance(40)
        assertTrue(menu.holding)
        assertTrue(held.sameAs(frame()))
        assertEquals(1f, menu.startFade(uptimeMillis()))
        if (id != 0) assertFalse(pool!!.wasResourcePlayed(id))
        onEnterAnimationComplete()
        frame()
        advance(75)
        val middle = frame()
        assertEquals(0f, menu.progress(uptimeMillis()))
        assertFalse(middle.sameAs(held))
        advance(175)
        assertFalse(middle.sameAs(frame()))
        assertEquals(1, menu.page)
        assertEquals(Shortcut.Settings, menu.shortcut)
        assertNull(prefs.channelReturn)
        if (id != 0) assertEquals(1, pool!!.getResourcePlaybacks(id).size)
    }

    @Test fun settingsReturnsByBackHomeAndHomeMenuAfterRecreation() {
        repeat(6) { installApp(ComponentName("example.player$it", "Player"), "Player $it") }
        installSettings()
        for (viaHome in listOf(false, true)) {
            start().use {
                it.get().openSettingsFromPageTwo()
                it.pause().stop().restart().start()
                if (viaHome) it.newIntent(home)
                it.resume()
                it.get().checkSettingsReturn(false)
            }
        }
        start().use { it.get().openSettingsFromPageTwo() }
        withHelper {
            start(chooseReturn()).use {
                assertNotNull(overlay)
                it.get().checkSettingsReturn(true)
                assertNull(overlay)
            }
        }
    }

    @Test fun messageBoardWithoutHomeAssistant() {
        prefs.channels = true
        start().use {
            val activity = it.get()
            activity.frame()
            advance(500)
            repeat(2) { activity.press(KEYCODE_DPAD_DOWN) }
            activity.press(KEYCODE_DPAD_RIGHT)
            val selected = activity.frame()
            activity.press(KEYCODE_DPAD_CENTER)
            advance(500)
            assertTrue(activity.board!!.menu.messages)
            assertFalse(selected.sameAs(activity.frame()))
            it.newIntent(home)
            advance(500)
            assertFalse(activity.board!!.menu.messages)
            assertEquals(Shortcut.Messages, activity.board!!.menu.shortcut)
        }
    }

    @Test fun messageBoardTracksChangesAcrossVisits() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(60_000, 0) }
        prefs.channels = true
        val connection = HaConnection().apply { status = HaStatus.Connected }
        val card = SensorCard("", "", emptyList())
        val washer = Reading("sensor.washer", "Dishwasher", "mdi:dishwasher")
        val parcel = Reading("sensor.parcel", "Parcel", "mdi:package-variant")
        val match = Reading("sensor.match", "Home match", "mdi:soccer")
        val summary = Reading("sensor.summary", null, "mdi:recycle")
        fun overview(vararg notices: Reading, collection: Reading? = null) = DashboardOverview(
            "weather.demo", null, null, null, "sensor.way", null, emptyList(), emptyList(),
            null, collection, emptyList(), notices.toList(), card, card,
        )
        val dashboard = mutableStateOf(overview())
        fun update(reading: Reading, text: String, color: String = "#8de1bf") {
            connection.entities[reading.id] = HaEntity(reading.id, text, JSONObject().put("homeboard_icon_color", color))
            advance(120)
        }
        fun MainActivity.bind() {
            setContent {
                Box { channels!!.Content(emptyList(), connection, null, dashboard.value, true) }
            }
            advance(500)
            frame()
            advance(500)
        }
        start().use { controller ->
            val activity = controller.get()
            activity.bind()
            val menu = activity.board!!.menu
            val rest = activity.frame()
            update(washer, "5 min")
            dashboard.value = overview(washer)
            advance(150)
            assertTrue(menu.unread)
            assertFalse(rest.sameAs(activity.frame()))
            repeat(2) { activity.press(KEYCODE_DPAD_DOWN) }
            activity.press(KEYCODE_DPAD_RIGHT)
            assertEquals(Shortcut.Messages, menu.shortcut)
            activity.press(KEYCODE_DPAD_CENTER)
            advance(500)
            assertTrue(menu.messages)
            assertFalse(menu.unread)
            val one = activity.frame()
            update(washer, "4 min")
            assertFalse(one.sameAs(activity.frame()))
            activity.press(KEYCODE_DPAD_CENTER)
            assertTrue(menu.messages)
            activity.onBackPressedDispatcher.onBackPressed()
            advance(500)
            assertFalse(menu.messages)
            assertEquals(Shortcut.Messages, menu.shortcut)
            update(washer, "3 min")
            assertFalse(menu.unread)
            update(parcel, "DPD · Today 13:04–14:04", "#ffa677")
            dashboard.value = overview(washer, parcel)
            advance(150)
            assertTrue(menu.unread)
            activity.press(KEYCODE_DPAD_CENTER)
            advance(450)
            controller.newIntent(home)
            advance(450)
            assertFalse(menu.messages)
            assertEquals(Shortcut.Messages, menu.shortcut)
            update(parcel, "DPD · Delivered 13:27", "#ffa677")
            assertTrue(menu.unread)
            activity.press(KEYCODE_DPAD_CENTER)
            advance(450)
            dashboard.value = overview()
            advance(150)
            val empty = activity.frame()
            val now = System.currentTimeMillis() / 1000
            connection.entities["sensor.way"] = HaEntity("sensor.way", "travelling", JSONObject("""
                {"travellers":[{"name":"Robin","text":"On the way home","latitude":1,"longitude":2,"seen":$now,"eta":${now + 900}}]}
            """))
            update(summary, "Recycling · Tomorrow")
            dashboard.value = overview(washer, parcel, collection = summary)
            advance(300)
            assertFalse(empty.sameAs(activity.frame()))
            update(match, "Rovers vs United · Kick-off at 19:30. The roads around the ground will be closed for an hour before the match. Allow extra time for the journey home.", "#ffe178")
            dashboard.value = overview(match, washer, parcel, collection = summary)
            advance(250)
            val many = activity.frame()
            activity.press(KEYCODE_DPAD_DOWN)
            advance(350)
            assertFalse(many.sameAs(activity.frame()))
            activity.press(KEYCODE_DPAD_UP)
            advance(350)
            activity.press(KEYCODE_DPAD_RIGHT)
            advance(150)
            activity.press(KEYCODE_DPAD_CENTER)
            advance(500)
            assertFalse(menu.messages)
            assertEquals(Shortcut.Messages, menu.shortcut)
            assertFalse(menu.unread)
            assertEquals(5, prefs.seenMessages.size)
            assertFalse(prefs.seenMessages.toString().contains("Robin"))
        }
        start().use {
            it.get().bind()
            assertFalse(it.get().board!!.menu.unread)
            update(washer, "Finished")
            assertTrue(it.get().board!!.menu.unread)
        }
        prefs.seenMessages = emptySet()
        start().use {
            val menu = it.get().apply { bind() }.board!!.menu
            fun read() {
                while (menu.shortcut != Shortcut.Messages) it.get().press(if (menu.shortcut == null) KEYCODE_DPAD_DOWN else KEYCODE_DPAD_RIGHT)
                it.get().press(KEYCODE_DPAD_CENTER)
                advance(450)
                it.get().onBackPressedDispatcher.onBackPressed()
                advance(450)
                assertFalse(menu.unread)
            }
            read()
            // Gone for a moment, as when Home Assistant restarts
            dashboard.value = overview(washer)
            advance(30_000)
            dashboard.value = overview(washer, parcel)
            advance(150)
            assertFalse(menu.unread)
            // The next parcel, in the same words
            dashboard.value = overview(washer)
            advance(130_000)
            dashboard.value = overview(washer, parcel)
            advance(150)
            assertTrue(menu.unread)
            it.get().press(KEYCODE_DPAD_CENTER)
            advance(450)
            val notes = it.get().frame()
            connection.status = HaStatus.Offline
            advance(150)
            val offline = it.get().frame()
            assertFalse(notes.sameAs(offline))
            dashboard.value = overview()
            connection.status = HaStatus.Connected
            advance(150)
            assertFalse("offline isn't the same as no messages", offline.sameAs(it.get().frame()))
        }
    }

    @Test fun channelsUsesTheSavedOrderAndSkipsHiddenApps() {
        val first = ComponentName("example.radio", "Radio")
        val hidden = ComponentName("example.music", "Music")
        installApp(first, "Radio")
        installApp(hidden, "Music")
        prefs.installedApps = loadInstalledApps(context)
        prefs.order = listOf(first.packageName, app.packageName)
        prefs.hidden = listOf(hidden.packageName)
        prefs.channels = true
        start().use {
            val menu = it.get().board!!.menu
            assertEquals(listOf(first, app), (0 until menu.size).mapNotNull { menu.app(it)?.component })
        }
    }

    @Test fun globeReleasesItsImagesAfterTheClosingTransition() {
        prefs.channels = true
        start().use {
            val activity = it.get()
            val menu = activity.board!!.menu
            menu.openForecast(uptimeMillis())
            activity.press(KEYCODE_DPAD_CENTER)
            advance(1800)
            activity.frame()
            val screen = menu.forecast!!
            assertNotNull(screen.map)
            activity.onBackPressedDispatcher.onBackPressed()
            activity.onBackPressedDispatcher.onBackPressed()
            assertNull(screen.globe)
            advance(350)
            assertNull(screen.earth)
            assertNull(screen.map)
        }
    }

    @Test fun uncoveredByTimeoutOrInterruptedByTheRemote() {
        prefs.channels = true
        for (key in listOf(null, KEYCODE_DPAD_LEFT, KEYCODE_DPAD_CENTER)) {
            start().use {
                val activity = it.get()
                activity.launchVideo()
                it.pause().stop().restart().start().resume()
                val menu = activity.board!!.menu
                val held = activity.frame()
                advance(420)
                assertTrue(held.sameAs(activity.frame()))
                if (key == null) {
                    advance(200)
                    activity.frame()
                    assertTrue(menu.returning)
                } else {
                    activity.press(key)
                    assertFalse(menu.opening)
                    assertEquals(if (key == KEYCODE_DPAD_LEFT) "channel:homeboard" else app.packageName, menu.key())
                }
                assertFalse(menu.holding)
                assertNull(prefs.channelReturn)
            }
        }
    }

    private fun withHelper(test: HomeOverrideService.() -> Unit) {
        val service = Robolectric.buildService(HomeOverrideService::class.java).create()
        try {
            callInstanceMethod<Unit>(service.get(), "onServiceConnected")
            service.get().test()
        } finally {
            service.destroy()
        }
    }

    private val HomeOverrideService.overlay get() = getField<HomeMenu?>(this, "menu")

    private fun HomeOverrideService.key(code: Int, duration: Long = 40): Boolean {
        fun send(action: Int, elapsed: Long) = callInstanceMethod<Boolean>(this, "onKeyEvent",
            ClassParameter.from(KeyEvent::class.java, KeyEvent(100, 100 + elapsed, action, code, 0)))
        val down = send(ACTION_DOWN, 0)
        // Android repeats a key it only saw go down
        return send(ACTION_UP, duration).also { assertEquals(down, it) }
    }

    @Test fun homeMenuOverAnApp() {
        prefs.channels = true
        withHelper {
            val manager = shadowOf(getSystemService(AudioManager::class.java))
            val pool = shadowOf(getField<SoundPool>(getField<HomeMenuAudio>(this, "audio"), "pool"))
            val effects = listOf("home_menu_open", "menu_focus", "home_menu_close")
                .map { resources.getIdentifier(it, "raw", packageName) }.filter { it != 0 }
            effects.forEach { pool.notifyResourceLoaded(it, true) }
            assertTrue(key(KEYCODE_HOME, 1500))
            assertNull(overlay)
            assertTrue(shadowOf(this).globalActionsPerformed.isEmpty())
            assertTrue(key(KEYCODE_HOME))
            advance(80)
            fun draw(): Bitmap {
                val image = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.drawColor(0xff457596.toInt())
                overlay!!.layout(0, 0, 960, 540)
                overlay!!.draw(canvas)
                return image
            }
            val opening = draw()
            advance(300)
            val selected = draw()
            assertFalse(selected.sameAs(opening))
            assertTrue(key(KEYCODE_MEDIA_PLAY_PAUSE))
            for (code in listOf(KEYCODE_VOLUME_UP, KEYCODE_POWER)) assertFalse(key(code))
            assertTrue(key(KEYCODE_DPAD_RIGHT))
            val keep = draw()
            assertFalse(selected.sameAs(keep))
            assertTrue(key(KEYCODE_DPAD_CENTER))
            advance(120)
            assertFalse(keep.sameAs(draw()))
            advance(120)
            assertNull(overlay)
            assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, manager.lastAbandonedAudioFocusRequest.focusGain)
            effects.forEach { assertTrue(pool.wasResourcePlayed(it)) }
            assertFalse(key(KEYCODE_DPAD_LEFT))
            for (code in listOf(KEYCODE_BACK, KEYCODE_HOME)) {
                assertTrue(key(KEYCODE_HOME))
                advance(300)
                assertTrue(key(code))
                advance(250)
                assertNull(overlay)
            }
            assertNull(shadowOf(context).nextStartedActivity)
        }
    }

    @Test fun homeMenuStopsOnSleepDreamOrAppExit() {
        prefs.channels = true
        withHelper {
            for (action in listOf(Intent.ACTION_SCREEN_OFF, Intent.ACTION_DREAMING_STARTED)) {
                assertTrue(key(KEYCODE_HOME))
                context.sendBroadcast(Intent(action))
                advance(50)
                assertNull(overlay)
            }
            val window = AccessibilityWindowInfo.obtain()
            shadowOf(window).setType(AccessibilityWindowInfo.TYPE_APPLICATION)
            shadowOf(window).setId(5)
            shadowOf(this).setWindows(listOf(window))
            assertTrue(key(KEYCODE_HOME))
            advance(100)
            shadowOf(this).setWindows(emptyList())
            onAccessibilityEvent(AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED))
            assertNull(overlay)
        }
    }

    @Test fun homeMenuRespectsNormalLookAndCrashGuard() {
        withHelper {
            assertFalse(key(KEYCODE_HOME))
            prefs.catchHomeKey = true
            assertTrue(key(KEYCODE_HOME))
            assertNull(overlay)
            assertNull(shadowOf(context).nextStartedActivity.action)
            prefs.channels = true
            assertTrue(key(KEYCODE_HOME, 1500))
            assertNull(overlay)
            assertNull(shadowOf(context).nextStartedActivity.action)
            prefs.overrideLaunches = 3
            assertTrue(key(KEYCODE_HOME))
            advance(50)
            key(KEYCODE_DPAD_CENTER)
            advance(400)
            assertTrue(prefs.replaceHomeAutoOff)
            assertFalse(key(KEYCODE_HOME))
            assertNull(overlay)
            assertTrue(shadowOf(this).globalActionsPerformed.contains(AccessibilityService.GLOBAL_ACTION_HOME))
        }
    }

    private fun HomeOverrideService.chooseReturn(): Intent {
        assertTrue(key(KEYCODE_HOME))
        advance(300)
        assertNotNull(overlay)
        val id = resources.getIdentifier("home_goto_menu", "raw", packageName)
        val pool = shadowOf(getField<SoundPool>(getField<HomeMenuAudio>(this, "audio"), "pool"))
        if (id != 0) pool.notifyResourceLoaded(id, true)
        assertTrue(key(KEYCODE_DPAD_CENTER))
        advance(400)
        if (id != 0) assertTrue(pool.wasResourcePlayed(id))
        assertNotNull(overlay)
        return shadowOf(context).nextStartedActivity.also { assertEquals(RETURN_TO_CHANNELS, it.action) }
    }

    @Test fun homeMenuFallsBackIfTheLaunchNeverArrives() {
        prefs.channels = true
        withHelper {
            chooseReturn()
            advance(2100)
            assertNull(overlay)
            assertTrue(shadowOf(this).globalActionsPerformed.contains(AccessibilityService.GLOBAL_ACTION_HOME))
        }
    }

    @Test fun homeMenuReturnsToStoppedLauncher() {
        prefs.channels = true
        start().use { activity ->
            activity.get().launchVideo()
            activity.pause().stop()
            withHelper {
                val intent = chooseReturn()
                activity.restart().start().newIntent(intent).resume()
                activity.get().frame()
                advance(50)
                assertNotNull("covered while the app fades out", overlay)
                activity.get().checkReturn(app.packageName, "menu_start")
                assertNull(overlay)
            }
        }
    }

    @Test fun homeMenuReturnsAfterActivityLoss() {
        prefs.channels = true
        start().use { it.get().launchVideo() }
        withHelper {
            start(chooseReturn()).use {
                it.get().checkReturn(app.packageName, "menu_start")
                assertNull(overlay)
            }
        }
    }

    @Test fun homeMenuOverLiveStream() {
        prefs.channels = true
        start(link).use { activity ->
            withHelper {
                val watching = LivePlayback.session
                assertTrue(key(KEYCODE_HOME))
                advance(300)
                assertTrue(key(KEYCODE_BACK))
                advance(250)
                assertSame(watching, LivePlayback.session)
                activity.newIntent(chooseReturn())
                advance(100)
                assertNull(LivePlayback.session)
                activity.get().checkReturn(LiveChannel.SKY.key, "menu_start")
                assertNull(overlay)
            }
        }
    }

    @Test fun returnByBack() {
        prefs.channels = true
        start().use {
            it.get().launchVideo()
            it.pause().stop().restart().start().resume()
            it.get().checkReturn(app.packageName)
        }
    }

    @Test fun recreatedAfterBackAndHome() {
        prefs.channels = true
        for (intent in listOf(Intent(), home)) {
            val state = Bundle()
            start().use {
                it.get().launchVideo()
                it.pause().stop().saveInstanceState(state)
            }
            start(intent, state).use { it.get().checkReturn(app.packageName) }
        }
    }

    @Test fun returnByHome() {
        prefs.channels = true
        start().use {
            it.get().launchVideo()
            it.pause().stop().restart().start().newIntent(home).resume()
            it.get().checkReturn(app.packageName)
        }
    }

    @Test fun helperReopensAfterProcessLoss() {
        prefs.channels = true
        start().use { it.get().launchVideo() }
        start(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
            it.get().checkReturn(app.packageName)
        }
    }

    @Test fun liveLinkInBothLooks() {
        for (channels in listOf(false, true)) {
            prefs.channels = channels
            start().use {
                it.newIntent(link)
                advance(150)
                assertEquals(LiveChannel.SKY, LivePlayback.session?.channel)
                assertFalse(MainActivity.dashboardVisible.value)
                it.newIntent(home)
                advance(100)
                assertNull(LivePlayback.session)
                assertEquals(channels, it.get().board != null)
                assertEquals(!channels, MainActivity.dashboardVisible.value)
                if (channels) it.get().checkReturn(LiveChannel.SKY.key)
            }
        }
    }

    @Test fun backFromLivePlayerInBothLooks() {
        for (channels in listOf(false, true)) {
            prefs.channels = channels
            start().use {
                val activity = it.get()
                if (channels) {
                    activity.press(KEYCODE_DPAD_RIGHT)
                    activity.press(KEYCODE_DPAD_CENTER)
                    advance(OPEN_MS)
                    activity.press(KEYCODE_DPAD_CENTER)
                    advance(START_MS)
                } else LivePlayback.open(LiveChannel.NHK)
                advance(150)
                assertEquals(LiveChannel.NHK, LivePlayback.session?.channel)
                val player = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                assertTrue(player.isShowing)
                player.dispatchKeyEvent(KeyEvent(ACTION_DOWN, KEYCODE_BACK))
                player.dispatchKeyEvent(KeyEvent(ACTION_UP, KEYCODE_BACK))
                advance(100)
                assertNull(LivePlayback.session)
                assertEquals(!channels, MainActivity.dashboardVisible.value)
                if (channels) activity.checkReturn(LiveChannel.NHK.key)
            }
        }
    }

    @Test fun helperClosesThePlayerWithoutAnIntent() {
        prefs.channels = true
        start(link).use {
            HomePress.press()
            advance(150)
            assertNull(LivePlayback.session)
            it.get().checkReturn(LiveChannel.SKY.key)
        }
    }

    @Test fun rebootKeepsTheLookWithoutReplayingAnOldReturn() {
        prefs.channels = true
        start().use { it.get().launchVideo() }
        android.provider.Settings.Global.putInt(context.contentResolver, "boot_count", 42)
        start(home).use {
            it.get().frame()
            assertFalse(it.get().board!!.menu.returning)
        }
    }

    @Test fun homeReturnsToTheGridEveryTime() {
        prefs.channels = true
        val controller = start()
        val activity = controller.get()
        repeat(3) { time ->
            activity.press(KEYCODE_DPAD_CENTER)
            advance(600)
            assertTrue("preview ${time + 1}", activity.board!!.menu.opening)
            HomePress.press()
            advance(600)
            assertFalse("grid ${time + 1}", activity.board!!.menu.opening)
        }
        controller.close()
    }
}
