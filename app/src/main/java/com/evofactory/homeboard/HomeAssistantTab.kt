// Modified for HomeBoard One: style dashboard cards and focus each interactive card separately.
package com.evofactory.homeboard

import androidx.compose.foundation.ExperimentalFoundationApi
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.tv.material3.Border
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * A card of sensors and actions: a room's, those of one type that have no room, or a block of a
 * dashboard. [key] tells cards apart. [subtitles] head parts of the card, by the index in [ids]
 * of the part's first entity. [gauges] are the entities shown with a bar, and [graphs] the history
 * graphs among [ids].
 */
class SensorCard(
    val key: String,
    val title: String,
    val ids: List<String>,
    val subtitles: Map<Int, CardTitle> = emptyMap(),
    // By place in [ids], as an entity can show in several places, each its own way: a dashboard's
    // entities shown as a gauge, tiles with a trend graph, the presets a tile lists, and the names
    // the dashboard gives them there
    val gauges: Map<Int, HaGauge> = emptyMap(),
    // A dashboard's history graphs, by their key in [ids] (see isGraphKey)
    val graphs: Map<String, HaGraph> = emptyMap(),
    // A dashboard heading card's icon, and its "subtitle" style
    val titleIcon: String? = null,
    val titleSmall: Boolean = false,
    val trends: Map<Int, HaTrend> = emptyMap(),
    val presets: Map<Int, List<String>> = emptyMap(),
    val labels: Map<Int, String> = emptyMap(),
    val images: Map<Int, String> = emptyMap(),
    val roles: Map<Int, String> = emptyMap(),
    val icons: Map<Int, String> = emptyMap(),
    // What OK runs, by place in [ids], where the dashboard gives it an action to run: shown as a
    // button. A button without an entity is a "tap:" key in [ids] (see isTapKey).
    val taps: Map<Int, HaTap> = emptyMap(),
    // Where a title in [brackets] starts a card of its own within this block, by place in [ids], with
    // its title: drawn as separate cards, one under the other, in the block's column
    val splits: Map<Int, CardTitle> = emptyMap(),
) {
    /** The card's own title, if it has one: a dashboard's cards can have none */
    val heading get() = if (title.isEmpty() && titleIcon == null) null else CardTitle(title, titleIcon, titleSmall)

    // Keep the section in one column, but give each visible card its own remote controls.
    internal val parts = (listOf(0) + splits.keys).distinct().sorted().mapIndexed { index, start ->
        val end = splits.keys.filter { it > start }.minOrNull() ?: ids.size
        CardPartRange("$key/$index", start until end, splits[start] ?: heading)
    }

    internal fun buttons(part: CardPartRange, entities: Map<String, HaEntity>) =
        part.places.filter { isButton(it, entities) }

    /** A weather alone: shown as a weather card, with its forecast */
    val isWeather get() = ids.size == 1 && isHaWeather(ids.first()) && subtitles.isEmpty()
}

internal class CardPartRange(val key: String, val places: IntRange, val heading: CardTitle?)

/**
 * Everything chosen as cards, grouped like Home Assistant's default dashboard: one per room, and
 * for what has no room, one per type (sensors, binary sensors, scenes…). Each weather is a card
 * of its own. Cards come in the order of their first entity in [ids], and entities in their order
 * there, so one list of ids holds both orders. Rooms are known once connected: until then, an
 * entity is under its type.
 */
fun sensorCards(ids: List<String>, entities: Map<String, HaEntity>): List<SensorCard> {
    val anyRoom = ids.any { !isHaWeather(it) && entities[it]?.area != null }
    return ids
        .groupBy { id ->
            when {
                isHaWeather(id) -> "weather:$id"
                else -> entities[id]?.area?.let { "room:$it" } ?: "type:${haEntityType(id)}"
            }
        }
        .map { (key, cardIds) ->
            val first = cardIds.first()
            val title = when {
                isHaWeather(first) -> entities[first]?.name ?: "Weather"
                else -> entities[first]?.area ?: sensorTypeTitle(haEntityType(first), anyRoom)
            }
            SensorCard(key, title, cardIds)
        }
}

/** Title of the entities of a [domain] without a room: "Other …" when some have one */
fun sensorTypeTitle(domain: String, anyRoom: Boolean): String {
    val type = when (domain) {
        "sensor" -> "sensors"
        "binary_sensor" -> "binary sensors"
        "scene" -> "scenes"
        "script" -> "scripts"
        "button" -> "buttons"
        else -> domain
    }
    return if (anyRoom) "Other $type" else type.replaceFirstChar { it.uppercase() }
}

/** [ids] with the card [key] moved [by] cards (-1 up, 1 down) */
fun moveSensorCard(ids: List<String>, entities: Map<String, HaEntity>, key: String, by: Int): List<String> {
    val cards = sensorCards(ids, entities).toMutableList()
    val from = cards.indexOfFirst { it.key == key }
    if (from < 0 || from + by !in cards.indices) return ids
    cards.add(from + by, cards.removeAt(from))
    return cards.flatMap { it.ids }
}

/** [ids] with [id] moved [by] places within its card, by swapping with its neighbour */
fun moveSensor(ids: List<String>, entities: Map<String, HaEntity>, id: String, by: Int): List<String> {
    val group = sensorCards(ids, entities).firstOrNull { id in it.ids }?.ids
    val other = group?.getOrNull(group.indexOf(id) + by) ?: return ids
    // Swapped in place: the card's first sensor stays where it was, so the cards keep their order
    return ids.map {
        when (it) {
            id -> other
            other -> id
            else -> it
        }
    }
}

// The cards show this far into the margins above and below them, half of each, where they fade out
internal val CardPeek = EdgePadding / 2

// The fade where cards are cut off: at the top only in the margin, so the cards show whole down to
// their usual edge; at the bottom the peek and as much again over the cards
internal val CardFadeTop = CardPeek
internal val CardFadeBottom = CardPeek * 2

/**
 * Where the cards show: [scroll]'s viewport, [height] pixels tall, with fades [fadeTop] and
 * [fadeBottom] at its edges, and [top] pixels above the first card
 */
private class CardWindow(val scroll: ScrollState, val height: Int, val fadeTop: Int, val fadeBottom: Int, val top: Int)

// Narrower and the names get cut: about 3 columns on a TV
private val MinCardWidth = 280.dp

/**
 * The Assistant tab: everything chosen ([entityIds]: weather, sensors, scenes, scripts and buttons), in
 * [sensorCards], with the actions as buttons among the sensors. The cards are spread over as many
 * columns as fit, each going to the shortest column. The remote can land on the cards, to scroll
 * when they don't all fit; where they're cut off, they show a little into the margins, fading
 * out (see [CardPeek]). Up from the top ones goes to
 * [tabFocus]. The remote moves from card to card: OK on one with buttons goes in, to move between
 * them, and Back comes out. [onSetUp] opens the Home Assistant settings: to set it up, log in
 * again or choose sensors.
 *
 * With a [dashboard] chosen (its key), the cards are that dashboard's instead, as the connection
 * read it, with a row of its views above them if it has several. A dashboard Home Assistant
 * builds itself has nothing to read: the chosen entities show instead.
 *
 * With [sectionColumns], each card has a column of its own instead (see [SectionColumns]).
 */
