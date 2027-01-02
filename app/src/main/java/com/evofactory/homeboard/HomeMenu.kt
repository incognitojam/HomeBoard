package com.evofactory.homeboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock.uptimeMillis
import android.view.KeyEvent
import android.view.View

internal const val RETURN_TO_CHANNELS = "com.evofactory.homeboard.RETURN_TO_CHANNELS"

/** Still the TV's while the menu is open */
private val TvKeys = setOf(
    KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
    KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_SLEEP,
)

internal class HomeMenuAudio(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener { }.build()
    private val pool = SoundPool.Builder().setAudioAttributes(attributes).setMaxStreams(3).build()
    private val samples = listOf("home_menu_open", "menu_focus", "home_menu_close", "home_goto_menu")
        .associateWith { name ->
            val id = context.resources.getIdentifier(name, "raw", context.packageName)
            if (id == 0) 0 else pool.load(context, id, 1)
        }

    fun open() {
        manager.requestAudioFocus(focus)
        play("home_menu_open")
    }

    fun play(name: String) {
        val sample = samples.getValue(name)
        if (sample != 0) pool.play(sample, .65f, .65f, 1, 0, 1f)
    }

    fun close() { manager.abandonAudioFocusRequest(focus) }
    fun release() = pool.release()
}

internal class HomeMenu(
    context: Context,
    private val audio: HomeMenuAudio,
    private val finish: (Boolean) -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val opened = uptimeMillis()
    private var closing: Long? = null
    private var keep = false
    var returning = false
        private set
    private val done = Runnable { finish(returning) }

    init {
        isFocusableInTouchMode = true
        contentDescription = "HOME Menu"
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(done)
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode in TvKeys) return false
        if (closing != null || event.isCanceled || event.action != KeyEvent.ACTION_UP) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK -> close(false)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> close(!keep)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val right = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                if (right != keep) {
                    keep = right
                    audio.play("menu_focus")
                    invalidate()
                }
            }
        }
        return true
    }

    private fun close(returnHome: Boolean) {
        returning = returnHome
        audio.play(if (returnHome) "home_goto_menu" else "home_menu_close")
        closing = uptimeMillis()
        invalidate()
        postDelayed(done, if (returnHome) 350 else 200)
    }

    override fun onDraw(canvas: Canvas) {
        val now = uptimeMillis()
        val enter = ((now - opened) / 230f).coerceAtMost(1f)
        val exit = closing?.let { ((now - it) / 200f).coerceAtMost(1f) } ?: 0f
        val fade = if (returning) ((now - closing!!) / 320f).coerceAtMost(1f) else 0f
        val amount = (1 - (1 - enter) * (1 - enter)) * (1 - exit * exit)
        canvas.drawColor(Color.argb((82 * amount).toInt(), 0, 0, 0))
        canvas.scale(width / 960f, height / 540f)
        paint.color = Color.BLACK
        canvas.drawRect(0f, 0f, 960f, 76 * amount, paint)
        canvas.drawRect(0f, 540 - 84 * amount, 960f, 540f, paint)
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 43f
        canvas.drawText("HOME Menu", 34f, 76 * amount - 16, paint)
        paint.textSize = 28f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("Home or Back to close", 480f, 592 - 84 * amount, paint)
        canvas.saveLayerAlpha(0f, 140f, 960f, 395f, (255 * amount).toInt())
        button(canvas, 282f, "Return to Channels", !keep)
        button(canvas, 678f, "Keep watching", keep)
        canvas.restore()
        canvas.drawColor(Color.argb((255 * fade).toInt(), 0, 0, 0))
        if (enter < 1 || closing != null && exit < 1 || returning && fade < 1) postInvalidateOnAnimation()
    }

    private fun button(canvas: Canvas, x: Float, label: String, selected: Boolean) {
        canvas.save()
        canvas.translate(x, 261f)
        if (selected) canvas.scale(1.075f, 1.075f)
        paint.color = 0x66000000
        canvas.drawRoundRect(-166f, -48f, 178f, 60f, 54f, 54f, paint)
        paint.color = if (selected) 0xff4b91de.toInt() else 0xffa2acbf.toInt()
        canvas.drawRoundRect(-172f, -54f, 172f, 54f, 54f, 54f, paint)
        paint.shader = LinearGradient(0f, -51f, 0f, 51f,
            intArrayOf(0xffe5eef7.toInt(), if (selected) 0xffbcdffe.toInt() else 0xfff5f7fb.toInt(),
                if (selected) 0xff8ea9d2.toInt() else 0xffbac6d5.toInt()),
            floatArrayOf(0f, .72f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(-169f, -51f, 169f, 51f, 51f, 51f, paint)
        paint.shader = null
        paint.color = 0x88ffffff.toInt()
        canvas.drawRoundRect(-149f, -47f, 149f, -10f, 32f, 32f, paint)
        paint.color = if (selected) 0xff163b75.toInt() else 0xff535960.toInt()
        paint.textSize = 31f
        canvas.drawText(label, 0f, 11f, paint)
        canvas.restore()
    }
}
