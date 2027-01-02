package com.evofactory.homeboard

import android.content.Context
import android.graphics.*
import android.util.LruCache
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import kotlin.math.pow
import kotlin.math.sin

// Layout coordinates are widescreen. The entire picture, text included, shares one anamorphic SD pass.
internal const val WIDTH = 854f
internal const val HEIGHT = 480f
private const val TILE_W = 171f
private const val TILE_H = 92f
private const val PAGE_W = 720f

internal fun Paint.fill(argb: Long): Paint = apply {
    shader = null
    style = Paint.Style.FILL
    color = argb.toInt()
}

internal fun Paint.line(argb: Long, width: Float): Paint = fill(argb).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
}

internal fun Paint.shade(gradient: Shader): Paint = fill(0xffffffff).apply { shader = gradient }

internal fun gradient(top: Float, bottom: Float, vararg colors: Long) =
    LinearGradient(0f, top, 0f, bottom, IntArray(colors.size) { colors[it].toInt() }, null, Shader.TileMode.CLAMP)

// A shallow bow along all four edges, including the near-flat stretches between corners.
private val screen = Path().apply {
    moveTo(85.5f, 0f)
    cubicTo(12f, 0f, 7f, 0f, 3f, 7f)
    cubicTo(-1f, 14f, -1f, 78f, 3f, 85f)
    cubicTo(7f, 92f, 12f, 92f, 85.5f, 92f)
    cubicTo(159f, 92f, 164f, 92f, 168f, 85f)
    cubicTo(172f, 78f, 172f, 14f, 168f, 7f)
    cubicTo(164f, 0f, 159f, 0f, 85.5f, 0f)
    close()
}

