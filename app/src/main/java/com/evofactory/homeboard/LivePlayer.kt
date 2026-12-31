package com.evofactory.homeboard

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.CaptioningManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.util.Consumer
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TimeBar
import androidx.tv.material3.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

enum class LiveChannel(val id: String, val key: String, val title: String, val packageName: String, val stream: String) {
    NHK("nhk_world", "channel:nhk", "NHK World", "jp.or.nhk.nhkworld.tv", "https://masterpl.hls.nhkworld.jp/hls/w/live/master.m3u8"),
    RT("rt", "channel:rt", "RT", "com.rt.tv", "https://rt-glb.rttv.com/live/rtnews/playlist.m3u8"),
    // The one https://news.sky.com/watch-live falls back to
    SKY("sky_news", "channel:sky", "Sky News", "com.sky.news.androidtv", "https://linear901-oo-hls0-prd-gtm.delivery.skycdp.com/17501/sde-fast-skynews/master.m3u8"),
    GB("gb_news", "channel:gb", "GB News", "uk.gbnews.app", "https://live-gbnews.simplestreamcdn.com/s3/gbnews_subs/index.m3u8"),
    EURONEWS("euronews", "channel:euronews", "Euronews", "com.euronews.express", "https://cdn-euronews.akamaized.net/live/eds/euronews-en/25002/index.m3u8");

    companion object {
        fun of(id: Any?) = entries.firstOrNull { it.id == id }
        fun fromLink(link: String?) = entries.firstOrNull { link == "homeboard://live/${it.id}" }
    }
}

/** How long a stream may take to start before its backup runs instead */
private const val START_LIMIT_MS = 15_000L

internal object LivePlayback {
    // A fresh session restarts playback even when the same link opens again.
    class Session(val channel: LiveChannel, val backup: ((CoroutineScope) -> Unit)?)
    var session by mutableStateOf<Session?>(null)
        private set

    /** [backup] runs instead when the stream doesn't start, or stops for good: by then what opened it may be gone, so it's given a scope */
    fun open(channel: LiveChannel, backup: ((CoroutineScope) -> Unit)? = null) {
        session = Session(channel, backup)
    }

    fun close() {
        session = null
    }

    fun openFrom(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) LiveChannel.fromLink(intent.dataString)?.let { open(it) }
    }
}

/** How far playback is behind live, for the player's controls, or null when it's live */
internal fun behindLive(behindMs: Long): String? {
    val seconds = behindMs / 1000
    // A short wait for data isn't worth a mention
    return if (seconds < 4) null else "−%d:%02d".format(seconds / 60, seconds % 60)
}

/** Measures how far playback is behind where it started, which is live. Not every stream says what time its pictures are from. */
private class LiveDelay {
    private val window = Timeline.Window()
    private var atStart: Long? = null

    fun started(player: Player) {
        if (atStart == null) atStart = delay(player, player.currentPosition)
    }

    fun reset() {
        atStart = null
    }

    fun behind(player: Player, position: Long) = atStart?.let { delay(player, position) - it } ?: 0

    private fun delay(player: Player, position: Long): Long {
        player.currentTimeline.getWindow(player.currentMediaItemIndex, window)
        return SystemClock.elapsedRealtime() - window.positionInFirstPeriodMs - position
    }
}

/** Replaces the controls' position and length, which only count the few minutes a live stream keeps */
@OptIn(UnstableApi::class)
private fun PlayerView.showLiveTime(liveDelay: LiveDelay) {
    val time = findViewById<TextView>(androidx.media3.ui.R.id.exo_position)
    (time.parent as ViewGroup).children.forEach { it.isVisible = it === time }
    val density = resources.displayMetrics.density
    time.compoundDrawablePadding = (6 * density).toInt()
    val dot = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xFFFF3B30.toInt())
        (8 * density).toInt().let { setSize(it, it) }
    }
    var scrub: Long? = null
    fun show() {
        val player = player ?: return
        val behind = behindLive(liveDelay.behind(player, scrub ?: player.currentPosition))
        time.text = behind ?: "Live"
        time.setCompoundDrawablesRelativeWithIntrinsicBounds(dot.takeIf { behind == null }, null, null, null)
    }
    findViewById<PlayerControlView>(androidx.media3.ui.R.id.exo_controller).setProgressUpdateListener { _, _ -> show() }
    findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress).addListener(object : TimeBar.OnScrubListener {
        override fun onScrubStart(timeBar: TimeBar, position: Long) = onScrubMove(timeBar, position)
        override fun onScrubMove(timeBar: TimeBar, position: Long) {
            scrub = position
            show()
        }
        override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
            scrub = null
        }
    })
}

