package com.evofactory.homeboard

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

internal class HaPopup(val item: HaPushMessage, val icon: String?)

/** Main thread only. Replacing or clearing the front item cancels its window and timer. */
internal class PopupQueue(private val dashboardVisible: StateFlow<Boolean>) {
    private val pending = mutableListOf<HaPopup>()
    val current = MutableStateFlow<HaPopup?>(null)

    fun offer(popup: HaPopup) {
        if (dashboardVisible.value) return
        val tag = popup.item.tag
        val index = pending.indexOfFirst { tag != null && it.item.tag == tag }
        if (index == 0) {
            // A frequently updated countdown must let other messages through.
            pending.removeAt(0)
            pending.add(popup)
        } else if (index > 0) {
            pending[index] = popup
        } else {
            // During a burst keep the visible message and at most three more.
            if (pending.size == 4) pending.removeAt(1)
            pending.add(popup)
        }
        current.value = pending.first()
    }

    suspend fun display(show: suspend (HaPopup) -> Unit) {
        dashboardVisible.collectLatest { visible ->
            if (visible) {
                // Going Home cancels the current window and discards the entire burst.
                pending.clear()
                current.value = null
            } else {
                current.collectLatest { popup ->
                    if (popup != null) {
                        show(popup)
                        finish(popup)
                    }
                }
            }
        }
    }

    fun clear(tag: String) {
        pending.removeAll { it.item.tag == tag }
        current.value = pending.firstOrNull()
    }

    fun finish(popup: HaPopup) {
        if (pending.remove(popup)) current.value = pending.firstOrNull()
    }
}

internal class HaPopups(private val context: Context) {
    private val queue = PopupQueue(MainActivity.dashboardVisible)

    fun offer(item: HaPushMessage, icon: String?) {
        if (ScreenState.interactive) queue.offer(HaPopup(item, icon))
    }

    fun clear(tag: String) = queue.clear(tag)

    suspend fun display() {
        queue.display { popup ->
            try {
                if (ScreenState.interactive && Settings.canDrawOverlays(context)) show(popup)
            } catch (_: WindowManager.BadTokenException) {
                AppLog.w("HaPush", "Android declined the popup window")
            } catch (_: SecurityException) {
                AppLog.w("HaPush", "Popup permission unavailable")
            }
        }
    }

    private fun dp(value: Int) = (context.resources.displayMetrics.density * value).roundToInt()

    private suspend fun show(popup: HaPopup) {
        val wm = context.getSystemService(WindowManager::class.java)
        val panel = panel(popup)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(32)
            y = dp(29)
            title = "HomeBoard popup"
        }
        panel.alpha = 0f
        panel.translationY = -dp(10).toFloat()
        wm.addView(panel, params)
        try {
            panel.animate().alpha(1f).translationY(0f).setDuration(180).start()
            delay(6_000)
            panel.animate().alpha(0f).setDuration(180).start()
            delay(180)
        } finally {
            panel.animate().cancel()
            wm.removeViewImmediate(panel)
        }
    }

    private suspend fun panel(popup: HaPopup): View {
        val icons = loadMdiCharacters(context)
        val code = icons[popup.icon.orEmpty().removePrefix("mdi:").removePrefix("hass:")] ?: icons.getValue("bell")
        val icon = TextView(context).apply {
            typeface = resources.getFont(R.font.mdi)
            text = String(Character.toChars(code))
            textSize = 26f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(0xffacd5ff.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xff374858.toInt())
            }
        }
        val title = popup.item.title?.takeIf { it.isNotBlank() }
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            addView(TextView(context).apply {
                text = title ?: popup.item.message
                setTextColor(Color.WHITE)
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
                maxWidth = dp(320)
                maxLines = if (title == null) 3 else 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (title == null) return@apply
            addView(TextView(context).apply {
                text = popup.item.message
                setTextColor(0xffd1d7df.toInt())
                textSize = 16f
                includeFontPadding = false
                maxWidth = dp(320)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(17), dp(13), dp(22), dp(13))
            background = GradientDrawable().apply {
                setColor(0xf525282e.toInt())
                cornerRadius = dp(17).toFloat()
            }
            addView(icon, dp(42), dp(42))
            addView(copy)
        }
    }
}