internal class ChannelRenderer(context: Context) {
    private val frame = createBitmap(640, 480)
    private var firstDraw = -1L
    private val sd = Canvas(frame).apply { scale(frame.width / WIDTH, frame.height / HEIGHT) }
    private val target = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val chrome = ChannelChrome(android.text.format.DateFormat.is24HourFormat(context))
    private val forecast = ForecastRenderer()
    private val openings = BannerOpenings(context)
    private class Logo(val bitmap: Bitmap, val width: Float, val background: Long)
    private val logos = LiveChannel.entries.associateWith {
        fun logo(id: Int, width: Float, background: Long = 0xffffffff) =
            Logo(BitmapFactory.decodeResource(context.resources, id), width, background)
        when (it) {
            LiveChannel.NHK -> logo(R.drawable.channel_nhk, 467f)
            LiveChannel.RT -> logo(R.drawable.channel_rt, 386f, 0xff77bc1f)
            LiveChannel.SKY -> logo(R.drawable.channel_sky, 458f, 0xffdeeffb)
            LiveChannel.GB -> logo(R.drawable.channel_gb, 504f)
            LiveChannel.EURONEWS -> logo(R.drawable.channel_euronews, 531f, 0xff0172f1)
        }
    }
    // Bilinear sampling alone drops strokes in lettering reduced by a factor of five or more.
    private val thumbnails = object : LruCache<Bitmap, Bitmap>(40) {
        override fun create(key: Bitmap): Bitmap {
            var bitmap = key
            while (bitmap.width > 200) {
                bitmap = Bitmap.createScaledBitmap(bitmap, bitmap.width / 2, maxOf(1, bitmap.height / 2), true)
            }
            return bitmap
        }
    }
    private val shaders = object : LruCache<Bitmap, BitmapShader>(40) {
        override fun create(key: Bitmap) = BitmapShader(key, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    private val glass = gradient(0f, TILE_H, 0x30ffffff, 0x05ffffff, 0x00ffffff, 0x10002543)
    private val backdrop = gradient(0f, 320f, 0xffe0f6ff, 0xffffffff, 0xffbfdef2)
    private val emptySlot = createBitmap(128, 92).apply {
        val rng = java.util.Random(6)
        val pixels = IntArray(width * height) {
            val y = it / width
            val l = 202 + y / 5 + (if (y % 4 == 1) 5 else 0) + rng.nextInt(11) - 5
            Color.rgb(l, l, l + 1)
        }
        setPixels(pixels, 0, width, 0, 0, width, height)
    }

    private var stillPreview: InstalledApp? = null
    private var stillImage: TileImage? = null
    private var stillStart = false

    fun draw(canvas: Canvas, width: Int, height: Int, menu: ChannelMenu, now: Long, wallTime: Long,
             picture: BannerPicture = BannerPicture.OPENING) {
        if (firstDraw < 0) firstDraw = now
        val t = menu.progress(now)
        // After the arrows settle, plain app previews can keep presenting the same SD frame.
        val app = menu.app(menu.selected)
        val still = app != null && menu.opening && t == 1f && menu.startingAt == null &&
            menu.bannerAge(now) >= 184 && appOpening(app.key) == null && picture != BannerPicture.VIDEO
        if (still && stillPreview == app && stillStart == menu.start && stillImage === menu.image(menu.selected)) {
            present(canvas, width, height)
            return
        }
        stillPreview = if (still) app else null
        stillImage = if (still) menu.image(menu.selected) else null
        stillStart = menu.start
        if (menu.selected == FORECAST && (t > 0f || menu.forecast != null)) {
            forecast.clock(wallTime, menu.forecast?.globe, now, menu.weather)
        }
        menu.forecast?.let {
            forecast.draw(sd, it, menu.weather, now)
            present(canvas, width, height)
            return
        }
        // Match the six-line margins of the widescreen Forecast picture.
        if (t == 1f || firstDraw == now) sd.drawColor(Color.BLACK)
        sd.withSave {
            translate(0f, 6f)
            scale(1f, 468f / HEIGHT)
            clipRect(0f, 0f, WIDTH, HEIGHT)
            drawMenu(menu, now, wallTime, t, picture)
        }
        val age = now - firstDraw
        if (!menu.returning && age < START_FADE_MS) {
            sd.drawColor(Color.argb(1f - age / START_FADE_MS.toFloat(), 0f, 0f, 0f))
        }
        present(canvas, width, height, picture == BannerPicture.VIDEO)
    }

    private fun drawMenu(menu: ChannelMenu, now: Long, wallTime: Long, t: Float, picture: BannerPicture) {
        val s = ease(t)
        // Perspective zoom measured over 27 frame intervals. The background shares the tile's camera.
        val zoom = s / (4.55f * (1f - s) + s)
        val slot = menu.selected % PAGE
        val x = 72f + slot % 4 * 180f
        val y = 41f + slot / 4 * 101f
        val left = x + (12f - x) * zoom
        val top = y + (9f - y) * zoom
        val w = TILE_W + (830f - TILE_W) * zoom
        val h = TILE_H + (462f - TILE_H) * zoom
        val seconds = (now % 86400000) / 1000f
        if (t < 1f) sd.withSave {
            // Avoid sampling the area covered by the opaque centre of the panel.
            if (t > 0f) clipOutRect(left + w * .08f, top + h * .08f, left + w * .92f, top + h * .92f)
            translate(left, top)
            scale(w / TILE_W, h / TILE_H)
            translate(-x, -y)
            if (t == 0f) grid(menu, now, wallTime, seconds, false)
            else {
                // The grid moves as one plane behind the growing panel.
                prepareSurface(menu, wallTime, zooming = true)
                target.set(0f, 0f, WIDTH, HEIGHT)
                // Filter lettering while visible. Past this point the backdrop is mostly black.
                drawBitmap(surface, null, target, if (s < .35f) paint.fill(0xffffffff) else blit)
            }
        }
        if (t > 0f) sd.withSave {
            drawColor(Color.argb(1f - (1f - s).pow(2.25f), 0f, 0f, 0f))
            // The panel grows vertically a little ahead of the grid camera.
            val extra = 10f * (1f - zoom) * ease(t / .35f)
            translate(left, top - extra * (.25f + .2f * (slot / 4)))
            scale(w / TILE_W, (h + extra) / TILE_H)
            clipPath(screen)
            // On return, shrink the channel artwork directly into its slot.
            if (menu.returning) {
                ident(menu, menu.selected, seconds)
                return@withSave
            }
            // The ident darkens behind a complete banner. The buttons fade in at their
            // final position within the screen, even in the earliest zoom frames.
            if (t < 1f) {
                ident(menu, menu.selected, seconds)
                drawColor(Color.argb(s, 0f, 0f, 0f))
                saveLayerAlpha(0f, 0f, TILE_W, TILE_H, (255 * s).toInt())
            }
            scale(TILE_W / 830f, TILE_H / 462f)
            withSave {
                clipRect(0f, 0f, 830f, 348f)
                if (picture == BannerPicture.VIDEO && t == 1f) {
                    drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                } else {
                    translate(415f, 174f)
                    scale(830f / 560f, 830f / 560f)
                    val age = if (picture == BannerPicture.OPENING) menu.bannerAge(now) else Long.MAX_VALUE
                    artwork(menu, menu.selected, seconds, age)
                }
            }
            chrome.panel(this, menu, now)
            if (t < 1f) restore()
        }
        if (t > 0f && !menu.returning) chrome.previewArrows(sd, menu, t, now)
        val fade = menu.startFade(now)
        if (fade > 0f) sd.drawColor(Color.argb(fade, 0f, 0f, 0f))
    }

    fun present(canvas: Canvas, width: Int, height: Int, video: Boolean = false) {
        val scale = minOf(width / WIDTH, height / HEIGHT)
        val dx = (width - WIDTH * scale) / 2f
        val dy = (height - HEIGHT * scale) / 2f
        target.set(dx, dy, width - dx, height - dy)
        if (!video) canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(frame, null, target, paint.fill(0xffffffff))
    }

    private fun Canvas.tile(menu: ChannelMenu, index: Int, seconds: Float) {
        withSave {
            clipPath(screen)
            if (index >= menu.size) {
                target.set(0f, 0f, TILE_W, TILE_H)
                drawBitmap(emptySlot, null, target, paint.fill(0xffffffff))
            } else ident(menu, index, seconds)
        }
        drawPath(screen, paint.line(0xffb6b6b6, 1.9f))
    }

    // Two pages share a ring of tile images. Keep the subpixel origin of each
    // resting slot so small lettering doesn't go through a second resize.
    private class Slot {
        val bitmap = createBitmap(132, 96)
        val canvas = Canvas(bitmap)
        var index = -1
        var app: InstalledApp? = null
        var image: TileImage? = null
    }
    private val slots = arrayOfNulls<Slot>(2 * PAGE)
    private val sx = 640f / WIDTH
    private val sy = 468f / HEIGHT

    private fun Canvas.cachedTile(menu: ChannelMenu, index: Int, x: Float, y: Float) {
        val i = index % slots.size
        val slot = slots[i] ?: Slot().also { slots[i] = it }
        val app = menu.app(index)
        val image = menu.image(index)
        val dx = 2f + (72f + index % 4 * 180f) * sx % 1f
        val dy = 2f + y * sy % 1f
        if (slot.index != index || slot.app != app || slot.image !== image) {
            slot.index = index
            slot.app = app
            slot.image = image
            slot.bitmap.eraseColor(Color.TRANSPARENT)
            slot.canvas.withSave {
                translate(dx, dy)
                scale(sx, sy)
                tile(menu, index, 0f)
            }
        }
        val left = x - dx / sx
        val top = y - dy / sy
        target.set(left, top, left + 132 / sx, top + 96 / sy)
        drawBitmap(slot.bitmap, null, target, blit)
    }

    private val blit = Paint().apply { isFilterBitmap = false }
    private val surface = createBitmap(640, 468).apply { setHasAlpha(false) }
    private val background = Canvas(surface).apply { scale(sx, sy) }
    private var surfacePage = -1
    private var unread = false
    private var shortcut: Shortcut? = null
    private var minute = -1L
    private var colon = false

    private var sliding = false
    private var omitted = -1
    private var weather: ForecastData? = null
    private val images = arrayOfNulls<TileImage>(PAGE)
    private var revision = -1

    private fun prepareSurface(menu: ChannelMenu, wallTime: Long, zooming: Boolean, slide: Boolean = false) {
        val blink = zooming && wallTime % 1000 < 600
        val skip = if (zooming) menu.selected else -1
        if (slide == sliding && surfacePage == menu.page && shortcut == menu.shortcut && unread == menu.unread && minute == wallTime / 60000 &&
            colon == blink && omitted == skip && (!zooming || revision == menu.revision &&
                weather === menu.weather && images.indices.all { images[it] === menu.image(menu.page * PAGE + it) })) return
        sliding = slide
        surfacePage = menu.page
        unread = menu.unread
        shortcut = menu.shortcut
        minute = wallTime / 60000
        colon = blink
        omitted = skip
        chrome.surface(background, menu, wallTime)
        if (!slide) chrome.overlay(background, menu, menu.page.toFloat(), blink)
        if (zooming) {
            revision = menu.revision
            weather = menu.weather
            for (i in images.indices) images[i] = menu.image(menu.page * PAGE + i)
            background.grid(menu, menu.focusTime, wallTime, (menu.focusTime % 86400000) / 1000f, true)
        }
    }

    private fun Canvas.grid(menu: ChannelMenu, now: Long, wallTime: Long, seconds: Float, zooming: Boolean) {
        val page = if (zooming) menu.page.toFloat() else menu.pagePosition(now)
        val age = now - menu.focusTime
        if (!zooming) {
            prepareSurface(menu, wallTime, zooming = false, slide = page != menu.page.toFloat())
            target.set(0f, 0f, WIDTH, HEIGHT)
            drawBitmap(surface, null, target, blit)
            if (page != menu.page.toFloat()) {
                chrome.overlay(this, menu, page, wallTime % 1000 < 600)
            } else if (menu.shortcut == null && wallTime % 1000 < 600) chrome.colon(this, 427f)
        }
        val first = maxOf(0, page.toInt() - 1)
        val last = minOf(menu.lastPage, page.toInt() + 2)
        for (p in first..last) {
            for (column in 0..3) {
                val x = 72f + column * 180f + (p - page) * PAGE_W
                if (x < -TILE_W || x > WIDTH) continue
                for (row in 0..2) {
                    val index = p * PAGE + row * 4 + column
                    if (index == menu.selected && zooming) continue
                    val focus = when {
                        zooming || menu.shortcut != null -> 0f
                        index == menu.selected -> 1f
                        index == menu.previous -> 1f - ease(age / 330f)
                        else -> 0f
                    }
                    val y = 41f + row * 101f
                    if (focus == 0f && index != FORECAST) {
                        cachedTile(menu, index, x, y)
                        continue
                    }
                    withSave {
                        translate(x, y)
                        if (focus > 0) {
                            val grow = 1f + focus * (.018f + .016f * sin(ease(age / 200f) * Math.PI).toFloat())
                            scale(grow, grow, 85.5f, 46f)
                        }
                        tile(menu, index, seconds)
                        if (focus > 0f) {
                            paint.line(0xff3bc5fa, 8f).alpha = (64 * focus).toInt()
                            drawPath(screen, paint)
                            paint.line(0xff58c3ed, 4.5f).alpha = ((210 + 28 * sin(seconds * 3f)) * focus).toInt()
                            drawPath(screen, paint)
                        }
                    }
                }
            }
        }
        val arrowPage = if (page != menu.page.toFloat() && menu.previous >= 0) menu.previous / PAGE else menu.page
        if (arrowPage > 0) chrome.arrow(this, true)
        if (arrowPage < menu.lastPage) chrome.arrow(this, false)
        if (zooming || menu.shortcut != null || age !in 317..2300 || page != menu.page.toFloat()) return
        val label = menu.app(menu.selected)?.label ?: menu.station(menu.selected)?.let { it.title + "  ·  Live" }
            ?: if (menu.selected == menu.homeBoard) "HomeBoard" else "Forecast Channel"
        val fade = ease((age - 317) / 100f) * ease((2300 - age) / 250f)
        type.textSize = 26f
        type.textScaleX = 1f
        val width = minOf(425f, type.measureText(label) + 54f)
        val x = (157f + menu.selected % 4 * 180f).coerceIn(width / 2 + 16, WIDTH - width / 2 - 16)
        val y = 164f + menu.selected % PAGE / 4 * 101f
        val half = width / 2
        paint.fill(0xffffffff).alpha = (246 * fade).toInt()
        drawRoundRect(x - half, y - 22, x + half, y + 22, 22f, 22f, paint)
        paint.line(0xff878787, 1.2f).alpha = (200 * fade).toInt()
        drawRoundRect(x - half, y - 22, x + half, y + 22, 22f, 22f, paint)
        type.fill(0xff525252).alpha = (255 * fade).toInt()
        type.textScaleX = minOf(1f, (width - 36) / type.measureText(label))
        drawText(label, x, y + 9, type)
    }

    private fun Canvas.ident(menu: ChannelMenu, index: Int, seconds: Float) {
        withSave {
            translate(85.5f, 46f)
            scale(TILE_W / 560f, TILE_W / 560f)
            artwork(menu, index, seconds, null)
        }
        drawRect(0f, 0f, TILE_W, TILE_H, paint.shade(glass))
    }

    private fun Canvas.artwork(menu: ChannelMenu, index: Int, seconds: Float, bannerAge: Long?) {
        translate(-280f, -160f)
        if (index == FORECAST) {
            forecast.banner(this, menu.weather, seconds, bannerAge)
            return
        }
        val station = menu.station(index)
        val app = menu.app(index)
        val preview = bannerAge != null
        if (app != null && bannerAge != null) {
            val opening = appOpening(app.key)
            if (opening == AppOpening.IPLAYER) {
                openings.iplayer(this, bannerAge)
                return
            }
            if (opening != null) openings.reveal(this, opening, bannerAge)
        }
        // The moving parts in each live preview use the station logo's own coordinates.
        // NHK's rounded app badge stays separate from its live logo even on the grid.
        val image = if (station != null && (preview || station == LiveChannel.NHK)) null else menu.image(index)
        if (image?.isBanner == true) {
            val source = image.bitmap.asAndroidBitmap()
            val bitmap = if (preview) source else thumbnails[source]
            val inset = app?.key == LiveChannel.NHK.packageName
            val w = (if (preview) 405f else 520f) * (if (inset) .8f else 1f)
            val h = w * bitmap.height / bitmap.width
            target.set(280 - w / 2, 160 - h / 2, 280 + w / 2, 160 + h / 2)
            if (inset) {
                drawRect(0f, 0f, 560f, 320f, paint.shade(backdrop))
                drawBitmap(bitmap, null, target, paint.fill(0xffffffff))
                return
            }
            if (bitmap.hasAlpha()) drawRect(0f, 0f, 560f, 320f, paint.fill(0xff798693))
            // Continue the outermost pixels into the extra width of the open screen.
            withSave {
                translate(target.left, target.top)
                scale(w / bitmap.width, h / bitmap.height)
                val shader = shaders[bitmap]
                drawRect(-bitmap.width.toFloat(), -100f, 2f * bitmap.width, 2f * bitmap.height, paint.shade(shader))
            }
        } else if (station != null) {
            val logo = logos.getValue(station)
            val w = if (preview) logo.width * .81f else logo.width
            val h = w * logo.bitmap.height / logo.bitmap.width
            drawRect(0f, 0f, 560f, 320f, paint.fill(logo.background))
            target.set(280 - w / 2, 160 - h / 2, 280 + w / 2, 160 + h / 2)
            if (bannerAge != null && bannerAge < 800) {
                openings.station(this, station, logo.bitmap, target, bannerAge)
            } else {
                drawBitmap(if (preview) logo.bitmap else thumbnails[logo.bitmap], null, target, paint.fill(0xffffffff))
            }
        } else {
            val label = app?.label ?: "HomeBoard"
            drawRect(0f, 0f, 560f, 320f, paint.shade(backdrop))
            if (image != null) {
                val radius = if (preview) 70f else 86f
                val y = if (preview) 129f else 122f
                target.set(280 - radius, y - radius, 280 + radius, y + radius)
                drawBitmap(image.bitmap.asAndroidBitmap(), null, target, paint.fill(0xffffffff))
            }
            type.textSize = if (preview) 46f else 61f
            type.textScaleX = 1f
            type.textScaleX = minOf(1f, 470 / type.measureText(label))
            drawText(label, 280f, if (image == null) 182f else if (preview) 251f else 280f, type.fill(0xff264460))
        }
    }
}