@OptIn(ExperimentalFoundationApi::class) // LocalBringIntoViewSpec
@Composable
fun HaAssistantTab(
    connection: HaConnection,
    homeAssistantSet: Boolean,
    entityIds: List<String>,
    dashboard: String?,
    tabFocus: FocusRequester,
    settingsPresses: Int,
    onSetUp: () -> Unit,
    modifier: Modifier = Modifier,
    // Each card (a dashboard's section, or a room) in a column of its own, scrolling sideways
    sectionColumns: Boolean = false,
    // Nothing below the tab: the cards go to the screen's edge, cut by it rather than fading out
    toScreenEdge: Boolean = false,
    // From the sides to the cards: the screen's margin on the tab, none in the Home tab's panel
    inset: Dp = EdgePadding,
    // Before the columns, scrolling with them, e.g. the Home tab's camera (with [sectionColumns])
    leading: LeadingItem? = null,
    // Selects the cards, as a group: up from the tiles on the Home tab
    columnsFocus: FocusRequester? = null,
    // The view put first (its key), before the others
    leadView: String? = null,
    // The view shown last, kept by the caller so the tab comes back to it, and where to keep the one chosen
    shownView: String? = null,
    onShowView: ((String) -> Unit)? = null,
    onOverviewChange: (Boolean) -> Unit,
    overviewEntry: FocusRequester,
) {
    val source = connection.dashboard(dashboard)
    val states = source?.conditionIds?.associateWith { connection.entities[it]?.state }.orEmpty()
    val board = remember(source, states) { source?.visible(states) }
    val missing = connection.dashboardMissing(dashboard)
    val reading = dashboard != null && board == null && !missing
    val prompt = when {
        !homeAssistantSet -> null to "Set up Home Assistant"
        connection.status == HaStatus.TokenRejected -> "Home Assistant rejected the login" to "Log in again"
        board == null && !reading && entityIds.isEmpty() ->
            (if (missing) "This dashboard is built by Home Assistant itself, with nothing to read" else null) to "Choose sensors"
        else -> null
    }
    if (prompt != null) {
        SettingsPrompt(prompt.first, prompt.second, onSetUp, modifier)
        return
    }
    if (reading) {
        Text(
            haStatusMessage(connection) ?: "Reading the dashboard…",
            style = HomeBody,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(horizontal = inset),
        )
        return
    }
    val entities = connection.entities
    var viewKey by remember(source) { mutableStateOf<String?>(null) }
    // With something before the columns (the Home tab's camera), every view's cards follow each
    // other, without the views' names above them
    val views = board?.viewsLedBy(leadView).orEmpty().let { all ->
        if (leading != null && all.size > 1) listOf(DashboardView(all.first().key, all.first().title, null, all.flatMap { it.cards })) else all
    }
    // The view chosen last, if it's still there; else the first
    val shown = if (onShowView != null) shownView else viewKey
    val viewIndex = views.indexOfFirst { it.key == shown }.coerceAtLeast(0)
    val viewTabs = remember(views.size) { List(views.size) { FocusRequester() } }
    val cards = if (board != null) views.getOrNull(viewIndex)?.cards.orEmpty() else sensorCards(entityIds, entities)
    val names = board?.names.orEmpty()
    // Up from the top cards: to the views, if there are several, else to the tab
    val cardsUp = viewTabs.getOrNull(viewIndex)?.takeIf { views.size > 1 } ?: tabFocus
    // Roughly in rows of sensors: a weather takes about 5, with its next hours, and a heading 1
    val heights = cards.map { card ->
        if (card.isWeather) 5 else card.ids.size + 1 + card.subtitles.size + 2 * card.splits.size + card.gauges.size + card.trends.size + 4 * card.ids.count(::isHaWeather) +
            card.graphs.values.sumOf { 2 + it.entities.size }
    }
    val scroll = rememberScrollState()
    ScrollBackOnHomePress(scroll)
    LaunchedEffect(viewIndex) { scroll.scrollTo(0) }
    // The card whose buttons the remote moves between, after OK on it; Back leaves it
    var entered by remember(HomePress.count, settingsPresses) { mutableStateOf<String?>(null) }
    if (entered != null && cards.none { card ->
            card.parts.any { it.key == entered && card.buttons(it, entities).isNotEmpty() }
        }) {
        LaunchedEffect(entered) { entered = null }
    }
    val message = haStatusMessage(connection)
        ?: "This dashboard is built by Home Assistant itself: your selection shows instead".takeIf { missing }
        ?: "Nothing on this dashboard can be shown here".takeIf { board != null && views.isEmpty() && source?.conditionIds.isNullOrEmpty() }
    val density = LocalDensity.current
    Column(
        modifier = modifier
            // Down from the top bar lands on the views, which are to one side, rather than on a card
            .focusProperties {
                onEnter = {
                    if (views.size > 1 && requestedFocusDirection == FocusDirection.Down) {
                        viewTabs.getOrNull(viewIndex)?.requestFocus()
                    }
                }
            }
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (views.size > 1) {
            SubTabRow(
                titles = views.map { it.title },
                icons = views.map { it.icon },
                selected = viewIndex,
                onSelect = { index -> views[index].key.let { key -> onShowView?.invoke(key) ?: run { viewKey = key } } },
                inset = inset,
                // 16 in all to the cards, with the column's 8
                below = 8.dp,
                itemModifier = { index -> Modifier.focusRequester(viewTabs[index]).focusProperties { up = tabFocus } },
            )
        }
        val view = views.getOrNull(viewIndex)
        val overview = remember(view) { view?.overview() }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (overview != null && maxWidth - inset * 2 >= 800.dp && maxHeight >= 306.dp) {
                DisposableEffect(Unit) {
                    onOverviewChange(true)
                    onDispose { onOverviewChange(false) }
                }
                Overview(overview, connection, cardsUp, overviewEntry, Modifier.fillMaxSize().padding(horizontal = inset))
                return@BoxWithConstraints
            }
            // Into the margin below, unless over the status line or at the screen's edge already
            val peekBelow = if (message == null && !toScreenEdge) CardPeek else 0.dp
            val bottom = CardsBottom(
                peek = peekBelow,
                // Below the last card once scrolled to the end
                end = if (toScreenEdge) EdgePadding else peekBelow,
                fade = !toScreenEdge,
                // Kept clear below a selected card: the fade, or a margin from the screen's edge
                clearance = if (toScreenEdge) EdgePadding else CardFadeBottom,
            )
            val window = with(density) {
                CardWindow(scroll, constraints.maxHeight + (CardPeek + peekBelow).roundToPx(), CardFadeTop.roundToPx(), bottom.clearance.roundToPx(), CardPeek.roundToPx())
            }
            val width = maxWidth - inset * 2
            val columnCount = ((width + PanelItemSpacing) / (MinCardWidth + PanelItemSpacing)).toInt().coerceAtLeast(1)
            // Each card to the shortest column so far, the leftmost if equal
            val columns = List(columnCount) { mutableListOf<Int>() }
            val columnHeights = IntArray(columnCount)
            heights.forEachIndexed { index, height ->
                val column = columnHeights.indices.minBy { columnHeights[it] }
                columns[column] += index
                columnHeights[column] += height
            }
            // One card, selected as a whole, with its buttons once gone into
            @Composable
            fun Card(card: SensorCard, up: FocusRequester?, window: CardWindow?, minHeight: Dp? = null, maxHeight: Dp? = null, horizontalScroll: Boolean = false) {
                // Selection's weather cards have the weather's name as title, which its reading says already
                val weather = card.ids.first().takeIf { card.isWeather && board == null }
                card.parts.forEachIndexed { index, part ->
                    key(part.key) {
                        val buttons = card.buttons(part, entities)
                        AssistantCard(
                            up = up.takeIf { index == 0 },
                            window = window,
                            buttons = buttons.size,
                            entered = entered == part.key,
                            onEnter = { entered = part.key },
                            onLeave = { entered = null },
                            minHeight = minHeight.takeIf { card.parts.size == 1 },
                            maxHeight = maxHeight,
                            horizontalScroll = horizontalScroll,
                        ) { raised, firstButton, onButtonFocused ->
                            if (weather != null) {
                                Box(Modifier.padding(vertical = CardBlockPad)) {
                                    WeatherReading(entities[weather], connection.hourly[weather], connection.daily[weather])
                                }
                            } else {
                                CardPart(card, part.places, part.heading, connection, names, buttons, entered == part.key, raised, firstButton, onButtonFocused)
                            }
                        }
                    }
                }
            }
            if (sectionColumns) {
                SectionColumns(cards, viewIndex, bottom, inset, cardsUp, leading, columnsFocus) { card, up, columnWindow, minHeight, maxHeight, horizontalScroll ->
                    Card(card, up, columnWindow, minHeight, maxHeight, horizontalScroll)
                }
                return@BoxWithConstraints
            }
            // Scrolls only as much as a selected card needs, in whole pixels: TVs otherwise keep it at
            // a fixed height on screen, which moved everything by a pixel back and forth with
            // each update of a card (Kitchen TV, 2026-11-04)
            // Room for focus outlines when there is no inset
            val sideRoom = if (inset > 0.dp) 0.dp else PanelItemSpacing / 2
            CompositionLocalProvider(LocalBringIntoViewSpec provides MinimalScroll) {
                Row(
                    modifier = Modifier
                        .extendVertically(CardPeek, peekBelow)
                        .extendHorizontally(sideRoom)
                        .fillMaxSize()
                        .fadingEdges(scroll, bottom = bottom.fade)
                        .verticalScroll(scroll)
                        // Where the cards start and end once scrolled to either end: the usual margins
                        .padding(start = inset + sideRoom, end = inset + sideRoom, top = CardPeek, bottom = bottom.end),
                    horizontalArrangement = Arrangement.spacedBy(PanelItemSpacing),
                ) {
                    columns.forEach { indices ->
                        val hasWeather = indices.any { cards[it].ids.any(::isHaWeather) }
                        val weight = if (columnCount == 3 && hasWeather) 1.35f else 1f
                        Column(Modifier.weight(weight), verticalArrangement = Arrangement.spacedBy(PanelItemSpacing)) {
                            indices.forEachIndexed { position, index ->
                                val card = cards[index]
                                key(card.key) { Card(card, if (position == 0) cardsUp else null, window) }
                            }
                        }
                    }
                }
            }
        }
        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = inset),
            )
        }
    }
}

