package com.evofactory.homeboard

import android.view.KeyEvent.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal const val PAGE = 12
internal const val OPEN_MS = 450L
internal const val PAGE_SLIDE_MS = 333L
// From the first button compression to black, including a 20-frame linear fade.
internal const val START_MS = 2050L
internal const val START_FADE_MS = 333L
internal const val FORECAST = 0

internal enum class Shortcut { Settings, Messages }

/** The highlighted slot is also the destination of the return animation. */
internal class ChannelMenu {
    private val stations = LiveChannel.entries
    private var apps = emptyList<InstalledApp>()
    val homeBoard = 1 + stations.size
    private val firstApp = homeBoard + 1
    val size get() = firstApp + apps.size
    var revision = 0
        private set
    var weather = loadingForecasts.first()
    val forecastCity = mutableStateOf<Int?>(null)
    var forecast by mutableStateOf<ForecastScreen?>(null)
        private set
    var selected = 0
        private set
    val page get() = selected / PAGE
    val lastPage get() = (size - 1) / PAGE
    var shortcut: Shortcut? = null
        private set
    var messages by mutableStateOf(false)
    var unread = false
    var focusTime = 0L
        private set
    var start = true
        private set
    var opening = false
        private set
    var returning = false
        private set
    var openedAt = -10000L
        private set
    var bannerAt = -10000L
        private set
    var holding = false
        private set
    private var fadeReturn = true
    private var zoomReturn = true
    private var closedAt = -10000L
    private var cancelledFade = 0f
    private var pageTime = -10000L
    private var oldPage = 0f
    var previous = -1
        private set
    var startingAt: Long? = null
        private set

    fun station(index: Int) = stations.getOrNull(index - 1)
    fun app(index: Int) = apps.getOrNull(index - firstApp)

    // Keep the current and adjacent pages warm without evicting their banners on large installations.
    fun nearbyApps() = apps.filterIndexed { i, app ->
        (i + firstApp) / PAGE in page - 1..page + 1 || stations.any { it.packageName == app.key }
    }

    fun image(index: Int): TileImage? {
        app(index)?.let { return cachedTileImage(it) }
        val pkg = station(index)?.packageName ?: return null
        return apps.find { it.key == pkg }?.let(::cachedTileImage)?.takeIf { it.isBanner }
    }

    fun key(index: Int = selected) = when (index) {
        FORECAST -> "channel:forecast"
        homeBoard -> "channel:homeboard"
        else -> station(index)?.key ?: app(index)!!.key
    }

    fun refresh(installed: List<InstalledApp>, now: Long, restore: String? = null) {
        val key = restore ?: key()
        revision++
        apps = installed
        val settingsSlot = restore?.takeIf { it.startsWith("settings:") }?.substringAfter(':')?.toIntOrNull()
        val index = settingsSlot?.coerceIn(0, size - 1) ?: (0 until size).firstOrNull { key(it) == key }
        if (index == null && !messages) reset(now)
        selected = index ?: selected.coerceAtMost(size - 1)
        if (settingsSlot != null) shortcut = Shortcut.Settings
        pageTime = -10000L
        oldPage = page.toFloat()
        previous = -1
    }

    fun reset(now: Long) {
        forecast = null
        opening = false
        returning = false
        holding = false
        previous = -1
        closedAt = -10000L
        cancelledFade = 0f
        startingAt = null
        messages = false
        shortcut = null
        focusTime = now
    }

    fun openForecast(now: Long) {
        reset(now)
        forecast = ForecastScreen(now, city = forecastCity)
    }

    fun returnToGrid(now: Long, hold: Boolean = false, fade: Boolean = true) {
        val settings = shortcut == Shortcut.Settings
        reset(now)
        if (settings) shortcut = Shortcut.Settings
        holding = hold
        zoomReturn = !settings
        fadeReturn = fade || settings
        closedAt = now
        returning = true
    }

    fun pagePosition(now: Long) = oldPage + (page - oldPage) * ease((now - pageTime) / PAGE_SLIDE_MS.toFloat())

    // Back restores tile focus immediately. Hold that frame throughout the reverse zoom.
    fun bannerAge(now: Long) = (if (opening) now else focusTime) - bannerAt

    fun progress(now: Long): Float {
        if (returning && !zoomReturn) return 0f
        if (holding) return 1f
        val elapsed = if (opening) now - openedAt else OPEN_MS - (now - closedAt)
        return (elapsed / OPEN_MS.toFloat()).coerceIn(0f, 1f)
    }

