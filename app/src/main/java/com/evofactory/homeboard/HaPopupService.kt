package com.evofactory.homeboard

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Owns only local push. Dashboard subscriptions still close when the launcher goes away. */
class HaPopupService : Service() {
    private val scope = MainScope()
    private var listening: Job? = null
    private var login: HaServer? = null
    private var name = ""

    private val overlayAccess = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch {
            if (!Settings.canDrawOverlays(this@HaPopupService)) stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(AppOpsManager::class.java).startWatchingMode(
            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, overlayAccess,
        )
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = LauncherPrefs(this)
        val server = HaServer(prefs.haUrl, prefs.haToken, prefs.haRefreshToken)
        if (!server.isSet || server == rejected || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val device = haDeviceName(this, prefs.haDeviceName)
        if (server == login && device == name && listening?.isActive == true) return START_STICKY

        val channel = "ha_popup_listener"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "Home Assistant connection", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_popup)
            .setContentTitle("Home Assistant popups")
            .setContentText("Listening for messages sent to this TV")
            .setOngoing(true)
            .build()
        try {
            startForeground(1, notification)
        } catch (_: IllegalStateException) {
            stopSelf()
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        }

        listening?.cancel()
        login = server
        name = device
        val push = HaPushStatus().also { it.pushTarget = haPushTarget(prefs, server.url) }
        status = push
        listening = scope.launch {
            val popups = HaPopups(applicationContext)
            launch { popups.display() }
            var retry = 5_000L
            while (Settings.canDrawOverlays(this@HaPopupService)) {
                try {
                    haSession(server) {
                        setUpPush(push, prefs, applicationContext, device, popups)
                        if (push.pushConnected) {
                            retry = 5_000L
                            awaitCancellation()
                        }
                    }
                } catch (e: HaException) {
                    push.pushError = "Home Assistant notifications disconnected"
                    if (e.tokenRejected) {
                        rejected = server
                        stopSelf()
                        return@launch
                    }
                } finally {
                    push.pushConnected = false
                }
                delay(retry)
                retry = (retry * 2).coerceAtMost(15_000L)
            }
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        getSystemService(AppOpsManager::class.java).stopWatchingMode(overlayAccess)
        scope.cancel()
        status = null
        super.onDestroy()
    }

    companion object {
        private var rejected: HaServer? = null
        internal var status by mutableStateOf<HaPushStatus?>(null)
            private set

        // Called from the visible launcher on resume and after a login or device name change.
        fun sync(context: Context) {
            val prefs = LauncherPrefs(context)
            val intent = Intent(context, HaPopupService::class.java)
            val server = HaServer(prefs.haUrl, prefs.haToken, prefs.haRefreshToken)
            if (server != rejected) rejected = null
            if (!Settings.canDrawOverlays(context) || !server.isSet || server == rejected) {
                context.stopService(intent)
                return
            }
            try {
                context.startForegroundService(intent)
            } catch (_: IllegalStateException) {
                AppLog.w("HaPush", "Android declined to start background popups")
            } catch (_: SecurityException) {
                AppLog.w("HaPush", "Background popups unavailable")
            }
        }
    }
}
