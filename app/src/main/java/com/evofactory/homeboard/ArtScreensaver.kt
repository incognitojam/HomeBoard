package com.evofactory.homeboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.SystemClock
import android.service.dreams.DreamService
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

private const val TAG = "ArtScreensaver"
private const val SLIDE_MS = 120_000L
private const val FADE_MS = 3_000

/**
 * A screensaver of paintings and prints, with the time and what the Home layout's dashboard has to
 * say: the weather and anything that needs attention. Any button ends it.
 */
class ArtScreensaver : DreamService(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isFullscreen = true
        isInteractive = false
        setContentView(
            ComposeView(this).apply {
                setViewTreeLifecycleOwner(this@ArtScreensaver)
                setViewTreeSavedStateRegistryOwner(this@ArtScreensaver)
                setContent { MaterialTheme(colorScheme = OverviewColors) { ArtSlideshow() } }
            },
        )
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        showing = this
    }

    override fun onDreamingStopped() {
        if (showing === this) showing = null
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        if (showing === this) showing = null
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        super.onDestroy()
    }

    companion object {
        /** Showing right now, so the Home button helper can end it */
        var showing: ArtScreensaver? = null
            private set
    }
}

/** A picture in the Cleveland Museum of Art's open access collection. [crop]: left, top, width and height, as parts of the whole */
internal class Artwork(val id: String, val title: String, val credit: String, val crop: List<Float>) {
    val url get() = "https://openaccess-cdn.clevelandart.org/$id/${id}_print.jpg"
}

/** [paleCorner]: whether the title, top left, reads better dark than white */
internal class Slide(val art: Artwork, val image: ImageBitmap, val paleCorner: Boolean)

/** Averages the part of the picture behind the title. Under 0.3, white is clear enough with a light shade. */
internal fun hasPaleCorner(width: Int, height: Int, luminance: (Int, Int) -> Float): Boolean {
    val samples = (0 until 192).map { i -> luminance((width * (0.045f + i % 24 * 0.012f)).toInt(), (height * (0.05f + i / 24 * 0.011f)).toInt()) }
    return samples.average() > 0.3
}

internal fun parseArtworks(text: String): List<Artwork> = text.lines().filter { it.isNotBlank() }.map { line ->
    val (id, title, credit, crop) = line.split('\t')
    Artwork(id, title, credit, crop.split(' ').map { it.toFloat() })
}

/** The pictures, each downloaded once and kept at the size it's shown */
private class ArtGallery(private val context: Context) {
    private val folder = File(context.cacheDir, "art")
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).callTimeout(2, TimeUnit.MINUTES).build()

    suspend fun list() = withContext(Dispatchers.IO) {
        parseArtworks(context.assets.open("screensaver_art.tsv").bufferedReader().use { it.readText() })
    }

    private fun file(art: Artwork) = File(folder, "${art.id}.jpg")

    suspend fun isSaved(art: Artwork) = withContext(Dispatchers.IO) { file(art).exists() }

    suspend fun load(art: Artwork): Slide? = withContext(Dispatchers.IO) {
        val bitmap = BitmapFactory.decodeFile(file(art).path)
        // Unreadable: downloaded again next time
        if (bitmap == null) file(art).delete()
        bitmap?.let {
            val pale = hasPaleCorner(it.width, it.height) { x, y -> Color(it.getPixel(x, y)).luminance() }
            // Handed to the graphics chip now, not in the first frame of the fade
            val ready = it.copy(Bitmap.Config.HARDWARE, false)
            if (ready != null) it.recycle()
            Slide(art, (ready ?: it).asImageBitmap(), pale)
        }
    }

    /** The museum's file is several MB and larger than the screen, so only the part shown is kept */
    suspend fun download(art: Artwork) = runInterruptible(Dispatchers.IO) {
        folder.mkdirs()
        // Names of their own: a screensaver just ended may still be finishing its last download
        val original = File.createTempFile("original", ".part", folder)
        val cropped = File.createTempFile("cropped", ".part", folder)
        try {
            http.newCall(Request.Builder().url(art.url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                original.outputStream().use { response.body.byteStream().copyTo(it) }
            }
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(original)) { decoder, info, _ ->
                val (left, top, width, height) = art.crop
                val scale = SAVED_WIDTH / (width * info.size.width)
                val w = (info.size.width * scale).roundToInt()
                val h = (info.size.height * scale).roundToInt()
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(w, h)
                val x = (left * w).roundToInt()
                val y = (top * h).roundToInt()
                decoder.crop = Rect(x, y, minOf(w, x + SAVED_WIDTH), minOf(h, y + (height * h).roundToInt()))
            }
            val written = cropped.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bitmap.recycle()
            if (!written || !cropped.renameTo(file(art))) throw IOException("Couldn't keep the picture")
        } finally {
            original.delete()
            cropped.delete()
        }
    }

    private companion object {
        // Room to move in without going soft on a 1080p screen
        const val SAVED_WIDTH = 2080
    }
}

