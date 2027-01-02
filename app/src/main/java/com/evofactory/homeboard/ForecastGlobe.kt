package com.evofactory.homeboard

import android.view.KeyEvent.*
import kotlin.math.*

internal enum class GlobeAction { Out, Next, In, Move, City, Tilt, Restore }

internal enum class GlobeLayer(val label: String, val page: Outlook, val temperatures: Boolean = false) {
    Weather("CURRENT WEATHER", Outlook.Current),
    Temperature("CURRENT TEMPERATURE", Outlook.Current, true),
    Today("TODAY’S WEATHER", Outlook.Today),
    High("TODAY’S HIGH", Outlook.Today, true),
    Tomorrow("TOMORROW’S WEATHER", Outlook.Tomorrow),
    TomorrowHigh("TOMORROW’S HIGH", Outlook.Tomorrow, true)
}

// Estimated from marker separations on the ten stops in the PAL recording.
private val radii = doubleArrayOf(150.0, 226.0, 348.0, 614.0, 893.0, 1271.0, 1915.0, 3090.0, 7800.0, 15550.0)
internal val CLOSE = radii.lastIndex
internal data class GlobeView(val lat: Double, val lon: Double, val radius: Double, val tilt: Double = 0.0) {
    val drop = min(156.0, radius * .72) * tilt
    val centre = (lat - Math.toDegrees(asin(drop / radius))).coerceAtLeast(-89.0)
}

internal class ForecastGlobe(val openedAt: Long, page: Outlook, private val home: Int? = null) {
    var focus = GlobeAction.Out
        private set
    var moving = true
        private set
    var tilted = false
        private set
    var layer = GlobeLayer.entries.firstOrNull { it.page == page } ?: GlobeLayer.Weather
        private set
    var selected = home ?: 0
        private set
    var zoom = homeZoom()
        private set
    var lastInput = openedAt
        private set
    var detail: ForecastScreen? = null
        private set
    private var closing: ForecastScreen? = null
    private var closedAt = 0L
    fun visibleDetail(now: Long) = detail ?: closing?.takeIf { now - closedAt < 200 }
    fun detailAlpha(now: Long) = detail?.let { ease((now - it.enteredAt) / 267f) }
        ?: (1f - ease((now - closedAt) / 200f))
    var readings = loadingForecasts
    private fun homeZoom() = if (home == null || globeCities[home].let { it.lat in 50.0..60.0 && it.lon in -10.0..4.0 }) CLOSE else 4
    private var from = target()
    private var to = from
    private var started = openedAt
    private var duration = 1L
    private var spin = 0
    private var longitudeTravel = 0.0
    private fun target() = globeCities[selected].let {
        GlobeView(it.lat, it.lon, radii[zoom], if (tilted) 1.0 else 0.0)
    }

    fun camera(now: Long): GlobeView {
        if (now >= started + duration) return to
        val t = if (spin == 0) ease((now - started) / 375f).toDouble()
            else 1.0 - .98.pow((now - started) * .06)
        // In the captured zoom each 60 Hz interval closes 10% of the distance,
        // which is proportional to reciprocal screen radius.
        val remaining = .9.pow((now - started) * .06)
        val radius = 1.0 / (remaining / from.radius + (1 - remaining) / to.radius)
        return GlobeView(from.lat + (to.lat - from.lat) * t,
            from.lon + longitudeTravel * t, radius,
            from.tilt + (to.tilt - from.tilt) * t)
    }

    private fun retarget(now: Long, fling: Int = 0) {
        from = camera(now)
        to = target()
        spin = fling
        longitudeTravel = longitudeDelta(to.lon - from.lon)
        if (fling * longitudeTravel < 0) longitudeTravel += 360 * fling
        duration = when {
            spin != 0 -> 4400L
            from.radius == to.radius -> 375L
            else -> (890 + 160 * max(0.0, ln(to.radius / from.radius))).toLong()
        }
        started = now
    }

    private fun longitudeDelta(d: Double) = (d + 180.0).mod(360.0) - 180.0

