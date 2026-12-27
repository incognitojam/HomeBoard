package com.evofactory.homeboard

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

internal enum class LiveMode { Closed, Preview, Fullscreen }

@Composable
internal fun NhkPlayer(mode: LiveMode, modifier: Modifier, change: (LiveMode) -> Unit) {
    val activity = LocalActivity.current as ComponentActivity
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var status by remember { mutableStateOf<String?>("Connecting…") }

    BackHandler { change(LiveMode.Closed) }
    CloseOnHomePress { change(LiveMode.Closed) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { change(LiveMode.Closed) }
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
            if (it.hasCategory(Intent.CATEGORY_HOME)) change(LiveMode.Closed)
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
                        change(LiveMode.Closed)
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
            setMediaItem(MediaItem.fromUri("https://masterpl.hls.nhkworld.jp/hls/w/live/master.m3u8"))
            prepare()
            play()
        }
        player = stream
        onDispose {
            activity.removeOnNewIntentListener(home)
            player = null
            stream.release()
        }
    }

    if (mode == LiveMode.Fullscreen) {
        Spacer(modifier)
        Dialog(
            onDismissRequest = { change(LiveMode.Preview) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            LiveVideo(player, playing, status, Modifier.fillMaxSize())
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.SpaceEvenly) {
            Text("NHK WORLD-JAPAN", style = HomeHeading)
            LiveVideo(player, playing, status, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Text("Back to close", style = OverviewDetail, color = OverviewAccent)
        }
    }
}

@Composable
private fun LiveVideo(player: Player?, playing: Boolean, status: String?, modifier: Modifier) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    isFocusable = false
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.player = null },
            update = {
                it.player = player
                it.keepScreenOn = playing
            },
        )
        if (status != null) Text(status, color = Color.White, style = HomeBody)
    }
}
