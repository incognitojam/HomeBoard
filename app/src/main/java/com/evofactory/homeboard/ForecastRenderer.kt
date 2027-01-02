package com.evofactory.homeboard

import android.graphics.*
import androidx.core.graphics.withSave
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

private const val WHITE = 0xffffffff
private const val GOLD = 0xffffcc00
private const val ICE = 0xff80ffff
private const val INK = 0xff101017

internal class ForecastRenderer {
    private val art = ForecastSymbols()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    private val clockDigits = Paint(type).apply {
        typeface = Typeface.MONOSPACE
        textSize = 22f
        letterSpacing = .11f
        textScaleX = 1.14f
        strokeJoin = Paint.Join.ROUND
        textAlign = Paint.Align.CENTER
    }
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val blue = ComposeShader(
        gradient(76f, 406f, 0xff00b4fd, 0xff006dd9),
        LinearGradient(22f, 0f, 834f, 0f, intArrayOf(0, 0x2600229c, 0xff000088.toInt()),
            floatArrayOf(0f, .27f, 1f), Shader.TileMode.CLAMP),
        PorterDuff.Mode.SRC_OVER,
    )
    private val strip = LinearGradient(0f, 0f, 560f, 0f,
        intArrayOf(-1, -1, 0x50ffffff, 0x3bffffff), floatArrayOf(0f, .17f, .36f, 1f), Shader.TileMode.CLAMP)
    private val city = gradient(85f, 134f, 0xff00a316, 0xff09c140, 0xff00c651)
    private val wind = LinearGradient(450f, 0f, 854f, 0f, 0, 0xbb061558.toInt(), Shader.TileMode.CLAMP)
    private val source = LinearGradient(28f, 0f, 831f, 0f,
        intArrayOf(0, 0x3cffffff, 0x22ffffff, 0x18ffffff, 0x9fff0000.toInt()),
        floatArrayOf(0f, .07f, .32f, .60f, .84f), Shader.TileMode.CLAMP)
    private val day = gradient(186f, 370f, 0xf00038f4, 0xba002697, 0x87000617)
    private val silver = gradient(0f, 37f, 0xffefefef, 0xffe6e6e6, 0xffcbcbcb)
    private val lip = gradient(37f, 61f, 0xffebebeb, 0xffe7e7e7, 0xfffdfdfd)
    private val pressed = gradient(0f, 37f, 0xff00b7ec, 0xff0098d1)
    private val arrow = Path().apply {
        moveTo(-17f, 9f)
        lineTo(0f, -10f)
        lineTo(17f, 9f)
        close()
    }
    private val calendar = Calendar.getInstance()
    private val date = SimpleDateFormat("EEE  dd/MM/yyyy", Locale.UK)
    private val time = SimpleDateFormat("HH:mm", Locale.UK)
    private val days = Array(5) { "" }
    private val hours = Array(6) { "" }
    private var weekday = ""
    private var nextWeekday = ""
    private var dateText = ""
    private var tomorrowText = ""
    private var timeText = ""
    private var minute = -1L
    private var localReading: java.time.LocalDate? = null

    private fun Canvas.label(
        text: String, x: Float, y: Float, size: Float, color: Long = WHITE,
        width: Float = WIDTH, align: Paint.Align = Paint.Align.CENTER,
        heavy: Boolean = false, opacity: Float = 1f,
    ) {
        type.textSize = size
        type.typeface = when {
            heavy -> Typeface.DEFAULT_BOLD
            color == GOLD || color == ICE || size >= 50f -> medium
            else -> Typeface.DEFAULT
        }
        type.textAlign = align
        type.letterSpacing = if (heavy) 0f else .025f
        type.textScaleX = 1f
        type.textScaleX = minOf(if (heavy) 1f else 1.04f, width / type.measureText(text).coerceAtLeast(1f))
        val baseline = y - (type.ascent() + type.descent()) * .5f
        val shadow = if (color == INK || color == 0xff304396) 0xffffffff else 0xff00031a
        type.fill(shadow).alpha = (opacity * 176).toInt()
        val offset = when {
            size >= 39f -> 2.5f
            size >= 30f -> 1.5f
            else -> 1f
        }
        drawText(text, x + offset, baseline + offset, type)
        type.fill(color).alpha = (opacity * 255).toInt()
        drawText(text, x, baseline, type)
    }

