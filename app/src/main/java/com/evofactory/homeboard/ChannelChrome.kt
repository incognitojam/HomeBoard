package com.evofactory.homeboard

import android.graphics.*
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal class ChannelChrome(private val use24Hour: Boolean) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val ivory = LinearGradient(0f, 0f, WIDTH, 0f, intArrayOf(0xffe4e4e4.toInt(), 0xffeeeeee.toInt(), 0xffe4e4e4.toInt()), null, Shader.TileMode.CLAMP)
    private val metal = gradient(348f, 480f, 0xffcccdd2, 0xffd8d9de, 0xffcecfd6)
    // Only the offset changes during paging. Rasterise the broad soft shadow once.
    private fun lip() = createBitmap(720, 144).also { bitmap ->
        val edge = Path().apply {
            moveTo(-400f, 348f)
            lineTo(-295f, 348f)
            cubicTo(-229f, 348f, -199f, 398f, -120f, 398f)
            lineTo(120f, 398f)
            cubicTo(199f, 398f, 229f, 348f, 295f, 348f)
            lineTo(400f, 348f)
            lineTo(400f, 290f)
            lineTo(-400f, 290f)
        }
        with(Canvas(bitmap)) {
            translate(360f, -336f)
            paint.fill(0xffededed)
            paint.setShadowLayer(34f, 0f, 11f, 0x43000012)
            drawPath(edge, paint)
            paint.clearShadowLayer()
            withSave {
                clipPath(edge)
                paint.line(0x60ffffff, 1f)
                for (i in 87..99) drawLine(-360f, i * 4f + 1, 360f, i * 4f + 1, paint)
            }
            drawPath(edge, paint.line(0xff41c0eb, 2f))
        }
    }
    // The lip only translates during a slide. Filter it once at the SD raster size.
    private val edge = createBitmap(540, 130).also {
        Canvas(it).apply {
            translate(-50f, -338f)
            scale(640f / WIDTH, 468f / HEIGHT)
            paint.isFilterBitmap = true
            drawBitmap(lip(), 67f, 336f, paint.fill(0xffffffff))
        }
    }
    private val field = createBitmap(640, 347).also { bitmap ->
        with(Canvas(bitmap)) {
            scale(640 / WIDTH, 1f)
            drawRect(0f, 0f, WIDTH, 347f, paint.shade(ivory))
            paint.line(0x60ffffff, 1f)
            for (i in 0..86) drawLine(0f, i * 4f + 1, WIDTH, i * 4f + 1, paint)
        }
    }
    private val bounds = RectF(0f, 0f, WIDTH, 347f)
    private val lens = RadialGradient(-6f, -8f, 47f, intArrayOf(0xfff5f6f6.toInt(), 0xffe1e2e3.toInt(), 0xffb9bdc3.toInt()), null, Shader.TileMode.CLAMP)
    private val arrow = Path().apply {
        moveTo(-10f, -21f)
        quadTo(-9f, -23f, 13f, -1f)
        quadTo(14f, 0f, 13f, 1f)
        quadTo(-9f, 23f, -10f, 21f)
        quadTo(-4f, 0f, -10f, -21f)
    }
    private val ice = gradient(-22f, 22f, 0xff54a2ef, 0xffbdfbff, 0xff409ce9)
    private val segments = intArrayOf(0x3f, 0x06, 0x5b, 0x4f, 0x66, 0x6d, 0x7d, 0x07, 0x7f, 0x6f)
    private val dateFormat = SimpleDateFormat("EEE  " + android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "Md"), Locale.UK)
    private val timeFormat = SimpleDateFormat(if (use24Hour) "HHmm" else "hhmma", Locale.US)
    private var minute = -1L
    private var date = ""
    private var time = ""
    private var meridiem = ""

    fun surface(c: Canvas, menu: ChannelMenu, millis: Long) = with(c) {
        if (minute != millis / 60000) {
            minute = millis / 60000
            dateFormat.timeZone = TimeZone.getDefault()
            timeFormat.timeZone = dateFormat.timeZone
            val now = Date(millis)
            date = dateFormat.format(now)
            time = timeFormat.format(now)
            meridiem = if (use24Hour) "" else time.takeLast(2)
        }
        drawRect(0f, 0f, WIDTH, HEIGHT, paint.shade(metal))
        dock(78f, true, menu.shortcut == Shortcut.Settings)
        dock(776f, false, menu.shortcut == Shortcut.Messages, menu.unread)
        drawRoundRect(160f, 398f, 193f, 441f, 4f, 4f, paint.fill(0xffa4a6a9))
        drawRoundRect(162f, 400f, 190f, 437f, 3f, 3f, paint.fill(0xffeeeeef))
        drawRect(163f, 406f, 189f, 430f, paint.fill(0xffffffff))
        type.textSize = 19f
        drawText((menu.page + 1).toString(), 176f, 425f, type.fill(0xff8a8c8e))

        paint.fill(0xffffffff)
        paint.isFilterBitmap = true
        drawBitmap(field, null, bounds, paint)
    }

    fun overlay(c: Canvas, menu: ChannelMenu, page: Float, blink: Boolean) = c.withSave {
        clipRect(0f, 347f, WIDTH, HEIGHT)
        paint.fill(0xffffffff)
        withSave {
            scale(WIDTH / 640f, HEIGHT / 468f)
            paint.isFilterBitmap = false
            for (i in page.toInt() - 1..page.toInt() + 1) {
                drawBitmap(edge, 50f + (i - page) * 720f * 640f / WIDTH, 338f, paint)
            }
        }
        for (i in page.toInt()..page.toInt() + 1) withSave {
            // The clock travels farther than the 720px grid. Halfway through the slide
            // the outgoing digits have already cleared the edge of the screen.
            translate(427f + (i - page) * 984f, 0f)
            if (menu.shortcut == null) {
                clock()
                if (blink) colon(this, 0f)
            } else {
                type.textSize = 29f
                drawText(if (menu.shortcut == Shortcut.Settings) "Settings" else "Messages", 0f, 384f, type.fill(0xff32b8e8))
            }
        }
        type.textSize = 35f
        drawText(date, 427f, 435f, type.fill(0xff737477))
    }

    fun colon(canvas: Canvas, x: Float) {
        canvas.drawCircle(x + 1f, 363f, 2.7f, paint.fill(0xff99999b))
        canvas.drawCircle(x + 1f, 376f, 2.7f, paint)
    }

    private fun Canvas.clock() {
        paint.line(0xff99999b, 4.5f)
        paint.strokeCap = Paint.Cap.ROUND
        for (i in 0..3) {
            if (!use24Hour && i == 0 && time[i] == '0') continue
            val x = -59f + 29f * i + if (i >= 2) 13f else 0f
            val mask = segments[time[i] - '0']
            if (mask and 1 != 0) drawLine(x + 4, 353f, x + 15, 353f, paint)
            if (mask and 2 != 0) drawLine(x + 19, 357f, x + 19, 365f, paint)
            if (mask and 4 != 0) drawLine(x + 19, 373f, x + 19, 381f, paint)
            if (mask and 8 != 0) drawLine(x + 4, 385f, x + 15, 385f, paint)
            if (mask and 16 != 0) drawLine(x, 373f, x, 381f, paint)
            if (mask and 32 != 0) drawLine(x, 357f, x, 365f, paint)
            if (mask and 64 != 0) drawLine(x + 4, 369f, x + 15, 369f, paint)
        }
        paint.strokeCap = Paint.Cap.BUTT
        type.textSize = 20f
        drawText(meridiem, 92f, 387f, type.fill(0xff99999b))
    }

    private fun Canvas.dock(x: Float, settings: Boolean, focused: Boolean, unread: Boolean = false) = withSave {
        translate(x, 404f)
        val offset = if (settings) -160f else -54f
        drawRoundRect(offset, -47f, offset + 214, 55f, 52f, 52f, paint.line(0x22121728, 5f))
        drawRoundRect(offset, -51f, offset + 214, 51f, 51f, 51f, paint.line(0x55ffffff, 4f))
        if (unread) {
            paint.fill(0xff32caff).setShadowLayer(16f, 0f, 0f, 0xff00baff.toInt())
            drawCircle(0f, 0f, 44f, paint)
            paint.clearShadowLayer()
        }
        if (focused) scale(1.12f, 1.12f)
        drawCircle(0f, 0f, 39f, paint.shade(lens))
        drawCircle(0f, 0f, 39f, paint.line(if (focused) 0xff07b9ff else 0xff64c6e5, if (focused) 5f else 2f))
        if (settings) {
            drawCircle(0f, 0f, 11f, paint.line(0xff939497, 8f))
            paint.fill(0xff939497)
            repeat(8) {
                drawRoundRect(-3.5f, -19f, 3.5f, -12f, 1.5f, 1.5f, paint)
                rotate(45f)
            }
        } else {
            drawRoundRect(-21f, -14f, 21f, 14f, 3f, 3f, paint.fill(if (unread) 0xff009eda else 0xff939497))
            drawLine(-21f, -7f, 0f, 4f, paint.line(0xffeeeeef, 2.5f))
            drawLine(0f, 4f, 21f, -7f, paint)
        }
        rotate(-37f)
        drawOval(-28f, -33f, 28f, -6f, paint.fill(0x50ffffff))
    }

    fun arrow(c: Canvas, left: Boolean, shift: Float = 0f) = c.withSave {
        val x = 43f - shift
        translate(if (left) x else WIDTH - x, 187f)
        if (left) scale(-1f, 1f)
        drawPath(arrow, paint.shade(ice))
        drawPath(arrow, paint.line(0xff29578f, 1.7f))
    }

    fun previewArrows(c: Canvas, menu: ChannelMenu, t: Float, now: Long) {
        // In the capture, the arrows settle 11 frames after zoom and exit in four.
        val frames = maxOf(0f, 11f - (now - menu.openedAt - OPEN_MS) * .06f, (1f - t) * 27f - 1f)
        if (frames >= 4f) return
        val shift = 5.25f * frames * frames
        arrow(c, true, shift)
        arrow(c, false, shift)
    }

    private val footer = gradient(348f, 462f, 0xffdfded9, 0xffcdccc6)
    private val pill = gradient(-34f, 34f, 0xffd1deea, 0xfff4f6fa, 0xffe4e9f0, 0xffe3e8ee, 0xffb6c5d9)

    fun panel(c: Canvas, menu: ChannelMenu, now: Long) = c.withSave {
        translate(-12f, -9f)
        drawRect(0f, 357f, WIDTH, HEIGHT, paint.shade(footer))
        paint.line(0x62ffffff, 1f)
        for (i in 0..29) drawLine(0f, 358f + 4 * i, WIDTH, 358f + 4 * i, paint)
        drawLine(0f, 357f, WIDTH, 357f, paint.line(0xff8e8c89, 2f))
        val elapsed = menu.startingAt?.let { now - it } ?: -1L
        val flash = ease((elapsed - 33) / 50f) * ease((250 - elapsed) / 100f) * .55f
        button(286f, "Menu", !menu.start, 0f)
        button(568f, "Start", menu.start && elapsed < 0, flash)
    }

    private fun Canvas.button(x: Float, label: String, focused: Boolean, flash: Float) = withSave {
        translate(x, 409f)
        if (focused) scale(1.09f, 1.09f)
        drawRoundRect(-122f, -34f, 122f, 34f, 34f, 34f, paint.shade(pill))
        drawRoundRect(-117f, -30f, 112f, -8f, 16f, 16f, paint.fill(0xffffffff))
        drawRoundRect(-122f, -34f, 122f, 34f, 34f, 34f, paint.line(if (focused) 0xff29baf8 else 0xff88c8e4, if (focused) 4f else 2f))
        type.textSize = 29f
        drawText(label, 0f, 10f, type.fill(0xff343438))
        if (flash > 0) {
            paint.fill(0xffffffff).alpha = (255 * flash).toInt()
            drawRoundRect(-122f, -34f, 122f, 34f, 34f, 34f, paint)
        }
    }
}
