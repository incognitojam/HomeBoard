package com.evofactory.homeboard

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.SystemClock.uptimeMillis
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.core.view.descendants
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChannelReturnTest {
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun returnFadesUpOnTheSameTileAndIgnoresExtraBackAndOk() {
        val menu = ChannelMenu()
        menu.press(KeyEvent.KEYCODE_DPAD_RIGHT, 0)
        menu.returnToGrid(1000)
        assertEquals(1f, menu.progress(1000))
        assertEquals(1f, menu.startFade(1000))
        assertEquals(.5f, menu.startFade(1075), .001f)
        assertEquals(0f, menu.startFade(1150))
        assertEquals(.5f, menu.progress(1225))
        assertTrue(menu.back(1225))
        menu.press(KeyEvent.KEYCODE_DPAD_CENTER, 1250)
        assertFalse(menu.opening)
        assertEquals(LiveChannel.NHK, menu.station(menu.selected))
        assertFalse(menu.back(1450))
        menu.press(KeyEvent.KEYCODE_DPAD_CENTER, 1500)
        assertTrue(menu.opening)
        assertFalse(menu.returning)
    }

    @Test fun externalHandoffAnimatesOnceEvenIfTheOtherActivityNeverOpens() {
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        val app = ComponentName("example.video", "Player")
        packages.addActivityIfNotPresent(app).apply {
            nonLocalizedLabel = "Example Video"
            exported = true
        }
        packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        })
        testChannels().use { controller ->
            val activity = controller.get()
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            val menu = root.descendants.filterIsInstance<ChannelView>().single().menu
            advance(150)
            fun key(code: Int) {
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            fun launch() {
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                advance(OPEN_MS + 1)
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                advance(START_MS + 1)
                assertEquals(app, shadowOf(activity).nextStartedActivity.component)
            }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            launch()
            controller.pause().stop()
            advance(1500)
            controller.restart().start().resume()
            advance(100)
            activity.onEnterAnimationComplete()
            root.descendants.filterIsInstance<ChannelView>().single().draw(android.graphics.Canvas())
            assertTrue(menu.returning && menu.progress(uptimeMillis()) > 0)
            assertEquals(app.packageName, menu.key())
            advance(OPEN_MS)
            launch()
            // No onPause, the launcher has to recover from the black handoff frame.
            advance(1100)
            root.descendants.filterIsInstance<ChannelView>().single().draw(android.graphics.Canvas())
            assertNull(menu.startingAt)
            assertTrue(menu.returning && menu.progress(uptimeMillis()) > 0)
            advance(OPEN_MS)
            controller.pause().stop().restart().start().resume()
            assertEquals(0f, menu.progress(uptimeMillis()))
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(activity.isFinishing)
        }
    }
}