/**
 * The cards one per column, as many columns as there are cards, scrolling sideways: as many as
 * fit show whole (three on the tab) with a tenth of the next at the right edge, and once
 * scrolled, a little of the columns before and after at each edge (a twentieth on the tab), until
 * the last column, which ends at the [inset]. Each column scrolls up and down on its own. [card]
 * draws a card, given where up goes from it and its column's window.
 */
@OptIn(ExperimentalFoundationApi::class) // LocalBringIntoViewSpec
@Composable
private fun BoxWithConstraintsScope.SectionColumns(
    cards: List<SensorCard>,
    viewIndex: Int,
    bottom: CardsBottom,
    inset: Dp,
    up: FocusRequester,
    leading: LeadingItem?,
    columnsFocus: FocusRequester?,
    card: @Composable (SensorCard, FocusRequester?, CardWindow?, Dp?, Dp?, Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val viewHeight = constraints.maxHeight
    // Between the columns
    val gap = PanelItemSpacing
    // Between what comes first (the Home tab's camera) and the columns: as wide as the margin
    val leadGap = if (inset > 0.dp) inset else PanelItemSpacing
    // On the tab, the columns are as wide as with a gap as wide as the margin, which they had
    // before 2026-11-14: the room the narrower gap leaves shows more of the fourth column
    val widthGap = leadGap
    // What comes before the columns, with its gap
    val lead = leading?.let { it.width + leadGap } ?: 0.dp
    // On the tab, as many as fit with a tenth of the next at the edge. Beside what comes first,
    // one column, with only the next one's edge showing: its rounded corners and padding, none of
    // what's inside it. Alone, it ends at the inset.
    val shown = if (leading != null) 1 else ((maxWidth - inset + widthGap) / (MinCardWidth + widthGap)).toInt().coerceAtLeast(1)
    val columnWidth = when {
        leading == null -> (maxWidth - inset - lead - widthGap * shown) / (shown + FirstPeek)
        cards.size > 1 -> maxWidth - inset - lead - gap - CardSidePadding
        else -> maxWidth - inset * 2 - lead
    }
    // What shows of each neighbour once scrolled: what's left, shared between the two edges
    val sidePeek = ((maxWidth - columnWidth * shown - gap * (shown + 1)) / 2).coerceAtLeast(0.dp)
    // Read here: inside the rows below, maxWidth isn't in reach
    val viewWidth = maxWidth
    val sideways = rememberScrollState()
    // The column on the left of those shown whole, and the one selected
    var first by remember(viewIndex) { mutableIntStateOf(0) }
    var selected by remember(viewIndex) { mutableStateOf<Int?>(null) }
    LaunchedEffect(viewIndex) { sideways.scrollTo(0) }
    // Forgetting the column selected, or Down into it later wouldn't scroll it into view again
    ScrollBackOnHomePress({ sideways.value == 0 }) {
        selected = null
        first = 0
        sideways.animateScrollTo(0)
    }
    LaunchedEffect(selected) {
        val index = selected ?: return@LaunchedEffect
        if (leading != null) {
            // Only as far as the column and a twentieth of each neighbour need; back to the start
            // beside what comes first
            val target = with(density) {
                if (index <= 0) {
                    0
                } else {
                    val peek = CardSidePadding
                    val left = inset + lead + (columnWidth + gap) * index
                    val right = left + columnWidth
                    val end = right + if (index < cards.size - 1) gap + peek else inset
                    val fit = sideways.value.coerceIn((end - maxWidth).roundToPx(), (left - gap - peek).roundToPx())
                    // Past the first column, at least far enough for what comes first to be off the screen whole
                    if (leading.wholeOnly) maxOf(fit, lead.roundToPx()) else fit
                }
            }
            sideways.animateScrollTo(target.coerceIn(0, sideways.maxValue))
            return@LaunchedEffect
        }
        first = when {
            index < first -> index
            index > first + shown - 1 -> index - (shown - 1)
            else -> first
        }
        // Column [first] starts after a little of the one before and a gap; the first one at the inset
        val target = with(density) {
            if (first == 0) 0 else (inset + (columnWidth + gap) * first - gap - sidePeek).roundToPx()
        }
        sideways.animateScrollTo(target.coerceIn(0, sideways.maxValue))
    }
    // Sideways, only [selected] scrolls; up and down, each column keeps its selected card in view
    // Room on each side of a column for its focus outline: half the
    // gap, and as much at the ends when there's no inset
    val sideRoom = gap / 2
    val endRoom = if (inset > 0.dp) 0.dp else sideRoom
    CompositionLocalProvider(LocalBringIntoViewSpec provides NoScroll) {
        Row(
            modifier = Modifier
                .extendHorizontally(endRoom)
                .fillMaxSize()
                .horizontalScroll(sideways)
                .padding(horizontal = inset + endRoom),
            horizontalArrangement = Arrangement.spacedBy(leadGap),
        ) {
            if (leading != null) {
                Box(Modifier.width(leading.width).onFocusChanged { if (it.hasFocus) selected = -1 }) { leading.content() }
            }
            // The columns, as a group the remote can be sent to
            Row(
                modifier = Modifier
                    .then(if (columnsFocus != null) Modifier.focusRequester(columnsFocus) else Modifier)
                    // Room to scroll what comes first off the screen whole, even with few columns
                    .then(if (leading?.wholeOnly == true) Modifier.widthIn(min = viewWidth - (inset + endRoom) * 2) else Modifier)
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
            cards.forEachIndexed { index, item ->
                // Beside the camera: as tall as it, what doesn't fit scrolling inside the card
                if (leading != null) {
                    key(item.key) {
                        Box(
                            Modifier
                                .width(columnWidth)
                                .extendHorizontally(sideRoom)
                                .padding(horizontal = sideRoom)
                                .onFocusChanged { if (it.hasFocus) selected = index },
                        ) {
                            card(item, up, null, leading.height, leading.height, sideways.maxValue > 0)
                        }
                    }
                    return@forEachIndexed
                }
                key(item.key) {
                    val scroll = rememberScrollState()
                    ScrollBackOnHomePress(scroll)
                    val window = with(density) {
                        CardWindow(scroll, viewHeight + (CardPeek + bottom.peek).roundToPx(), CardFadeTop.roundToPx(), bottom.clearance.roundToPx(), CardPeek.roundToPx())
                    }
                    // At least the column's whole height, down to where the cards end once scrolled
                    val fullHeight = with(density) { viewHeight.toDp() } + bottom.peek - bottom.end
                    CompositionLocalProvider(LocalBringIntoViewSpec provides MinimalScroll) {
                        Column(
                            Modifier
                                .width(columnWidth)
                                .extendHorizontally(sideRoom)
                                .extendVertically(CardPeek, bottom.peek)
                                .fillMaxHeight()
                                .onFocusChanged { if (it.hasFocus) selected = index }
                                .fadingEdges(scroll, bottom = bottom.fade)
                                .verticalScroll(scroll)
                                .padding(start = sideRoom, end = sideRoom, top = CardPeek, bottom = bottom.end),
                            verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            card(item, up, window, fullHeight, null, sideways.maxValue > 0)
                        }
                    }
                }
            }
            }
        }
    }
}

/**
 * What comes before the columns and scrolls with them, e.g. the Home tab's camera, [width] wide
 * and [height] high: the cards next to it are no higher
 */
class LeadingItem(
    val width: Dp,
    val height: Dp,
    // Never partly on screen: scrolling past the first column moves it off whole
    val wholeOnly: Boolean = false,
    val content: @Composable () -> Unit,
)

// The share of the next column showing at first
private const val FirstPeek = 0.1f

// Between a card's edge and what's inside it
private val CardSidePadding = 16.dp

// The cards' spacing, the same for every item, as design/tokens.json's cardVertical, cardRow…
// (see CardContent), dense (the user, 2026-12-02): each item is at least a row high, its text
// centred, items are CardItemGap apart, what's taller than a row (weather, history graphs) has
// CardBlockPad above and below. A row with something under it (a trend graph, a gauge's bar,
// presets) keeps only the row's space above its text (CardRowInset), the graph CardUnderGap under
// the text, then CardBlockPad. A part's heading has CardPartGap more above it. The card's own
// padding is CardVertical.
internal val CardVertical = 10.dp
internal val CardRow = 28.dp
internal val CardItemGap = 4.dp
internal val CardBlockPad = 4.dp
private val CardPartGap = 8.dp
internal val CardRowInset = 4.dp
internal val CardUnderGap = 2.dp

/** Never scrolls to bring something into view: for a scroll that's moved by hand */
@OptIn(ExperimentalFoundationApi::class)
private val NoScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

/**
 * Scrolls a selected card into view only when it isn't, and only as far as needed, in whole pixels
 * (Android's own behaviour on phones)
 */
@OptIn(ExperimentalFoundationApi::class)
internal val MinimalScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = offset + size
        val distance = when {
            // In view already, or larger than the view and filling it
            offset >= 0 && end <= containerSize -> 0f
            offset < 0 && end > containerSize -> 0f
            abs(offset) < abs(end - containerSize) -> offset
            else -> end - containerSize
        }
        return round(distance)
    }
}

