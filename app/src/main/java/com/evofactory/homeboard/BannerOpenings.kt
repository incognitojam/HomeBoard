package com.evofactory.homeboard

import android.content.Context
import android.graphics.*
import androidx.core.graphics.withSave

internal enum class AppOpening(val cue: Cue) {
    IPLAYER(Cue.IPLAYER), NETFLIX(Cue.NETFLIX), YOUTUBE(Cue.YOUTUBE), ITVX(Cue.ITVX), FOUR(Cue.FOUR),
    SPOTIFY(Cue.SPOTIFY), JELLYFIN(Cue.JELLYFIN), PLEX(Cue.PLEX), DISNEY(Cue.DISNEY), PRIME(Cue.PRIME)
}

internal fun appOpening(pkg: String): AppOpening? = when (pkg) {
    "bbc.iplayer.android" -> AppOpening.IPLAYER
    "com.netflix.ninja", "com.netflix.mediaclient" -> AppOpening.NETFLIX
    "com.google.android.youtube.tv",
    "org.smarttube.stable", "org.smarttube.beta", "app.smarttube.fdroid", "org.smarttube.fdroid",
    "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta" -> AppOpening.YOUTUBE
    "air.ITVMobilePlayer", "com.itv.itvplayer" -> AppOpening.ITVX
    "com.channel4.ondemand" -> AppOpening.FOUR
    "com.spotify.tv.android" -> AppOpening.SPOTIFY
    "org.jellyfin.androidtv" -> AppOpening.JELLYFIN
    "com.plexapp.android" -> AppOpening.PLEX
    "com.disney.disneyplus" -> AppOpening.DISNEY
    "com.amazon.amazonvideo.livingroom" -> AppOpening.PRIME
    else -> null
}