    fun startFade(now: Long): Float {
        if (returning && fadeReturn) return if (holding) 1f else 1f - ease((now - closedAt) / 150f)
        val press = startingAt ?: return cancelledFade * ease(progress(now))
        return (1f - (START_MS - (now - press)) / START_FADE_MS.toFloat()).coerceIn(0f, 1f)
    }

    private fun select(slot: Int, now: Long) {
        if (slot !in 0 until size || slot == selected) return
        if (slot / PAGE != page && !opening) {
            oldPage = pagePosition(now)
            pageTime = now
        }
        previous = selected
        selected = slot
        focusTime = now
    }

    private fun turn(step: Int, now: Long) {
        if (page + step !in 0..lastPage) return
        val edge = if (step > 0) 0 else 3
        select(((page + step) * PAGE + selected % PAGE / 4 * 4 + edge).coerceAtMost(size - 1), now)
    }

    fun back(now: Long): Boolean {
        forecast?.let {
            if (!it.back(now)) returnToGrid(now)
            return true
        }
        when {
            opening -> {
                cancelledFade = startFade(now)
                startingAt = null
                closedAt = now - (OPEN_MS - (now - openedAt)).coerceAtLeast(0)
                opening = false
                focusTime = now
                previous = -1
            }
            progress(now) > 0 -> Unit
            shortcut != null -> shortcut = null
            else -> return false
        }
        return true
    }

    fun press(
        code: Int, now: Long, repeat: Boolean = false,
        switchHome: () -> Unit = {}, settings: () -> Unit = {}, launch: () -> Unit = {},
    ) {
        val ok = code == KEYCODE_DPAD_CENTER || code == KEYCODE_ENTER || code == KEYCODE_NUMPAD_ENTER
        if (ok && repeat) return
        forecast?.let {
            if (repeat) {
                if (it.locations != null) return
                val globe = it.globe ?: return
                if (globe.canRepeat(code, now)) globe.press(code, false, now, held = true)
                return
            }
            if (code == KEYCODE_BACK) back(now)
            else it.press(code, ok, now, weather)
            return
        }
        val left = code == KEYCODE_DPAD_LEFT
        val right = code == KEYCODE_DPAD_RIGHT
        val next = code == KEYCODE_PAGE_DOWN || code == KEYCODE_CHANNEL_UP
        val prev = code == KEYCODE_PAGE_UP || code == KEYCODE_CHANNEL_DOWN
        if (opening) {
            if (progress(now) < 1f || startingAt != null) return
            when {
                ok && start -> {
                    startingAt = now
                    launch()
                }
                ok -> back(now)
                left && start -> start = false
                right && !start -> start = true
                left || right || next || prev -> {
                    val step = if (left || prev) -1 else 1
                    val nextSlot = (selected + step).mod(size)
                    select(if (nextSlot == homeBoard) (nextSlot + step).mod(size) else nextSlot, now)
                    bannerAt = now
                    oldPage = page.toFloat()
                }
            }
            return
        }
        if (progress(now) > 0f) return
        if (shortcut != null) {
            when {
                ok && shortcut == Shortcut.Settings -> settings()
                ok -> messages = true
                left -> shortcut = Shortcut.Settings
                right -> shortcut = Shortcut.Messages
                code == KEYCODE_DPAD_UP -> shortcut = null
            }
            return
        }
        val row = selected % PAGE / 4
        val col = selected % 4
        when {
            ok -> {
                if (now - pageTime < PAGE_SLIDE_MS) return
                if (selected == homeBoard) return switchHome()
                opening = true
                returning = false
                cancelledFade = 0f
                openedAt = now
                bannerAt = now + OPEN_MS
                start = true
            }
            left && col > 0 -> select(selected - 1, now)
            right && col < 3 -> select(selected + 1, now)
            left || prev -> turn(-1, now)
            right || next -> turn(1, now)
            code == KEYCODE_DPAD_UP && row > 0 -> select(selected - 4, now)
            code == KEYCODE_DPAD_DOWN -> {
                if (row < 2 && selected - col + 4 < size) select(minOf(selected + 4, size - 1), now)
                else shortcut = if (col < 2) Shortcut.Settings else Shortcut.Messages
            }
        }
    }
}

internal fun ease(fraction: Float): Float {
    val p = fraction.coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}
