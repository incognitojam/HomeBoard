package com.evofactory.homeboard

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.SystemClock.uptimeMillis
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime

internal enum class Cue(val asset: String, val gain: Float = .28f) {
    FOCUS("menu_focus", .70f), PAGE("menu_page", .75f), OPEN("menu_open", .75f),
    BACK("menu_back", .62f), START("menu_decide", .46f), BOOT("menu_start", .65f), HOME("home_menu_open", .36f),
    FORECAST_BANNER("forecast_banner", .50f), FORECAST_OPEN("forecast_open", .40f),
    FORECAST_FOCUS("forecast_focus", .065f), FORECAST_BUTTON("forecast_button", .14f),
    FORECAST_PAGE("forecast_page", .11f), FORECAST_BACK("forecast_back", .45f),
    NHK("ident_nhk"), RT("ident_rt"), SKY("ident_sky"), GB("ident_gb"), EURONEWS("ident_euronews"),
    IPLAYER("ident_iplayer"), NETFLIX("ident_netflix"), YOUTUBE("ident_youtube"), ITVX("ident_itvx"),
    FOUR("ident_four"), SPOTIFY("ident_spotify"), JELLYFIN("ident_jellyfin"), PLEX("ident_plex"),
    DISNEY("ident_disney"), PRIME("ident_prime")
}

private fun ChannelMenu.bannerCue(): Cue? {
    if (!opening || startingAt != null) return null
    if (selected == FORECAST) return Cue.FORECAST_BANNER
    return when (station(selected)) {
        LiveChannel.NHK -> Cue.NHK
        LiveChannel.RT -> Cue.RT
        LiveChannel.SKY -> Cue.SKY
        LiveChannel.GB -> Cue.GB
        LiveChannel.EURONEWS -> Cue.EURONEWS
        null -> appOpening(key())?.cue
    }
}

internal enum class ForecastTheme(val asset: String) {
    LocalDay("forecast_music"), LocalNight("forecast_night"),
    GlobeDay("forecast_globe_day"), GlobeNight("forecast_globe_night");

    companion object {
        fun at(hour: Int, globe: Boolean): ForecastTheme = when {
            globe -> if (hour in 6..17) GlobeDay else GlobeNight
            else -> if (hour in 6..17) LocalDay else LocalNight
        }
    }
}

