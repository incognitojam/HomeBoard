package com.evofactory.homeboard

import android.view.KeyEvent.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.pow

internal enum class Outlook(val label: String) {
    UV("UV Index"), Current("Current"), Today("Today"), Tomorrow("Tomorrow"), Week("5-Day Forecast"), Hourly("Hourly")
}

internal class ForecastScreen(
    val enteredAt: Long,
    initial: Outlook = Outlook.Current,
    private val city: MutableState<Int?> = mutableStateOf(null),
) {
    var locations: ForecastLocations? = null
        private set
    var map: GlobeRenderer? = null
    var earth: GlobeTextures? = null
    var globe by mutableStateOf<ForecastGlobe?>(null)
        private set
    private var closing: ForecastGlobe? = null
    var globeClosedAt = -10000L
        private set
    fun visibleGlobe(now: Long) = globe ?: closing?.takeIf { now - globeClosedAt < 200 }
    val depth get() = when {
        globe?.detail != null -> 2
        globe != null || page == Outlook.Hourly -> 1
        else -> 0
    }
    var page = initial
        private set
    var previous = page
        private set
    private var changedAt = -10000L
    private var initialOffset = 0f
    private var previousCycle = 128f
    private var hourlyParent = page

    fun neighbour(step: Int, data: ForecastData): Outlook? {
        if (page == Outlook.Hourly) return null
        var index = page.ordinal + step
        while (index in Outlook.UV.ordinal..Outlook.Week.ordinal) {
            val candidate = Outlook.entries[index]
            val offered = when (candidate) {
                Outlook.UV -> data.uv != null
                Outlook.Today -> data.days.getOrNull(0) != null
                Outlook.Tomorrow -> data.days.getOrNull(1) != null
                Outlook.Week -> data.hasOutlook
                else -> true
            }
            if (offered) return candidate
            index += step
        }
        return null
    }

    fun press(code: Int, ok: Boolean, now: Long, data: ForecastData) {
        closing = null
        globeClosedAt = -10000L
        locations?.let {
            if (!ok) it.move(code)
            else {
                locations = null
                selectCity(it.choice, now)
            }
            return
        }
        globe?.let {
            if (code == KEYCODE_DPAD_RIGHT && it.detail != null) selectCity(it.selected, now)
            else it.press(code, ok, now)
            return
        }
        when {
            code == KEYCODE_DPAD_RIGHT -> locations = ForecastLocations(city.value)
            (ok || code == KEYCODE_DPAD_LEFT) && page == Outlook.Hourly -> back(now)
            ok -> globe = ForecastGlobe(now, page, city.value)
            code == KEYCODE_DPAD_LEFT && data.hours.isNotEmpty() -> change(Outlook.Hourly, now)
            code == KEYCODE_DPAD_DOWN -> neighbour(1, data)?.let { change(it, now) }
            code == KEYCODE_DPAD_UP -> neighbour(-1, data)?.let { change(it, now) }
        }
    }

    private fun selectCity(index: Int?, now: Long) {
        city.value = index
        globe = null
        if (page != Outlook.Current) change(Outlook.Current, now)
    }

    fun back(now: Long): Boolean {
        when {
            locations != null -> locations = null
            globe != null -> if (!globe!!.back(now)) {
                if (now - globe!!.openedAt >= 1667) {
                    closing = globe
                    globeClosedAt = now
                }
                globe = null
            }
            page == Outlook.Hourly -> change(hourlyParent, now)
            else -> return false
        }
        return true
    }

    private fun change(to: Outlook, now: Long) {
        if (to == Outlook.Hourly) hourlyParent = page
        val shift = offset(ticks(now)).coerceIn(-456f, 456f)
        val step = if (to > page) 456f else -456f
        // When the next page is still mostly offscreen, a second tap can change the
        // destination in place without snapping the incoming readings to the centre.
        if (shift * step > 0 && abs(shift) > 228f) {
            page = to
            return
        }
        previousCycle = titleCycle(now)
        initialOffset = step + shift
        previous = page
        page = to
        changedAt = now
    }

    fun ticks(now: Long) = (now - changedAt) * .06f

    fun titleCycle(now: Long): Float {
        val ticks = ticks(now)
        if (ticks < 15f) return previousCycle
        val age = minOf(ticks, (now - enteredAt) * .06f)
        return if (age >= 239f) (age + 1f) % 512f else 128f
    }

    // The button snaps down for five frames, then springs back into the bar.
    fun dip(ticks: Float): Float {
        if (page == Outlook.Hourly || previous == Outlook.Hourly) return 0f
        return 18f * ((16f - ticks) / 12f).coerceIn(0f, 1f).pow(1.3f)
    }

    // A 456px separation decays by about 11.2% per frame in the 60 Hz reference.
    fun offset(ticks: Float): Float {
        val distance = when {
            ticks >= 42 -> 0f
            ticks >= 34 -> 42f - ticks
            else -> 456f * .8875f.pow(ticks)
        }
        return initialOffset * (distance / 456f)
    }
}