/** Measured [by] wider on each side than given, over what's next to it, without moving what's around */
private fun Modifier.extendHorizontally(by: Dp) = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(minWidth = constraints.minWidth + 2 * extra, maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * extra else constraints.maxWidth),
    )
    layout(placeable.width - 2 * extra, placeable.height) { placeable.place(-extra, 0) }
}

/** Measured [top] and [bottom] taller than given, over what's above and below it, without moving what's around */
internal fun Modifier.extendVertically(top: Dp, bottom: Dp) = layout { measurable, constraints ->
    val above = top.roundToPx()
    val extra = above + bottom.roundToPx()
    val placeable = measurable.measure(constraints.copy(minHeight = constraints.minHeight + extra, maxHeight = constraints.maxHeight + extra))
    layout(placeable.width, constraints.maxHeight) { placeable.place(0, -above) }
}

/**
 * How the cards end at the bottom: how far they show into the margin below ([peek]), the space
 * under the last one once scrolled to the end, whether they [fade] out, and the room kept clear
 * below a selected card
 */
private class CardsBottom(val peek: Dp, val end: Dp, val fade: Boolean, val clearance: Dp)

/** Fades out at the top, and at the [bottom] if asked, where [scroll] has more: to transparent, so what's behind shows */
private fun Modifier.fadingEdges(scroll: ScrollState, bottom: Boolean = true) =
    fadingEdges(up = { scroll.value > 0 }, down = { bottom && scroll.value < scroll.maxValue })

/** Fades out to transparent at the top while [up] and at the bottom while [down], as the cards do */
internal fun Modifier.fadingEdges(up: () -> Boolean, down: () -> Boolean) = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (up()) {
            val fade = CardFadeTop.toPx()
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = fade),
                size = Size(size.width, fade),
                blendMode = BlendMode.DstIn,
            )
        }
        if (down()) {
            val fade = CardFadeBottom.toPx()
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - fade, endY = size.height),
                topLeft = Offset(0f, size.height - fade),
                size = Size(size.width, fade),
                blendMode = BlendMode.DstIn,
            )
        }
    }

/**
 * For a card taller than the screen, which the remote would otherwise leave before its end is
 * seen: up and down scroll through it, half a screen at a time, before going to the next card,
 * until it's clear of the [window]'s fades. The card's column must be at the top of the cards.
 * Not while [active] is false, e.g. inside the card, where the buttons scroll into view.
 */
@Composable
private fun Modifier.scrollsThrough(window: CardWindow, active: Boolean): Modifier {
    val scope = rememberCoroutineScope()
    var top by remember { mutableIntStateOf(0) }
    var bottom by remember { mutableIntStateOf(0) }
    val scroll = window.scroll
    return this
        .onPlaced {
            top = window.top + it.positionInParent().y.roundToInt()
            bottom = top + it.size.height
        }
        .onPreviewKeyEvent { event ->
            // Hidden that way, or under the fade; no further than it can scroll
            val step = when (event.key) {
                Key.DirectionDown -> minOf(bottom - (scroll.value + window.height - window.fadeBottom), window.height / 2, scroll.maxValue - scroll.value)
                Key.DirectionUp -> -minOf(scroll.value + window.fadeTop - top, window.height / 2, scroll.value)
                else -> 0
            }
            // Nothing hidden that way: the remote moves on
            if (step == 0 || !active || (event.key == Key.DirectionDown) != (step > 0)) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(step.toFloat()) }
            true
        }
}

/**
 * A card on the Assistant tab, which the remote selects as a whole, outlined; [up] is where up
 * goes from it. If it has [buttons], OK [onEnter]s it: it's then raised and the
 * remote moves between its buttons, from the first one, and Back [onLeave]s it, back on the card.
 * An arrow past its edge (from the first or last button, or sideways) leaves it for the next card
 * that way. [content] gets whether the card is raised, its first button, and what to
 * call when a button is selected, with its index. A card taller than the screen scrolls through,
 * see [scrollsThrough]. With a [maxHeight] instead of a [window], the card is no taller, and what
 * doesn't fit scrolls inside it, fading out at its edges (see [scrollsInside]). It's at least
 * [minHeight] high, e.g. to fill a column.
 */
