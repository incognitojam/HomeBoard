package com.evofactory.homeboard

import android.graphics.*
import androidx.core.graphics.withSave
import kotlin.math.roundToInt

internal class GlobeRenderer(private val art: ForecastSymbols) {
    private val earth = GlobeEarth()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        strokeJoin = Paint.Join.ROUND
    }
    private val icons = mutableMapOf<String, Bitmap>()
    private val boxes = Array(globeCities.size) { RectF() }
    private val icon = RectF()
    private val selected = LinearGradient(-92f, 0f, 169f, 0f,
        intArrayOf(0x00ddffff, 0xd3aaffff.toInt(), 0xb1dcffff.toInt(), 0x00ffffff),
        floatArrayOf(0f, .37f, .72f, 1f), Shader.TileMode.CLAMP)
    private val stripe = LinearGradient(457f, 0f, 810f, 0f,
        intArrayOf(0, 0x95007300.toInt(), 0xc000b600.toInt(), 0xc0005500.toInt()),
        floatArrayOf(0f, .25f, .53f, 1f), Shader.TileMode.CLAMP)
    private val glass = gradient(0f, 37f, 0x88ffffff, 0x78eeeeee, 0x78d2d2d2)
    private val active = gradient(0f, 37f, 0xc000b7ec, 0xa9008cbd)
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 76f
        typeface = Typeface.SERIF
    }

    fun transition(c: Canvas, alpha: Float) {
        if (alpha <= 0f) return
        c.drawColor(Color.argb(alpha, 0f, 0f, 0f))
        title.color = Color.argb(alpha, 1f, 1f, 1f)
        c.drawText("Globe", 427f, 240f - (title.ascent() + title.descent()) * .5f, title)
    }

    fun draw(c: Canvas, globe: ForecastGlobe, textures: GlobeTextures?, now: Long, clock: String) {
        val projection = GlobeProjection(globe.camera(now))
        earth.draw(c, projection, textures)
        if (globe.detail != null) return
        val hide = globe.optionsFade(now)
        val y = 95f - 44f * hide
        c.withSave {
            clipRect(0f, 72f - 62f * hide, WIDTH, 406f + 62f * hide)
            pins(this, projection, globe, y, hide)
        }
        c.withSave {
            translate(0f, y)
            drawRect(457f, -17f, WIDTH, 17f, paint.shade(stripe))
            drawRect(457f, 15f, WIDTH, 17f, paint.fill(0x55000000))
            text(globe.layer.label, 806f, 0f, 21f, align = Paint.Align.RIGHT, bold = true)
        }
        val status = globe.readings[globe.selected].status
        val source = if (status.isEmpty()) "Weather by Open-Meteo" else "$status  •  Open-Meteo"
        c.text(source, 56f, 378f + hide * 44f, 16f)
        c.text("Imagery by NASA", 56f, 396f + hide * 44f, 15f)
        if (hide < 1f) bars(c, globe, hide)
        type.letterSpacing = .12f
        c.text(clock, 101f, 43f, 23f, align = Paint.Align.CENTER)
        type.letterSpacing = 0f
    }

    private fun Canvas.text(
        s: String, x: Float, y: Float, size: Float, color: Long = 0xffffffff,
        align: Paint.Align = Paint.Align.LEFT, bold: Boolean = false, opacity: Float = 1f,
        outline: Boolean = true, width: Float = WIDTH,
    ) {
        type.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        type.textAlign = align
        type.textSize = size
        type.textScaleX = 1f
        type.textScaleX = (width / type.measureText(s).coerceAtLeast(1f)).coerceAtMost(1.04f)
        val base = y - (type.ascent() + type.descent()) * .5f
        if (outline) {
            type.line(0xff050719, if (size >= 22) 3.7f else 2.7f).alpha = (opacity * 205f).toInt()
            drawText(s, x, base + .6f, type)
        }
        type.fill(color).alpha = (opacity * 255f).toInt()
        drawText(s, x, base, type)
    }

    private fun pins(c: Canvas, p: GlobeProjection, globe: ForecastGlobe, ribbon: Float, hide: Float) {
        val z = (kotlin.math.ln(p.view.radius / 250.0) / 4.1).toFloat().coerceIn(0f, 1f)
        val size = 16f + z * 8f
        val scale = 26f + z * 12f
        val temperatures = globe.layer.temperatures
        var count = 0
        for (n in -1 until globeCities.size) {
            if (n == globe.selected) continue
            val chosen = n == -1
            val i = if (chosen) globe.selected else n
            val city = globeCities[i]
            p.project(city.lat, city.lon)
            val x = p.x
            val y = p.y
            if (p.depth <= .05f || x !in 31f..823f || y !in 26f..454f) continue
            if (x < 222f && y > 354f + hide * 44f || x < 147f && y < 75f) continue
            if (x > 510f && kotlin.math.abs(y - ribbon) < 30f) continue
            val report = globe.readings[i]
            val reading = when (globe.layer.page) {
                Outlook.Today -> report.days.firstOrNull()
                Outlook.Tomorrow -> report.days.getOrNull(1)
                else -> report.current
            }
            val extent = if (temperatures) scale * .62f else scale * .88f
            val box = boxes[count]
            val labelX = x + extent
            val half = scale * .43f
            type.textSize = size
            type.textScaleX = 1.04f
            type.typeface = Typeface.DEFAULT
            box.set(x - extent, y - half, labelX + type.measureText(city.name) + 6f, y + half)
            var named = true
            if (!chosen) {
                if (box.right > 823f || p.depth < .4f || box.top < 69f - hide * 62f || box.bottom > 409f + hide * 62f ||
                    box.right > 530f && box.top < ribbon + 18f && box.bottom > ribbon - 18f) {
                    named = false
                }
                for (j in 0 until count) {
                    if (!RectF.intersects(box, boxes[j])) continue
                    named = false
                    break
                }
                if (!named) {
                    box.right = labelX
                    if ((0 until count).any { RectF.intersects(box, boxes[it]) }) continue
                }
            } else c.withSave {
                translate(x, y)
                scale((box.width() + 85f) / 261f, 1f)
                drawRect(-92f, -half - 4f, 169f, half + 4f, paint.shade(selected))
            }
            count++
            val opacity = minOf((p.depth - .04f) * 1.75f, (y - 68f + hide * 62f) / 18f,
                (410f + hide * 62f - y) / 18f).coerceIn(0f, 1f)
            if (temperatures && reading?.temperature != null) {
                val t = reading.temperature
                val color = when {
                    t < 0 -> 0xff55ffff
                    t < 6 -> 0xff00a1dc
                    t < 12 -> 0xff40df56
                    t < 20 -> 0xffffff00
                    t < 30 -> 0xffffae00
                    else -> 0xffff3930
                }
                c.text("$t°", x, y, scale, color, Paint.Align.CENTER, true, opacity, width = extent * 2)
            } else if (!temperatures && reading?.condition != null) {
                val condition = reading.condition
                val bitmap = icons.getOrPut(condition) {
                    Bitmap.createBitmap(120, 100, Bitmap.Config.ARGB_8888).also {
                        val small = condition == "sunny" || condition == "clear-night"
                        art.draw(Canvas(it), condition, 60f, 50f, if (small) 72f else 110f, 1f)
                    }
                }
                val w = scale * 1.22f
                icon.set(x - w, y - w * .83f, x + w, y + w * .83f)
                c.drawBitmap(bitmap, null, icon, paint.fill(0xffffffff).apply { alpha = (opacity * 255f).roundToInt() })
            }
            if (named) c.text(city.name, labelX, y, size, opacity = opacity)
        }
    }

    private fun bars(c: Canvas, globe: ForecastGlobe, hide: Float) {
        fun button(action: GlobeAction, left: Float, right: Float, label: String, enabled: Boolean = true) {
            val top = action.ordinal < 3
            val focus = globe.focus == action
            c.withSave {
                translate(0f, if (top) 11f - 62f * hide else 467f + 62f * hide)
                if (!top) scale(1f, -1f)
                drawRect(left, 0f, right, 37f, paint.shade(if (focus) active else glass))
                drawRect(left, 37f, right, 61f, paint.fill(if (focus) 0xb00093bb else 0x86fafafa))
                drawRect(left, 59f, right, 61f, paint.fill(0x33ffffff))
                drawLine(left, 0f, left, 61f, paint.line(0x88000012, 3f))
                drawLine(left + 3f, 0f, left + 3f, 61f, paint.line(0x66ffffff, 2f))
            }
            val y = if (top) 54f - 62f * hide else 421f + 62f * hide
            val x = when (action) {
                GlobeAction.Out -> 220f
                GlobeAction.Move -> 113f
                GlobeAction.Restore -> 744f
                else -> (left + right) / 2
            }
            val color = if (focus) 0xffffffff else 0xff090918
            c.text(label, x, y, 23f, color, Paint.Align.CENTER, opacity = if (enabled) 1f else .42f,
                outline = false, width = if (action == GlobeAction.Out || action == GlobeAction.Move) 121f else right - left - 32f)
        }
        if (globe.moving) {
            c.drawRect(0f, 11f, WIDTH, 72f, paint.fill(0x81002055))
            c.text(globeCities[globe.selected].name, 427f, 44f, 28f, align = Paint.Align.CENTER, width = 464f)
            c.drawRect(0f, 406f, WIDTH, 468f, paint.fill(0xcd00385e))
            c.text("Arrows   Change city", 59f, 428f, 22f)
            c.text("OK   Forecast", 427f, 428f, 22f, align = Paint.Align.CENTER)
            c.text("Back   Options", 793f, 428f, 22f, align = Paint.Align.RIGHT)
            return
        }
        button(GlobeAction.Out, 0f, 307f, "Zoom out", globe.zoom > 0)
        button(GlobeAction.Next, 307f, 545f, "Next    ▶")
        button(GlobeAction.In, 545f, WIDTH, "Zoom in", globe.zoom < CLOSE)
        button(GlobeAction.Move, 0f, 209f, "Move")
        val city = globeCities[globe.selected].name
        button(GlobeAction.City, 209f, 473f, city)
        button(GlobeAction.Tilt, 473f, 645f, if (globe.tilted) "Level" else "Tilt")
        button(GlobeAction.Restore, 645f, WIDTH, "Restore")
    }
}
