// Modified for HomeBoard One: combine apps and dashboard channels in a reorderable grid.
package com.evofactory.homeboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// The one margin used everywhere: screen edges, between the top bar, the camera, the side panel
// and the app row, and between app tiles
val EdgePadding = 24.dp

// Top of the top bar and its cog; windows with inputs open at this height, clear of the on-screen keyboard
val TopPadding = EdgePadding
internal val TileSpacing = 12.dp

// Between items inside a panel (Home Assistant readings, camera thumbnails)
val PanelItemSpacing = 12.dp

// Space above and below the tiles for focus outlines, included in the row margins.
val TileGrowRoom = 12.dp

private const val VisibleTiles = 6
internal const val FocusSlot = 2
internal const val LastFocusSlot = 3

private val MoveHighlight = Color(0xFF60A5FA)

internal fun tileWidth(maxWidth: Dp): Dp =
    (maxWidth - EdgePadding * 2 - TileSpacing * (VisibleTiles - 1)) / VisibleTiles

/** Scrolls only when the selected item would start before [firstPx] or after [lastPx] */
@OptIn(ExperimentalFoundationApi::class)
fun scrollOutsideOf(firstPx: Float, lastPx: Float) = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = when {
        offset > lastPx -> offset - lastPx
        offset < firstPx -> offset - firstPx
        else -> 0f
    }
}

/** Where the item with this key is on screen, as a 0-based tile position */
internal fun LazyListState.slotOnScreen(key: Any): Int {
    val layout = layoutInfo
    val tile = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0
    return (tile.offset.toFloat() / (tile.size + layout.mainAxisItemSpacing)).roundToInt()
}

internal fun extraGridHeight(width: Dp) = tileWidth(width) * 9f / 16f + TileSpacing

private const val TAG = "AppRow"

/** Row scroll position, so it can be put back exactly after the row changes. */
private data class ScrollPosition(val index: Int, val offset: Int)

/**
 * Tile to focus once the row has updated. With [keep] the row is first put back at that scroll
 * position, so the selection stays in the same place on screen; otherwise the row scrolls only
 * if the tile is off screen. Each request is a new one, even for the same tile: one equal to a
 * request still pending changed nothing, so Back stopped reaching the first tile for good
 * (2026-11-30).
 */
private data class FocusRequest(val key: String, val keep: ScrollPosition? = null, val serial: Int = nextFocusRequest++)

private var nextFocusRequest = 0

/** Stands in for the tiles until the apps are known, with the selection already on the first one */
@Composable
fun AppRowPlaceholder() {
    val firstTile = remember { FocusRequester() }
    var selected by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val width = tileWidth(maxWidth)
        LazyRow(
            contentPadding = PaddingValues(horizontal = EdgePadding, vertical = TileGrowRoom),
            horizontalArrangement = Arrangement.spacedBy(TileSpacing),
        ) {
            items(VisibleTiles) { index ->
                Card(
                    onClick = {},
                    modifier = Modifier
                        .width(width)
                        .aspectRatio(16f / 9f)
                        .then(
                            if (index == 0) {
                                Modifier.focusRequester(firstTile).onGloballyPositioned {
                                    if (!selected) selected = runCatching { firstTile.requestFocus() }.isSuccess
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
                }
            }
        }
    }
}

/** Always the height of a row of tiles, so the rest of the screen is laid out right before any tile is there */
@Composable
fun AppRowSpace(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.heightIn(min = tileWidth(maxWidth) * 9f / 16f + TileGrowRoom * 2)) { content() }
    }
}

