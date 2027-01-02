package com.evofactory.homeboard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.os.PowerManager
import android.os.SystemClock.uptimeMillis
import android.provider.Settings
import android.view.KeyEvent
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class Channels(
    private val activity: MainActivity,
    private val prefs: LauncherPrefs,
    private val switchHome: () -> Unit,
) {
    private val menu = ChannelMenu()
    private val board = ChannelView(activity, menu)
    private val audio = ChannelAudio(activity, menu, video = board.video)
    private var banners: Job? = null
    private var handoff: Job? = null
    // A reboot starts a new visit, even if the TV last shut down inside an app.
    private val boot = Settings.Global.getInt(activity.contentResolver, Settings.Global.BOOT_COUNT, 0)
    private var destination = prefs.channelReturn?.takeIf { it.startsWith("$boot:") }?.substringAfter(':')?.ifEmpty { null }
    private var returnCue = if (destination != null && activity.intent.action == RETURN_TO_CHANNELS) Cue.BOOT else Cue.BACK
    private var apps: List<InstalledApp>? = null
    private var wakeKey: Int? = null
    private val idleLock = createIdleLock()
    private var idleLimitMs = 0L
    private var standbyAt = 0L

    // A normal keepScreenOn window restarts the TV's standby countdown when released.
    // This timeout lets Android sleep on schedule, without changing the selected DreamService.
    @Suppress("DEPRECATION")
    private fun createIdleLock() = activity.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "HomeBoard:ChannelsDim")
        .apply { setReferenceCounted(false) }

    private fun wakeMenu(renew: Boolean = true): Boolean {
        val now = uptimeMillis()
        if (renew) standbyAt = now + idleLimitMs
        if (standbyAt > now && board.active && activity.hasWindowFocus() &&
            LivePlayback.session == null) {
            idleLock.acquire(standbyAt - now)
        }
        return board.wake()
    }

    private fun releaseMenu() {
        if (idleLock.isHeld) idleLock.release()
    }

    init {
        val saved = prefs.forecastCity
        menu.forecastCity.value = globeCities.indexOfFirst { it.name == saved }.takeIf { it >= 0 }
        menu.reset(uptimeMillis())
        val session = LivePlayback.session
        if (session != null) playing(session.channel)
        else if (destination == null) audio.arrive(Cue.BOOT)
    }

    @Composable
    fun Content(
        visible: List<InstalledApp>?, connection: HaConnection, weather: String?,
        overview: DashboardOverview?, configured: Boolean,
    ) {
        BackHandler {
            if (LivePlayback.session != null) closePlayer()
            else if (!wakeMenu()) back()
        }
        val homePressesAtStart = remember { HomePress.count }
        LaunchedEffect(HomePress.count) { if (HomePress.count != homePressesAtStart) home() }
        LaunchedEffect(menu) {
            snapshotFlow { menu.forecastCity.value }.collect { index ->
                prefs.forecastCity = index?.let { globeCities[it].name }
            }
        }
        ForecastSource(menu, activity.loadForecasts, connection, weather)
        val tiles = remember(visible) {
            visible?.let {
                val settings = activity.packageManager.resolveActivity(
                    Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_DEFAULT_ONLY,
                )?.activityInfo?.packageName
                it.filterNot { app -> app.key == settings }
            }
        }
        SideEffect {
            if (tiles != null && apps != tiles) {
                apps = tiles
                menu.refresh(tiles, uptimeMillis(), destination)
                if (menu.opening && LivePlayback.session == null) audio.sync()
                loadBanners()
            }
        }
        LaunchedEffect(menu.messages) {
            val target = if (menu.messages) 1f else 0f
            if (board.slide.value != target) board.slide.animateTo(target, tween(360))
        }
        AndroidView(factory = { board }, modifier = Modifier.fillMaxSize().offset {
            IntOffset(0, -(board.height * board.slide.value).toInt())
        })
        MessageBoard(board, overview, connection, configured, prefs, audio)
    }

    private fun closeMessages() {
        menu.messages = false
        board.invalidate()
        audio.play(Cue.BACK)
    }

    private fun back() {
        if (menu.messages) return closeMessages()
        if (menu.forecast != null) return input(KeyEvent.KEYCODE_BACK, false)
        val leavingPreview = menu.opening || menu.shortcut != null
        val cancellingStart = menu.startingAt != null
        menu.back(uptimeMillis())
        if (cancellingStart && board.active) audio.enter()
        if (leavingPreview) audio.play(Cue.BACK)
    }

    fun home(fromMenu: Boolean = false) {
        if (fromMenu && destination != null) returnCue = Cue.BOOT
        wakeMenu()
        if (LivePlayback.session != null) return closePlayer()
        if (menu.messages) return closeMessages()
        if (destination != null || menu.returning && menu.progress(uptimeMillis()) > 0) return
        val now = uptimeMillis()
        when {
            menu.forecast != null -> menu.returnToGrid(now)
            menu.opening -> menu.back(now)
            menu.shortcut != null -> menu.reset(now)
            else -> return
        }
        audio.arrive(Cue.BACK)
        if (board.active) audio.enter()
    }

    private fun rememberReturn(key: String) {
        destination = key
        prefs.channelReturn = "$boot:$key"
    }

    fun playing(channel: LiveChannel) {
        audio.leave()
        releaseMenu()
        menu.reset(uptimeMillis())
        rememberReturn(channel.key)
    }

    fun closePlayer(resumeAudio: Boolean = true) {
        val session = LivePlayback.session ?: return
        LivePlayback.close()
        wakeMenu()
        if (destination == null) rememberReturn(session.channel.key)
        if (board.active) returnToMenu(resumeAudio)
    }

    private val fallback = Runnable { uncover() }

    fun uncover() {
        if (!menu.holding || board.onReturn != null) return
        activity.window.decorView.removeCallbacks(fallback)
        // From the HOME Menu the screen is black, not the held artwork
        returnToMenu(fade = returnCue == Cue.BOOT)
    }

    // Start the clock only when the player is gone and the first frame can actually draw.
    private fun returnToMenu(resumeAudio: Boolean = true, fade: Boolean = true) {
        board.onReturn = {
            menu.refresh(apps.orEmpty(), uptimeMillis(), destination)
            menu.returnToGrid(uptimeMillis(), fade = fade)
            destination = null
            prefs.channelReturn = null
            if (resumeAudio) {
                audio.arrive(returnCue)
                audio.enter(returning = true)
            }
            returnCue = Cue.BACK
        }
        board.invalidate()
    }

    fun resume() {
        wakeKey = null
        val limit = 30 * 60_000L
        idleLimitMs = try {
            Settings.Secure.getLong(activity.contentResolver, "sleep_timeout", limit)
                .takeIf { it in 1..limit } ?: limit
        } catch (_: SecurityException) {
            limit
        }
        board.active = true
        wakeMenu()
        if (LivePlayback.session == null) {
            val key = destination
            when {
                key == null -> audio.enter()
                key.startsWith("channel:") -> returnToMenu()
                else -> {
                    // The closing app can still cover us for most of the zoom.
                    menu.refresh(apps.orEmpty(), uptimeMillis(), key)
                    menu.returnToGrid(uptimeMillis(), hold = true, fade = false)
                    activity.window.decorView.postDelayed(fallback, 600)
                }
            }
        }
        loadBanners()
        board.invalidate()
    }

    private fun loadBanners() {
        val nearby = menu.nearbyApps()
        banners?.cancel()
        banners = activity.lifecycleScope.launch(Dispatchers.IO) {
            for (app in nearby) {
                ensureActive()
                try {
                    loadTileImage(activity.applicationContext, app)
                } catch (_: RuntimeException) {
                    // A package with unreadable artwork still has a launchable text tile.
                }
            }
        }
    }

    fun pause() {
        activity.window.decorView.removeCallbacks(fallback)
        board.onReturn = null
        board.active = false
        releaseMenu()
        audio.leave()
        handoff?.cancel()
        banners?.cancel()
        if (menu.startingAt != null) menu.reset(uptimeMillis())
    }

    fun release() {
        pause()
        audio.release()
    }

    private fun openSettings() {
        if (destination != null) return
        audio.leave()
        rememberReturn("settings:${menu.selected}")
        try {
            activity.openSystemSettings()
        } catch (e: RuntimeException) {
            AppLog.w("Channels", "TV settings unavailable", e)
        }
        handoff = activity.lifecycleScope.launch {
            delay(1000)
            returnToMenu()
        }
    }

    private fun startChannel() {
        val press = menu.startingAt
        handoff = activity.lifecycleScope.launch {
            delay(START_MS)
            if (press != menu.startingAt) return@launch
            if (menu.selected == FORECAST) {
                menu.openForecast(uptimeMillis())
                audio.play(Cue.FORECAST_OPEN)
                return@launch
            }
            val app = menu.app(menu.selected)
            if (app == null) {
                val channel = checkNotNull(menu.station(menu.selected))
                playing(channel)
                LivePlayback.open(channel)
            } else {
                audio.leave()
                rememberReturn(app.key)
                activity.launch(app)
                // Recover if Android never pauses us after a failed launch.
                delay(1000)
                if (menu.startingAt == press) returnToMenu()
            }
        }
    }

    private fun input(code: Int, repeated: Boolean) {
        if (menu.messages) {
            if (board.messageKey?.invoke(code, repeated) == true) closeMessages()
            return
        }
        menu.forecast?.let { screen ->
            val depth = screen.depth
            val page = screen.globe?.detail?.page ?: screen.page
            val globe = screen.globe
            val change = globe?.lastInput
            val cursor = globe?.focus
            val moving = globe?.moving
            val locations = screen.locations
            val choice = locations?.choice
            menu.press(code, uptimeMillis(), repeated)
            when {
                menu.forecast == null || screen.depth < depth -> audio.play(Cue.FORECAST_BACK)
                screen.depth > depth -> audio.play(Cue.FORECAST_OPEN)
                repeated -> Unit
                locations != screen.locations || moving != globe?.moving -> audio.play(Cue.FORECAST_BUTTON)
                cursor != globe?.focus || choice != locations?.choice -> audio.play(Cue.FORECAST_FOCUS)
                page != (screen.globe?.detail?.page ?: screen.page) -> audio.play(Cue.FORECAST_PAGE)
                change != globe?.lastInput && moving == false -> audio.play(Cue.FORECAST_BUTTON)
            }
            return
        }
        val page = menu.page
        val tile = menu.selected
        val shortcut = menu.shortcut
        val preview = menu.opening
        val start = menu.start
        val pending = menu.startingAt
        menu.press(code, uptimeMillis(), repeated, switchHome, ::openSettings, ::startChannel)
        if (page != menu.page) loadBanners()
        val cue = when {
            menu.messages -> Cue.OPEN
            pending != menu.startingAt -> Cue.START
            preview != menu.opening -> if (menu.opening) Cue.OPEN else Cue.BACK
            page != menu.page -> Cue.PAGE
            tile != menu.selected || shortcut != menu.shortcut || start != menu.start -> Cue.FOCUS
            else -> return
        }
        audio.play(cue)
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) {
            wakeKey = null
            wakeMenu(renew = false)
        } else releaseMenu()
    }

    fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (LivePlayback.session != null) return false
        val waking = event.action == KeyEvent.ACTION_DOWN && wakeMenu()
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) wakeKey = null
                if (waking) wakeKey = event.keyCode
                if (event.keyCode == wakeKey) {
                    if (event.action == KeyEvent.ACTION_UP) wakeKey = null
                    return true
                }
                if (menu.holding || board.onReturn != null) {
                    if (event.action != KeyEvent.ACTION_DOWN) return true
                    // Navigation wins over the animation. OK or Back just lands on the tile.
                    uncover()
                    board.beginReturn()
                    if (menu.shortcut == null) menu.reset(uptimeMillis())
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            wakeKey = event.keyCode
                            return true
                        }
                    }
                }
                if (event.keyCode == KeyEvent.KEYCODE_BACK) return false
                if (event.action == KeyEvent.ACTION_DOWN) {
                    input(event.keyCode, event.repeatCount > 0)
                }
                return true
            }
        }
        return false
    }
}

