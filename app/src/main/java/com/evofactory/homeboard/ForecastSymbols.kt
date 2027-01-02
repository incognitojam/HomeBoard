package com.evofactory.homeboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.withSave
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Weather art in a 100 × 100 box centred on the origin. */
internal class ForecastSymbols {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shape = Path()

    private fun light(x: Float, y: Float, radius: Float, vararg colors: Long) =
        RadialGradient(x, y, radius, IntArray(colors.size) { colors[it].toInt() }, null, Shader.TileMode.CLAMP)

    private val ray = light(0f, 0f, 45f, 0xffffff47, 0xffff8d00, 0xfffff589)
    private val gold = light(0f, 0f, 49f, 0xffffffda, 0xfffff479, 0xafff9b24, 0x00ff9b24)
    private val ultraviolet = light(0f, 0f, 49f, 0xffffffff, 0xffe2faff, 0xa0c8edff, 0x00e0faff)
    private val rays = Path().apply {
        for (i in 0 until 34) {
            val a = i * (2 * PI / 34).toFloat()
            val length = if (i % 2 == 0) 50f else 46f
            moveTo(12f * cos(a - .12f), 12f * sin(a - .12f))
            lineTo(length * cos(a), length * sin(a))
            lineTo(12f * cos(a + .12f), 12f * sin(a + .12f))
        }
    }
    private val pearl = light(-19f, -15f, 56f, 0xffffffff, 0xfffff9c4, 0xffffce55)
    private val spark = Path().apply {
        moveTo(0f, -1f)
        quadTo(.1f, -.1f, .78f, 0f)
        quadTo(.1f, .1f, 0f, 1f)
        quadTo(-.1f, .1f, -.78f, 0f)
        quadTo(-.1f, -.1f, 0f, -1f)
    }

    private fun Canvas.sun(t: Float, glow: Shader = gold) = withSave {
        rotate(3f * t)
        val pulse = .98f + sin(t * 1.8f) * .02f
        scale(pulse, pulse)
        drawPath(rays, paint.shade(glow).apply { alpha = 190 })
        scale(.58f, .58f)
        drawCircle(0f, 0f, 49f, paint.shade(glow))
        drawCircle(0f, 0f, 21f, paint.fill(if (glow === gold) 0xfffffed1 else 0xffffffff))
    }

    private val lens = light(-4f, -3f, 12f, 0xff8a8b91, 0xff1f222e, 0xff020619)
    private val atmosphere = RadialGradient(0f, 0f, 250f,
        intArrayOf(0xff123775.toInt(), 0xff154a9e.toInt(), 0xff183d8d.toInt(), 0xff2271bd.toInt(), 0x001371eb),
        floatArrayOf(0f, .6f, .83f, .89f, 1f), Shader.TileMode.CLAMP)
    private val sky = Path().apply {
        for (i in 0..94) {
            addCircle(i * 173f % 854f, 74f + i * i * 73f % 330f, .6f + i % 3 * .35f, Path.Direction.CW)
        }
    }

    fun globe(canvas: Canvas, opacity: Float) = canvas.withSave {
        clipRect(0f, 72f, WIDTH, 406f)
        drawColor(android.graphics.Color.argb(opacity * .63f, 0f, .01f, .12f))
        drawPath(sky, paint.fill(0xffcde9ff).apply { alpha = (opacity * 80).toInt() })
        translate(427f, 245f)
        drawCircle(0f, 0f, 250f, paint.shade(atmosphere).apply { alpha = (opacity * 255).toInt() })
        rotate(-18f)
        paint.line(0xff9bd6ff, 1f).alpha = (opacity * 47).toInt()
        for (i in 1..4) {
            val angle = i * (PI / 10).toFloat()
            val x = 222f * cos(angle)
            val y = 222f * sin(angle)
            drawOval(-x, -222f, x, 222f, paint)
            drawLine(-x, -y, x, -y, paint)
            drawLine(-x, y, x, y, paint)
        }
        drawLine(-222f, 0f, 222f, 0f, paint)
        drawLine(0f, -222f, 0f, 222f, paint)
    }