@OptIn(UnstableApi::class)
@Composable
internal fun LivePlayer(session: LivePlayback.Session, onClose: () -> Unit) {
    val activity = LocalActivity.current as ComponentActivity
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var status by remember { mutableStateOf<String?>("Connecting…") }

    CloseOnHomePress(onClose)
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { onClose() }
    var playing by remember { mutableStateOf(false) }
    var captions by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var started by remember { mutableStateOf(false) }
    val liveDelay = remember { LiveDelay() }
    fun giveUp(why: String = "Unavailable · Back to close") {
        // Closed already, by the user or by an earlier failure
        if (LivePlayback.session !== session) return
        if (session.backup == null) status = why
        else {
            onClose()
            session.backup.invoke(activity.lifecycleScope)
        }
    }
    fun backToLive() {
        liveDelay.reset()
        player?.seekToDefaultPosition()
    }
    LaunchedEffect(Unit) {
        if (session.backup == null) return@LaunchedEffect
        delay(START_LIMIT_MS)
        if (!started) giveUp()
    }
    LaunchedEffect(retry) {
        if (retry > 0) {
            delay(2000L * retry)
            backToLive()
            player?.prepare()
        }
    }
    DisposableEffect(activity) {
        val home = Consumer<Intent> {
            if (it.hasCategory(Intent.CATEGORY_HOME)) onClose()
        }
        activity.addOnNewIntentListener(home)
        val stream = ExoPlayer.Builder(activity).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    if (isPlaying) retry = 0
                }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                        onClose()
                    }
                    // Paused until the stream dropped what comes after the part already loaded: that part would play, then jump
                    if (playWhenReady && bufferedPosition < 0) backToLive()
                }
                override fun onTracksChanged(tracks: Tracks) {
                    captions = tracks.containsType(C.TRACK_TYPE_TEXT)
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_BUFFERING) status = "Buffering…"
                    if (state == Player.STATE_READY) {
                        status = null
                        started = true
                        liveDelay.started(this@apply)
                    }
                    if (state == Player.STATE_ENDED) giveUp("Broadcast ended")
                }
                override fun onPlayerError(error: PlaybackException) {
                    val recoverable = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                    if (recoverable && retry < 2) {
                        status = "Reconnecting…"
                        retry++
                    } else {
                        giveUp()
                    }
                }
            })
            // GB News marks its captions as on by default: leave them to the captions button and Android's own caption setting
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .setSelectTextByDefault(activity.getSystemService(CaptioningManager::class.java).isEnabled)
                .build()
            // Without this the button also lists captions inside the picture, which none of these streams have
            val extractors = DefaultHlsExtractorFactory(0, /* exposeCea608WhenMissingDeclarations = */ false)
            setMediaSource(HlsMediaSource.Factory(DefaultDataSource.Factory(activity)).setExtractorFactory(extractors)
                .createMediaSource(MediaItem.fromUri(session.channel.stream)))
            prepare()
            play()
        }
        player = stream
        MainActivity.dashboardVisible.value = false
        onDispose {
            MainActivity.dashboardVisible.value = MainActivity.inFront
            activity.removeOnNewIntentListener(home)
            player = null
            stream.release()
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            val focus = remember { FocusRequester() }
            val view = remember {
                PlayerView(activity).apply {
                    setShowPreviousButton(false)
                    setShowNextButton(false)
                    // Speed, which can't help a live stream, and sound, where NHK lists one track at two qualities
                    findViewById<View>(androidx.media3.ui.R.id.exo_settings).isVisible = false
                    showLiveTime(liveDelay)
                    // Fading leaves only the bar's line for two seconds, with nothing focused, and keys do nothing
                    setControllerAnimationEnabled(false)
                    // The button that had focus goes with the controls, and the next key would only bring focus back
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { if (it != View.VISIBLE) focus.requestFocus() })
                }
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
            AndroidView(
                factory = { view },
                modifier = Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent {
                    val key = it.nativeKeyEvent
                    when (key.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            val focused = view.findFocus()
                            if (view.isControllerFullyVisible && focused != null && focused !== view &&
                                focused.id != androidx.media3.ui.R.id.exo_play_pause
                            ) {
                                view.dispatchKeyEvent(key)
                            } else if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                                retry = 0
                                // Stopped by an error: where it was may no longer be there
                                if (view.player?.playbackState == Player.STATE_IDLE) backToLive()
                                view.player?.let { Util.handlePlayPauseButtonAction(it) }
                                view.showController()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_BACK -> {
                            if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
                                // Before the first picture, and once the stream has stopped, the controls show by themselves
                                val state = view.player?.playbackState
                                val watching = started && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
                                if (watching && view.isControllerFullyVisible) view.hideController() else onClose()
                            }
                            true
                        }
                        else -> if (view.hasFocus()) false else view.dispatchKeyEvent(key)
                    }
                }.focusable(),
                onRelease = { it.player = null },
                update = {
                    it.player = player
                    it.setShowSubtitleButton(captions)
                    it.keepScreenOn = playing
                },
            )
            status?.let { Text(it, color = Color.White, style = HomeBody) }
        }
    }
}