    // Directional navigation favours a legible step at the current map scale. At world
    // scale Right can cross an ocean instead of visiting every town around London.
    private fun move(dx: Int, dy: Int, now: Long, held: Boolean) {
        val centre = globeCities[selected]
        val radius = to.radius
        val step = if (zoom == CLOSE) 72.0 else 95.0
        var score = Double.MAX_VALUE
        var next = selected
        var distance = 0.0
        for ((index, city) in globeCities.withIndex()) {
            val east = Math.toRadians(longitudeDelta(city.lon - centre.lon)) *
                cos(Math.toRadians((centre.lat + city.lat) * .5))
            val north = Math.toRadians(city.lat - centre.lat)
            val forward = dx * east + dy * north
            if (forward <= 0) continue
            val angle = abs(dx * north - dy * east) / forward
            val length = hypot(east, north)
            val cost = abs(ln(length * radius / step)) + 2.3 * angle
            if (cost < score) {
                score = cost
                distance = length
                next = index
            }
        }
        if (next == selected) return
        selected = next
        while (zoom > 0 && distance * target().radius > 480) zoom--
        retarget(now, if (held && zoom <= 3) dx else 0)
    }

    fun canRepeat(code: Int, now: Long): Boolean {
        if (!moving || detail != null || code !in KEYCODE_DPAD_UP..KEYCODE_DPAD_RIGHT) return false
        return now - lastInput >= if (zoom <= 3) 460 else 180
    }

    fun optionsFade(now: Long): Float {
        val idle = now - maxOf(lastInput, openedAt + 1667)
        return if (moving) 0f else ease((idle - 4400f) / 417f)
    }

    fun back(now: Long): Boolean {
        when {
            detail != null -> {
                closing = detail
                closedAt = now
                detail = null
            }
            moving && now - openedAt >= 1667 -> moving = false
            else -> return false
        }
        lastInput = now
        return true
    }

    fun press(code: Int, ok: Boolean, now: Long, held: Boolean = false) {
        if (now - openedAt < 1667 && code !in KEYCODE_DPAD_UP..KEYCODE_DPAD_RIGHT) return
        detail?.let {
            if (ok || code == KEYCODE_DPAD_LEFT) back(now)
            else if (code == KEYCODE_DPAD_DOWN || code == KEYCODE_DPAD_UP) it.press(code, false, now, readings[selected])
            return
        }
        closing = null
        if (ok && optionsFade(now) >= 1f) {
            lastInput = now
            return
        }
        val dx = when (code) { KEYCODE_DPAD_LEFT -> -1; KEYCODE_DPAD_RIGHT -> 1; else -> 0 }
        val dy = when (code) { KEYCODE_DPAD_UP -> 1; KEYCODE_DPAD_DOWN -> -1; else -> 0 }
        val action = when {
            code == KEYCODE_CHANNEL_UP || code == KEYCODE_PAGE_UP -> GlobeAction.In
            code == KEYCODE_CHANNEL_DOWN || code == KEYCODE_PAGE_DOWN -> GlobeAction.Out
            ok -> if (moving) GlobeAction.City else focus
            else -> null
        }
        when (action) {
            GlobeAction.Out, GlobeAction.In -> {
                val step = if (action == GlobeAction.Out) -1 else 1
                if (zoom + step !in 0..CLOSE) return
                zoom += step
                retarget(now)
            }
            GlobeAction.Next -> layer = GlobeLayer.entries[(layer.ordinal + 1) % GlobeLayer.entries.size]
            GlobeAction.Move -> moving = true
            GlobeAction.City -> {
                if (spin != 0) retarget(now)
                detail = ForecastScreen(now, layer.page)
            }
            GlobeAction.Tilt -> {
                tilted = !tilted
                retarget(now)
            }
            GlobeAction.Restore -> {
                selected = home ?: 0
                zoom = homeZoom()
                tilted = false
                retarget(now)
            }
            null -> {
                if (moving) move(dx, dy, now, held)
                else {
                    val old = focus
                    val i = focus.ordinal
                    focus = when {
                        dy < 0 && i < 3 -> listOf(GlobeAction.Move, GlobeAction.City, GlobeAction.Restore)[i]
                        dy > 0 && i >= 3 -> listOf(GlobeAction.Out, GlobeAction.Next, GlobeAction.Next, GlobeAction.In)[i - 3]
                        i < 3 -> GlobeAction.entries[(i + dx).mod(3)]
                        else -> GlobeAction.entries[3 + (i - 3 + dx).mod(4)]
                    }
                    if (old == focus) return
                }
            }
        }
        lastInput = now
    }
}