// Motion is driven by the current preview's clock. There are no queued animations
// to finish when the viewer skips a channel, starts it or backs out.
internal class BannerOpenings(context: Context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val source = RectF()

    private fun Long.phase(start: Int, duration: Int) = ease((this - start) / duration.toFloat())

    fun station(c: Canvas, channel: LiveChannel, bitmap: Bitmap, rect: RectF, age: Long) = c.withSave {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        translate(rect.left, rect.top)
        scale(rect.width() / w, rect.height() / h)
        source.set(0f, 0f, w, h)
        // Leave the filtered outer edge of the bitmap intact. Clip only the inner seams.
        fun part(left: Float = -4f, top: Float = -4f, right: Float = w + 4, bottom: Float = h + 4,
                 dx: Float = 0f, dy: Float = 0f, opacity: Float = 1f) {
            if (opacity <= 0f) return
            withSave {
                translate(dx, dy)
                clipRect(left, top, right, bottom)
                paint.fill(0xffffffff).alpha = (opacity * 255).toInt()
                drawBitmap(bitmap, null, source, paint)
            }
        }

        // The cuts are in pixels of the original, unscaled broadcaster artwork.
        when (channel) {
            LiveChannel.NHK -> {
                val title = age.phase(-70, 360)
                part(bottom = 97f, dy = -9f * (1f - title), opacity = title)
                part(top = 97f, right = (w + 4) * age.phase(65, 590))
            }
            LiveChannel.SKY -> {
                val left = age.phase(-70, 550)
                val right = age.phase(10, 550)
                part(right = 283f, dx = -98f * (1f - left), opacity = age.phase(-80, 255))
                part(left = 283f, dx = 98f * (1f - right), opacity = age.phase(0, 255))
            }
            LiveChannel.RT -> {
                val edge = 1000f * age.phase(-100, 500) - 220f
                path.rewind()
                path.moveTo(edge, 0f)
                path.lineTo(800f, 0f)
                path.lineTo(800f, h)
                path.lineTo(edge - 85f, h)
                path.close()
                drawPath(path, paint.fill(0xffe5f3d0))
                part(opacity = age.phase(400, 330))
            }
            LiveChannel.GB -> {
                val blue = age.phase(-80, 490)
                val navy = age.phase(15, 485)
                val red = age.phase(105, 535)
                part(right = 168f, dx = -65f * (1f - blue), opacity = blue)
                part(left = 168f, right = 285f, dy = 45f * (1f - navy), opacity = navy)
                part(left = 285f, dx = 65f * (1f - red), opacity = red)
            }
            LiveChannel.EURONEWS -> {
                val dot = age.phase(-55, 220)
                val settle = age.phase(165, 180)
                val first = age.phase(140, 385)
                val second = age.phase(250, 410)
                part(bottom = 322f, dy = -30f * (1f - first), opacity = first)
                part(top = 322f, right = 506f, dy = 30f * (1f - second), opacity = second)
                if (settle < 1f) {
                    drawCircle(531f, 407f, 19.5f * dot * (1.45f - .45f * settle), paint.fill(0xfffefefe))
                } else part(left = 506f, top = 322f)
            }
        }
    }

    private val bbc = BitmapFactory.decodeResource(context.resources, R.drawable.channel_iplayer)
    private val bbcBounds = RectF(168f, 111f, 392f, 164.5f)
    private val charcoal = gradient(42f, 177f, 0xff2d2d2d, 0xff000000)
    private val play = Path().apply {
        moveTo(277f, 124f)
        lineTo(294f, 137f)
        lineTo(277f, 150f)
        close()
    }
    private val bbcInk = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        // The two halves of the printed mark use paper whites of 255 and 253.
        // Map both to black for SCREEN blending, keeping the pink ink.
        val ink = 255f / 253f
        colorFilter = ColorMatrixColorFilter(floatArrayOf(
              0f, -ink,  0f, 0f, 255f,
            -ink,   0f,  0f, 0f, 255f,
            -ink, -ink, ink, 0f, 255f,
              0f,   0f,  0f, 1f,   0f,
        ))
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val caption = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 15.5f
        textScaleX = 300f / measureText("MAKING THE UNMISSABLE UNMISSABLE")
    }
    private val pinkX = 130f + caption.measureText("MAKING THE UNMISSABLE ")
    private val wordWidth = caption.measureText("UNMISSABLE") + 3f

    fun iplayer(c: Canvas, age: Long) = with(c) {
        drawRect(0f, 0f, 560f, 320f, paint.shade(charcoal))
        val mark = age.phase(165, 275)
        if (mark < 1f) {
            paint.fill(0xffaaaaaa).alpha = (255 * age.phase(20, 100) * (1f - age.phase(165, 95))).toInt()
            drawPath(play, paint)
        }
        withSave {
            clipRect(168f, 111f, 272f + 120f * mark, 165f)
            bbcInk.alpha = (255 * age.phase(0, 135)).toInt()
            drawBitmap(bbc, null, bbcBounds, bbcInk)
        }
        caption.fill(0xffffffff).alpha = (255 * age.phase(510, 140)).toInt()
        drawText("MAKING THE UNMISSABLE", 130f, 181f, caption)
        val word = age.phase(780, 220)
        if (word > 0f) withSave {
            clipRect(pinkX, 160f, 450f, 195f)
            drawText("UNMISSABLE", pinkX - wordWidth * (1f - word), 181f, caption.fill(0xffff0087))
        }
    }

    // Reveal the installed banner through a mask. The caller clips this to the
    // upper picture and restores the canvas before drawing Menu and Start.
    fun reveal(c: Canvas, opening: AppOpening, age: Long): Unit = with(c) {
        if (age >= 760) return
        val p = age.phase(-55, 710)
        path.rewind()
        val cover = when (opening) {
            AppOpening.NETFLIX -> {
                for (i in 0..6) {
                    val h = 240f * age.phase(50 * kotlin.math.abs(i - 3), 505)
                    val y = if (i % 2 == 0) 40f else 280f - h
                    path.addRect(i * 80f, y, (i + 1) * 80f, y + h, Path.Direction.CW)
                }
                Color.BLACK
            }
            AppOpening.YOUTUBE -> {
                val height = 2f + 119f * age.phase(195, 435)
                path.addRect(0f, 160f - height, 560f * age.phase(110, 500), 160f + height, Path.Direction.CW)
                Color.BLACK
            }
            AppOpening.ITVX -> {
                for (dir in -1..1 step 2) {
                    val x = 120f * dir
                    val d = 401f * p
                    path.moveTo(280f - x - d, 40f)
                    path.lineTo(280f - x + d, 40f)
                    path.lineTo(280f + x + d, 280f)
                    path.lineTo(280f + x - d, 280f)
                    path.close()
                }
                0xff051625.toInt()
            }
            AppOpening.FOUR -> {
                for (i in 0..3) {
                    val width = 560f * age.phase(i * 75 - 45, 490)
                    val x = if (i % 2 == 0) 0f else 560f - width
                    path.addRect(x, 40f + i * 60f, x + width, 100f + i * 60f, Path.Direction.CW)
                }
                0xff15151a.toInt()
            }
            AppOpening.SPOTIFY -> {
                path.addCircle(280f, 160f, 306f * p, Path.Direction.CW)
                0xff092218.toInt()
            }
            AppOpening.JELLYFIN -> {
                path.moveTo(280f, 160f - 640f * p)
                path.lineTo(280f + 520f * p, 160f + 320f * p)
                path.lineTo(280f - 520f * p, 160f + 320f * p)
                path.close()
                0xff11101d.toInt()
            }
            AppOpening.PLEX -> {
                val edge = p * 660f
                path.moveTo(-100f, 40f)
                path.lineTo(edge - 95f, 40f)
                path.lineTo(edge, 160f)
                path.lineTo(edge - 95f, 280f)
                path.lineTo(-100f, 280f)
                path.close()
                Color.BLACK
            }
            AppOpening.DISNEY, AppOpening.PRIME -> {
                val dir = if (opening == AppOpening.DISNEY) 1 else -1
                path.addCircle(280f, 160f + dir * 510f, 387f + p * 310f, Path.Direction.CW)
                0xff081d34.toInt()
            }
            AppOpening.IPLAYER -> return
        }
        withSave {
            clipOutPath(path)
            drawColor(cover)
            if (opening == AppOpening.YOUTUBE) {
                drawRect(0f, 158f, 560f * age.phase(-60, 350), 162f, paint.fill(0xffff0033))
            }
        }
        clipPath(path)
    }
}
