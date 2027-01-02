package com.evofactory.homeboard

import android.content.ComponentName
import android.media.AudioManager
import android.media.SoundPool
import android.os.Looper
import android.os.SystemClock.uptimeMillis
import android.view.KeyEvent.*
import androidx.activity.ComponentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowSoundPool
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class ChannelAudioTest {
    private val menu = ChannelMenu()
    private lateinit var audio: ChannelAudio
    private lateinit var pool: ShadowSoundPool

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun remote(key: Int, cue: Cue) {
        menu.press(key, uptimeMillis())
        audio.play(cue)
    }

    // SoundPool's shadow consumes IDs directly. No private recordings are needed in tests.
    private val ids = listOf(
        "nhk", "rt", "sky", "gb", "euronews", "iplayer", "netflix", "youtube",
        "itvx", "four", "spotify", "jellyfin", "plex", "disney", "prime",
    ).mapIndexed { i, name -> "ident_$name" to (i + 1) }.toMap()

    private fun withAudio(
        resources: Map<String, Int> = ids,
        test: (AudioManager.OnAudioFocusChangeListener) -> Unit,
    ) {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(500, 0) }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val manager = shadowOf(activity.getSystemService(AudioManager::class.java))
            manager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            audio = ChannelAudio(activity, menu, resource = { resources[it] ?: 0 })
            pool = shadowOf(ReflectionHelpers.getField<SoundPool>(audio, "pool"))
            audio.enter()
            try {
                test(manager.lastAudioFocusRequest.listener)
            } finally {
                audio.release()
            }
        }
    }

    @Test fun missingOrUnreadableIdentLeavesOnlyTheOrdinaryMenuSounds() = withAudio(
        resources = mapOf("menu_open" to 21, "menu_focus" to 22, "ident_rt" to 23),
    ) {
        pool.notifyResourceLoaded(21, true)
        pool.notifyResourceLoaded(22, true)
        pool.notifyResourceLoaded(23, false)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        pool.clearPlayed()
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        advance(OPEN_MS)
        assertTrue(pool.wasResourcePlayed(21))
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        assertTrue(pool.wasResourcePlayed(22))
        assertFalse(pool.wasResourcePlayed(23))
    }

    @Test fun browsingPlaysTheMenuTickOrTheReadyIdentOnce() = withAudio(
        resources = mapOf("menu_focus" to 21, "ident_rt" to 22, "ident_sky" to 23),
    ) {
        pool.notifyResourceLoaded(21, true)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        advance(OPEN_MS)
        pool.clearPlayed()
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        pool.notifyResourceLoaded(22, true)
        assertTrue(pool.wasResourcePlayed(21))
        assertFalse(pool.wasResourcePlayed(22))
        pool.clearPlayed()
        pool.notifyResourceLoaded(23, true)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        assertFalse(pool.wasResourcePlayed(21))
        assertTrue(pool.wasResourcePlayed(23))
    }

    @Test fun smartTubeUsesTheYoutubeOpeningAndKeepsItsOwnLaunchTarget() = withAudio {
        val packages = listOf(
            "org.smarttube.stable", "org.smarttube.beta", "app.smarttube.fdroid", "org.smarttube.fdroid",
            "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta", "com.google.android.youtube.tv",
        )
        val apps = packages.map { InstalledApp("Video", ComponentName(it, "Activity"), true) }
        menu.refresh(apps, uptimeMillis(), packages.first())
        val youtube = ids.getValue("ident_youtube")
        pool.notifyResourceLoaded(youtube, true)
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        advance(OPEN_MS)
        packages.forEachIndexed { index, pkg ->
            if (index > 0) remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
            assertEquals(pkg, menu.key())
            assertEquals(AppOpening.YOUTUBE, appOpening(menu.key()))
            assertEquals(index + 1, pool.getResourcePlaybacks(youtube).size)
        }
    }

    @Test fun zoomThenBrowsePlaysEachOpeningOnceAndLeavesOrdinaryAppsAlone() = withAudio {
        val apps = listOf(
            "bbc.iplayer.android", "com.netflix.ninja", "com.google.android.youtube.tv",
            "air.ITVMobilePlayer", "com.channel4.ondemand", "com.spotify.tv.android",
            "org.jellyfin.androidtv", "com.plexapp.android", "com.disney.disneyplus",
            "com.amazon.amazonvideo.livingroom", "example.other",
        )
        val effects = ids.values.toList()
        menu.refresh(apps.map { InstalledApp(it, ComponentName(it, "Activity"), true) }, uptimeMillis())
        effects.forEach { pool.notifyResourceLoaded(it, true) }
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        advance(OPEN_MS - 1)
        assertFalse(effects.any(pool::wasResourcePlayed))
        advance(1)
        effects.forEachIndexed { i, id ->
            if (i > 0) remote(KEYCODE_DPAD_RIGHT, if (menu.selected == PAGE - 1) Cue.PAGE else Cue.FOCUS)
            audio.sync()
            assertEquals(listOf(id), effects.filter(pool::wasResourcePlayed))
            assertEquals(0, pool.getResourcePlaybacks(id).single().loop)
            pool.clearPlayed()
            advance(20)
        }
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        assertEquals("example.other", menu.key())
        advance(500)
        assertFalse(effects.any(pool::wasResourcePlayed))
    }

    @Test fun focusInterruptionResumesPendingZoomButNeverReplaysTheEffect() = withAudio { focus ->
        pool.notifyResourceLoaded(ids.getValue("ident_nhk"), true)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        advance(100)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        advance(100)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        advance(OPEN_MS - 200)
        assertTrue(pool.wasResourcePlayed(ids.getValue("ident_nhk")))
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        remote(KEYCODE_DPAD_LEFT, Cue.FOCUS)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        assertEquals(1, pool.getResourcePlaybacks(ids.getValue("ident_nhk")).size)
    }

    @Test fun backSkippingLateLoadsAndStartingDiscardPendingSounds() = withAudio {
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        advance(200)
        menu.back(uptimeMillis())
        audio.play(Cue.BACK)
        advance(OPEN_MS)
        pool.notifyResourceLoaded(ids.getValue("ident_nhk"), true)
        assertFalse(pool.wasResourcePlayed(ids.getValue("ident_nhk")))
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        advance(OPEN_MS)
        assertTrue(pool.wasResourcePlayed(ids.getValue("ident_nhk")))
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        pool.notifyResourceLoaded(ids.getValue("ident_rt"), true)
        assertFalse(pool.wasResourcePlayed(ids.getValue("ident_rt")))
        advance(250)
        pool.notifyResourceLoaded(ids.getValue("ident_sky"), true)
        assertFalse(pool.wasResourcePlayed(ids.getValue("ident_sky")))
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        remote(KEYCODE_DPAD_CENTER, Cue.START)
        assertNotNull(menu.startingAt)
        pool.notifyResourceLoaded(ids.getValue("ident_gb"), true)
        assertFalse(pool.wasResourcePlayed(ids.getValue("ident_gb")))
    }
}