internal class ChannelAudio(
    private val context: ComponentActivity,
    private val menu: ChannelMenu,
    private val resource: (String) -> Int = { context.resources.getIdentifier(it, "raw", context.packageName) },
    private val video: BannerVideo? = null,
    private val localTime: () -> LocalTime = LocalTime::now,
) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()

    private fun loop(id: Int, gain: Float) = id.takeIf { it != 0 }?.let {
        MediaPlayer.create(context, it, attributes, AudioManager.AUDIO_SESSION_ID_GENERATE)?.apply {
            isLooping = true
            setVolume(gain, gain)
        }
    }
    private val music = loop(resource("menu_music"), .50f)
    private val themes = ForecastTheme.entries.associateWith { resource(it.asset) }.filterValues { it != 0 }
    private var forecastMusic: MediaPlayer? = null
    private var forecastId = 0
    private var clock: Job? = null
    private val movies = if (video == null) emptyMap() else mapOf(
        Cue.IPLAYER to resource("banner_iplayer"),
        Cue.ITVX to resource("banner_itvx"),
    ).filterValues { it != 0 }
    private val effects = Cue.entries.mapNotNull { cue ->
        if (cue in movies) return@mapNotNull null
        val id = resource(cue.asset)
        if (id == 0) null else cue to id
    }.toMap()
    private val loaded = mutableSetOf<Int>()
    private val samples = mutableMapOf<Cue, Int>()
    private val pool = if (effects.isEmpty()) null else
        SoundPool.Builder().setAudioAttributes(attributes).setMaxStreams(4).build().apply {
            setOnLoadCompleteListener { _, sample, status ->
                if (status == 0) loaded.add(sample) else samples.values.remove(sample)
                playLoaded()
            }
        }
    init {
        for ((cue, id) in effects) {
            val sample = checkNotNull(pool).load(context, id, 1)
            if (sample != 0) samples[cue] = sample
        }
    }

    private var pending: Job? = null
    private var requested = false
    private var focused = false
    private var stream = 0
    private var intro = 0
    private var entry: Cue? = null
    private var releaseBanner: Job? = null
    private data class Preview(val key: String, val cue: Cue)
    private var preview: Preview? = null
    private var zoom: Job? = null
    private var bannerDue = false
    private var banner = 0
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { change ->
            if (requested) {
                focused = change == AudioManager.AUDIOFOCUS_GAIN
                if (!focused) entry = null
                if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    requested = false
                    video?.finish()
                }
                sync()
            }
        }.build()

    // A Home intent can arrive before resume, and SoundPool loads asynchronously at startup.
    fun arrive(home: Boolean) {
        if (stream != 0) pool?.stop(stream)
        stream = 0
        entry = if (home) Cue.HOME else Cue.BOOT
        sync()
    }

    private fun playLoaded() {
        if (!focused) return
        val cue = (if (bannerDue) preview?.cue else entry) ?: return
        val sample = samples[cue] ?: return
        if (sample !in loaded) return
        if (bannerDue) {
            bannerDue = false
            // A late decode or focus grant mustn't punctuate an already settled picture.
            if (menu.bannerAge(uptimeMillis()) <= 150) banner = playSample(cue, sample)
        } else {
            entry = null
            if (intro != 0) pool?.stop(intro)
            intro = playSample(cue, sample)
        }
    }

    private fun playSample(cue: Cue, sample: Int) = pool!!.play(sample, cue.gain, cue.gain, 1, 0, 1f)

    fun enter(returning: Boolean = false) {
        if (music == null && themes.isEmpty() && pool == null && movies.isEmpty()) return
        if (requested) return sync()
        pending?.cancel()
        pending = context.lifecycleScope.launch {
            repeat(5) {
                if (returning || !manager.isMusicActive) {
                    requested = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                    if (requested) {
                        focused = true
                        sync()
                        return@launch
                    }
                }
                delay(300)
            }
        }
    }

    fun play(cue: Cue) {
        entry = null
        val previous = preview
        val movie = video?.selected
        sync()
        if (!focused) return
        if (stream != 0) pool?.stop(stream)
        val navigating = cue == Cue.FOCUS || cue == Cue.PAGE
        val browsing = navigating && preview != previous && preview != null
        val newMovie = navigating && video?.selected != null && movie != video.selected
        stream = if (newMovie || (browsing && banner != 0)) 0 else samples[cue]?.let { playSample(cue, it) } ?: 0
        // If the menu already acknowledged this switch, don't add a late ident on top.
        if (browsing && stream != 0) bannerDue = false
    }

    // The banner can still be at full volume when Start is pressed.
    private fun endBanner(id: Int, volume: Float) {
        releaseBanner?.cancel()
        releaseBanner = context.lifecycleScope.launch {
            try {
                for (step in 4 downTo 1) {
                    val gain = volume * step / 5f
                    pool?.setVolume(id, gain, gain)
                    delay(16)
                }
            } finally {
                pool?.stop(id)
            }
        }
    }

    fun sync() {
        if (!focused) releaseBanner?.cancel()
        if (intro != 0 && (!focused || menu.opening)) {
            pool?.stop(intro)
            intro = 0
        }
        if (!focused && stream != 0) {
            pool?.stop(stream)
            stream = 0
        }
        val cue = menu.bannerCue()
        video?.sync(cue?.let { movies[it] }, focused)
        val next = cue?.takeIf { it in samples }?.let { Preview(menu.key(), it) }
        if (!focused || next != preview) {
            // Re-arm a pending opening on focus gain, but never replay one that's sounded.
            val waiting = zoom?.isActive == true || bannerDue
            zoom?.cancel()
            bannerDue = false
            if (banner != 0) {
                if (focused) endBanner(banner, checkNotNull(preview).cue.gain) else pool?.stop(banner)
                banner = 0
            }
            if (waiting || next != preview) preview = null
        }
        if (focused && next != null && preview == null) {
            preview = next
            zoom = context.lifecycleScope.launch {
                delay(menu.bannerAt - uptimeMillis())
                bannerDue = true
                playLoaded()
            }
        }
        syncMusic()
        playLoaded()
    }

    private fun syncMusic() {
        val forecast = menu.forecast
        val audible = focused && !menu.opening
        val inForecast = audible && forecast != null
        if (music != null && (!audible || inForecast) && music.isPlaying) music.pause()
        if (inForecast && themes.isNotEmpty()) {
            val time = localTime()
            val theme = ForecastTheme.at(time.hour, forecast.globe != null)
            val id = themes[theme] ?: themes[ForecastTheme.LocalDay] ?: 0
            if (id != forecastId) {
                forecastMusic?.release()
                forecastId = id
                forecastMusic = loop(id, .35f)
            }
            forecastMusic?.let { if (!it.isPlaying) it.start() }
            if (clock == null) clock = context.lifecycleScope.launch {
                delay(60_000 - time.toNanoOfDay() / 1_000_000 % 60_000)
                clock = null
                syncMusic()
            }
        } else {
            clock?.cancel()
            clock = null
            forecastMusic?.let { if (it.isPlaying) it.pause() }
            if (audible && forecast == null && music != null && !music.isPlaying) music.start()
        }
    }

    fun leave() {
        pending?.cancel()
        entry = null
        focused = false
        sync()
        video?.finish()
        if (requested) {
            requested = false
            manager.abandonAudioFocusRequest(focus)
        }
    }

    fun release() {
        leave()
        pool?.release()
        music?.release()
        forecastMusic?.release()
    }
}
