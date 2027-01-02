package com.evofactory.homeboard

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.SoundPool
import android.os.Looper
import android.os.SystemClock.uptimeMillis
import android.view.KeyEvent.*
import android.view.TextureView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowMediaPlayer.State
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w854dp-h480dp-land-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BannerVideoTest {
    private val menu = ChannelMenu()
    private lateinit var board: ChannelView
    private lateinit var audio: ChannelAudio
    private val players = mutableListOf<ShadowMediaPlayer>()
    private val surfaces = mutableListOf<SurfaceTexture>()
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun remote(key: Int, cue: Cue) {
        menu.press(key, uptimeMillis())
        audio.play(cue)
    }

    private fun withVideo(
        sounds: Map<String, Int> = emptyMap(),
        test: (AudioManager.OnAudioFocusChangeListener) -> Unit,
    ) {
        // Robolectric has no hardware video decoder. Drive the surface and player callbacks explicitly.
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(5000, 10) }
        ShadowMediaPlayer.setCreateListener { _, player ->
            ReflectionHelpers.setField(player, "videoWidth", 640)
            ReflectionHelpers.setField(player, "videoHeight", 360)
            players.add(player)
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val manager = shadowOf(activity.getSystemService(AudioManager::class.java))
            manager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            board = ChannelView(activity, menu)
            board.active = true
            activity.setContentView(board)
            val apps = listOf("bbc.iplayer.android", "air.ITVMobilePlayer", "example.other")
            menu.refresh(apps.map { InstalledApp("Test", ComponentName(it, "Activity"), true) }, uptimeMillis(), apps.first())
            val ids = mapOf("banner_iplayer" to 1, "banner_itvx" to 2) + sounds
            audio = ChannelAudio(activity, menu, resource = { ids[it] ?: 0 }, video = board.video)
            audio.enter()
            try {
                remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
                test(manager.lastAudioFocusRequest.listener)
            } finally {
                board.active = false
                audio.release()
                surfaces.forEach { it.release() }
            }
        }
    }

    @Test fun movieReplacesSeparateIdentButKeepsButtonFeedback() = withVideo(
        mapOf("menu_focus" to 3, "ident_itvx" to 4),
    ) {
        val pool = shadowOf(ReflectionHelpers.getField<SoundPool>(audio, "pool"))
        pool.notifyResourceLoaded(3, true)
        // The separate ITVX ident must not even be loaded into SoundPool.
        assertThrows(IllegalArgumentException::class.java) { pool.notifyResourceLoaded(4, true) }
        advance(OPEN_MS)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        val player = supplySurface()
        advance(20)
        assertEquals(State.STARTED, player.state)
        assertFalse(pool.wasResourcePlayed(4))
        assertFalse(pool.wasResourcePlayed(3))
        remote(KEYCODE_DPAD_LEFT, Cue.FOCUS)
        assertTrue(pool.wasResourcePlayed(3))
        assertEquals(State.STARTED, player.state)
    }

    private fun supplySurface(): ShadowMediaPlayer {
        val view = board.getChildAt(0) as TextureView
        val surface = SurfaceTexture(false)
        surfaces.add(surface)
        view.surfaceTextureListener!!.onSurfaceTextureAvailable(surface, 640, 360)
        advance(0)
        return players.last()
    }

    private fun frame() {
        val view = board.getChildAt(0) as TextureView
        view.surfaceTextureListener!!.onSurfaceTextureUpdated(surfaces.last())
    }

    @Test fun videoWaitsForZoomFitsAboveControlsAndPlaysOnceThroughFocusChanges() = withVideo { focus ->
        val player = supplySurface()
        advance(OPEN_MS - 1)
        assertEquals(State.PREPARED, player.state)
        assertEquals(BannerPicture.STILL, board.video.picture)
        advance(1)
        assertEquals(State.STARTED, player.state)
        assertEquals(BannerPicture.STILL, board.video.picture)
        frame()
        assertEquals(BannerPicture.VIDEO, board.video.picture)
        val params = board.getChildAt(0).layoutParams as FrameLayout.LayoutParams
        assertEquals(16f / 9f, params.width.toFloat() / params.height, .005f)
        assertTrue(params.topMargin in 14..16)
        assertTrue(params.topMargin + params.height <= 355)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(State.PAUSED, player.state)
        advance(1200)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(State.STARTED, player.state)
        assertTrue(player.leftVolume > 0)
        remote(KEYCODE_DPAD_LEFT, Cue.FOCUS)
        assertFalse(menu.start)
        advance(4999)
        assertEquals(BannerPicture.VIDEO, board.video.picture)
        advance(1)
        assertEquals(BannerPicture.STILL, board.video.picture)
        assertEquals(State.END, player.state)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        assertTrue(menu.start)
        assertEquals(0, board.childCount)
    }

    @Test fun delayedFocusDefersStartAndPermanentFocusLossReleasesDecoder() = withVideo { focus ->
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        val player = supplySurface()
        advance(OPEN_MS + 50)
        assertEquals(State.PREPARED, player.state)
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(State.STARTED, player.state)
        frame()
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(State.END, player.state)
        assertEquals(BannerPicture.STILL, board.video.picture)
        assertEquals(0, board.childCount)
    }

    @Test fun losingTheSurfaceStopsTheDecoderImmediatelyAndKeepsTheNextClip() = withVideo {
        val player = supplySurface()
        advance(OPEN_MS)
        frame()
        val view = board.getChildAt(0) as TextureView
        assertTrue(view.surfaceTextureListener!!.onSurfaceTextureDestroyed(surfaces.last()))
        assertEquals(State.END, player.state)
        assertEquals(BannerPicture.STILL, board.video.picture)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        advance(1)
        assertEquals(1, board.childCount)
        val next = supplySurface()
        advance(15)
        assertEquals(State.STARTED, next.state)
    }

    @Test fun changingChannelsBackAndStartDiscardPendingOrPlayingClips() = withVideo {
        val first = supplySurface()
        advance(OPEN_MS)
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        assertEquals("air.ITVMobilePlayer", menu.key())
        assertEquals(State.END, first.state)
        val second = supplySurface()
        val latePrepare = second.onPreparedListener
        remote(KEYCODE_DPAD_RIGHT, Cue.FOCUS)
        assertEquals(State.END, second.state)
        assertEquals(0, board.childCount)
        remote(KEYCODE_PAGE_UP, Cue.PAGE)
        val third = supplySurface()
        latePrepare.onPrepared(ReflectionHelpers.getField(second, "player"))
        advance(15)
        assertEquals(State.STARTED, third.state)
        menu.back(uptimeMillis())
        audio.play(Cue.BACK)
        assertEquals(State.END, third.state)
        advance(OPEN_MS)
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        val fourth = supplySurface()
        advance(OPEN_MS)
        remote(KEYCODE_DPAD_CENTER, Cue.START)
        assertNotNull(menu.startingAt)
        assertEquals(State.END, fourth.state)
        assertEquals(0, board.childCount)
    }

    @Test fun badFileRestoresArtworkAndBackgroundingCancelsZoom() = withVideo {
        val bad = supplySurface()
        advance(OPEN_MS)
        bad.invokeErrorListener(1, 0)
        audio.sync()
        assertEquals(BannerPicture.STILL, board.video.picture)
        assertEquals(0, board.childCount)
        menu.back(uptimeMillis())
        audio.play(Cue.BACK)
        advance(OPEN_MS)
        remote(KEYCODE_DPAD_CENTER, Cue.OPEN)
        val pending = supplySurface()
        advance(60)
        board.active = false
        audio.leave()
        advance(OPEN_MS)
        assertEquals(State.END, pending.state)
        assertEquals(0, board.childCount)
        board.active = true
        audio.enter()
        assertEquals(0, board.childCount)
        assertEquals(BannerPicture.STILL, board.video.picture)
    }

    @Test fun onlyThePictureIsTransparentAndControlsSurviveTheVideo() = withVideo {
        val renderer = ChannelRenderer(board.context)
        val frame = Bitmap.createBitmap(854, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        renderer.draw(canvas, 854, 480, menu, menu.openedAt, 0L)
        val now = menu.bannerAt + 1500
        fun draw(picture: BannerPicture) {
            frame.eraseColor(Color.MAGENTA)
            renderer.draw(canvas, 854, 480, menu, now, 0L, picture)
        }
        draw(BannerPicture.OPENING)
        val artwork = frame.getPixel(427, 185)
        val footer = frame.getPixel(568, 395)
        val arrow = frame.getPixel(43, 188)
        draw(BannerPicture.VIDEO)
        assertEquals(Color.MAGENTA, frame.getPixel(427, 185))
        assertEquals(footer, frame.getPixel(568, 395))
        assertEquals(arrow, frame.getPixel(43, 188))
        assertNotEquals(Color.MAGENTA, arrow)
        assertNotEquals(Color.MAGENTA, footer)
        assertEquals(Color.BLACK, frame.getPixel(14, 16))
        draw(BannerPicture.OPENING)
        assertNotEquals(Color.MAGENTA, artwork)
        assertEquals(artwork, frame.getPixel(427, 185))
    }
}