internal class ChannelView(context: Context, val menu: ChannelMenu) : FrameLayout(context) {
    private val renderer = ChannelRenderer(context)
    val video = BannerVideo(this)
    var onReturn: (() -> Unit)? = null
    fun beginReturn() {
        onReturn?.invoke()
        onReturn = null
    }
    val slide = Animatable(0f)
    var messageKey: ((Int, Boolean) -> Boolean)? = null
    var active = false
    private val tick = Runnable { invalidate() }
    private val idleMs = 5 * 60_000L
    val dimAt = mutableLongStateOf(uptimeMillis() + idleMs)

    fun wake(): Boolean {
        val now = uptimeMillis()
        invalidate()
        val dimmed = now >= dimAt.longValue
        dimAt.longValue = now + idleMs
        return dimmed
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        video.resize()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        video.finish()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        removeCallbacks(tick)
        // Draw the video first. The SD pass masks it to the TV shape and keeps the arrows in front.
        if (childCount > 0) {
            canvas.drawColor(android.graphics.Color.BLACK)
            super.dispatchDraw(canvas)
        }
        if (!active || LivePlayback.session != null) {
            renderer.present(canvas, width, height)
            return
        }
        // Not while held: the closing app would show again, still fading out above us
        if (!menu.holding) HomeOverrideService.uncoverGrid?.let { post(it) }
        beginReturn()
        val now = uptimeMillis()
        if (menu.messages) {
            renderer.present(canvas, width, height)
            return
        }
        renderer.draw(canvas, width, height, menu, now, System.currentTimeMillis(), video.picture)
        val dimAt = dimAt.longValue
        if (now >= dimAt) {
            canvas.drawARGB((160 * ease((now - dimAt) / 1500f)).toInt(), 0, 0, 0)
        }
        val age = now - menu.focusTime
        val moving = menu.forecast != null || menu.opening || menu.progress(now) > 0f ||
            age < 430 || age in 2050..2300 || now - dimAt in 0..1500
        if (moving && !menu.holding) postInvalidateOnAnimation()
        else postOnAnimationDelayed(tick, if (age in 1800..2049) 2050 - age else 250L)
    }
}
