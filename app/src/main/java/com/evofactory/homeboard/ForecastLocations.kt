package com.evofactory.homeboard

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.view.KeyEvent.*

private const val COLUMNS = 3
private const val PER_PAGE = 15
private val alphabetical = globeCities.indices.sortedBy { globeCities[it].name }
private val pages = alphabetical.lastIndex / PER_PAGE + 1

internal class ForecastLocations(initialCity: Int?) {
    private var index = alphabetical.indexOf(initialCity ?: 0).coerceAtLeast(0)
    private var assistant = false
    private val first get() = index / PER_PAGE * PER_PAGE
    private val last get() = minOf(first + PER_PAGE - 1, alphabetical.lastIndex)
    val choice get() = if (assistant) null else alphabetical[index]

    fun move(code: Int) {
        val column = index % COLUMNS
        if (assistant) {
            if (code == KEYCODE_DPAD_DOWN) assistant = false
            return
        }
        when (code) {
            KEYCODE_DPAD_UP -> if (index < first + COLUMNS) {
                assistant = true
            } else index -= COLUMNS
            KEYCODE_DPAD_DOWN -> if (index + COLUMNS <= last) index += COLUMNS
            KEYCODE_DPAD_LEFT, KEYCODE_DPAD_RIGHT -> {
                val step = if (code == KEYCODE_DPAD_RIGHT) 1 else -1
                if (column + step in 0 until COLUMNS && index + step <= last) {
                    index += step
                } else {
                    val start = (index / PER_PAGE + step).mod(pages) * PER_PAGE
                    val row = minOf((index - first) / COLUMNS, (alphabetical.lastIndex - start) / COLUMNS)
                    val edge = if (step > 0) 0 else COLUMNS - 1
                    index = minOf(start + row * COLUMNS + edge, alphabetical.lastIndex)
                }
            }
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val blue = LinearGradient(0f, 100f, WIDTH, 360f, 0xff00aaf1.toInt(), 0xff000087.toInt(), Shader.TileMode.CLAMP)
    private val green = gradient(78f, 130f, 0xff00790d, 0xff00b941)
    private val silver = gradient(0f, 61f, 0xfffafafa, 0xffe6e6e6, 0xffcbcbcb, 0xffe9e9e9, 0xffffffff)
    private val focus = gradient(-18f, 18f, 0xff14cfff, 0xff008fce, 0xff0072bd)

    private fun Canvas.label(text: String, x: Float, y: Float, width: Float, size: Float,
                             dark: Boolean = false, bold: Boolean = false) {
        type.textSize = size
        type.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        type.textScaleX = 1f
        type.textScaleX = minOf(1.04f, width / type.measureText(text).coerceAtLeast(1f))
        val baseline = y - (type.ascent() + type.descent()) * .5f
        drawText(text, x + 1f, baseline + 1f, type.fill(if (dark) 0xddffffff else 0xaa00031a))
        drawText(text, x, baseline, type.fill(if (dark) 0xff141423 else 0xffffffff))
    }

    private fun Canvas.item(name: String, x: Float, y: Float, width: Float, selected: Boolean) {
        val half = width / 2f
        if (selected) {
            save()
            translate(x, y)
            drawRoundRect(-half, -19f, half, 19f, 18f, 18f, paint.shade(focus))
            drawRoundRect(-half, -19f, half, 19f, 18f, 18f, paint.line(0xffffffff, 2.5f))
            restore()
        }
        label(name, x, y, width - 24f, 23f, bold = selected)
    }

    fun draw(canvas: Canvas) = with(canvas) {
        drawRect(0f, 0f, WIDTH, HEIGHT, paint.shade(blue))
        for (top in listOf(11f, 406f)) {
            save()
            translate(0f, top)
            drawRect(0f, 0f, WIDTH, 61f, paint.shade(silver))
            for (x in listOf(247f, 607f)) {
                drawLine(x, 0f, x, 61f, paint.line(0xff91919a, 4f))
                drawLine(x + 3f, 0f, x + 3f, 61f, paint.line(0xffffffff, 2f))
            }
            restore()
        }
        label("Home city", 145f, 48f, 170f, 25f, dark = true, bold = true)
        val range = "${globeCities[alphabetical[first]].name} – ${globeCities[alphabetical[last]].name}"
        label(range, 427f, 48f, 330f, 22f, dark = true)
        label("Page ${first / PER_PAGE + 1} of $pages", 706f, 48f, 176f, 22f, dark = true)

        drawRect(0f, 78f, WIDTH, 130f, paint.shade(green))
        item("Home Assistant", 427f, 104f, 330f, assistant)
        for (i in first..last) {
            val x = 175f + (i % COLUMNS) * 252f
            val y = 162f + (i - first) / COLUMNS * 43f
            drawRect(x - 123f, y - 20f, x + 123f, y + 20f, paint.fill(0x7900217b))
            item(globeCities[alphabetical[i]].name, x, y, 244f, !assistant && i == index)
        }
        val hint = if (assistant) "Use HomeBoard’s weather or London if no weather is set up."
            else "Cities use live forecasts from Open-Meteo. No sign-in needed."
        drawRect(0f, 364f, WIDTH, 398f, paint.fill(0x78001055))
        label(hint, 427f, 381f, 730f, 21f)
        label("Back   Cancel", 145f, 428f, 172f, 22f, dark = true)
        label("←   Change page at edges   →", 427f, 428f, 327f, 21f, dark = true)
        label(if (!assistant) "OK   Save" else "OK   Select", 706f, 428f, 164f, 22f, dark = true)
    }
}