    fun uv(canvas: Canvas, seconds: Float) = canvas.withSave {
        translate(170f, 197f)
        sun(seconds, ultraviolet)
        translate(-44f, 39f)
        rotate(-20f)
        paint.strokeWidth = 4f
        drawLine(-13f, 0f, 13f, 0f, paint.fill(0xffcbccd0))
        for (x in -13..13 step 26) withSave {
            translate(x.toFloat(), 0f)
            drawLine(0f, 0f, -21f, -18f, paint.fill(0xffbfc0c9))
            drawOval(-12f, -10f, 12f, 10f, paint)
            drawOval(-10f, -8.5f, 10f, 8.5f, paint.shade(lens))
        }
    }

    private val stars = floatArrayOf(-30f, -26f, 15f, -29f, 32f, -5f, 8f, 2f, 34f, 29f)

    private fun Canvas.moon(t: Float) {
        for (i in stars.indices step 2) withSave {
            translate(stars[i], stars[i + 1])
            val size = 6.5f + 2.5f * sin(t * 2.4f + i)
            scale(size, size)
            drawPath(spark, paint.fill(0xfffffcd0))
        }
        rotate(6f * sin(t * .75f))
        shape.rewind()
        shape.moveTo(-3f, -34f)
        shape.cubicTo(-50f, -21f, -31f, 53f, 21f, 25f)
        shape.cubicTo(-5f, 26f, -19f, -7f, -3f, -34f)
        drawPath(shape, paint.shade(pearl))
        drawCircle(-19f, 8f, 4.4f, paint.fill(0x2dd58c1c))
        drawCircle(-13f, 15f, 2.4f, paint.fill(0x29d58c1c))
    }

    // Hundreds of overlapping lit puffs, painted only once even for a full week of forecasts.
    private val cumulus by lazy {
        val image = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.translate(200f, 100f)
        canvas.scale(4f, 4f)
        val random = Random(23)
        val bright = light(0f, 0f, 1f, 0xffffffff, 0xffffffff, 0xf3effaff, 0x00d1e8ff)
        val silver = light(0f, 0f, 1f, 0xffe3f3ff, 0xffd0e5f9, 0xc7c4e1fe, 0x00b2cefb)
        val slate = light(0f, 0f, 1f, 0xffb2ceed, 0xffa4c4ed, 0xd786a1d1, 0x007295e4)
        val shadow = light(0f, 0f, 1f, 0xff6782ba, 0xff5d7cb8, 0xc25f7db9, 0x00476dbd)
        fun bank(x: Float, y: Float, w: Float, h: Float, light: Float) {
            canvas.withSave {
                translate(x, y)
                scale(w, h)
                drawCircle(0f, 0f, 1f, paint.shade(if (light > 0) silver else slate))
            }
            repeat(65) {
                val a = random.nextFloat() * (2 * PI).toFloat()
                val r = random.nextFloat() * .9f
                val dx = cos(a) * r
                val dy = sin(a) * r
                val radius = (.16f + random.nextFloat() * .32f) * h
                val tone = light - dy - dx * .5f + random.nextFloat() * .4f
                val tint = when {
                    tone > 1.2f -> bright
                    tone > .65f -> silver
                    tone > .0f -> slate
                    else -> shadow
                }
                canvas.withSave {
                    translate(x + dx * w, y + dy * h)
                    scale(radius * 1.24f, radius)
                    drawCircle(0f, 0f, 1f, paint.shade(tint))
                    scale(.48f, .58f)
                    translate(dx * 1.5f, dy * 1.5f)
                    drawCircle(0f, 0f, 1f, paint)
                }
            }
        }
        bank(17f, 7f, 29f, 8f, -.35f)
        bank(-12f, 10f, 33f, 6f, -.1f)
        bank(25f, 2f, 17f, 6f, .24f)
        bank(1f, -8f, 10f, 11f, .78f)
        bank(-8f, 1f, 11f, 9f, .47f)
        bank(-21f, 1f, 9f, 8f, .85f)
        bank(-30f, 8f, 13f, 7f, .53f)
        bank(-2f, 6f, 18f, 8f, .08f)
        bank(15f, 9f, 18f, 4f, .48f)
        image
    }
    private val bounds = RectF(-50f, -25f, 50f, 25f)
    private val overcast = ColorMatrixColorFilter(floatArrayOf(
        .75f, 0f, 0f, 0f, -18f,
        0f, .79f, 0f, 0f, -27f,
        0f, 0f, .83f, 0f, -31f,
        0f, 0f, 0f, 1f, 0f,
    ))

