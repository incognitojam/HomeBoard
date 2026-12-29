package com.evofactory.homeboard

import android.content.Intent
import android.view.KeyEvent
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

enum class LiveChannel(val id: String, val key: String, val title: String, val packageName: String, val stream: String) {
    NHK("nhk_world", "channel:nhk", "NHK World", "jp.or.nhk.nhkworld.tv", "https://masterpl.hls.nhkworld.jp/hls/w/live/master.m3u8"),
    RT("rt", "channel:rt", "RT", "com.rt.tv", "https://rt-glb.rttv.com/live/rtnews/playlist.m3u8");

    companion object {
        fun fromLink(link: String?) = entries.firstOrNull { link == "homeboard://live/${it.id}" }
    }
}

internal object LivePlayback {
    // A fresh session restarts playback even when the same link opens again.
    class Session(val channel: LiveChannel)
    var session by mutableStateOf<Session?>(null)
        private set

    fun open(channel: LiveChannel) {
        session = Session(channel)
    }

    fun close() {
        session = null
    }

    fun openFrom(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) LiveChannel.fromLink(intent.dataString)?.let(::open)
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun LivePlayer(channel: LiveChannel, onClose: () -> Unit) {
    val activity = LocalActivity.current as ComponentActivity
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var status by remember { mutableStateOf<String?>("Connecting…") }

    CloseOnHomePress(onClose)
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { onClose() }
    var playing by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        if (retry > 0) {
            delay(2000L * retry)
            player?.seekToDefaultPosition()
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
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_BUFFERING) status = "Buffering…"
                    if (state == Player.STATE_READY) status = null
                    if (state == Player.STATE_ENDED) status = "Broadcast ended"
                }
                override fun onPlayerError(error: PlaybackException) {
                    val recoverable = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                    if (recoverable && retry < 2) {
                        status = "Reconnecting…"
                        retry++
                    } else {
                        status = "Unavailable · Back to close"
                    }
                }
            })
            setMediaItem(MediaItem.fromUri(channel.stream))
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
                                view.player?.let { Util.handlePlayPauseButtonAction(it) }
                                view.showController()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_BACK -> {
                            if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) onClose()
                            true
                        }
                        else -> if (view.hasFocus()) false else view.dispatchKeyEvent(key)
                    }
                }.focusable(),
                onRelease = { it.player = null },
                update = {
                    it.player = player
                    it.keepScreenOn = playing
                },
            )
            status?.let { Text(it, color = Color.White, style = HomeBody) }
        }
    }
}
