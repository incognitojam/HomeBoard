package com.evofactory.homeboard

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

private const val TAG = "HomeOverride"

/** The TVs' own home screens */
private val StockLaunchers = setOf(
    "com.google.android.tvlauncher", // Android TV
    "com.google.android.apps.tv.launcherx", // Google TV
    "com.google.android.leanbacklauncher", // older Android TV
)

// Crash guard: this many launches without the launcher starting properly switches the override off
private const val MAX_FAILED_LAUNCHES = 3
private const val FAILED_LAUNCH_WINDOW_MS = 30_000L

private const val CONNECT_CHECK_DELAY_MS = 1_500L

// The stock home screen opening this soon after HomeBoard was in front: Home was pressed in HomeBoard
private const val LEFT_FOR_HOME_MS = 1_500L

/**
 * Optional "replace the home screen": the Home button opens this launcher instead of the TV's own
 * home screen, and when that one comes up anyway (leaving an app, after a reboot), this launcher
 * is opened on top of it.
 *
 * Channels also uses the Helper for its HOME Menu while another app or stream is in front.
 */
class HomeOverrideService : AccessibilityService() {
    private val prefs by lazy { LauncherPrefs(this) }
    private val channelsEnabled get() = prefs.channels && !prefs.replaceHomeAutoOff
    private var audio: HomeMenuAudio? = null
    private var menu: HomeMenu? = null
    private var appWindow: Int? = null
    private var takingHome = false
    private val sleepReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = dismiss()
    }
    private val handler = Handler(Looper.getMainLooper())
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> updateKeyCatching() }

    // The stock launchers' home screen activities. Their other windows, e.g. Google TV's settings
    // panel, are left alone so the TV's settings stay reachable.
    private val homeActivities by lazy {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo }
            .filter { it.packageName in StockLaunchers }
            .map { it.name }
            .toSet()
    }

    override fun onServiceConnected() {
        running = true
        AppLog.i(TAG, "Home button helper running")
        ContextCompat.registerReceiver(this, sleepReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_DREAMING_STARTED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        prefs.addChangeListener(prefsListener)
        updateKeyCatching()
        // After a reboot or an update the stock home screen may already be up, and opens no new
        // window. Checked after a moment: right after connecting, the active window isn't known yet.
        handler.postDelayed({
            if (prefs.reopenAfterHome && rootInActiveWindow?.packageName?.toString() in StockLaunchers) bringLauncherBack()
        }, CONNECT_CHECK_DELAY_MS)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    private fun disconnect() {
        if (!running) return
        running = false
        dismiss()
        audio?.release()
        audio = null
        unregisterReceiver(sleepReceiver)
        AppLog.i(TAG, "Home button helper stopped")
        prefs.removeChangeListener(prefsListener)
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED && menu?.returning == false) {
            val top = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.id
            if (appWindow != null && top != appWindow) dismiss()
            else appWindow = top
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || !prefs.reopenAfterHome) return
        if (event.packageName?.toString() !in StockLaunchers) return
        if (event.className?.toString() !in homeActivities) return
        // Without the Home button caught, only this tells that it was pressed in HomeBoard
        val wasInFront = MainActivity.inFront ||
            SystemClock.elapsedRealtime() - MainActivity.leftFrontAt < LEFT_FOR_HOME_MS
        if (wasInFront && prefs.replaceHome) HomePress.press()
        bringLauncherBack()
    }

    /**
     * Android can only pass this service all keys or none, and a held volume button may stop
     * repeating with all of them. So it asks for them only while catching the Home button.
     */
    private fun updateKeyCatching() {
        if (channelsEnabled) {
            if (audio == null) audio = runCatching { HomeMenuAudio(this) }.getOrNull()
        } else {
            dismiss()
            audio?.release()
            audio = null
        }
        configureEvents()
    }

    private fun configureEvents() {
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        var flags = if (prefs.catchHomeKey || channelsEnabled) info.flags or flag else info.flags and flag.inv()
        val watch = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        flags = if (menu != null) flags or watch else flags and watch.inv()
        if (flags == info.flags) return
        info.flags = flags
        info.eventTypes = if (menu != null) AccessibilityEvent.TYPE_WINDOWS_CHANGED
            else AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        info.packageNames = if (menu == null) StockLaunchers.toTypedArray() else emptyArray()
        serviceInfo = info
    }

    /**
     * Catches the Home button before the TV acts on it. Android holds back apps that open something
     * within 5 s of Home being pressed (its "app switch" protection), so reacting to the stock home
     * screen once it's up would leave it on screen for 5 s. This way it never opens.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return menu?.dispatchKeyEvent(event) ?: false
        val screensaver = CameraScreensaver.showing ?: ArtScreensaver.showing
        val offer = channelsEnabled && screensaver == null && (!MainActivity.inFront || LivePlayback.session != null)
        // A press is taken whole or not at all: Android goes on repeating one it only saw the start of
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            takingHome = menu != null || offer || prefs.catchHomeKey
        }
        if (!takingHome) return false
        if (event.action != KeyEvent.ACTION_UP || event.isCanceled) return true
        val held = event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
        if (!held) {
            menu?.let { return it.dispatchKeyEvent(event) }
            if (offer && showMenu()) return true
        }
        if (!prefs.catchHomeKey) {
            if (!held) performGlobalAction(GLOBAL_ACTION_HOME)
            return true
        }
        dismiss()
        // HomeBoard already in front: back to its Home tab, closing what's open
        if (MainActivity.inFront) {
            HomePress.press()
            return true
        }
        // HomeBoard's screensaver ends, and the launcher opens on its Home tab, whatever was under it
        if (screensaver != null && prefs.replaceHome) {
            AppLog.i(TAG, "Home pressed in the screensaver: ending it")
            screensaver.finish()
            HomePress.press(inLauncher = false)
        }
        if (!bringLauncherBack()) {
            // Override just switched off by the crash guard, or the launcher couldn't be opened:
            // do what Home normally does
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
        return true
    }

    private fun showMenu(): Boolean {
        val sounds = audio ?: return false
        return try {
            val view = HomeMenu(this, sounds) { returning ->
                if (returning && bringLauncherBack(fromMenu = true)) {
                    // Keep the faded picture covered until the grid draws, even on a cold start.
                    uncoverGrid = Runnable { dismiss() }
                    handler.postDelayed(launchTimeout, 2000)
                } else {
                    dismiss()
                    if (returning) performGlobalAction(GLOBAL_ACTION_HOME)
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
            getSystemService(WindowManager::class.java).addView(view, params)
            menu = view
            sounds.open()
            // A first window query can block while Android collects the list. Acknowledge
            // Home and draw the overlay before asking, so the key filter cannot time out.
            view.post {
                if (menu === view) {
                    configureEvents()
                    appWindow = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.id
                }
            }
            true
        } catch (e: RuntimeException) {
            AppLog.w(TAG, "Could not open HOME Menu", e)
            dismiss()
            false
        }
    }

    private val launchTimeout = Runnable {
        dismiss()
        if (!MainActivity.inFront || LivePlayback.session != null) performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun dismiss() {
        val view = menu ?: return
        handler.removeCallbacks(launchTimeout)
        uncoverGrid = null
        menu = null
        appWindow = null
        audio?.close()
        getSystemService(WindowManager::class.java).removeViewImmediate(view)
        if (running) configureEvents()
    }

    override fun onInterrupt() = dismiss()

    /** Opens this launcher; false if the override is off (or the crash guard just switched it off) */
    private fun bringLauncherBack(fromMenu: Boolean = false): Boolean {
        if (!fromMenu && !prefs.replaceHome) return false
        if (!MainActivity.running && tooManyFailedLaunches()) {
            // The launcher keeps failing to start: give the TV its own home screen back
            prefs.stopReplacingHome()
            prefs.replaceHomeAutoOff = true
            return false
        }
        // No transition animation: keeps the stock home screen's flash as short as possible
        return try {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                    if (fromMenu) action = RETURN_TO_CHANNELS
                },
                ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle(),
            )
            true
        } catch (e: RuntimeException) {
            AppLog.w(TAG, "Couldn't open the launcher", e)
            // Never leave the Home button doing nothing
            false
        }
    }

    /** Crash guard: counts launches until MainActivity has started properly (it then resets the count) */
    private fun tooManyFailedLaunches(): Boolean {
        val now = System.currentTimeMillis()
        val since = prefs.overrideLaunchesSince
        if (now < since || now - since > FAILED_LAUNCH_WINDOW_MS) {
            prefs.overrideLaunches = 0
            prefs.overrideLaunchesSince = now
        }
        prefs.overrideLaunches += 1
        return prefs.overrideLaunches > MAX_FAILED_LAUNCHES
    }

    companion object {
        internal var uncoverGrid: Runnable? = null
            private set

        /**
         * Whether Android is running the service right now. It shares the launcher's process, so this
         * is exact; being on in Accessibility settings doesn't mean it runs.
         */
        var running by mutableStateOf(false)
            private set
    }
}

/** Whether the user has turned on the home override's accessibility service in the TV's settings */
fun Context.isHomeOverrideServiceOn(): Boolean {
    val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    val service = ComponentName(this, HomeOverrideService::class.java)
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == service }
}