    private fun Canvas.cloud(t: Float, y: Float, dark: Boolean = false) = withSave {
        translate(1.4f * sin(t * .8f), y + .8f * sin(t))
        val clouds = cumulus
        paint.fill(0xffffffff)
        if (dark) paint.colorFilter = overcast
        drawBitmap(clouds, null, bounds, paint)
        paint.colorFilter = null
    }

    private val water = LinearGradient(0f, -6f, 0f, 6f,
        intArrayOf(0x00eefaff, 0xaacadeef.toInt(), 0x00b4e9ff), null, Shader.TileMode.CLAMP)
    private val flake = Path().apply {
        for (i in 0..5) {
            val a = i * (PI / 3).toFloat()
            val x = cos(a)
            val y = sin(a)
            moveTo(0f, 0f)
            lineTo(6f * x, 6f * y)
            moveTo(4f * x - 2f * y, 4f * y + 2f * x)
            lineTo(2.6f * x, 2.6f * y)
            lineTo(4f * x + 2f * y, 4f * y - 2f * x)
        }
    }
    private val ice = light(-1f, -1f, 4f, 0xffffffff, 0xffdcf9ff, 0xffa5b9da)
    private val bolt = Path().apply {
        moveTo(0f, -10f)
        lineTo(-15f, 15f)
        lineTo(-4f, 15f)
        lineTo(-12f, 41f)
        lineTo(16f, 6f)
        lineTo(4f, 6f)
        lineTo(16f, -10f)
        close()
    }

    private fun Canvas.shower(t: Float, condition: String) {
        val storm = condition.startsWith("lightning")
        val sleet = condition == "snowy-rainy"
        val rain = when (condition) {
            "pouring" -> 72
            "rainy", "lightning-rainy" -> 47
            "snowy-rainy" -> 26
            else -> 0
        }
        for (i in 0 until rain) withSave {
            val phase = (i * .618f + t * 1.4f) % 1f
            val x = (i * .432f % 1f) * (if (sleet) 44f else 74f)
            translate(-30f + x - phase * 12f, -5f + phase * 28f)
            rotate(26f)
            scale(1f, 1.3f + .37f * sin(i * 3.2f))
            drawOval(-.55f, -6f, .55f, 6f, paint.shade(water).apply {
                alpha = (255f * min(1f, (1f - phase) * 7f)).toInt()
            })
        }
        if (sleet || condition == "snowy" || condition == "hail") {
            for (i in 0 until if (sleet) 8 else 15) withSave {
                val phase = (i * .618f + t * .56f) % 1f
                val x = if (sleet) 2f + i * 5f else -36f + i * 5f
                translate(x + 2f * sin(t * 2f + i), -4f + phase * 28f)
                val fade = min(1f, (1f - phase) * 5f)
                scale(fade, fade)
                if (i % 2 == 0 || condition == "hail") {
                    drawCircle(0f, 0f, if (condition == "hail") 3f else 1.9f, paint.shade(ice))
                } else {
                    rotate(t * 24f + i * 37f)
                    drawPath(flake, paint.line(0xeeffffff, .78f))
                }
            }
        }
        withSave {
            scale(-1f, .74f)
            cloud(t, -9f, dark = condition != "snowy")
        }
        if (storm) {
            drawPath(bolt, paint.fill(0xffffb21d))
            scale(.75f, .83f)
            drawPath(bolt, paint.fill(if (t % 3f < .28f) 0xffffffff else 0xffffff6e))
        }
    }