    fun banner(c: Canvas, data: ForecastData, seconds: Float, age: Long?) = c.withSave {
        withSave {
            scale(560f / WIDTH, 320f / HEIGHT)
            drawRect(0f, 0f, WIDTH, HEIGHT, paint.shade(blue))
        }
        val temperature = data.current.temperature?.let { "$it${data.unit}" } ?: "–"
        if (age == null) {
            label("Forecast Channel", 280f, 60f, 58f, width = 490f, heavy = true)
            label(temperature, 160f, 176f, 99f, width = 215f)
            art.draw(this, data.current.condition, 392f, 181f, 211f, seconds)
            if (data.status.isNotEmpty()) label(data.status, 163f, 254f, 35f, ICE, width = 236f, heavy = true)
            return@withSave
        }

        drawRect(0f, 60f, 560f, 88f, paint.shade(strip))
        label("HomeBoard", 15f, 74f, 12f, 0xff304396, align = Paint.Align.LEFT, heavy = true)
        label("Forecast Channel", 457f, 74f, 21f, width = 181f, heavy = true)

        // The title is visible throughout the zoom. The readings appear on frames 8–24 afterwards.
        val p = ((age - 133f) / 267f).coerceIn(0f, 1f)
        val alpha = ease(p + .375f * p * (1f - p))
        if (alpha == 0f) return@withSave
        if (alpha < 1f) saveLayerAlpha(0f, 86f, 560f, 282f, (255 * alpha).toInt())
        withSave {
            translate(280f, 35f)
            scale(560f / 830f, 560f / 830f)
            translate(-WIDTH / 2, 0f)
            header(data, Outlook.Current, 1f)
            translate(0f, -49f)
            ribbon(data)
        }
        label(weatherLabel(data.current.condition).orEmpty(), 166f, 227f, 21f, width = 226f)
        label(temperature, 160f, 168f, 56f, width = 215f)
        art.draw(this, data.current.condition, 418f, 195f, 172f, seconds)
        if (alpha < 1f) restore()
    }