@Composable
private fun ArtSlideshow() {
    val context = LocalContext.current
    val prefs = remember { LauncherPrefs(context) }
    val display = remember { prefs.haDisplay }
    val server = remember { HaServer(prefs.haUrl, prefs.haToken, prefs.haRefreshToken) }
    val connection = rememberHaConnection(server, emptyList(), listOfNotNull(display.dashboard), prefs.haDeviceName, notifications = false)
    val source = connection.dashboard(display.dashboard)
    val states = source?.conditionIds?.associateWith { connection.entities[it]?.state }.orEmpty()
    val board = remember(source, states) { source?.visible(states)?.views?.firstNotNullOfOrNull { it.overview() } }

    val gallery = remember { ArtGallery(context) }
    var slide by remember { mutableStateOf<Slide?>(null) }
    LaunchedEffect(gallery) {
        val shown = mutableSetOf<String>()
        val art = gallery.list()
        while (true) {
            val saved = art.filter { gallery.isSaved(it) }
            val next = saved.filter { it.id !in shown }.randomOrNull()
            if (next != null) {
                shown += next.id
                gallery.load(next)?.let {
                    slide = it
                    delay(SLIDE_MS)
                }
            } else {
                // All seen, or none downloaded yet. The one on screen isn't due again right away.
                shown.retainAll(setOfNotNull(slide?.art?.id).takeIf { saved.size > 1 }.orEmpty())
                delay(1_000)
            }
        }
    }
    LaunchedEffect(gallery) {
        for (art in gallery.list().shuffled()) {
            if (gallery.isSaved(art)) continue
            try {
                gallery.download(art)
                delay(2_000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Couldn't download ${art.id}", e)
                // The network may be down for a while: the rest get their turn more slowly
                delay(30_000)
            }
        }
    }

    val now by produceState(ZonedDateTime.now()) {
        while (true) {
            value = ZonedDateTime.now()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    ArtScene(slide, board.takeIf { connection.session != null }, connection, now)
}

@Composable
internal fun ArtScene(slide: Slide?, board: DashboardOverview?, connection: HaConnection, now: ZonedDateTime) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(
            slide,
            // The next one covers the last, so the screen never dims in between
            transitionSpec = { EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished },
            label = "picture",
        ) { shown ->
            val opacity = transition.animateFloat({ tween(FADE_MS) }, "opacity") { if (it == EnterExitState.PreEnter) 0f else 1f }
            if (shown != null) DriftingPicture(shown.image, opacity)
        }
        Box(Modifier.fillMaxSize().background(PictureShade))
        val titleShade = animateFloatAsState(if (slide?.paleCorner == false) 1f else 0f, tween(FADE_MS), label = "title shade")
        Box(Modifier.fillMaxSize().drawBehind { drawRect(TitleShade, alpha = titleShade.value) })
        AnimatedContent(slide, transitionSpec = { fadeIn(tween(FADE_MS)) togetherWith fadeOut(tween(FADE_MS / 2)) }, label = "title") { shown ->
            if (shown != null) Column(Modifier.padding(horizontal = 44.dp, vertical = 28.dp).widthIn(max = 480.dp)) {
                val ink = (if (shown.paleCorner) Color(0xFF0C141C) else Color.White).copy(alpha = 0.9f)
                Text(shown.art.title, style = overlayText(17, FontWeight.Medium, ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(shown.art.credit, style = overlayText(16, color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 44.dp, vertical = 28.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            val context = LocalContext.current
            val clock = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
            val date = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEMMMMd")
            Text(now.format(DateTimeFormatter.ofPattern(clock)), style = overlayText(76, FontWeight.Light), maxLines = 1)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(now.format(DateTimeFormatter.ofPattern(date)), style = overlayText(22), maxLines = 1)
                if (board != null) Weather(board, connection, now)
            }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(board != null, enter = fadeIn(), exit = fadeOut()) {
                if (board != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (notice in screensaverNotices(board, connection).take(4)) {
                        OverlayLine(notice.text, 20) { MdiIcon(notice.symbol, size = 23.dp, color = notice.color) }
                    }
                }
            }
        }
    }
}

/** Closes in so slowly that it's only noticed on looking again. Drawn in one go: a full-screen layer to fade was too slow on a Chromecast. */
@Composable
private fun DriftingPicture(image: ImageBitmap, opacity: State<Float>) {
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(image) {
        val start = SystemClock.elapsedRealtime()
        while (progress < 1f) {
            // Often enough for steps too small to see, without drawing every frame for hours
            delay(100)
            progress = ((SystemClock.elapsedRealtime() - start) / (SLIDE_MS + FADE_MS).toFloat()).coerceAtMost(1f)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        scale(maxOf(size.width / image.width, size.height / image.height) * (1f + 0.06f * progress)) {
            drawImage(image, Offset((size.width - image.width) / 2, (size.height - image.height) / 2), alpha = opacity.value)
        }
    }
}

@Composable
private fun Weather(board: DashboardOverview, connection: HaConnection, now: ZonedDateTime) {
    val entity = connection.entities[board.weather] ?: return
    val format = DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "ha")
    val sky = skyLine(entity, connection.hourly[board.weather].orEmpty(), board.rainEntity?.let { connection.entities[it] }, now, format)
    val temperature = entity.temperature?.let { "${it.roundToInt()}°" }
    OverlayLine(listOfNotNull(temperature, sky).joinToString("  "), 22) { OverviewWeatherIcon(entity.state, 26.dp) }
}

/** Rain by the minute if it's near, else by the hour, else the sky as it is */
internal fun skyLine(weather: HaEntity, hourly: List<HaForecast>, rainEntity: HaEntity?, now: ZonedDateTime, format: DateTimeFormatter): String? {
    val rates = minuteRain(rainEntity, now.toInstant())?.rates
    val start = rates?.indexOfFirst { it > 0 } ?: -1
    // Not at a short gap between showers
    val end = rates?.indices?.firstOrNull { i -> rates.subList(i, minOf(i + 10, rates.size)).all { it == 0.0 } } ?: -1
    return when {
        start > 0 -> "Rain in $start min"
        start == 0 && end > 0 -> "Rain ends in $end min"
        else -> rainOutlook(forecastHours(hourly, now), now, format, weather.state)?.substringBefore(" · ") ?: weatherLabel(weather.state)
    }
}

internal class ScreensaverNotice(val symbol: String, val text: String, val color: Color)

/** The Home layout's notices, then the heating button while it's lit, then the summary while it's shown */
internal fun screensaverNotices(board: DashboardOverview, connection: HaConnection): List<ScreensaverNotice> {
    val neutral = OverviewColors.onSurface
    val heating = board.heating?.reading?.takeIf { it.color(connection, neutral) != neutral }
    return (board.notices + listOfNotNull(heating)).map {
        val name = it.name ?: connection.entities[it.id]?.name.orEmpty()
        ScreensaverNotice(it.symbol(connection), "$name  ${it.value(connection)}", it.color(connection, OverviewAccent))
    } + listOfNotNull(board.summary?.let { ScreensaverNotice(it.symbol(connection), it.value(connection), it.color(connection)) })
}

@Composable
private fun OverlayLine(text: String, size: Int, icon: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        icon()
        Text(text, style = overlayText(size), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val PictureShade = Brush.verticalGradient(
    0.55f to Color.Transparent, 0.8f to Color.Black.copy(alpha = 0.34f), 1f to Color.Black.copy(alpha = 0.68f),
)
private val TitleShade = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.45f), 0.13f to Color.Black.copy(alpha = 0.38f), 0.35f to Color.Transparent,
)

/** White on dark, or dark on pale, each with a soft edge of the opposite */
private fun overlayText(size: Int, weight: FontWeight = FontWeight.Normal, color: Color = Color.White) = TextStyle(
    color = color, fontSize = size.sp, lineHeight = (size * 1.12f).sp, fontWeight = weight,
    shadow = if (color.luminance() > 0.5f) Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 2f), 14f) else Shadow(Color.White.copy(alpha = 0.35f), blurRadius = 14f),
)