    private val silk = LinearGradient(0f, -1f, 0f, 1f,
        intArrayOf(0xffd52f10.toInt(), 0xffff8842.toInt(), 0xffef3811.toInt(), 0xffb52510.toInt()),
        null, Shader.TileMode.CLAMP)
    private val linen = LinearGradient(0f, -1f, 0f, 1f, 0xffffffff.toInt(), 0xffb8cde6.toInt(), Shader.TileMode.CLAMP)
    private val mist = light(0f, 0f, 1f, 0xfff5feff, 0xede3f4ff, 0xb3deedff, 0x00cae5fd)

    private fun Canvas.wind(t: Float) {
        paint.strokeWidth = 3f
        drawLine(-34f, -13f, -34f, 36f, paint.fill(0xffccd7ec))
        drawCircle(-34f, -13f, 3f, paint.fill(0xffffeb9d))
        paint.strokeWidth = 1f
        drawLine(-34f, -13f, -24f, -28f, paint.fill(0xffffffff))
        drawLine(-34f, -13f, -24f, 2f, paint)
        for (i in 0..4) withSave {
            val start = i * sin(t * 3f - i) + i
            val end = (i + 1) * sin(t * 3f - i - 1) + i + 1
            translate(-24f + i * 13f, -13f + start)
            skew(0f, (end - start) / 13f)
            val w = 15f - i * 2f
            scale(1f, w)
            shape.rewind()
            shape.moveTo(0f, -1f)
            shape.lineTo(13.3f, -1f + 2f / w)
            shape.lineTo(13.3f, 1f - 2f / w)
            shape.lineTo(0f, 1f)
            drawPath(shape, paint.shade(if (i % 2 == 0) silk else linen))
        }
    }

    fun draw(canvas: Canvas, condition: String?, x: Float, y: Float, size: Float, seconds: Float) {
        canvas.withSave {
            translate(x, y)
            scale(size / 100f, size / 100f)
            when (condition) {
                "sunny" -> sun(seconds)
                "clear-night" -> moon(seconds)
                "partlycloudy" -> {
                    withSave {
                        scale(.58f, .58f)
                        sun(seconds)
                    }
                    withSave {
                        translate(-23f, -10f)
                        scale(-.51f, .49f)
                        cloud(seconds, 0f)
                    }
                    withSave {
                        translate(13f, 7f)
                        scale(.76f, .59f)
                        cloud(seconds + 2f, 0f)
                    }
                }
                "cloudy" -> cloud(seconds, 2f)
                "fog" -> {
                    cloud(seconds, -8f)
                    for (i in 0..3) withSave {
                        translate(6f * sin(seconds + i * 2f), 6f + i * 8f)
                        scale(41f - i * 1.6f, 4f)
                        drawCircle(0f, 0f, 1f, paint.shade(mist))
                    }
                }
                "windy", "windy-variant" -> {
                    if (condition == "windy-variant") {
                        cloud(seconds, -17f)
                        translate(0f, 11f)
                        scale(.8f, .8f)
                    }
                    wind(seconds)
                }
                "rainy", "pouring", "snowy", "snowy-rainy", "lightning", "lightning-rainy", "hail" ->
                    shower(seconds, condition)
                "exceptional" -> {
                    shape.rewind()
                    shape.moveTo(-39f, 30f)
                    shape.lineTo(0f, -39f)
                    shape.lineTo(39f, 30f)
                    drawPath(shape, paint.shade(ray))
                    drawRoundRect(-3.5f, -15f, 3.5f, 9f, 3f, 3f, paint.fill(0xff421c0a))
                    drawCircle(0f, 18f, 4f, paint)
                }
            }
        }
    }
}
