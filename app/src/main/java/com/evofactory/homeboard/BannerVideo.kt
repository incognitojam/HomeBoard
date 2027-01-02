package com.evofactory.homeboard

import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.SystemClock.uptimeMillis
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import java.io.IOException
import kotlin.math.roundToInt

internal enum class BannerPicture { OPENING, VIDEO, STILL }

/** One local movie behind the menu's transparent picture area. The menu owns audio focus. */
internal class BannerVideo(private val host: ChannelView) {
    var selected: Int? = null
        private set
    private var texture: TextureView? = null
    private var output: Surface? = null
    private var player: MediaPlayer? = null
    private var hasFocus = false
    private var ready = false
    private var playing = false
    private var aspect = 16f / 9f
    private var startAt = 0L
    var picture = BannerPicture.OPENING
        private set

    fun sync(next: Int?, focused: Boolean) {
        if (!host.active) return finish()
        hasFocus = focused
        if (selected == next && (next == null || startAt == host.menu.bannerAt)) {
            return updatePlayback()
        }
        finish()
        selected = next
        if (next == null) {
            picture = BannerPicture.OPENING
            return
        }
        picture = BannerPicture.STILL
        startAt = host.menu.bannerAt
        aspect = 16f / 9f
        val view = TextureView(host.context)
        texture = view
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                // TextureView can create its surface during draw. A failed prepare removes the view.
                host.post { if (texture === view && !surface.isReleased) prepare(next, surface) }
            }
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                if (texture === view) finish(surfaceDestroyed = true)
                return true
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) = Unit
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                if (texture === view && playing && picture != BannerPicture.VIDEO) {
                    picture = BannerPicture.VIDEO
                    host.invalidate()
                }
            }
        }
        host.addView(view, bounds())
    }

    // The SD frame is letterboxed, and the menu has an additional six-line inset at each edge.
    private fun bounds(): FrameLayout.LayoutParams {
        val scale = minOf(host.width / WIDTH, host.height / HEIGHT)
        val height = minOf(348f * 468f / HEIGHT, 830f / aspect) * scale
        val centerY = host.height / 2f + (9f + 174f - HEIGHT / 2f) * 468f / HEIGHT * scale
        return FrameLayout.LayoutParams(
            (height * aspect).roundToInt(), height.roundToInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply { topMargin = (centerY - height / 2f).roundToInt() }
    }

    fun resize() {
        texture?.layoutParams = bounds()
    }

    private fun fit(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val ratio = width.toFloat() / height
        if (aspect == ratio) return
        aspect = ratio
        resize()
    }

    private fun prepare(id: Int, surface: SurfaceTexture) {
        try {
            val media = MediaPlayer()
            player = media
            media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            output = Surface(surface)
            media.setSurface(output)
            media.setVolume(.28f, .28f)
            media.setOnErrorListener { source, _, _ ->
                if (source === player) finish()
                true
            }
            media.setOnCompletionListener { if (it === player) finish() }
            media.setOnVideoSizeChangedListener { source, w, h -> if (source === player) fit(w, h) }
            media.setOnPreparedListener {
                if (it !== player) return@setOnPreparedListener
                fit(it.videoWidth, it.videoHeight)
                host.postDelayed(start, (startAt - uptimeMillis()).coerceAtLeast(0))
            }
            media.setDataSource(host.context, Uri.parse("android.resource://${host.context.packageName}/$id"))
            media.prepareAsync()
        } catch (_: IOException) {
            finish()
        } catch (_: RuntimeException) {
            finish()
        }
    }

    private val start = Runnable {
        ready = true
        updatePlayback()
    }

    private fun updatePlayback() {
        val media = player ?: return
        if (!ready || playing == hasFocus) return
        try {
            if (hasFocus) media.start() else media.pause()
            playing = hasFocus
        } catch (_: IllegalStateException) {
            finish()
        }
    }

    fun finish(surfaceDestroyed: Boolean = false) {
        val view = texture ?: return
        // Keep the selected ID after completion so moving between Menu and Start never replays it.
        host.removeCallbacks(start)
        ready = false
        playing = false
        picture = BannerPicture.STILL
        val media = player
        player = null
        media?.release()
        output?.release()
        output = null
        texture = null
        view.surfaceTextureListener = null
        // The decoder must let go before the surface dies, but the child list can be mid-traversal.
        if (surfaceDestroyed) host.post { host.removeView(view) } else host.removeView(view)
        host.invalidate()
    }
}