    fun clock(millis: Long, globe: ForecastGlobe? = null, now: Long = 0, data: ForecastData? = null) {
        val local = if (globe?.visibleDetail(now) != null) globe.readings[globe.selected].forecastDate else data?.forecastDate
        if (minute == millis / 60000 && local == localReading) return
        localReading = local
        minute = millis / 60000
        calendar.timeZone = TimeZone.getDefault()
        time.timeZone = calendar.timeZone
        date.timeZone = calendar.timeZone
        calendar.timeInMillis = millis
        timeText = time.format(calendar.time)
        if (local != null) calendar.set(local.year, local.monthValue - 1, local.dayOfMonth, 12, 0)
        val dayMillis = calendar.timeInMillis
        dateText = date.format(calendar.time)
        for (i in hours.indices) {
            calendar.add(Calendar.HOUR_OF_DAY, 1)
            calendar.set(Calendar.MINUTE, 0)
            hours[i] = time.format(calendar.time)
        }
        calendar.timeInMillis = dayMillis
        weekday = calendar.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.UK)!!.uppercase(Locale.UK)
        for (i in days.indices) {
            calendar.add(Calendar.DATE, 1)
            if (i == 0) {
                tomorrowText = date.format(calendar.time)
                nextWeekday = calendar.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.UK)!!.uppercase(Locale.UK)
            }
            days[i] = calendar.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Locale.US)!!.uppercase(Locale.US)
        }
    }

    fun draw(canvas: Canvas, screen: ForecastScreen, data: ForecastData, now: Long) = canvas.withSave {
        drawColor(Color.BLACK)
        // The PAL picture fills the width with just six lines of overscan at each edge.
        clipRect(0f, 6f, WIDTH, HEIGHT - 6f)
        scale(WIDTH / 814f, 468f / 457f, WIDTH / 2, HEIGHT / 2)
        screen.locations?.let {
            it.draw(this)
            return@withSave
        }
        val globe = screen.visibleGlobe(now)
        val map = if (globe == null) null else screen.map ?: GlobeRenderer(art).also { screen.map = it }
        val leaving = (now - screen.globeClosedAt) * .06f
        val age = if (globe != null) (now - globe.openedAt) * .06f else 0f
        if (globe == null || age < 20f) {
            forecast(screen, data, now, false)
            val fade = 1f - (now - screen.enteredAt) / 417f
            if (fade > 0f) drawColor(Color.argb(fade, 0f, 0f, 0f))
            map?.transition(this, age / 20f)
            if (leaving < 68f) drawColor(Color.argb(((68f - leaving) / 25f).coerceAtMost(1f), 0f, 0f, 0f))
            return@withSave
        }
        checkNotNull(map)
        if (age >= 60f) {
            map.draw(this, globe, screen.earth, now, timeText)
            val detail = globe.visibleDetail(now)
            if (detail != null) {
                val opacity = globe.detailAlpha(now)
                if (opacity < 1f) saveLayerAlpha(0f, 0f, WIDTH, HEIGHT, (255 * opacity).toInt())
                forecast(detail, globe.readings[globe.selected], now, true)
                if (opacity < 1f) restore()
            }
        }
        map.transition(this, ((100f - age) / 40f).coerceIn(0f, 1f))
        if (leaving < 12f) drawColor(Color.argb(leaving / 12f, 0f, 0f, 0f))
    }

    private fun Canvas.forecast(screen: ForecastScreen, data: ForecastData, now: Long, inGlobe: Boolean) {
        val ticks = screen.ticks(now)
        val offset = screen.offset(ticks)
        val seconds = (now % 86400000) / 1000f
        drawRect(0f, 0f, WIDTH, HEIGHT, paint.shade(blue).apply { alpha = if (inGlobe) 125 else 255 })
        if (!inGlobe && (screen.page == Outlook.UV || screen.previous == Outlook.UV && ticks < 31f)) {
            val shown = (ticks / 31f).coerceIn(0f, 1f)
            art.globe(this, if (screen.page == Outlook.UV) shown else 1f - shown)
        }
        withSave {
            // The incoming readings pass beneath the bar, including the gap left by a depressed button.
            clipRect(0f, 141f, WIDTH, 424f)
            if (abs(offset) > 180f) withSave {
                translate(0f, offset + if (offset > 0f) -456f else 456f)
                details(screen.previous, data, seconds)
            }
            translate(0f, offset)
            details(screen.page, data, seconds)
        }
        val title = if (ticks < 15) screen.previous else screen.page
        val transition = (abs(ticks - 15f) / 16f).coerceAtMost(1f)
        // At rest the heading alternates with the weekday, fading for 16 frames each side of the swap.
        val dated = title == Outlook.Current || title == Outlook.Today || title == Outlook.Tomorrow
        val cycle = if (dated) screen.titleCycle(now) else 128f
        val opacity = minOf(transition, abs((cycle + 128f) % 256f - 128f) / 16f)
        header(data, title, opacity, cycle >= 256f)
        ribbon(data, transition, title == Outlook.Tomorrow)
        val step = if (screen.previous < screen.page) 1 else -1
        val dip = screen.dip(ticks)
        controls(true, screen.neighbour(-1, data), if (step < 0) dip else 0f, screen, data, inGlobe)
        controls(false, screen.neighbour(1, data), if (step > 0) dip else 0f, screen, data, inGlobe)
    }

    private fun Canvas.header(data: ForecastData, title: Outlook, opacity: Float, showDay: Boolean = false) {
        drawRect(0f, 78f, WIDTH, 141f, paint.fill(0xff042564))
        drawRect(0f, 79f, WIDTH, 139f, paint.fill(0xff007800))
        drawRoundRect(254f, 83f, 870f, 136f, 26f, 26f, paint.fill(0xff001559))
        drawRoundRect(256f, 86f, 870f, 136f, 25f, 25f, paint.shade(city))
        drawLine(280f, 86f, 855f, 86f, paint.line(0xff39ac93, 1f))
        label(data.place.take(48), 795f, 110f, 32f, width = 504f, align = Paint.Align.RIGHT)
        if (title == Outlook.Week) {
            label("5-DAY", 143f, 95f, 31f, heavy = true, opacity = opacity)
            label("FORECAST", 143f, 121f, 31f, heavy = true, opacity = opacity)
        } else {
            val heading = when {
                !showDay -> title.label.uppercase()
                title == Outlook.Tomorrow -> nextWeekday
                else -> weekday
            }
            label(heading, 143f, 109f, 40f, width = 197f, heavy = true, opacity = opacity)
        }
    }

    private fun Canvas.ribbon(data: ForecastData, opacity: Float = 1f, tomorrow: Boolean = false) {
        drawRect(0f, 374f, WIDTH, 396f, paint.shade(source))
        val credit = when {
            data.observedAt != null -> "Open-Meteo   •   ${data.observedAt.toLocalTime()} local"
            data.openMeteo -> "Open-Meteo"
            else -> "Home Assistant"
        }
        label(credit, 57f, 384f, 16f, align = Paint.Align.LEFT, heavy = true)
        val stamp = data.status.ifEmpty { if (tomorrow) tomorrowText else dateText }
        label(stamp, 796f, 384f, 19f, align = Paint.Align.RIGHT, opacity = opacity)
    }

    private fun Canvas.controls(top: Boolean, link: Outlook?, dip: Float, screen: ForecastScreen, data: ForecastData, inGlobe: Boolean) {
        val y = if (top) 54f else 421f
        val active = dip > .1f
        withSave {
            translate(0f, if (top) 11f else 467f)
            if (!top) scale(1f, -1f)
            withSave {
                if (active) clipOutRect(265f, 0f, 586f, 62f)
                drawRect(0f, 0f, WIDTH, 37f, paint.shade(silver))
                drawRect(0f, 37f, WIDTH, 61f, paint.shade(lip))
            }
            if (active) withSave {
                translate(0f, -dip)
                drawRect(265f, 0f, 586f, 37f, paint.shade(pressed))
                drawRect(265f, 37f, 586f, 61f, paint.fill(0xff00afe6))
                drawRect(265f, 57f, 586f, 61f, paint.fill(0xff33c5f2))
            }
            for (i in 0..1) {
                val x = if (i == 0) 265f else 586f
                drawLine(x, 0f, x, 61f, paint.line(0xff858587, 4f))
                drawLine(x - 3f, 0f, x - 3f, 61f, paint.line(0xfffefefe, 2f))
                drawLine(x + 3f, 0f, x + 3f, 61f, paint.line(0xfffefefe, 2f))
            }
        }
        if (link != null) withSave {
            clipRect(270f, if (top) 11f else 406f, 582f, if (top) 72f else 467f)
            val line = if (top) y - dip else y + dip
            val color = if (active) WHITE else INK
            label(link.label, 451f, line, 24f, color, width = 216f)
            translate(335f, line)
            if (!top) scale(1f, -1f)
            drawPath(arrow, paint.fill(color))
        }
        if (top) {
            drawText(timeText, 102f, 51f, clockDigits.line(INK, 4f))
            drawText(timeText, 102f, 51f, clockDigits.fill(WHITE))
            label(if (inGlobe) "Set home city" else "Home city", 687f, y, 24f, INK, width = 154f)
            withSave {
                translate(775f, y)
                rotate(90f)
                scale(.7f, .7f)
                drawPath(arrow, paint.fill(INK))
            }
        } else {
            val back = screen.page == Outlook.Hourly || inGlobe
            if (back || data.hours.isNotEmpty()) {
                label(if (back) "Back" else "Hourly", 156f, y, 24f, INK)
                withSave {
                    translate(87f, y)
                    rotate(-90f)
                    scale(.7f, .7f)
                    drawPath(arrow, paint.fill(INK))
                }
            }
            drawRoundRect(646f, y - 12f, 685f, y + 12f, 6f, 6f, paint.fill(INK))
            label("OK", 665f, y, 17f, heavy = true)
            label(if (back) "Back" else "Globe", 737f, y, 24f, INK)
        }
    }

    private fun Canvas.details(page: Outlook, data: ForecastData, seconds: Float) {
        val reading = when (page) {
            Outlook.Current -> data.current
            Outlook.Today -> data.days.getOrNull(0)
            Outlook.Tomorrow -> data.days.getOrNull(1)
            Outlook.Week -> if (data.hasOutlook) return columns(data, seconds, hourly = false) else null
            Outlook.Hourly -> if (data.hours.isNotEmpty()) return columns(data, seconds, hourly = true) else null
            Outlook.UV -> data.uv?.let { return uvIndex(it, seconds) }
        }
        if (reading == null || reading.condition == null && reading.temperature == null) {
            label(data.status.takeUnless { it.isEmpty() } ?: "Forecast unavailable", 427f, 247f, 36f)
            return
        }
        val current = page == Outlook.Current
        val value = reading.temperature?.let { "$it${data.unit}" } ?: "–"
        if (!current && reading.low != null) {
            label("High", 172f, 166f, 23f)
            label("Low", 362f, 166f, 23f)
            label(value, 172f, 218f, 66f, GOLD, width = 179f)
            label("${reading.low}${data.unit}", 362f, 218f, 66f, ICE, width = 179f)
        } else {
            label(value, 267f, 208f, 80f, if (current) WHITE else GOLD, width = 365f)
        }
        val amount = reading.precipitation
        label(weatherLabel(reading.condition).orEmpty(), 267f, if (amount == null) 306f else 287f, 32f, width = 416f)
        if (amount != null) label("Precipitation  $amount", 267f, 325f, 30f, width = 416f)
        val iconSize = when (reading.condition) {
            "sunny", "clear-night", "windy", "windy-variant", "exceptional" -> 166f
            "fog", "lightning", "lightning-rainy" -> 205f
            else -> 246f
        }
        art.draw(this, reading.condition, 621f, 249f, iconSize, seconds)
        reading.wind?.let {
            drawRect(446f, 336f, WIDTH, 374f, paint.shade(wind))
            label(it, 796f, 356f, 31f, width = 311f, align = Paint.Align.RIGHT)
        }
    }

    private fun Canvas.columns(data: ForecastData, seconds: Float, hourly: Boolean) {
        val items = if (hourly) data.hours else data.outlook
        val pitch = 770f / items.size
        for ((i, item) in items.withIndex()) {
            val x = 42f + (i + .5f) * pitch
            val l = x - pitch / 2f + 3f
            val r = x + pitch / 2f - 3f
            drawRect(l, 186f, r, 372f, paint.shade(day))
            drawRect(l, 146f, r, 186f, paint.fill(0xbf001659))
            drawLine(l, 146f, r, 146f, paint.line(0xbbe0feff, 1.5f))
            drawLine(l, 146f, l, 372f, paint)
            val header = if (hourly) item?.hour ?: hours[i] else days[i]
            label(header, x, 167f, if (hourly) 27f else 32f, if (header == "SAT" || header == "SUN") GOLD else WHITE, heavy = true)
            val compact = when (item?.condition) {
                "partlycloudy", "rainy", "snowy", "cloudy", "pouring", "snowy-rainy", "hail" -> true
                else -> false
            }
            art.draw(this, item?.condition, x, 230f, if (compact) minOf(pitch - 9f, 125f) else 79f, seconds + i * .45f)
            label(item?.temperature?.let { "$it°" } ?: "–", x, 295f, 41f, GOLD, width = pitch - 12f)
            val low = if (hourly) item?.precipitation else item?.low?.let { "$it°" }
            label(low ?: "–", x, 345f, if (hourly) 32f else 41f, ICE, width = pitch - 12f)
        }
    }

    private fun Canvas.uvIndex(uv: Double, seconds: Float) {
        drawRect(164f, 183f, 796f, 219f, paint.fill(0x66031259))
        drawRect(164f, 221f, 335f, 329f, paint.fill(0x4affffff))
        drawRect(346f, 221f, 796f, 329f, paint)
        drawLine(164f, 183f, 796f, 183f, paint.line(0xccffffff, 1f))
        drawLine(164f, 221f, 796f, 221f, paint)
        label("UV Index", 508f, 200f, 24f)
        art.uv(this, seconds)
        val level = uv.roundToInt()
        val description = when {
            level < 3 -> "Low"
            level < 6 -> "Moderate"
            level < 8 -> "High"
            level < 11 -> "Very high"
            else -> "Extreme"
        }
        label(level.toString(), 249f, 269f, 58f, heavy = true)
        label(description, 571f, 275f, 33f)
    }
}