@OptIn(ExperimentalFoundationApi::class) // BringIntoViewRequester, LocalBringIntoViewSpec
@Composable
private fun AssistantCard(
    up: FocusRequester?,
    window: CardWindow?,
    buttons: Int,
    entered: Boolean,
    onEnter: () -> Unit,
    onLeave: () -> Unit,
    minHeight: Dp? = null,
    maxHeight: Dp? = null,
    horizontalScroll: Boolean,
    content: @Composable (raised: Boolean, firstButton: FocusRequester, onButtonFocused: (Int) -> Unit) -> Unit,
) {
    val card = remember { FocusRequester() }
    val firstButton = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var focusedButton by remember { mutableIntStateOf(0) }
    // Selected, it comes into view clear of the fades
    val bringer = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(IntSize.Zero) }
    // Once the buttons can take the selection, or the card again
    var moveFocus by remember { mutableStateOf(false) }
    LaunchedEffect(entered, moveFocus) {
        if (!moveFocus) return@LaunchedEffect
        withFrameNanos { }
        runCatching { (if (entered) firstButton else card).requestFocus() }
        moveFocus = false
    }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val inner = rememberScrollState()
    ScrollBackOnHomePress(inner)
    val sideways = remember { SidewaysFocus() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size = it }
            .bringIntoViewRequester(bringer)
            .then(if (window != null) Modifier.scrollsThrough(window, active = !entered) else Modifier.scrollsInside(inner, active = !entered))
            .onPreviewKeyEvent { event ->
                val release = event.type == KeyEventType.KeyUp
                val direction = ArrowDirections[event.key]
                when {
                    // Between the buttons of a row, e.g. a climate's presets
                    entered && (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) &&
                        sideways.move?.invoke(event.key == Key.DirectionRight, !release) == true -> true
                    // Past the edge: on to the next card that way, if there's one
                    entered && direction != null -> {
                        val edge = when (event.key) {
                            Key.DirectionUp -> focusedButton == 0
                            Key.DirectionDown -> focusedButton == buttons - 1
                            else -> true
                        }
                        if (!edge) return@onPreviewKeyEvent false
                        if (!release) {
                            val moved = if (event.key == Key.DirectionUp && up != null) {
                                runCatching { up.requestFocus() }.isSuccess
                            } else {
                                focusManager.moveFocus(direction)
                            }
                            if (moved) onLeave()
                        }
                        true
                    }
                    !entered && focused && buttons > 0 && event.key in OkKeys -> {
                        if (release) {
                            onEnter()
                            moveFocus = true
                        }
                        true
                    }
                    entered && event.key == Key.Back -> {
                        if (release) {
                            onLeave()
                            moveFocus = true
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(card)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused && window != null) {
                    val rect = Rect(0f, -window.fadeTop.toFloat(), size.width.toFloat(), size.height + window.fadeBottom.toFloat())
                    scope.launch { bringer.bringIntoView(rect) }
                }
            }
            .focusProperties {
                if (up != null) this.up = up
                // Readings need a stop only when the remote may need to scroll to reveal them.
                canFocus = !entered && (buttons > 0 || horizontalScroll || (window?.scroll ?: inner).maxValue > 0)
            }
            .focusable()
            // Selected: a bright outline; gone into: a dim one, while its button is lit
            .then(
                when {
                    focused -> Modifier.border(3.dp, Color.White, shape)
                    entered -> Modifier.border(3.dp, colors.border, shape)
                    else -> Modifier
                },
            )
            .heightIn(min = minHeight ?: Dp.Unspecified, max = maxHeight ?: Dp.Unspecified)
            .background(if (entered) RaisedSurface else colors.surfaceVariant, shape)
            .padding(horizontal = CardSidePadding, vertical = if (maxHeight != null) 0.dp else CardVertical),
        verticalArrangement = Arrangement.spacedBy(CardItemGap),
    ) {
        if (maxHeight == null) {
            CompositionLocalProvider(LocalSidewaysFocus provides sideways) {
                content(entered, firstButton) { focusedButton = it }
            }
        } else {
            // Scrolls inside the card, fading out at its edges; its buttons come into view as they're selected
            CompositionLocalProvider(LocalBringIntoViewSpec provides MinimalScroll, LocalSidewaysFocus provides sideways) {
                Column(
                    Modifier
                        .widenBy(CardSidePadding)
                        .fadingEdges(inner)
                        .verticalScroll(inner)
                        .padding(horizontal = CardSidePadding, vertical = CardVertical),
                    verticalArrangement = Arrangement.spacedBy(CardItemGap),
                ) {
                    content(entered, firstButton) { focusedButton = it }
                }
            }
                // As wide as the card, its padding inside the scrolling, so a selected row's highlight
                // reaching into the padding isn't cut off square
        }
    }
}

/**
 * For a card whose content scrolls inside it ([scroll]): up and down scroll through what's hidden
 * that way, half the card at a time, before going to the next card. Not while [active] is false,
 * e.g. inside the card, where the buttons scroll into view.
 */
@Composable
private fun Modifier.scrollsInside(scroll: ScrollState, active: Boolean): Modifier {
    val scope = rememberCoroutineScope()
    return onPreviewKeyEvent { event ->
        val half = scroll.viewportSize / 2
        val step = when (event.key) {
            Key.DirectionDown -> minOf(scroll.maxValue - scroll.value, half)
            Key.DirectionUp -> -minOf(scroll.value, half)
            else -> 0
        }
        if (step == 0 || !active) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(step.toFloat()) }
        true
    }
}

private val OkKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

private val ArrowDirections = mapOf(
    Key.DirectionUp to FocusDirection.Up,
    Key.DirectionDown to FocusDirection.Down,
    Key.DirectionLeft to FocusDirection.Left,
    Key.DirectionRight to FocusDirection.Right,
)

internal fun SensorCard.readingIcon(position: Int, places: IntRange, heading: CardTitle?, fallback: String?): String? {
    val icon = icons[position] ?: fallback.orEmpty()
    return icon.takeUnless {
        places.first == places.last && heading?.icon?.substringAfter(':') == it.substringAfter(':')
    }
}

/** The entities at [places] in [card], under [heading], with their parts' headings */
@Composable
private fun CardPart(
    card: SensorCard,
    places: IntRange,
    heading: CardTitle?,
    connection: HaConnection,
    names: Map<String, String>,
    buttons: List<Int>,
    entered: Boolean,
    raised: Boolean,
    firstButton: FocusRequester,
    onButtonFocused: (Int) -> Unit,
) {
    heading?.let { CardHeading(it) }
    for (position in places) {
        val id = card.ids[position]
        card.subtitles[position]?.let {
            CardHeading(it, Modifier.padding(top = if (position == places.first && heading == null) 0.dp else CardPartGap))
        }
        // The name the dashboard gives it in this place
        val name = card.labels[position]
        // Its place among the buttons and switches, by position: an entity can show twice in a dashboard's block
        val index = buttons.indexOf(position)
        card.graphs[id]?.let { graph ->
            // Titled by the heading it's under in the card
            val title = card.subtitles.filterKeys { it in places.first..position }.maxByOrNull { it.key }?.value ?: heading
            Box(Modifier.padding(vertical = CardBlockPad)) {
                HistoryGraph(
                    connection, graph, names, title = title?.text ?: "History",
                    modifier = Modifier
                        .then(if (index == 0) Modifier.focusRequester(firstButton) else Modifier)
                        .onFocusChanged { if (it.isFocused) onButtonFocused(index) }
                        // Only once gone into the card
                        .focusProperties { canFocus = entered },
                )
            }
            continue
        }
        if (isHaWeather(id)) {
            Box(Modifier.padding(vertical = CardBlockPad)) {
                WeatherReading(connection.entities[id], connection.hourly[id], connection.daily[id])
            }
            continue
        }
        val tap = card.taps[position]
        if (index < 0) {
            val gauge = card.gauges[position]
            val trend = card.trends[position]
            when {
                gauge != null -> GaugeReading(id, connection.entities[id], name, gauge)
                trend != null -> TrendReading(connection, id, name, trend)
                else -> SensorReading(
                    id, connection.entities[id], name, modifier = Modifier.heightIn(min = CardRow),
                    icon = card.readingIcon(position, places, heading, connection.entities[id]?.icon),
                )
            }
            continue
        }
        if (isHaClimate(id) && tap == null) {
            ClimateReading(connection, id, name, card.presets[position], entered, raised, firstButton.takeIf { index == 0 }) { onButtonFocused(index) }
            continue
        }
        if (isHaCover(id) && tap == null) {
            CoverReading(connection, id, name, entered, raised, firstButton.takeIf { index == 0 }) { onButtonFocused(index) }
            continue
        }
        val modifier = Modifier
            .then(if (index == 0) Modifier.focusRequester(firstButton) else Modifier)
            .onFocusChanged { if (it.isFocused) onButtonFocused(index) }
            // Only once gone into the card
            .focusProperties { canFocus = entered }
        if (tap != null) {
            ActionButton(connection, id, name = name, raised = raised, modifier = modifier, tap = tap, tapKey = "${card.key}:$position")
        } else if (isHaToggle(id)) {
            ToggleRow(connection, id, name, modifier)
        } else if (isHaSelect(id)) {
            SelectRow(connection, id, name, modifier)
        } else {
            ActionButton(connection, id, name = name, raised = raised, modifier = modifier)
        }
    }
}

