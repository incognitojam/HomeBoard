// Modified for HomeBoard One: show the dashboard above the apps, open live channels from links and return to a tile.
package com.evofactory.homeboard

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val prefs by lazy { LauncherPrefs(this) }
    internal var loadForecasts: suspend () -> List<ForecastData> = { GlobeWeather.load() }
    internal var channels by mutableStateOf<Channels?>(null)
        private set

    private fun switchLook(enabled: Boolean) {
        prefs.channels = enabled
        channels?.release()
        channels = if (enabled) Channels(this, prefs) { switchLook(false) }.also { it.resume() } else null
        updateDashboardVisibility()
    }

    private var installed by mutableStateOf<List<InstalledApp>?>(null)
    private var order by mutableStateOf(emptyList<String>())
    private var hidden by mutableStateOf(emptyList<String>())
    private var showHidden by mutableStateOf(false)
    private var pingOpen by mutableStateOf(false)
    private var networkStatusOpen by mutableStateOf(false)
    private var camerasOpen by mutableStateOf(false)
    private var cameras by mutableStateOf(emptyList<Camera>())
    private var cameraGridLive by mutableStateOf(true)
    private var clipsShown by mutableStateOf(FrigateKind.entries.toList())
    private var clipPadding by mutableStateOf(FrigateCapture(FrigateCapture.CLIP_DEFAULT_S.toDouble(), FrigateCapture.CLIP_DEFAULT_S.toDouble()))
    private var blackBackground by mutableStateOf(false)
    private var cameraGridMaxHardware by mutableIntStateOf(MAX_HARDWARE_DEFAULT)
    private var minimizeVideoStreams by mutableStateOf(false)
    private var haDialogOpen by mutableStateOf(false)
    private var haServer by mutableStateOf(HaServer(""))
    // The device name chosen for Home Assistant's notifications; empty for the default
    private var haDeviceNameChosen by mutableStateOf("")
    // Everything on the dashboard in its order, and the actions also in the top bar
    private var haEntities by mutableStateOf(emptyList<String>())
    private var haTopBar by mutableStateOf(emptyList<String>())
    // The Home Assistant dashboard to show instead, if any
    private var haDisplay by mutableStateOf(HaDisplay())
    // The view the dashboard showed last (its DashboardView.key), to come back to it; null for the lead view. Not saved.
    private var haViewShown by mutableStateOf<String?>(null)
    private var frigate by mutableStateOf(FrigateServer())
    private var frigateOpen by mutableStateOf(false)
    // The changed certificate whose dialog was closed: it doesn't open again for that one
    private var dismissedCertificate by mutableStateOf<String?>(null)
    private var launcherSettingsOpen by mutableStateOf(false)
    private var stuckPlayersOpen by mutableStateOf(false)
    private var replaceHome by mutableStateOf(false)
    private var catchHomeKey by mutableStateOf(false)
    private var reopenAfterHome by mutableStateOf(false)
    private var topBarSelected = false
    private var goToFirstTile by mutableIntStateOf(0)
    private var exportOpen by mutableStateOf(false)
    private var importOpen by mutableStateOf(false)
    // Home override's crash guard: the launcher counts as started once it has stayed up a moment
    private val confirmStarted = Runnable {
        running = true
        if (prefs.overrideLaunches != 0) prefs.overrideLaunches = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HaAlertReads.load(this)
        HaPushInbox.load(this)
        // Last time's list: the tiles and the selection are there from the first frame
        installed = prefs.installedApps.ifEmpty { null }
        order = prefs.order
        hidden = prefs.hidden
        cameras = prefs.cameras
        cameraGridLive = prefs.cameraGridLive
        clipsShown = prefs.clipsShown
        clipPadding = prefs.clipPadding
        blackBackground = prefs.blackBackground
        cameraGridMaxHardware = prefs.cameraGridMaxHardware
        DebugOverlay.shown = prefs.showDebugInfo
        minimizeVideoStreams = prefs.minimizeVideoStreams
        haServer = HaServer(prefs.haUrl, prefs.haToken, prefs.haRefreshToken)
        haDeviceNameChosen = prefs.haDeviceName
        haEntities = prefs.haEntities
        haTopBar = prefs.haTopBar
        haDisplay = prefs.haDisplay
        frigate = prefs.frigate
        // Not when Android restores the launcher with the intent that first started it
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            LivePlayback.openFrom(intent)
        }
        if (prefs.channels) channels = Channels(this, prefs) { switchLook(false) }
        setContent {
            val haConnection = rememberHaConnection(haServer, haEntities, haDisplay.dashboards, haDeviceNameChosen)
            var overview by remember { mutableStateOf(haConnection.overview(haDisplay)) }
            var channelSlots by remember { mutableStateOf(prefs.channelSlots) }
            val combined = overview != null
            MaterialTheme(colorScheme = if (combined) OverviewColors else AppColorScheme) {
                // HomeBoard settings › Background
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    colors = if (blackBackground) SurfaceDefaults.colors(containerColor = Color.Black) else SurfaceDefaults.colors(),
                ) {
                    val all = installed
                    val visible = remember(all, order, hidden) { all?.let { arrange(it, order, hidden) } }
                    channels?.let { look ->
                        val dashboard = haConnection.dashboard(haDisplay.dashboard)
                        val conditions = dashboard?.conditionIds?.associateWith { haConnection.entities[it]?.state }
                        val board = remember(dashboard, haDisplay, conditions) { haConnection.overview(haDisplay) }
                        val weather = remember(board, dashboard, haEntities, haServer.isSet) {
                            if (haServer.isSet) board?.weather
                                ?: dashboard?.entityIds?.firstOrNull(::isHaWeather)
                                ?: haEntities.firstOrNull(::isHaWeather) else null
                        }
                        look.Content(visible, haConnection, weather, board, haServer.isSet)
                        return@Surface
                    }
                    val hiddenApps = remember(all, hidden) {
                        all?.let { apps -> hidden.mapNotNull { key -> apps.find { it.key == key } } }
                    }
                    val overviewEntry = remember { FocusRequester() }
                    val overviewFocus = remember { OverviewFocus() }
                    val networkFocus = remember { FocusRequester() }
                    val cogFocus = remember { FocusRequester() }
                    var firstTileSelected by remember { mutableStateOf(false) }
                    fun backStep() {
                        if (firstTileSelected || visible.isNullOrEmpty()) runCatching { cogFocus.requestFocus() }
                        else goToFirstTile++
                    }
                    BackHandler { backStep() }
                    SideEffect { HomePress.onHomeTab = true }
                    val homePressesAtStart = remember { HomePress.count }
                    LaunchedEffect(HomePress.count) {
                        if (HomePress.count == homePressesAtStart) return@LaunchedEffect
                        if (HomePress.stepsLikeBack) {
                            backStep()
                            return@LaunchedEffect
                        }
                        withFrameNanos { }
                        goToFirstTile++
                        HomePress.scrollBack()
                    }
                    // The top bar's, in their order on the dashboard, which has them all
                    val actions = remember(haEntities, haTopBar) { haEntities.filter { it in haTopBar }.take(MAX_HA_ACTIONS) }
                    val frigateFeed = rememberFrigateFeed(frigate, onCertificateAccepted = { saveFrigate(frigate.copy(certPin = it)) })
                    var settingsPresses by remember { mutableIntStateOf(0) }
                    fun onRemoteButton(event: KeyEvent): Boolean {
                        if (isSettingsButton(event)) {
                            if (event.type == KeyEventType.KeyDown) {
                                runCatching { cogFocus.requestFocus() }
                                settingsPresses++
                            }
                            return true
                        }
                        return false
                    }
                    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp).onPreviewKeyEvent(::onRemoteButton)) {
                        HomeTopBar(
                            showFreeMemory = DebugOverlay.shown,
                            modifier = Modifier
                                .onFocusChanged { topBarSelected = it.hasFocus }
                                .fillMaxWidth()
                                .padding(start = EdgePadding, top = TopPadding, end = EdgePadding),
                            actions = {
                                // These get what the action buttons leave
                                StuckPlayersWarning(
                                    onClick = { stuckPlayersOpen = true },
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                HomeHelperWarning(
                                    replaceHome,
                                    onClick = { launcherSettingsOpen = true },
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (haServer.isSet) HaActionButtons(haConnection, actions)
                                NetworkButton(Modifier.focusRequester(networkFocus))
                            },
                        ) {
                            SettingsButton(
                                showHidden = showHidden,
                                hiddenCount = hiddenApps?.size ?: 0,
                                onShowHiddenChange = { showHidden = it },
                                onOpenCameras = { camerasOpen = true }.takeIf { cameras.isNotEmpty() },
                                onOpenHomeAssistant = { haDialogOpen = true },
                                onOpenFrigate = { frigateOpen = true }.takeIf { frigate.isSet },
                                onOpenLauncherSettings = { launcherSettingsOpen = true },
                                onOpenNetworkDiagnostics = { networkStatusOpen = true },
                                showDebugInfo = DebugOverlay.shown,
                                onShowDebugInfoChange = {
                                    DebugOverlay.shown = it
                                    prefs.showDebugInfo = it
                                },
                                modifier = Modifier.focusRequester(cogFocus),
                            )
                        }
                        HaAssistantTab(
                            connection = haConnection,
                            homeAssistantSet = haServer.isSet,
                            entityIds = haEntities,
                            dashboard = haDisplay.dashboard,
                            tabFocus = networkFocus,
                            settingsPresses = settingsPresses,
                            onSetUp = { haDialogOpen = true },
                            sectionColumns = haDisplay.sectionColumns,
                            leadView = haDisplay.leadView,
                            shownView = haViewShown,
                            onShowView = { haViewShown = it },
                            overviewEntry = overviewEntry,
                            overviewFocus = overviewFocus,
                            onOverviewChange = { overview = it },
                            gridShown = combined,
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(top = EdgePadding),
                        )
                        if (!combined) Spacer(Modifier.height(EdgePadding - TileGrowRoom))
                        AppRowSpace {
                            if (visible != null && hiddenApps != null) AppRow(
                                onChannels = { switchLook(true) },
                                apps = visible,
                                hiddenApps = hiddenApps,
                                showHidden = showHidden,
                                onShowHiddenChange = { showHidden = it },
                                onHide = { app ->
                                    // Hidden apps leave the row order and queue up at the end
                                    saveOrder(visible.map { it.key } - app.key)
                                    saveHidden(hidden + app.key)
                                },
                                onUnhide = { app ->
                                    // Back at the end of the visible apps
                                    saveOrder(visible.map { it.key } + app.key)
                                    saveHidden(hidden - app.key)
                                },
                                onReorder = { keys ->
                                    saveOrder(keys.filterNot { it.startsWith("channel:") })
                                    channelSlots = channelSlots + keys.withIndex().filter { it.value.startsWith("channel:") }
                                        .associate { it.value to it.index }
                                    prefs.channelSlots = channelSlots
                                },
                                board = overview,
                                connection = haConnection,
                                channelSlots = channelSlots,
                                overviewEntry = overviewEntry.takeIf { combined },
                                overviewFocus = overviewFocus,
                                goToFirstTile = goToFirstTile,
                                onFirstTileSelected = { firstTileSelected = it },
                            ) else AppRowPlaceholder()
                        }
                        Spacer(Modifier.height(EdgePadding - TileGrowRoom))
                    }
                    if (camerasOpen) {
                        CamerasDialog(
                            cameras = cameras,
                            onChange = ::saveCameras,
                            playSubstreams = cameraGridLive,
                            onPlaySubstreamsChange = {
                                cameraGridLive = it
                                prefs.cameraGridLive = it
                            },
                            maxHardware = cameraGridMaxHardware,
                            onMaxHardwareChange = {
                                cameraGridMaxHardware = it
                                prefs.cameraGridMaxHardware = it
                            },
                            minimizeStreams = minimizeVideoStreams,
                            onMinimizeStreamsChange = {
                                minimizeVideoStreams = it
                                prefs.minimizeVideoStreams = it
                            },
                            frigate = frigate,
                            onSetUpFrigate = {
                                camerasOpen = false
                                frigateOpen = true
                            },
                            onDismiss = { camerasOpen = false },
                        )
                    }
                    if (haDialogOpen) {
                        HomeAssistantDialog(
                            initialServer = haServer,
                            initialUsername = remember { prefs.haUsername },
                            initialEntities = haEntities,
                            initialTopBar = haTopBar,
                            initialDisplay = haDisplay,
                            initialDeviceName = haDeviceNameChosen,
                            pushTarget = haConnection.pushTarget,
                            pushError = haConnection.pushError,
                            pushServer = haServer.url,
                            loginRejected = haConnection.status == HaStatus.TokenRejected,
                            onSave = { server, username, entities, topBar, display, deviceName ->
                                // A replaced username-and-password login is ended in Home Assistant
                                if (haServer.refreshToken != server.refreshToken) revokeHaLogin(haServer)
                                haServer = server
                                prefs.haUrl = server.url
                                prefs.haToken = server.token
                                prefs.haRefreshToken = server.refreshToken
                                prefs.haUsername = username
                                saveHaChoice(entities, topBar)
                                // A new dashboard or first view: the dashboard opens on that view again
                                if (display.dashboard != haDisplay.dashboard || display.leadView != haDisplay.leadView) haViewShown = null
                                haDisplay = display
                                prefs.haDisplay = display
                                haDeviceNameChosen = deviceName
                                prefs.haDeviceName = deviceName
                                HaPopupService.sync(this@MainActivity)
                            },
                            onLogOut = ::logOutOfHa,
                            onDiscardLogin = ::revokeHaLogin,
                            onDismiss = { haDialogOpen = false },
                        )
                    }
                    val changedCertificate = frigateFeed?.changedCertificate
                    if (changedCertificate != null && changedCertificate != dismissedCertificate && !frigateOpen) {
                        FrigateCertificateDialog(
                            server = frigate,
                            offered = changedCertificate,
                            onAccept = { saveFrigate(frigate.copy(certPin = changedCertificate)) },
                            onLogIn = { frigateOpen = true },
                            onDismiss = { dismissedCertificate = changedCertificate },
                        )
                    }
                    if (frigateOpen) {
                        FrigateDialog(
                            initial = frigate,
                            feed = frigateFeed,
                            onSave = ::saveFrigate,
                            clipsShown = clipsShown,
                            onClipsShownChange = {
                                clipsShown = it
                                prefs.clipsShown = it
                            },
                            clipPadding = clipPadding,
                            onClipPaddingChange = {
                                clipPadding = it
                                prefs.clipPadding = it
                            },
                            onDismiss = { frigateOpen = false },
                        )
                    }
                    if (launcherSettingsOpen) {
                        LauncherSettingsDialog(
                            catchHomeKey = catchHomeKey,
                            reopenAfterHome = reopenAfterHome,
                            autoTurnedOff = remember { prefs.replaceHomeAutoOff },
                            onCatchHomeKeyChange = { on ->
                                prefs.catchHomeKey = on
                                homeOverrideChanged()
                            },
                            onReopenAfterHomeChange = { on ->
                                prefs.reopenAfterHome = on
                                homeOverrideChanged()
                            },
                            onExport = { exportOpen = true },
                            onImport = { importOpen = true },
                            blackBackground = blackBackground,
                            onBlackBackgroundChange = {
                                blackBackground = it
                                prefs.blackBackground = it
                            },
                            onDismiss = { launcherSettingsOpen = false },
                        )
                    }
                    if (stuckPlayersOpen) {
                        StuckPlayersDialog(onDismiss = { stuckPlayersOpen = false })
                    }
                    if (exportOpen) {
                        ExportDialog(
                            file = SettingsFile(
                                cameras = cameras,
                                login = haServer.takeIf { it.isSet },
                                username = remember { prefs.haUsername },
                                sensors = haEntities.filterNot(::isHaAction).map { NamedEntity(it, haConnection.entities[it]?.name ?: it) },
                                actions = haEntities.filter(::isHaAction).map { NamedEntity(it, haConnection.entities[it]?.name ?: it) },
                                order = haEntities,
                                topBar = haTopBar,
                                frigate = frigate.takeIf { it.isSet },
                                appTiles = visible.orEmpty().map { NamedEntity(it.key, it.label) },
                            ),
                            onDismiss = { exportOpen = false },
                        )
                    }
                    if (importOpen) {
                        ImportDialog(onImport = ::applyImport, onDismiss = { importOpen = false })
                    }
                    if (networkStatusOpen) {
                        NetworkStatusDialog(
                            frigate = frigateFeed,
                            homeAssistant = haConnection.takeIf { haServer.isSet },
                            onOpenPing = { pingOpen = true },
                            onDismiss = { networkStatusOpen = false },
                        )
                    }
                    if (pingOpen) {
                        PingDialog(
                            initialHost = remember { prefs.pingHost },
                            onHostEntered = { prefs.pingHost = it },
                            onDismiss = { pingOpen = false },
                        )
                    }
                }
                // Last, to cover any dialog left open
                LivePlayback.session?.let { session ->
                    key(session) {
                        val look = channels
                        if (look == null) LivePlayer(session, LivePlayback::close)
                        else LivePlayer(session, { look.closePlayer() }, { look.closePlayer(resumeAudio = false) })
                    }
                }
            }
        }
    }

    /** Ends the login; the address, username and chosen entities stay for logging in again */
    private fun logOutOfHa() {
        revokeHaLogin(haServer)
        haServer = HaServer(haServer.url)
        prefs.haToken = ""
        prefs.haRefreshToken = ""
        HaPopupService.sync(this)
    }

    private fun revokeHaLogin(server: HaServer) {
        lifecycleScope.launch { haRevoke(server) }
    }

    /** Adds what's in the file. A camera whose name is already taken gets "(imported)" after its name. */
    private fun applyImport(file: SettingsFile) {
        // The same camera, sharing any address whatever its login, takes the file's name, its four
        // addresses and which of them play, as the iPad does. Each camera here matches one in the
        // file; any more copies in the file aren't added.
        fun keys(camera: Camera) = camera.addresses.mapNotNull(::rtspKey).toSet()
        val sameCamera = { a: Camera, b: Camera -> keys(a).any(keys(b)::contains) }
        val renamed = mutableMapOf<String, Camera>()
        val new = mutableListOf<Camera>()
        file.cameras.forEach { camera ->
            val same = cameras.filter { sameCamera(it, camera) }
            val free = same.firstOrNull { it.id !in renamed }
            when {
                free != null -> renamed[free.id] = camera
                same.isEmpty() && new.none { sameCamera(it, camera) } -> new += camera
            }
        }
        val names = cameras.filter { it.id !in renamed }.map { it.name }.toMutableSet()
        fun uniqueName(wanted: String): String {
            var name = wanted
            while (name in names) name += " (imported)"
            names += name
            return name
        }
        val merged = cameras.map { camera ->
            renamed[camera.id]?.let {
                camera.copy(
                    name = uniqueName(it.name),
                    relayUrl = it.relayUrl, directUrl = it.directUrl, subRelayUrl = it.subRelayUrl, subDirectUrl = it.subDirectUrl,
                    useRelay = it.useRelay, subUseRelay = it.subUseRelay,
                )
            } ?: camera
        } +
            new.map { it.copy(id = UUID.randomUUID().toString(), name = uniqueName(it.name)) }
        if (merged != cameras) saveCameras(merged)
        file.login?.let { server ->
            // A replaced username-and-password login is ended in Home Assistant
            if (haServer.refreshToken != server.refreshToken) revokeHaLogin(haServer)
            haServer = server
            prefs.haUrl = server.url
            prefs.haToken = server.token
            prefs.haRefreshToken = server.refreshToken
            prefs.haUsername = file.username
            HaPopupService.sync(this)
        }
        // Files from earlier versions: the sensors, then the actions, the first ones in the top bar
        val fileActions = file.actions.map { it.id }
        val imported = file.order ?: (file.sensors.map { it.id } + fileActions)
        val entities = (haEntities + imported).distinct()
        saveHaChoice(entities, (haTopBar + (file.topBar ?: fileActions.take(MAX_HA_ACTIONS))).distinct().filter { it in entities }.take(MAX_HA_ACTIONS))
        file.frigate?.let(::saveFrigate)
        // The row becomes the apps in the file that are on this TV; the others can be unhidden later
        val apps = installed.orEmpty().map { it.key }
        val shown = file.appTiles.map { it.id }.filter { it in apps }
        if (shown.isNotEmpty()) {
            saveOrder(shown)
            saveHidden((hidden + apps).distinct() - shown.toSet())
        }
        Toast.makeText(this, "Settings imported", Toast.LENGTH_SHORT).show()
    }

    private fun saveHaChoice(entities: List<String>, topBar: List<String>) {
        haEntities = entities
        haTopBar = topBar
        prefs.saveHaChoice(entities, topBar)
    }

    private fun saveFrigate(value: FrigateServer) {
        frigate = value
        prefs.frigate = value
    }

    private fun saveCameras(value: List<Camera>) {
        cameras = value
        prefs.cameras = value
        pruneCameraSnapshots(this, value.flatMap { it.addresses })
    }

    private fun saveOrder(value: List<String>) {
        order = value
        prefs.order = value
    }

    private fun saveHidden(value: List<String>) {
        hidden = value
        prefs.hidden = value
    }

    private fun homeOverrideChanged() {
        prefs.replaceHomeAutoOff = false
        updateReplaceHome()
    }

    private fun updateReplaceHome() {
        replaceHome = prefs.replaceHome
        catchHomeKey = prefs.catchHomeKey
        reopenAfterHome = prefs.reopenAfterHome
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME) || intent.action == RETURN_TO_CHANNELS) {
            channels?.home(fromMenu = intent.action == RETURN_TO_CHANNELS) ?: LivePlayback.close()
        } else {
            LivePlayback.openFrom(intent)?.let { channels?.playing(it) }
        }
    }

    internal fun updateDashboardVisibility() {
        dashboardVisible.value = inFront && channels == null && LivePlayback.session == null
    }

    override fun onResume() {
        super.onResume()
        channels?.resume()
        inFront = true
        updateDashboardVisibility()
        HaPopupService.sync(this)
        // The home override may have switched itself off meanwhile
        updateReplaceHome()
        window.decorView.postDelayed(confirmStarted, 2_000)
        // Refresh in the background (apps may have been installed or removed meanwhile);
        // the current row stays on screen until the new list is ready
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) { loadInstalledApps(this@MainActivity) }
            if (apps != installed) prefs.installedApps = apps
            installed = apps
        }
    }

    override fun onPause() {
        channels?.pause()
        super.onPause()
        inFront = false
        dashboardVisible.value = false
        leftFrontAt = SystemClock.elapsedRealtime()
        // Come back to the tiles, not to Settings
        if (topBarSelected) goToFirstTile++
        window.decorView.removeCallbacks(confirmStarted)
    }

    override fun onDestroy() {
        channels?.release()
        super.onDestroy()
        running = false
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        channels?.uncover()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        channels?.onWindowFocusChanged(hasFocus)
    }

    // The remote's Exit shows the screensaver at once; buttons not known here are logged, to find what a remote sends
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (channels?.dispatchKeyEvent(event) == true) return true
        val code = event.keyCode
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0 && code !in KnownKeys) {
            AppLog.i("Keys", "Button ${android.view.KeyEvent.keyCodeToString(code)} (key code $code, scan code ${event.scanCode}) from ${event.device?.name ?: "an unknown device"}")
        }
        if (code in ExitKeys) {
            if (event.action == android.view.KeyEvent.ACTION_UP && !event.isCanceled) {
                AppLog.i("Keys", "Exit: showing the screensaver")
                startActivity(android.content.Intent(this, ScreensaverTestActivity::class.java).putExtra(ScreensaverTestActivity.FROM_EXIT, true))
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        // Before the cameras start, which happens just after this: the TV may be on its way to standby
        ScreenState.refresh(this)
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        // Hidden apps are only revealed until you leave the launcher
        showHidden = false
    }

    companion object {
        /** Started properly and still alive; a crash takes the whole process, so this resets */
        @Volatile
        var running = false
            private set

        /** Resumed: the app in front. Its own dialogs and full screen pictures don't change this. */
        @Volatile
        var inFront = false
            private set

        // The fullscreen player covers the dashboard without pausing this activity.
        internal val dashboardVisible = MutableStateFlow(false)

        /** When it last stopped being in front, in [SystemClock.elapsedRealtime] */
        @Volatile
        var leftFrontAt = 0L
            private set
    }
}

// The remote's Exit button, as remotes send it
private val ExitKeys = setOf(android.view.KeyEvent.KEYCODE_ESCAPE)

// Buttons HomeBoard knows already, not logged
private val KnownKeys = buildSet {
    addAll(
        listOf(
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT,
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_PROG_RED, android.view.KeyEvent.KEYCODE_PROG_GREEN,
            android.view.KeyEvent.KEYCODE_PROG_YELLOW, android.view.KeyEvent.KEYCODE_PROG_BLUE, android.view.KeyEvent.KEYCODE_CHANNEL_UP,
            android.view.KeyEvent.KEYCODE_CHANNEL_DOWN, android.view.KeyEvent.KEYCODE_PERIOD, android.view.KeyEvent.KEYCODE_VOLUME_UP,
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_MUTE, android.view.KeyEvent.KEYCODE_ESCAPE,
        ),
    )
    addAll(android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9)
}
