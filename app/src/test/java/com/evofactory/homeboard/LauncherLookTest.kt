package com.evofactory.homeboard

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
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.KeyEvent.*
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.core.view.descendants
import kotlinx.coroutines.Dispatchers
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

    private fun MainActivity.checkReturn(key: String) {
        val look = channels!!
        val audio = getField<ChannelAudio>(look, "audio")
        val pool = getField<SoundPool?>(audio, "pool")?.let { shadowOf(it) }
        val id = resources.getIdentifier("menu_back", "raw", packageName)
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
