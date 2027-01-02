package com.evofactory.homeboard

import android.os.SystemClock.uptimeMillis
import android.text.format.DateFormat
import android.util.Base64
import android.view.KeyEvent.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date

private val words = Regex("[\\p{L}\\p{M}]+")
private const val FORGET_MS = 2 * 60_000L

private fun messageFingerprints(notes: List<ScreensaverNotice>): Set<String> {
    val digest = MessageDigest.getInstance("SHA-256")
    val counts = mutableMapOf<String, Int>()
    return notes.mapTo(mutableSetOf()) { note ->
        val text = words.findAll(note.text).joinToString(" ") { it.value }
        val occurrence = counts.getOrDefault(text, 0) + 1
        counts[text] = occurrence
        Base64.encodeToString(digest.digest("$occurrence:$text".toByteArray()), Base64.NO_WRAP)
    }
}

@Composable
internal fun MessageBoard(
    view: ChannelView, overview: DashboardOverview?, connection: HaConnection,
    configured: Boolean, prefs: LauncherPrefs, audio: ChannelAudio,
) {
    val menu = view.menu
    val notices by remember(overview, connection) {
        derivedStateOf(structuralEqualityPolicy()) { overview?.let { screensaverNotices(it, connection) }.orEmpty() }
    }
    val sensor = overview?.wayEntity?.takeIf { connection.status == HaStatus.Connected }?.let { connection.entities[it] }
    val people = remember(sensor) { travellers(sensor) }
    val now = rememberNow(people)
    val notes = remember(notices, people, now) {
        val clock = DateFormat.getTimeFormat(view.context)
        notices + seenLately(people, now).map { person ->
            val time = arrival(person, now) { clock.format(Date(it * 1000)) }
            val text = listOfNotNull(person.text, time?.first, time?.second).joinToString(" · ")
            ScreensaverNotice("mdi:account", text, OverviewAccent, person.name)
        }
    }
    val fingerprints = remember(notes) { messageFingerprints(notes) }
    val status = if (configured) haStatusMessage(connection) else "Set up Home Assistant"
    val live = overview != null && connection.status == HaStatus.Connected
    LaunchedEffect(menu.messages, overview != null, live, fingerprints) {
        val seen = prefs.seenMessages
        if (menu.messages && overview != null && seen != fingerprints) prefs.seenMessages = fingerprints
        val unread = !menu.messages && !seen.containsAll(fingerprints)
        if (menu.unread != unread) {
            menu.unread = unread
            view.invalidate()
        }
        // What has gone is forgotten, or the next parcel in the same words wouldn't be new. Not at once, as
        // everything goes for a moment when Home Assistant restarts.
        if (live && !menu.messages && !fingerprints.containsAll(seen)) {
            delay(FORGET_MS)
            prefs.seenMessages = seen intersect fingerprints
        }
    }
    val moving by remember(view) { derivedStateOf { view.slide.value > 0f } }
    if (menu.messages || moving) {
        val dim = remember { Animatable(0f) }
        LaunchedEffect(view.dimAt.longValue) {
            dim.snapTo(0f)
            delay(view.dimAt.longValue - uptimeMillis())
            dim.animateTo(.63f, tween(1500))
        }
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        var exit by remember { mutableStateOf(false) }
        DisposableEffect(view, notes.isEmpty()) {
            view.messageKey = { code, repeated ->
                val before = exit
                val down = code == KEYCODE_DPAD_DOWN
                when {
                    code == KEYCODE_DPAD_RIGHT -> exit = true
                    code == KEYCODE_DPAD_LEFT || exit && code == KEYCODE_DPAD_UP -> exit = false
                    down && (notes.isEmpty() || !scroll.canScrollForward) -> exit = true
                    !exit && (down || code == KEYCODE_DPAD_UP && scroll.canScrollBackward) -> {
                        scope.launch { scroll.animateScrollBy(scroll.viewportSize * if (down) .65f else -.65f, tween(160)) }
                        audio.play(Cue.FOCUS)
                    }
                }
                if (before != exit) audio.play(Cue.FOCUS)
                exit && !repeated && (code == KEYCODE_DPAD_CENTER || code == KEYCODE_ENTER || code == KEYCODE_NUMPAD_ENTER)
            }
            onDispose { view.messageKey = null }
        }
        val date by produceState(LocalDate.now()) {
            while (true) {
                delay(60_000)
                value = LocalDate.now()
            }
        }
        val ink = Color(0xff515762)
        val blue = Color(0xff35bce9)
        Column(Modifier.fillMaxSize().offset {
            IntOffset(0, view.height - (view.height * view.slide.value).toInt())
        }.drawWithContent {
            drawContent()
            val shade = dim.value
            if (shade > 0f) drawRect(Color.Black.copy(alpha = shade))
        }.background(Brush.verticalGradient(listOf(
            Color(0xffcdd0d8), Color(0xfff3f3f4), Color(0xffd2d4dc),
        ))).padding(horizontal = 52.dp, vertical = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Message Board", color = ink, fontSize = 25.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text(date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), color = ink, fontSize = 22.sp)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (status != null || notes.isEmpty()) {
                    Text(status ?: "No messages", color = ink, fontSize = 25.sp)
                } else {
                    Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 30.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (note in notes) {
                            val paper = RoundedCornerShape(14.dp)
                            Row(Modifier.fillMaxWidth().shadow(4.dp, paper).background(Color(0xfffffefa), paper)
                                .border(1.dp, Color(0xffc7c9ce), paper).padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                Box(Modifier.size(49.dp).background(OverviewButton, CircleShape), contentAlignment = Alignment.Center) {
                                    MdiIcon(note.symbol, size = 30.dp, color = note.color, fallback = "mdi:email")
                                }
                                Column {
                                    if (note.name.isNotEmpty()) Text(note.name, color = ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                    Text(note.value, color = ink, fontSize = 21.sp, lineHeight = 26.sp)
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (notes.isNotEmpty() && (scroll.canScrollBackward || scroll.canScrollForward)) {
                    Text("↑  ↓   Scroll", fontSize = 18.sp, color = ink)
                }
                Spacer(Modifier.weight(1f))
                Text("Channels", color = ink, fontSize = 20.sp, modifier = Modifier.padding(end = 14.dp))
                Box(Modifier.size(66.dp).shadow(3.dp, CircleShape).background(
                    Brush.verticalGradient(listOf(Color.White, Color(0xffbdc1c7))), CircleShape,
                ).border(if (exit) 5.dp else 2.dp, blue, CircleShape), contentAlignment = Alignment.Center) {
                    MdiIcon("mdi:view-grid", size = 36.dp, color = if (exit) Color(0xff009aca) else Color(0xff909398))
                }
            }
        }
    }
}