/**
 * A card's title, or the title of a part of it, one row high: with its icon, if a heading card
 * gives it one, and smaller in Home Assistant's "subtitle" style
 */
@Composable
private fun CardHeading(heading: CardTitle, modifier: Modifier = Modifier) {
    val color = if (heading.small) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier.heightIn(min = CardRow),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        heading.icon?.let { MdiIcon(it, size = if (heading.small) 18.dp else 22.dp, color = color) }
        if (heading.text.isNotEmpty()) {
            Text(
                heading.text,
                style = if (heading.small) HomeBody else HomeHeading,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Whether the entity at [position] is something OK acts on: what its tap runs, or see isInteractive */
private fun SensorCard.isButton(position: Int, entities: Map<String, HaEntity>) =
    taps[position] != null || graphs.containsKey(ids[position]) || isInteractive(ids[position], entities)

/** Buttons (scenes, scripts, buttons), switches (lights, switches, automations…) and selects: what OK acts on in a card */
private fun isInteractive(id: String, entities: Map<String, HaEntity>) =
    isHaAction(id) || isHaToggle(id) || isHaSelect(id) || (isHaClimate(id) && presetModes(entities[id]).isNotEmpty()) ||
        (isHaCover(id) && coverMoves(entities[id]).isNotEmpty())

private fun isHaClimate(id: String) = id.substringBefore('.') == "climate"

private fun isHaCover(id: String) = id.substringBefore('.') == "cover"

/** What a cover can do, as Home Assistant's controls offer it: open, stop and close, by its supported features */
private enum class CoverMove(val service: String, val label: String, val feature: Int) {
    Open("open_cover", "Open", 1),
    Stop("stop_cover", "Stop", 8),
    Close("close_cover", "Close", 2),
}

/** A cover's moves, by its supported_features (open 1, close 2, stop 8); all three when it doesn't say */
private fun coverMoves(entity: HaEntity?): List<CoverMove> {
    val features = entity?.attributes?.optInt("supported_features", -1)?.takeIf { it >= 0 } ?: 11
    return CoverMove.entries.filter { features and it.feature != 0 }
}

/** A climate's presets, e.g. KNX's "comfort", "standby", "economy" and "building_protection" */
private fun presetModes(entity: HaEntity?): List<String> =
    entity?.attributes?.optJSONArray("preset_modes")?.let { list -> (0 until list.length()).mapNotNull { list.optString(it).ifEmpty { null } } }.orEmpty()

/**
 * The presets to offer: [configured] as given, else [available] from the least heating to the most
 * (frost protection, eco, standby, comfort…), those not known after them in their order
 */
private fun climatePresets(available: List<String>, configured: List<String>?): List<String> =
    configured?.takeIf { it.isNotEmpty() } ?: available.withIndex().sortedWith(compareBy({ PresetRanks[it.value] ?: 50 }, { it.index })).map { it.value }

private val PresetRanks = mapOf(
    "building_protection" to 0, "away" to 1, "economy" to 2, "eco" to 2, "sleep" to 3, "standby" to 4,
    "home" to 5, "comfort" to 6, "activity" to 7, "boost" to 8, "none" to 60, "auto" to 61,
)

/** A preset's icon: Home Assistant's, for KNX's and climate's own presets */
private fun presetIcon(preset: String) = when (preset) {
    "building_protection" -> "mdi:sun-snowflake-variant"
    "comfort" -> "mdi:sofa"
    "economy", "eco" -> "mdi:leaf"
    "standby" -> "mdi:home-export-outline"
    "auto" -> "mdi:thermostat-auto"
    "away" -> "mdi:account-arrow-right"
    "boost" -> "mdi:rocket-launch"
    "home" -> "mdi:home"
    "sleep" -> "mdi:bed"
    "activity" -> "mdi:motion-sensor"
    else -> "mdi:circle-medium"
}

/**
 * The colour a preset's button is lit in, and its icon and name's on it: frost purple, eco blue,
 * standby green, comfort orange, auto white with dark text (the user's choice, 2026-12-01); others
 * as a switch that's on
 */
private fun presetColors(preset: String, dark: Color): Pair<Color, Color> = when (preset) {
    "building_protection" -> PresetFrost to Color.White
    "economy", "eco" -> PresetEco to Color.White
    "standby" -> PresetStandby to Color.White
    "comfort" -> PresetComfort to Color.White
    "auto" -> PresetAuto to dark
    else -> SwitchOn to SwitchKnob
}

/** A preset's name, short enough for its button: "Frost" for KNX's building protection */
private fun presetLabel(preset: String) = when (preset) {
    "building_protection" -> "Frost"
    "economy", "eco" -> "Eco"
    else -> preset.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/**
 * Left and Right inside a card gone into: a row of several buttons (a climate's presets) moves
 * between them, and only leaves the card past its ends. [move] is set while one of its buttons is
 * selected: it answers whether there's a button that way, and goes there if [go].
 */
private class SidewaysFocus {
    var move: ((right: Boolean, go: Boolean) -> Boolean)? = null
}

private val LocalSidewaysFocus = staticCompositionLocalOf<SidewaysFocus?> { null }

/**
 * A climate entity: its reading, then a button for each of its presets (KNX's operating modes,
 * e.g. frost protection, eco, standby, comfort), the one it's on lit. Once in its card, Left and
 * Right move between them, and OK puts it on the one selected. [requester] lands on the current
 * preset, and [onFocused] tells the card one of them is selected.
 */
@Composable
private fun ClimateReading(
    connection: HaConnection,
    id: String,
    name: String?,
    configured: List<String>?,
    entered: Boolean,
    raised: Boolean,
    requester: FocusRequester?,
    onFocused: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val entity = connection.entities[id]
    val presets = climatePresets(presetModes(entity), configured)
    val current = entity?.attributes?.optString("preset_mode")?.ifEmpty { null }
    Column(Modifier.padding(bottom = if (presets.isEmpty()) 0.dp else CardBlockPad), verticalArrangement = Arrangement.spacedBy(CardUnderGap)) {
        // With presets under it, the row keeps only its space above the text
        SensorReading(id, entity, name, modifier = if (presets.isEmpty()) Modifier.heightIn(min = CardRow) else Modifier.padding(top = CardRowInset))
        if (presets.isEmpty()) return@Column
        ButtonStrip(
            presets.map { preset ->
                val (fill, onFill) = presetColors(preset, colors.inverseOnSurface)
                StripButton(presetIcon(preset), presetLabel(preset), lit = preset == current, fill = fill, onFill = onFill) {
                    connection.setPreset(id, preset, scope, context)
                }
            },
            landing = presets.indexOf(current).coerceAtLeast(0),
            entered = entered,
            raised = raised,
            requester = requester,
            ready = connection.session != null,
            onFocused = onFocused,
        )
    }
}

/** A button in a [ButtonStrip]: lit in [fill], with [onFill] on it; a button not [enabled] is dimmed and OK does nothing */
private class StripButton(
    val icon: String,
    val label: String,
    val lit: Boolean = false,
    val fill: Color = SwitchOn,
    val onFill: Color = SwitchKnob,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * A row of buttons under an entity's reading, icon over a short name, e.g. a climate's presets.
 * Once in its card, Left and Right move between them, OK presses the one selected. [requester]
 * lands on the one at [landing], and [onFocused] tells the card one of them is selected. Dimmed
 * ones stay selectable, so the selection never jumps when one dims as the entity changes.
 */
@Composable
private fun ButtonStrip(
    buttons: List<StripButton>,
    landing: Int,
    entered: Boolean,
    raised: Boolean,
    requester: FocusRequester?,
    ready: Boolean,
    onFocused: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sideways = LocalSidewaysFocus.current
    val requesters = remember(buttons.size) { buttons.map { FocusRequester() } }
    var focusedIndex by remember { mutableIntStateOf(-1) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        buttons.forEachIndexed { index, button ->
            val on = button.lit
            val active = ready && button.enabled
            Surface(
                onClick = { if (button.enabled) button.onClick() },
                modifier = Modifier
                    .weight(1f)
                    .then(if (index == landing && requester != null) Modifier.focusRequester(requester) else Modifier)
                    .focusRequester(requesters[index])
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            focusedIndex = index
                            onFocused()
                            sideways?.move = { right, go ->
                                val target = index + if (right) 1 else -1
                                (target in buttons.indices).also { if (it && go) runCatching { requesters[target].requestFocus() } }
                            }
                        } else if (focusedIndex == index) {
                            focusedIndex = -1
                            sideways?.move = null
                        }
                    }
                    // Only once gone into the card
                    .focusProperties { canFocus = entered },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, colors.onSurface))),
                colors = ClickableSurfaceDefaults.colors(
                    // A step away from the card's grey either way: lighter on a card, darker on a raised one
                    containerColor = if (on) button.fill else if (raised) colors.surfaceVariant else RaisedSurface,
                    contentColor = when {
                        on -> button.onFill
                        active -> colors.onSurface
                        else -> colors.onSurface.copy(alpha = 0.5f)
                    },
                    focusedContainerColor = if (on) button.fill else if (active) colors.onSurface else colors.onSurface.copy(alpha = 0.5f),
                    focusedContentColor = if (on) button.onFill else colors.inverseOnSurface,
                ),
            ) {
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    MdiIcon(button.icon, color = LocalContentColor.current)
                    Text(button.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * A cover (shutter, blind, curtain, garage door…): its reading, then Open, Stop and Close as it
 * supports them, as Home Assistant's cover controls. The one it's doing is lit (Open while opening,
 * Close while closing); Open is dimmed once it's fully open and Close once it's closed, unless
 * Home Assistant only assumes its state. Lands on Stop.
 */
@Composable
private fun CoverReading(
    connection: HaConnection,
    id: String,
    name: String?,
    entered: Boolean,
    raised: Boolean,
    requester: FocusRequester?,
    onFocused: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entity = connection.entities[id]
    val moves = coverMoves(entity)
    val state = entity?.state
    val attributes = entity?.attributes
    val position = attributes?.takeIf { it.has("current_position") }?.optInt("current_position")
    val assumed = attributes?.optBoolean("assumed_state") == true
    val fullyOpen = if (position != null) position >= 100 else state == "open"
    val fullyClosed = if (position != null) position <= 0 else state == "closed"
    // Sideways for curtains, gates and doors, up and down for the rest
    val sideways = attributes?.optString("device_class") in setOf("curtain", "gate", "door")
    Column(Modifier.padding(bottom = CardBlockPad), verticalArrangement = Arrangement.spacedBy(CardUnderGap)) {
        SensorReading(id, entity, name, modifier = Modifier.padding(top = CardRowInset))
        ButtonStrip(
            moves.map { move ->
                val icon = when (move) {
                    CoverMove.Open -> if (sideways) "mdi:arrow-expand-horizontal" else "mdi:arrow-up"
                    CoverMove.Stop -> "mdi:stop"
                    CoverMove.Close -> if (sideways) "mdi:arrow-collapse-horizontal" else "mdi:arrow-down"
                }
                val enabled = state != "unavailable" && when (move) {
                    CoverMove.Open -> assumed || !(fullyOpen || state == "opening")
                    CoverMove.Close -> assumed || !(fullyClosed || state == "closing")
                    CoverMove.Stop -> true
                }
                val lit = (move == CoverMove.Open && state == "opening") || (move == CoverMove.Close && state == "closing")
                StripButton(icon, move.label, lit = lit, enabled = enabled) { connection.moveCover(id, move.service, scope, context) }
            },
            landing = moves.indexOf(CoverMove.Stop).coerceAtLeast(0),
            entered = entered,
            raised = raised,
            requester = requester,
            ready = connection.session != null,
            onFocused = onFocused,
        )
    }
}

/**
 * A light, switch, fan or input boolean: a sensor row with a switch at its end, showing whether
 * it's on. Selected once in its card, OK switches it; greyed out until connected.
 */
@Composable
private fun ToggleRow(connection: HaConnection, id: String, name: String?, modifier: Modifier, icon: String? = null, iconSize: Dp = 20.dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val entity = connection.entities[id]
    val on = entity?.state == "on"
    val ready = connection.session != null
    Surface(
        onClick = { connection.toggle(id, scope, context) },
        // As wide as the card's padding allows, so its icon and text line up with the sensors' above and below
        modifier = modifier.widenBy(ToggleRowInset),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (ready) colors.onSurface else colors.onSurface.copy(alpha = 0.5f),
            focusedContainerColor = Color.Transparent,
            focusedContentColor = colors.onSurface,
            pressedContentColor = colors.onSurface,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = HomeFocusBorder, pressedBorder = HomeFocusBorder),
    ) {
        Row(
            modifier = Modifier.heightIn(min = CardRow).padding(horizontal = ToggleRowInset, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon(icon ?: entity?.icon ?: "", size = iconSize, color = LocalContentColor.current)
            Text(
                name ?: entity?.name ?: id,
                style = HomeBody,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SwitchMark(on, LocalContentColor.current)
        }
    }
}

/**
 * A select or input select: a sensor row with its option, and a mark that it opens a menu. OK
 * opens the menu of its options, on the current one, and the one chosen is set; greyed out until
 * connected.
 */
@Composable
private fun SelectRow(connection: HaConnection, id: String, name: String?, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val entity = connection.entities[id]
    val options = entity?.attributes?.optJSONArray("options")?.let { list -> (0 until list.length()).map { list.optString(it) } }.orEmpty()
    val ready = connection.session != null
    var menuOpen by remember { mutableStateOf(false) }
    // Back on the row once the menu closes
    val row = remember { FocusRequester() }
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(refocus) {
        if (!refocus) return@LaunchedEffect
        withFrameNanos { }
        runCatching { row.requestFocus() }
        refocus = false
    }
    Surface(
        onClick = { if (options.isNotEmpty()) menuOpen = true },
        modifier = modifier.focusRequester(row).widenBy(ToggleRowInset),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (ready) colors.onSurface else colors.onSurface.copy(alpha = 0.5f),
            focusedContainerColor = Color.Transparent,
            focusedContentColor = colors.onSurface,
            pressedContentColor = colors.onSurface,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = HomeFocusBorder, pressedBorder = HomeFocusBorder),
    ) {
        Row(
            modifier = Modifier.heightIn(min = CardRow).padding(start = ToggleRowInset, end = ToggleRowInset - 4.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon(entity?.icon ?: "", color = LocalContentColor.current)
            Text(
                name ?: entity?.name ?: id,
                style = HomeBody,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                entity?.reading ?: "—",
                style = HomeBody,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
            MdiIcon("mdi:menu-down", color = LocalContentColor.current)
        }
        if (menuOpen) {
            ContextMenu(
                title = name ?: entity?.name ?: id,
                actions = options.map { option ->
                    MenuAction(if (option == entity?.state) "✓  $option" else option) {
                        connection.select(id, option, scope, context)
                    }
                },
                onDismiss = {
                    menuOpen = false
                    refocus = true
                },
                placement = MenuPlacement.Below,
                initialIndex = options.indexOf(entity?.state).coerceAtLeast(0),
            )
        }
    }
}

// How far a switch's row reaches into the card's padding on each side
private val ToggleRowInset = 8.dp

/** Measured [by] wider on each side and placed as much to the left: the same width as the others, plus [by] on each side */
private fun Modifier.widenBy(by: Dp) = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(minWidth = constraints.maxWidth + extra * 2, maxWidth = constraints.maxWidth + extra * 2),
    )
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

private val HomeFocusBorder = Border(BorderStroke(3.dp, Color.White))

@Composable
internal fun SwitchMark(on: Boolean, color: Color) {
    Box(
        modifier = Modifier
            .size(width = 36.dp, height = 20.dp)
            .then(if (on) Modifier.background(SwitchOn, CircleShape) else Modifier.border(2.dp, color.copy(alpha = 0.6f), CircleShape))
            .padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .size(14.dp)
                .background(if (on) SwitchKnob else color.copy(alpha = 0.6f), CircleShape),
        )
    }
}

// Bound decoded dimensions as well as the encoded size in the dashboard parser.
private fun tileArtwork(encoded: String): ImageBitmap? {
    val bytes = try {
        Base64.getDecoder().decode(encoded)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outMimeType != "image/png" || bounds.outWidth !in 1..512 || bounds.outHeight !in 1..512) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}

/**
 * A scene, script or button, as a button the width of its card; greyed out until connected, and
 * while one runs. With a [tap], a dashboard card whose tap runs an action: OK runs that, known as
 * [tapKey] while it runs, and it shows its entity's reading, if it has one.
 */
@Composable
private fun ActionButton(
    connection: HaConnection, id: String, name: String?, raised: Boolean, modifier: Modifier,
    tap: HaTap? = null, tapKey: String? = null, tile: Boolean = false, compact: Boolean = false, icon: String? = null, artwork: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val entity = connection.entities[id]
    val actionKey = if (tap == null) id else tapKey ?: id
    val domainIcon = defaultHaIcon(if (isTapKey(id)) tap?.domain.orEmpty() else id.substringBefore('.'), null, "")
    val ready = connection.session != null && connection.runningAction == null
    // Lit as a switch that's on while its entity is on (Home Assistant colours its icon then)
    val lit = tap?.lightsWhenOn == true && entity != null && haIsActive(entity.state)
    val content = if (lit) SwitchKnob else colors.onSurface
    Surface(
        onClick = { if (tap != null) connection.runTap(actionKey, tap, scope, context) else connection.runAction(id, scope, context) },
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (lit) SwitchOn else if (tile) Color(0xFF314459) else if (raised) HigherSurface else RaisedSurface,
            contentColor = if (ready) content else content.copy(alpha = 0.5f),
            focusedContainerColor = if (lit) SwitchOn else if (tile) Color(0xFF435E79) else HigherSurface,
            focusedContentColor = content,
            pressedContentColor = content,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = HomeFocusBorder, pressedBorder = HomeFocusBorder),
    ) {
        val symbol = icon ?: tap?.icon ?: entity?.icon ?: domainIcon
        val label = name ?: entity?.name ?: tap?.let { "${it.domain}.${it.service}" } ?: id
        if (tile) {
            if (artwork != null) {
                val image by key(artwork) {
                    produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.Default) { tileArtwork(artwork) } }
                }
                val bitmap = image
                if (bitmap != null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Image(
                            bitmap, contentDescription = label, modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop, alpha = if (ready) 1f else 0.5f,
                        )
                        if (connection.runningAction == actionKey) {
                            Text("Running…", Modifier.background(Color.Black.copy(alpha = 0.75f)).padding(6.dp), style = HomeBody)
                        } else if (lit) {
                            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(10.dp).background(SwitchOn, CircleShape))
                        }
                    }
                    return@Surface
                }
            }
            Column(
                Modifier.fillMaxSize().padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp, Alignment.CenterVertically),
            ) {
                MdiIcon(symbol, fallback = domainIcon, color = LocalContentColor.current, size = if (compact) (24 / LocalDensity.current.fontScale.coerceAtLeast(1f)).dp else 40.dp)
                Text(
                    if (connection.runningAction == actionKey) "Running…" else label,
                    style = if (compact) OverviewDetail else HomeBody, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            return@Surface
        }
        Row(
            modifier = Modifier.heightIn(min = CardRow).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon(symbol, fallback = domainIcon, color = LocalContentColor.current)
            Text(
                label,
                style = HomeBody,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (connection.runningAction == actionKey) {
                Text("Running…", style = MaterialTheme.typography.bodySmall)
            } else if (tap?.showsState == true && entity != null && !isHaAction(id)) {
                Text(entity.reading, style = HomeBody, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun OverviewControls(
    card: SensorCard, connection: HaConnection, up: FocusRequester, gridEntry: FocusRequester? = null,
    live: LiveMode? = null, onLive: () -> Unit = {},
) {
    val grid = gridEntry != null
    val columns = if (grid) 2 else 1
    val rows = if (grid) 2 else card.ids.count(::isHaToggle)
    val extraAction = grid && card.ids.getOrNull(4)?.let(::isHaAction) == true
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = CardSidePadding, vertical = CardVertical),
        verticalArrangement = Arrangement.spacedBy(if (grid) 8.dp else 4.dp),
    ) {
        if (live == null) card.heading?.let { CardHeading(it) }
        repeat(rows) { row ->
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(columns) { col ->
                    val i = row * columns + col
                    val id = card.ids[i]
                    val modifier = Modifier.weight(1f)
                        .then(if (gridEntry != null && live == null && !extraAction && i == 2) Modifier.focusRequester(gridEntry) else Modifier)
                        .focusProperties { if (row == 0) this.up = up }
                    if (grid) {
                        ActionButton(
                            connection, id, card.labels[i], false, modifier, card.taps[i], "${card.key}:$i",
                            tile = true, compact = extraAction || live != null, icon = card.icons[i], artwork = card.images[i],
                        )
                    } else {
                        ToggleRow(connection, id, card.labels[i], modifier, card.icons[i], iconSize = 26.dp)
                    }
                }
            }
        }
        if (live != null) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                NhkTile(
                    live, onLive,
                    Modifier.weight(1f).focusRequester(checkNotNull(gridEntry)),
                )
                if (extraAction) {
                    ActionButton(
                        connection, card.ids[4], card.labels[4], false, Modifier.weight(1f),
                        card.taps[4], "${card.key}:4", tile = true, compact = true,
                        icon = card.icons[4], artwork = card.images[4],
                    )
                }
            }
        } else if (extraAction) {
            ActionButton(
                connection, card.ids[4], card.labels[4], false, Modifier.focusRequester(checkNotNull(gridEntry)),
                card.taps[4], "${card.key}:4", icon = card.icons[4],
            )
        }
    }
}

@Composable
private fun NhkTile(live: LiveMode, onClick: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val preview = live != LiveMode.Closed
    val banner by produceState<ImageBitmap?>(null, context) {
        value = withContext(Dispatchers.IO) {
            val component = context.packageManager.getLeanbackLaunchIntentForPackage("jp.or.nhk.nhkworld.tv")
                ?.component ?: return@withContext null
            loadTileImage(context, InstalledApp("NHK", component, true))?.takeIf { it.isBanner }?.bitmap
        }
    }
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxHeight().semantics {
            contentDescription = if (preview) "Show NHK World full screen" else "Play NHK World live"
        },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = HomeFocusBorder, pressedBorder = HomeFocusBorder),
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.White), contentAlignment = Alignment.Center) {
                val image = banner
                if (image != null) {
                    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else {
                    Text("NHK", style = HomeHeading, color = Color.Black)
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 20.dp).background(Color(0xFFBA1532)),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(if (preview) "mdi:fullscreen" else "mdi:play", size = 16.dp, color = Color.White)
                Text(if (preview) "Full screen" else "LIVE", style = OverviewDetail, color = Color.White, maxLines = 1)
            }
        }
    }
}