private const val ChannelsKey = "channel:channels"

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppRow(
    onChannels: () -> Unit,
    apps: List<InstalledApp>,
    hiddenApps: List<InstalledApp>,
    showHidden: Boolean,
    onShowHiddenChange: (Boolean) -> Unit,
    onHide: (InstalledApp) -> Unit,
    onUnhide: (InstalledApp) -> Unit,
    onReorder: (List<String>) -> Unit,
    board: DashboardOverview?,
    connection: HaConnection,
    channelSlots: Map<String, Int>,
    // Each time this goes up, the selection goes to the first tile
    goToFirstTile: Int,
    onFirstTileSelected: (Boolean) -> Unit,
    overviewEntry: FocusRequester?,
    overviewFocus: OverviewFocus,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val grid = rememberLazyGridState()
    val mixed = board != null
    val energyOpens = rememberFuels(board, connection).isNotEmpty() && !overviewFocus.energyHidden
    if (mixed) ScrollBackOnHomePress({ !grid.canScrollBackward }) { grid.scrollToItem(0) }
    else ScrollBackOnHomePress(listState)
    val installed = remember(apps, hiddenApps) { (apps + hiddenApps).associateBy { it.key } }
    val channels = remember(board) { board?.channelKeys().orEmpty() + ChannelsKey }
    val liveTiles = remember(board) { board?.liveChannels.orEmpty().associateBy { it.key } }
    val actionKeys = remember(channels) { channels - liveTiles.keys }
    val tiles = remember(apps, channels, channelSlots) { mixedTiles(apps.map { it.key }, channels, channelSlots) }
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    var pendingFocus by remember { mutableStateOf(tiles.firstOrNull()?.let { FocusRequest(it) }) }
    // Selected as soon as it's laid out, before anything is drawn: nothing else gets the selection first
    var firstFocus by remember { mutableStateOf(tiles.firstOrNull()) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    // Where the row was when the menu opened: menu actions put it back there
    var menuScroll by remember { mutableStateOf(ScrollPosition(0, 0)) }
    // While moving a tile the row shows this working copy: OK saves it, Back cancels
    var moveOrder by remember(tiles) { mutableStateOf<List<String>?>(null) }
    var movingKey by remember(tiles) { mutableStateOf<String?>(null) }
    // The tile sent to Android's uninstall, and where to go if it does disappear
    var uninstalling by remember { mutableStateOf<Pair<String, FocusRequest?>?>(null) }

    // Hidden apps always come last, after the apps you've arranged
    val shown = (moveOrder ?: tiles) + if (showHidden) hiddenApps.map { it.key } else emptyList()
    val hiddenKeys = remember(hiddenApps) { hiddenApps.map { it.key }.toSet() }

    var selectedKey by remember { mutableStateOf<String?>(null) }
    // Switching between the offline app row and the dashboard replaces the focus nodes.
    val restore = remember(mixed) { selectedKey }
    LaunchedEffect(mixed) {
        if (restore != null) pendingFocus = (restore.takeIf { it in shown } ?: shown.firstOrNull())?.let { FocusRequest(it) }
    }
    val firstTileSelected = selectedKey != null && selectedKey == shown.firstOrNull()
    SideEffect { onFirstTileSelected(firstTileSelected) }
    LaunchedEffect(goToFirstTile) {
        if (goToFirstTile > 0) pendingFocus = shown.firstOrNull()?.let { FocusRequest(it, ScrollPosition(0, 0)) }
    }

    fun currentScroll() = if (mixed) ScrollPosition(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        else ScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)

    LaunchedEffect(shown) {
        val (key, next) = uninstalling ?: return@LaunchedEffect
        if (key !in shown) {
            uninstalling = null
            pendingFocus = next
        }
    }

    LaunchedEffect(pendingFocus, shown) {
        val request = pendingFocus ?: return@LaunchedEffect
        val index = shown.indexOf(request.key)
        if (index < 0) return@LaunchedEffect
        when {
            mixed && request.keep != null -> grid.scrollToItem(request.keep.index, request.keep.offset)
            mixed -> grid.scrollToItem((index / VisibleTiles - 1).coerceAtLeast(0) * VisibleTiles)
            request.keep != null -> listState.scrollToItem(request.keep.index, request.keep.offset)
            listState.layoutInfo.visibleItemsInfo.none { it.index == index } ->
                // Putting the tile FocusSlot places earlier at the start lands this one in the middle slot
                listState.scrollToItem((index - FocusSlot).coerceAtLeast(0))
        }
        withFrameNanos { } // let the row lay out there, so the tile is composed and focusable
        val requester = focusRequesters[request.key]
        if (requester == null) {
            AppLog.w(TAG, "No tile to select at $index")
        } else {
            runCatching {
                requester.requestFocus()
                // Coming from above the tiles, focusRestorer went to the last one used: from there, this gets it
                requester.requestFocus()
            }.onFailure { AppLog.w(TAG, "Couldn't select tile at $index", it) }
        }
        pendingFocus = null
    }

    fun shift(delta: Int) {
        val list = moveOrder ?: return
        val from = list.indexOf(movingKey)
        val to = if (delta == VisibleTiles && from / VisibleTiles < list.lastIndex / VisibleTiles) {
            (from + delta).coerceAtMost(list.lastIndex)
        } else from + delta
        // Only among visible apps: hidden ones stay at the end
        if (from < 0 || to !in list.indices) return
        moveOrder = list.toMutableList().apply { add(to, removeAt(from)) }
        if (mixed) pendingFocus = FocusRequest(list[from])
        else scope.launch { listState.animateScrollToItem((to - FocusSlot).coerceAtLeast(0)) }
    }

    fun endMove(save: Boolean) {
        val key = movingKey ?: return
        moveOrder?.let { if (save) onReorder(it) }
        // Saved: the row stays as it is. Cancelled: the tile jumps back, follow it.
        pendingFocus = FocusRequest(key, keep = if (save) currentScroll() else null)
        moveOrder = null
        movingKey = null
    }

    fun onMoveKey(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        return when (event.key) {
            Key.DirectionLeft -> { if (down) shift(-1); true }
            Key.DirectionRight -> { if (down) shift(1); true }
            Key.DirectionUp -> { if (mixed && down) shift(-VisibleTiles); true }
            Key.DirectionDown -> { if (mixed && down) shift(VisibleTiles); true }
            // Act on key release so the press doesn't also "click" the tile
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { if (!down) endMove(save = true); true }
            Key.Back, Key.Escape -> { if (!down) endMove(save = false); true }
            else -> false
        }
    }

    // Menu: Move, Hide (Unhide on a hidden tile), Info, Uninstall if possible, then Show / Don't show hidden apps
    fun menuActions(key: String): List<MenuAction> = buildList {
        val app = installed[key]
        val keep = menuScroll
        if (app != null && key in hiddenKeys) {
            add(MenuAction("Unhide") {
                onUnhide(app)
                // It moves to the end of the visible apps: follow it
                pendingFocus = FocusRequest(app.key)
            })
        } else {
            add(MenuAction("Move") {
                moveOrder = tiles
                movingKey = key
                pendingFocus = FocusRequest(key, keep)
            })
            if (app == null) return@buildList
            add(MenuAction("Hide") {
                // The next tile slides into this one's place and takes the selection
                val rest = shown - key
                val index = shown.indexOf(key)
                (rest.getOrNull(index) ?: rest.getOrNull(index - 1))?.let { pendingFocus = FocusRequest(it, keep) }
                onHide(app)
            })
        }
        add(MenuAction("Info") { context.openAppInfo(app) })
        if (context.canUninstall(app)) {
            add(MenuAction("Uninstall") {
                val index = shown.indexOf(key)
                val next = shown.getOrNull(index + 1) ?: shown.getOrNull(index - 1)
                uninstalling = app.key to next?.let { FocusRequest(it, keep) }
                context.uninstall(app)
            })
        }
        add(showHiddenAction(showHidden, hiddenApps.size) {
            onShowHiddenChange(!showHidden)
            pendingFocus = if (showHidden && app.key in hiddenKeys) {
                // This tile is about to disappear: go to the last visible app
                apps.lastOrNull()?.let { FocusRequest(it.key) }
            } else {
                FocusRequest(app.key, keep)
            }
        })
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val tileWidth = tileWidth(maxWidth)
        // Round once per row. Rounding the combined height can expose a pixel of the next row.
        val tileHeight = with(LocalDensity.current) { (tileWidth * 9f / 16f).roundToPx().toDp() }
        // Only scrolls when the selection leaves its slots; at either end of the row the list can't
        // scroll further, so the selection moves towards the edge instead
        val firstPositionPx = with(LocalDensity.current) { (EdgePadding + (tileWidth + TileSpacing) * FocusSlot).toPx() }
        val lastPositionPx = with(LocalDensity.current) { (EdgePadding + (tileWidth + TileSpacing) * LastFocusSlot).toPx() }
        val scrollSpec = remember(firstPositionPx, lastPositionPx) { scrollOutsideOf(firstPositionPx, lastPositionPx) }

        val padding = PaddingValues(horizontal = EdgePadding, vertical = TileGrowRoom)
        val cell: @Composable (Int) -> Unit = { index ->
            val key = shown[index]
            val app = installed[key]
            val requester = focusRequesters.getOrPut(key) { FocusRequester() }
            val moving = key == movingKey
            val live = liveTiles[key]
            val actionIndex = actionKeys.indexOf(key)
            val longClick = {
                menuScroll = currentScroll()
                menuFor = key
            }
            val cellModifier = Modifier
                .onFocusChanged {
                    if (it.hasFocus) selectedKey = key else if (selectedKey == key) selectedKey = null
                }
                .focusRequester(requester)
                .then(if (key == firstFocus) Modifier.onGloballyPositioned {
                    if (runCatching { requester.requestFocus() }.getOrDefault(false)) {
                        firstFocus = null
                        pendingFocus = null
                    }
                } else Modifier)
                .focusProperties {
                    if (!mixed || index / VisibleTiles == shown.lastIndex / VisibleTiles) down = FocusRequester.Cancel
                    if (index == 0 || mixed && index % VisibleTiles == 0) left = FocusRequester.Cancel
                    if (index == shown.lastIndex || mixed && index % VisibleTiles == VisibleTiles - 1) right = FocusRequester.Cancel
                    if (index < VisibleTiles && overviewEntry != null) {
                        // The heating button, if there is one, is above the left half of the row, and the energy card above the next tile
                        up = when {
                            energyOpens && index == VisibleTiles / 2 -> overviewFocus.energy
                            board?.heating != null && index < VisibleTiles / 2 -> overviewFocus.button
                            else -> overviewEntry
                        }
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (moving) return@onPreviewKeyEvent onMoveKey(event)
                    if (!mixed || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    // When the next row is not composed, TV focus search can pick the opposite
                    // end of the row. Scroll it into view and explicitly select the same column.
                    val target = when (event.key) {
                        Key.DirectionUp -> index - VisibleTiles
                        Key.DirectionDown -> (index + VisibleTiles).coerceAtMost(shown.lastIndex)
                        else -> return@onPreviewKeyEvent false
                    }
                    if (target < 0 || grid.layoutInfo.visibleItemsInfo.any { it.index == target }) {
                        return@onPreviewKeyEvent false
                    }
                    val first = if (target < index) target / VisibleTiles * VisibleTiles else index / VisibleTiles * VisibleTiles
                    pendingFocus = FocusRequest(shown[target], ScrollPosition(first, 0))
                    true
                }
            Box(Modifier.size(tileWidth, tileHeight)) {
                if (app != null) {
                    AppTile(app, moving, key in hiddenKeys, { context.launch(app) }, longClick, cellModifier)
                } else if (key == ChannelsKey) {
                    Card(
                        onClick = onChannels,
                        onLongClick = longClick,
                        modifier = cellModifier.fillMaxSize().artworkFocus(null, Color(0xfff1f3f4), 4.dp, enabled = !moving),
                        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
                        border = CardDefaults.border(focusedBorder = Border.None),
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            Image(painterResource(R.drawable.channels_banner), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            Text("Channels", Modifier.padding(bottom = 14.dp), color = Color(0xff264460), fontSize = 16.sp, lineHeight = 18.sp)
                        }
                    }
                } else if (board != null) {
                    if (live != null) {
                        LiveTile(live, cellModifier.fillMaxSize(), longClick)
                    } else {
                        val card = board.actions
                        val i = actionIndex
                        ActionButton(connection, card.ids[i], card.labels[i], false, cellModifier.fillMaxSize(),
                            card.taps[i], "${card.key}:$i", tile = true, onLongClick = longClick,
                            icon = card.icons[i], artwork = card.images[i], live = card.live[i])
                    }
                }
                if (moving) {
                    if (app == null) Box(Modifier.fillMaxSize().zIndex(1f).border(4.dp, MoveHighlight, RoundedCornerShape(8.dp)))
                    MoveArrow("‹", Alignment.CenterStart)
                    MoveArrow("›", Alignment.CenterEnd)
                }
                if (menuFor == key) {
                    ContextMenu(
                        title = if (key == ChannelsKey) "Channels" else app?.label ?: live?.title ?: board?.actions?.labels?.get(actionIndex),
                        actions = menuActions(key),
                        onDismiss = {
                            menuFor = null
                            pendingFocus = FocusRequest(key, menuScroll)
                        },
                    )
                }
            }
        }
        if (mixed) {
            CompositionLocalProvider(LocalBringIntoViewSpec provides MinimalScroll) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(VisibleTiles), state = grid,
                    modifier = Modifier.padding(vertical = TileGrowRoom)
                        .height(tileHeight * 2 + TileSpacing).focusRequester(overviewFocus.tiles).focusRestorer(),
                    contentPadding = PaddingValues(horizontal = EdgePadding),
                    horizontalArrangement = Arrangement.spacedBy(TileSpacing),
                    verticalArrangement = Arrangement.spacedBy(TileSpacing),
                ) { items(shown.size, key = { shown[it] }) { cell(it) } }
            }
        } else CompositionLocalProvider(LocalBringIntoViewSpec provides scrollSpec) {
            LazyRow(
                state = listState, modifier = Modifier.focusRestorer(), contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(TileSpacing),
            ) { items(shown.size, key = { shown[it] }) { cell(it) } }
        }
    }
}

/** "Show hidden apps (3)" or "Don't show hidden apps": shared by tile menus and settings. */
fun showHiddenAction(showHidden: Boolean, hiddenCount: Int, onClick: () -> Unit) = MenuAction(
    label = when {
        showHidden -> "Don't show hidden apps"
        hiddenCount > 0 -> "Show hidden apps ($hiddenCount)"
        else -> "Show hidden apps"
    },
    onClick = onClick,
)

@Composable
private fun AppTile(
    app: InstalledApp,
    moving: Boolean,
    hidden: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val image by produceState(initialValue = cachedTileImage(app), app.key) {
        if (value == null) value = withContext(Dispatchers.IO) { loadTileImage(context, app) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
            border = if (moving) {
                CardDefaults.border(focusedBorder = Border(BorderStroke(4.dp, MoveHighlight)))
            } else {
                CardDefaults.border(focusedBorder = Border.None)
            },
            modifier = Modifier.fillMaxSize().artworkFocus(
                image?.takeIf { it.isBanner && !hidden }?.bitmap, MaterialTheme.colorScheme.surfaceVariant, 4.dp, enabled = !moving,
            ),
        ) {
            val content = Modifier.fillMaxSize().alpha(if (hidden) 0.35f else 1f)
            val tile = image
            when {
                tile == null -> Box(content.background(MaterialTheme.colorScheme.surfaceVariant))
                tile.isBanner -> Image(
                    bitmap = tile.bitmap,
                    contentDescription = app.label,
                    contentScale = ContentScale.Crop,
                    modifier = content,
                )
                // Phone apps have no banner: show their icon on a neutral tile
                else -> Box(modifier = content.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                    Image(bitmap = tile.bitmap, contentDescription = app.label, modifier = Modifier.size(56.dp))
                }
            }
        }
        if (hidden) HiddenBadge()
    }
}

@Composable
private fun BoxScope.HiddenBadge() {
    Text(
        "Hidden",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .align(Alignment.TopStart)
            .zIndex(1f) // the focused Card raises itself; stay above it
            .padding(6.dp)
            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Arrow on the tile's edge showing it can be moved left or right. */
@Composable
private fun BoxScope.MoveArrow(symbol: String, alignment: Alignment) {
    Box(
        modifier = Modifier
            .align(alignment)
            .zIndex(1f) // the focused Card raises itself; stay above it
            .padding(horizontal = 6.dp)
            .size(36.dp)
            .background(MoveHighlight, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = MaterialTheme.typography.titleLarge, color = Color.White)
    }
}
