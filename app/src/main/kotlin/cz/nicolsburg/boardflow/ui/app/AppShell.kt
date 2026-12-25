package cz.nicolsburg.boardflow.ui.app

import cz.nicolsburg.boardflow.ui.common.rememberNotificationPermissionRequest
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import cz.nicolsburg.boardflow.ui.common.playerColorMap
import cz.nicolsburg.boardflow.ui.common.LocalPlayerColors
import cz.nicolsburg.boardflow.ui.common.LocalShowPlayerAvatarsInPlays
import cz.nicolsburg.boardflow.ui.theme.Spacing
import cz.nicolsburg.boardflow.ui.theme.Dimens
import cz.nicolsburg.boardflow.ui.theme.BoardFlowShape
import cz.nicolsburg.boardflow.ui.common.withTabularNumbers
import cz.nicolsburg.boardflow.ui.common.LocalBoardFlowMessenger
import cz.nicolsburg.boardflow.ui.common.BoardFlowSnackbarHost
import cz.nicolsburg.boardflow.ui.common.BoardFlowMessenger
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBar
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Timer
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.nicolsburg.boardflow.AppViewModel
import cz.nicolsburg.boardflow.R
import cz.nicolsburg.boardflow.SyncViewModel
import cz.nicolsburg.boardflow.core.navigation.AppRoutes
import cz.nicolsburg.boardflow.model.LoggedPlay
import cz.nicolsburg.boardflow.model.PlayTimer
import cz.nicolsburg.boardflow.model.PlayerResult
import cz.nicolsburg.boardflow.ui.collection.CollectionScreen
import cz.nicolsburg.boardflow.ui.collection.GameDetailsDialog
import cz.nicolsburg.boardflow.model.GameItem
import cz.nicolsburg.boardflow.model.CollectionStatusUiState
import java.time.LocalDate
import java.util.UUID
import cz.nicolsburg.boardflow.ui.common.BoardFlowCloseGlyph
import cz.nicolsburg.boardflow.ui.common.BoardFlowConfirmationDialog
import cz.nicolsburg.boardflow.ui.common.BoardFlowConfirmationKind
import cz.nicolsburg.boardflow.ui.common.BoardFlowIconButton
import cz.nicolsburg.boardflow.ui.common.BoardFlowIcons
import cz.nicolsburg.boardflow.ui.common.boardFlowFadeIn
import cz.nicolsburg.boardflow.ui.common.boardFlowFadeOut
import cz.nicolsburg.boardflow.ui.history.HistoryScreen
import cz.nicolsburg.boardflow.ui.history.QrPlayImportScreen
import cz.nicolsburg.boardflow.ui.intro.IntroScreen
import cz.nicolsburg.boardflow.ui.review.LogPlayScreen
import cz.nicolsburg.boardflow.ui.scan.ScanScreen
import cz.nicolsburg.boardflow.ui.search.NewPlayScreen
import cz.nicolsburg.boardflow.ui.settings.SettingsScreen
import cz.nicolsburg.boardflow.ui.score.ScoreSheetScreen
import cz.nicolsburg.boardflow.ui.setup.QuickSetupScreen
import cz.nicolsburg.boardflow.data.setupguide.GuideDraftService
import cz.nicolsburg.boardflow.ui.setup.GuideEditorScreen
import cz.nicolsburg.boardflow.ui.setup.GuideEditorViewModel
import cz.nicolsburg.boardflow.ui.setup.QuickSetupViewModel
import cz.nicolsburg.boardflow.data.setupguide.SetupGuideRepository
import cz.nicolsburg.boardflow.ui.sync.SyncScreen

private data class BottomNavTab(
    val route: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

private object AppChromeTokens {
    val HeaderHeight = 56.dp
    val HeaderLogoSize = 28.dp
    val HeaderCloseSize = 48.dp
}

@Composable
fun BoardFlowApp(
    appViewModel: AppViewModel,
    syncViewModel: SyncViewModel,
    setupGuideRepository: SetupGuideRepository,
    guideDraftService: GuideDraftService,
    onRequestSignIn: () -> Unit,
    onRequestSignOut: () -> Unit,
    onRequestCsvPick: () -> Unit
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val account by syncViewModel.account.collectAsState()
    val spreadsheetId by syncViewModel.spreadsheetId.collectAsState()
    val hasBggCredentials by syncViewModel.hasBggCredentials.collectAsState()
    val historyPlays by appViewModel.historyPlays.collectAsState()
    val players by appViewModel.players.collectAsState()
    val logPlayHasUnsavedChanges by appViewModel.logPlayHasUnsavedChanges.collectAsState()
    val activeTimer by appViewModel.activeTimer.collectAsState()
    val personalRatings by appViewModel.personalRatings.collectAsState()
    val collectionStatus by appViewModel.collectionStatus.collectAsState()
    val logPlayPostSaveShowing by appViewModel.logPlayPostSaveShowing.collectAsState()
    val quickScanCorrectionMode by appViewModel.quickScanCorrectionMode.collectAsState()
    val pendingWidgetQuickScan by appViewModel.pendingWidgetQuickScan.collectAsState()
    val pendingWidgetOpenGameId by appViewModel.pendingWidgetOpenGameId.collectAsState()
    val setupGuideAvailability by setupGuideRepository.availability.collectAsState()
    val allSetupGuides by setupGuideRepository.guides.collectAsState()
    var startupSilentSyncRequested by rememberSaveable { mutableStateOf(false) }
    var showDiscardLogPlayConfirm by rememberSaveable { mutableStateOf(false) }
    var showStopTimerConfirm by rememberSaveable { mutableStateOf(false) }
    var showIntro by rememberSaveable { mutableStateOf(!appViewModel.prefs.introSeen) }
    var collectionHeaderFilterVisible by remember { mutableStateOf(false) }
    var collectionHeaderHasActiveFilters by remember { mutableStateOf(false) }
    var collectionHeaderFilterClick by remember { mutableStateOf<(() -> Unit)?>(null) }
    var historyHeaderActionsVisible by remember { mutableStateOf(false) }
    var historyHeaderHasActiveFilters by remember { mutableStateOf(false) }
    var historyHeaderImportQrClick by remember { mutableStateOf<(() -> Unit)?>(null) }
    var historyHeaderFilterClick by remember { mutableStateOf<(() -> Unit)?>(null) }
    var activeTabLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        syncViewModel.refreshCredentialState()
        syncViewModel.loadCachedCollection()
        appViewModel.loadPlayHistory()
        appViewModel.loadCachedBggPlays()
        appViewModel.loadSessionContext()
        appViewModel.loadPlayTimer()
        appViewModel.loadPersonalRatings()
        appViewModel.loadPlayers()
        appViewModel.loadChallenges()
        setupGuideRepository.refreshCatalogIfStale(isOnline = appViewModel.isOnline())
    }

    LaunchedEffect(account?.name, spreadsheetId, hasBggCredentials) {
        if (!startupSilentSyncRequested && account != null && spreadsheetId.isNotBlank() && hasBggCredentials) {
            startupSilentSyncRequested = true
            syncViewModel.refreshCollectionSilentlyOnStartup(forceRefresh = true)
        }
    }

    // Bridge: keep AppViewModel's game list in sync with the rich collection so all
    // screens (including Log Play) use the same cached data.
    val collectionGames by syncViewModel.collectionGames.collectAsState()
    val syncBusy by syncViewModel.busy.collectAsState()

    LaunchedEffect(collectionGames) {
        appViewModel.updateFromCollection(collectionGames)
    }

    // Collection status edits land on the snapshot SyncViewModel owns, so the editor keeps
    // reading synced data instead of going back to BGG.
    LaunchedEffect(Unit) {
        appViewModel.collectionStatusUpdates.collect(syncViewModel::applyCollectionStatusUpdate)
    }


    // Reload play data after any sync completes so historyPlays (and Stats) reflect
    // fresh data. SyncViewModel writes to Room via its own store; AppViewModel's _bggPlays
    // and _playHistory are not notified otherwise. Guard on !syncBusy prevents reads
    // mid-sync and collapses the two triggers (collectionGames change + busy→false) into
    // one effect so there is no duplicate call when both change together at sync completion.
    LaunchedEffect(collectionGames, syncBusy) {
        if (!syncBusy) {
            appViewModel.loadCachedBggPlays()
            appViewModel.loadPlayHistory()
        }
    }

    LaunchedEffect(pendingWidgetOpenGameId) {
        val gameId = pendingWidgetOpenGameId ?: return@LaunchedEffect
        appViewModel.consumeWidgetOpenPlay()
        appViewModel.setPendingHistoryFilter(gameId = gameId)
        navController.navigate(AppRoutes.HISTORY) {
            popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val pendingDeepLink by appViewModel.pendingDeepLink.collectAsState()
    LaunchedEffect(pendingDeepLink) {
        val uri = pendingDeepLink ?: return@LaunchedEffect
        appViewModel.consumeDeepLink()
        // Opens the import screen on top of what is open; a link that matches no screen is ignored.
        runCatching { navController.navigate(uri) }
    }

    LaunchedEffect(pendingWidgetQuickScan) {
        if (pendingWidgetQuickScan) {
            appViewModel.consumeWidgetQuickScan()
            appViewModel.exitQuickScanCorrectionMode()
            appViewModel.clearLogPlayFlow()
            val game = appViewModel.selectedGame
            navController.navigate(AppRoutes.scan(game?.id ?: 0, game?.name ?: "")) {
                popUpTo(AppRoutes.NEW_PLAY) { inclusive = false }
            }
        }
    }

    // Tracks how far the current screen has scrolled so the header can show a divider.
    // Accumulated from NestedScrollConnection deltas; resets on route change.
    var contentScrolled by remember { mutableFloatStateOf(0f) }
    val showHeaderDivider by remember { derivedStateOf { contentScrolled > 0f } }

    LaunchedEffect(currentRoute) {
        contentScrolled = 0f
        activeTabLabel = null
        if (currentRoute != AppRoutes.COLLECTION) {
            collectionHeaderFilterVisible = false
            collectionHeaderHasActiveFilters = false
            collectionHeaderFilterClick = null
        }
        if (currentRoute != AppRoutes.HISTORY) {
            historyHeaderActionsVisible = false
            historyHeaderHasActiveFilters = false
            historyHeaderImportQrClick = null
            historyHeaderFilterClick = null
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // consumed.y is negative when scrolling down, positive when scrolling up
                contentScrolled = (contentScrolled - consumed.y).coerceAtLeast(0f)
                return Offset.Zero
            }
        }
    }

    // Case 6: user presses back from NewPlayScreen without selecting a game while correction mode is active.
    // Intercept the back gesture to clear the orphaned flag; the user stays on NewPlayScreen.
    BackHandler(enabled = currentRoute == AppRoutes.NEW_PLAY && quickScanCorrectionMode) {
        appViewModel.exitQuickScanCorrectionMode()
    }

    val tabs = listOf(
        BottomNavTab(AppRoutes.NEW_PLAY, "Log Play", Icons.AutoMirrored.Filled.NoteAdd),
        BottomNavTab(AppRoutes.HISTORY, "Journal", BoardFlowIcons.History),
        BottomNavTab(AppRoutes.COLLECTION, "Collection", BoardFlowIcons.Collection),
        BottomNavTab(AppRoutes.SETTINGS, "Settings", BoardFlowIcons.Settings)
    )

    val isScan = currentRoute?.startsWith("scan/") == true
    val isReview = currentRoute == AppRoutes.LOG_PLAY
    val isQuickSetup = currentRoute == AppRoutes.QUICK_SETUP
    val isScoreSheet = currentRoute == AppRoutes.SCORE_SHEET
    val isGuideEditor = currentRoute == AppRoutes.GUIDE_EDITOR
    // The editor confirms unsaved changes itself; the top bar's back arrow just asks it to.
    var guideEditorBackRequests by remember { mutableIntStateOf(0) }
    val isQrImport = currentRoute == AppRoutes.QR_IMPORT

    // The top bar names the destination; the tab row below it shows the sub-location.
    val headerTitle = when {
        currentRoute == AppRoutes.NEW_PLAY -> "Log Play"
        currentRoute == AppRoutes.HISTORY -> "Journal"
        isQrImport -> "Import play"
        currentRoute == AppRoutes.COLLECTION -> "Collection"
        currentRoute == AppRoutes.SETTINGS -> "Settings"
        isQuickSetup -> "Quick setup"
        isScoreSheet -> "Score sheet"
        isGuideEditor -> "Edit guide"
        isScan -> "Scan scores"
        isReview -> "Log play"
        else -> ""
    }

    // Logs a placeholder play on Jan 1 of your oldest play year, so an owned game counts as played.
    fun markGameAsPlayed(gameId: Int, gameName: String) {
        val oldestYear = historyPlays
            .mapNotNull { it.date.substringBefore("-").toIntOrNull() }
            .minOrNull()
        val date = if (oldestYear != null) "$oldestYear-01-01" else LocalDate.now().toString()
        val bggUsername = appViewModel.prefs.bggUsername.trim()
        val selfName = if (bggUsername.isNotBlank()) {
            players.firstOrNull { it.bggUsername.trim().equals(bggUsername, ignoreCase = true) }
                ?.displayName ?: bggUsername
        } else null
        val playPlayers = if (selfName != null) listOf(PlayerResult(name = selfName, score = "", isWinner = false)) else emptyList()
        appViewModel.saveImportedPlay(
            LoggedPlay(
                id = UUID.randomUUID().toString(),
                gameId = gameId,
                gameName = gameName,
                date = date,
                players = playPlayers,
                durationMinutes = 0,
                location = "",
                postedToBgg = false,
            )
        )
    }

    // Opens Log Play for the game being timed; the form prefills the elapsed time.
    fun logTimedPlay() {
        val timer = appViewModel.activeTimer.value ?: return
        appViewModel.setupLogPlayById(timer.gameId ?: 0, timer.gameName, null)
        appViewModel.setExtractedPlayManual()
        navController.navigate(AppRoutes.LOG_PLAY) { launchSingleTop = true }
    }

    fun leaveLogPlay() {
        appViewModel.clearLogPlayFlow()
        if (!navController.popBackStack(AppRoutes.NEW_PLAY, inclusive = false)) {
            navController.navigate(AppRoutes.NEW_PLAY) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    fun requestLeaveLogPlay() {
        val hasData = logPlayHasUnsavedChanges
            || appViewModel.editablePlayers.value.isNotEmpty()
            || appViewModel.extractedPlay.value != null
        if (hasData) {
            showDiscardLogPlayConfirm = true
        } else {
            leaveLogPlay()
        }
    }

    // The scanner is opened either from the play form (go back to it, keeping what was typed)
    // or straight from the search field (nothing to go back to but the game list).
    fun scanOpenedFromForm() = navController.previousBackStackEntry?.destination?.route == AppRoutes.LOG_PLAY

    fun leaveScan() {
        if (navController.currentDestination?.route?.startsWith("scan/") != true) return
        if (scanOpenedFromForm()) {
            // Back to the form as it was; a scan still being read must not change it afterwards.
            appViewModel.cancelScan()
            navController.popBackStack()
            return
        }
        appViewModel.clearLogPlayFlow()
        if (!navController.popBackStack(AppRoutes.NEW_PLAY, inclusive = false)) {
            navController.navigate(AppRoutes.NEW_PLAY) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    val headerBack: (() -> Unit)? = when {
        isReview && !logPlayPostSaveShowing -> ({
            requestLeaveLogPlay()
        })
        isScan -> ({ leaveScan() })
        isQuickSetup -> ({ navController.popBackStack() })
        isScoreSheet -> ({ navController.popBackStack() })
        isGuideEditor -> ({ guideEditorBackRequests++ })
        isQrImport -> ({
            appViewModel.clearPendingImportedPlay()
            navController.popBackStack()
        })
        else -> null
    }

    val headerAction: (@Composable () -> Unit)? =
        if (currentRoute == AppRoutes.COLLECTION && collectionHeaderFilterVisible && collectionHeaderFilterClick != null) {
            {
                CollectionHeaderFilterAction(
                    hasActiveFilters = collectionHeaderHasActiveFilters,
                    onClick = collectionHeaderFilterClick ?: {}
                )
            }
        } else if (
            currentRoute == AppRoutes.HISTORY &&
            historyHeaderActionsVisible &&
            (historyHeaderImportQrClick != null || historyHeaderFilterClick != null)
        ) {
            {
                HistoryHeaderActions(
                    hasActiveFilters = historyHeaderHasActiveFilters,
                    onImportQrClick = historyHeaderImportQrClick,
                    onFilterClick = historyHeaderFilterClick
                )
            }
        } else {
            null
        }

    val snackbarHostState = remember { SnackbarHostState() }
    val messenger = remember(snackbarHostState, scope) {
        object : BoardFlowMessenger {
            override fun show(message: String, actionLabel: String?, onAction: (() -> Unit)?) {
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = snackbarHostState.showSnackbar(
                        message = message,
                        actionLabel = actionLabel,
                        duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
                }
            }
        }
    }

    // A game tapped outside the Journal and the Collection (the Quick Setup header) opens its
    // detail dialog over the screen it was tapped on, so back returns there.
    // A game outside the collection opens too, built from BGG (SyncViewModel.loadGameItem).
    var overlayGame by remember { mutableStateOf<GameItem?>(null) }
    fun gameNameFor(gameId: Int): String =
        historyPlays.firstOrNull { it.gameId == gameId }?.gameName ?: appViewModel.knownGameName(gameId) ?: "Game"
    fun openGameOverlay(gameId: Int) {
        if (gameId <= 0) return
        syncViewModel.loadGameItem(gameId, gameNameFor(gameId)) { overlayGame = it }
    }

    // A guide that only exists in the remote catalog and was not downloaded yet cannot open
    // offline; say so instead of opening an empty screen. Everything bundled or downloaded opens.
    fun openQuickSetup(gameId: Int) {
        val availability = setupGuideAvailability[gameId]
        if (availability != null && !availability.offlineReady && !appViewModel.isOnline()) {
            messenger.show("This guide is available when you're online")
            return
        }
        navController.navigate(AppRoutes.quickSetup(gameId)) { launchSingleTop = true }
    }

    // Notification taps: "guide is ready" opens its Quick Setup, a sync result opens Sync.
    val pendingOpenQuickSetup by appViewModel.pendingOpenQuickSetup.collectAsState()
    LaunchedEffect(pendingOpenQuickSetup) {
        val gameId = pendingOpenQuickSetup ?: return@LaunchedEffect
        appViewModel.consumeOpenQuickSetup()
        navController.navigate(AppRoutes.quickSetup(gameId)) { launchSingleTop = true }
    }
    val pendingOpenSync by appViewModel.pendingOpenSync.collectAsState()
    LaunchedEffect(pendingOpenSync) {
        if (!pendingOpenSync) return@LaunchedEffect
        appViewModel.consumeOpenSync()
        navController.navigate(AppRoutes.SETTINGS) {
            popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    // A sync reports back by notification when it ends while the user is in another app.
    val requestNotifications = rememberNotificationPermissionRequest()
    LaunchedEffect(syncBusy) { if (syncBusy) requestNotifications() }

    val playerColors = remember(players) { playerColorMap(players) }
    val showPlayerAvatarsInPlays by appViewModel.showPlayerAvatarsInPlays.collectAsState()
    CompositionLocalProvider(
        LocalBoardFlowMessenger provides messenger,
        LocalPlayerColors provides playerColors,
        LocalShowPlayerAvatarsInPlays provides showPlayerAvatarsInPlays
    ) {
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        snackbarHost = { BoardFlowSnackbarHost(snackbarHostState) },
        topBar = {
            AppHeader(
                title = headerTitle,
                onNavigateBack = headerBack,
                showDivider = showHeaderDivider,
                actionContent = headerAction,
                activeTimer = activeTimer,
                onTimerClick = ::logTimedPlay,
                onTimerLongClick = { showStopTimerConfirm = true },
            )
        },
        bottomBar = {
            if (!isScan && !isReview && !isQuickSetup && !isScoreSheet && !isGuideEditor && !isQrImport) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.background,
                    tonalElevation = 0.dp
                ) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = {
                                if (currentRoute != tab.route) {
                                    navController.navigate(tab.route) {
                                        popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        if (showDiscardLogPlayConfirm) {
            BoardFlowConfirmationDialog(
                title = "Discard this play?",
                message = "What you entered for this play will be lost.",
                confirmLabel = "Discard",
                dismissLabel = "Keep editing",
                kind = BoardFlowConfirmationKind.DESTRUCTIVE,
                onConfirm = {
                    showDiscardLogPlayConfirm = false
                    leaveLogPlay()
                },
                onDismiss = { showDiscardLogPlayConfirm = false }
            )
        }

        if (showStopTimerConfirm) {
            BoardFlowConfirmationDialog(
                title = "Stop timer?",
                message = "This will stop tracking time for ${activeTimer?.gameName?.ifBlank { "this game" } ?: "this game"}.",
                confirmLabel = "Stop",
                dismissLabel = "Keep running",
                kind = BoardFlowConfirmationKind.DESTRUCTIVE,
                onConfirm = {
                    showStopTimerConfirm = false
                    appViewModel.stopPlayTimer()
                },
                onDismiss = { showStopTimerConfirm = false }
            )
        }

        NavHost(
            navController = navController,
            startDestination = AppRoutes.NEW_PLAY,
            modifier = Modifier
                .padding(innerPadding)
                .nestedScroll(nestedScrollConnection),
            enterTransition = NavTransitions.enter,
            exitTransition = NavTransitions.exit,
            popEnterTransition = NavTransitions.popEnter,
            popExitTransition = NavTransitions.popExit
        ) {
            composable(AppRoutes.NEW_PLAY) {
                NewPlayScreen(
                    viewModel = appViewModel,
                    onGameSelected = { game ->
                        if (appViewModel.quickScanCorrectionMode.value) {
                            appViewModel.applyDetectedGameCorrection(game)
                            navController.navigate(AppRoutes.LOG_PLAY)
                        } else {
                            // Picking a game opens the form; scanning is a button on it.
                            appViewModel.setExtractedPlayManual()
                            navController.navigate(AppRoutes.LOG_PLAY)
                        }
                    },
                    onPlayAgain = {
                        navController.navigate(AppRoutes.LOG_PLAY)
                    },
                    onScanQuick = {
                        // Starting a fresh scan exits any in-progress correction flow and drops the scan
                        // it kept, or the scanner would forward straight to the form with the old result.
                        appViewModel.exitQuickScanCorrectionMode()
                        appViewModel.prepareScanFromLogPlay()
                        val game = appViewModel.selectedGame
                        navController.navigate(AppRoutes.scan(game?.id ?: 0, game?.name ?: ""))
                    },
                    setupGuideAvailability = setupGuideAvailability,
                    allSetupGuides = allSetupGuides,
                    onOpenQuickSetup = ::openQuickSetup,
                    onActiveTabChange = { activeTabLabel = it },
                    onLogTimedPlay = ::logTimedPlay
                )
            }

            composable(AppRoutes.HISTORY) {
                HistoryScreen(
                    viewModel = appViewModel,
                    loadGame = { id, name, onReady -> syncViewModel.loadGameItem(id, name, onReady = onReady) },
                    onActiveTabChange = { activeTabLabel = it },
                    onHeaderActionsStateChange = { visible, hasActiveFilters, onImportQrClick, onFilterClick ->
                        historyHeaderActionsVisible = visible
                        historyHeaderHasActiveFilters = hasActiveFilters
                        historyHeaderImportQrClick = onImportQrClick
                        historyHeaderFilterClick = onFilterClick
                    },
                    onPlayAgain = { play ->
                        appViewModel.setupPlayAgainFromPlay(play)
                        navController.navigate(AppRoutes.LOG_PLAY)
                    },
                    onPlayAgainSession = { session ->
                        appViewModel.setupPlayAgainFromSession(session.plays)
                        navController.navigate(AppRoutes.LOG_PLAY)
                    },
                    onImportQr = {
                        navController.navigate(AppRoutes.QR_IMPORT)
                    },
                    setupGuideAvailability = setupGuideAvailability,
                    onOpenQuickSetup = ::openQuickSetup,
                    onMarkAsPlayed = ::markGameAsPlayed
                )
            }

            composable(AppRoutes.COLLECTION) {
                CollectionScreen(
                    syncViewModel = syncViewModel,
                    historyPlays = historyPlays,
                    players = players,
                    personalRatings = personalRatings,
                    onLogPlay = { gameId, gameName, thumbnailUrl ->
                        appViewModel.setupLogPlayById(gameId, gameName, thumbnailUrl)
                        appViewModel.setExtractedPlayManual()
                        navController.navigate(AppRoutes.LOG_PLAY)
                    },
                    onViewHistory = { gameId ->
                        appViewModel.setPendingHistoryFilter(gameId = gameId)
                        scope.launch {
                            navController.navigate(AppRoutes.HISTORY) {
                                popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    onViewHistoryPlayer = { gameId, playerName ->
                        appViewModel.setPendingHistoryFilter(gameId = gameId, playerFilter = playerName)
                        scope.launch {
                            navController.navigate(AppRoutes.HISTORY) {
                                popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    setupGuideAvailability = setupGuideAvailability,
                    onOpenQuickSetup = ::openQuickSetup,
                    onViewPlayers = { playerName ->
                        appViewModel.setPendingHistoryFilter(playerFilter = playerName, showPlayersTab = true)
                        scope.launch {
                            navController.navigate(AppRoutes.HISTORY) {
                                popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    onHeaderFilterStateChange = { visible, hasActiveFilters, onClick ->
                        collectionHeaderFilterVisible = visible
                        collectionHeaderHasActiveFilters = hasActiveFilters
                        collectionHeaderFilterClick = onClick
                    },
                    onActiveTabChange = { activeTabLabel = it },
                    onRateGame = { gameId, objectId, rating ->
                        appViewModel.rateGame(gameId, objectId, rating)
                    },
                    onClearRating = { objectId ->
                        appViewModel.clearGameRating(objectId)
                    },
                    collectionStatus = collectionStatus,
                    onLoadCollectionStatus = { gameId ->
                        appViewModel.loadCollectionStatus(gameId)
                    },
                    onSaveCollectionStatus = { gameId, status ->
                        val wasInCollection = collectionStatus.takeIf { it.gameId == gameId }?.inCollection != false
                        appViewModel.saveCollectionStatus(gameId, status)
                        messenger.show(if (wasInCollection) "Collection status saved" else "Added to your BGG collection")
                    },
                    onRemoveFromCollection = { gameId ->
                        appViewModel.removeFromCollection(gameId)
                        messenger.show("Removed from your BGG collection")
                    },
                    onClearCollectionStatus = { appViewModel.clearCollectionStatus() },
                    onMarkAsPlayed = ::markGameAsPlayed,
                )
            }

            composable(AppRoutes.SETTINGS) {
                SettingsScreen(
                    viewModel = appViewModel,
                    syncViewModel = syncViewModel,
                    onSignIn = onRequestSignIn,
                    onSignOut = onRequestSignOut,
                    onActiveTabChange = { activeTabLabel = it },
                    setupGuides = setupGuideRepository,
                    syncContent = {
                        SyncScreen(
                            syncViewModel = syncViewModel,
                            onPickCsv = onRequestCsvPick,
                            onSpreadsheetChanged = syncViewModel::setSpreadsheetId,
                            onSignIn = onRequestSignIn,
                            onSignOut = onRequestSignOut,
                            bggUsername = appViewModel.prefs.bggUsername,
                            bggPassword = appViewModel.prefs.bggPassword,
                            onSaveBggCredentials = { username, password ->
                                appViewModel.prefs.bggUsername = username
                                appViewModel.prefs.bggPassword = password
                                syncViewModel.refreshCredentialState()
                            }
                        )
                    }
                )
            }

            composable(
                route = AppRoutes.SCAN,
                arguments = listOf(
                    navArgument("gameId") { type = NavType.IntType },
                    navArgument("gameName") { type = NavType.StringType }
                )
            ) { backStack ->
                val gameName = java.net.URLDecoder.decode(
                    backStack.arguments?.getString("gameName") ?: "",
                    "UTF-8"
                )
                // System back leaves like the top bar arrow does, so the scan is cancelled too.
                BackHandler { leaveScan() }
                ScanScreen(
                    viewModel = appViewModel,
                    gameName = gameName,
                    onScoresExtracted = {
                        // ScanScreen can report twice for one result; act only while it is on top.
                        if (navController.currentDestination?.route?.startsWith("scan/") == true) {
                            if (scanOpenedFromForm()) navController.popBackStack()
                            else navController.navigate(AppRoutes.LOG_PLAY)
                        }
                    },
                    onDiscard = { leaveScan() }
                )
            }

            composable(AppRoutes.LOG_PLAY) {
                LogPlayScreen(
                    viewModel = appViewModel,
                    onPosted = {
                        appViewModel.clearLogPlayFlow()
                        // Leave the scan/log screens first, then switch tabs exactly like the
                        // bottom bar does. Navigating straight from here left the Log Play tab
                        // restoring Journal on its next tap.
                        navController.popBackStack(AppRoutes.NEW_PLAY, inclusive = false)
                        navController.navigate(AppRoutes.HISTORY) {
                            popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onChangeGame = { navController.popBackStack(AppRoutes.NEW_PLAY, inclusive = false) },
                    onNavigateBack = { requestLeaveLogPlay() },
                    onDiscard = { requestLeaveLogPlay() },
                    onChooseGame = {
                        appViewModel.enterQuickScanCorrectionMode()
                        navController.popBackStack(AppRoutes.NEW_PLAY, inclusive = false)
                    },
                    onScan = {
                        appViewModel.prepareScanFromLogPlay()
                        val game = appViewModel.selectedGame
                        navController.navigate(AppRoutes.scan(game?.id ?: 0, game?.name ?: ""))
                    },
                    onPickRecommendation = { game ->
                        appViewModel.setExtractedPlayManual()
                        navController.navigate(AppRoutes.LOG_PLAY) {
                            popUpTo(AppRoutes.LOG_PLAY) { inclusive = true }
                        }
                    },
                    onEditPlay = { play ->
                        appViewModel.setPendingEditPlay(play.id)
                        appViewModel.clearLogPlayFlow()
                        navController.navigate(AppRoutes.HISTORY) {
                            popUpTo(AppRoutes.NEW_PLAY) { inclusive = false }
                        }
                    },
                    onOpenScoreSheet = {
                        if (appViewModel.openScoreSheet()) {
                            navController.navigate(AppRoutes.SCORE_SHEET) { launchSingleTop = true }
                        }
                    }
                )
            }

            composable(AppRoutes.SCORE_SHEET) {
                val draft by appViewModel.scoreSheetDraft.collectAsState()
                val current = draft
                // Collected, not a plain scoreSheetById lookup, so marking the sheet reviewed (or
                // deleting it) recomposes this screen instead of leaving the old banner showing.
                val userScoreSheets by appViewModel.userScoreSheets.collectAsState()
                val catalogScoreSheets by appViewModel.catalogScoreSheets.collectAsState()
                val sheet = current?.let { d ->
                    userScoreSheets.firstOrNull { it.id == d.sheetId }
                        ?: catalogScoreSheets.firstOrNull { it.id == d.sheetId }
                        ?: appViewModel.scoreSheetById(d.sheetId)
                }
                if (current == null || sheet == null) {
                    // The play form was left (and its sheet with it); nothing to show.
                    LaunchedEffect(Unit) { navController.popBackStack() }
                } else {
                    ScoreSheetScreen(
                        sheet = sheet,
                        draft = current,
                        gameName = appViewModel.selectedGame?.name ?: sheet.gameName,
                        thumbnailUrl = appViewModel.selectedGame?.thumbnailUrl,
                        onDraftChange = appViewModel::updateScoreSheetDraft,
                        onApply = {
                            appViewModel.applyScoreSheet()
                            navController.popBackStack()
                        },
                        onClear = appViewModel::clearScoreSheetValues,
                        onMarkReviewed = { appViewModel.markScoreSheetReviewed(sheet.id) },
                        // Deleting clears the sheet's values, and the empty draft above leaves this screen.
                        onDelete = { appViewModel.deleteScoreSheet(sheet.id) }
                    )
                }
            }

            composable(
                route = AppRoutes.QUICK_SETUP,
                arguments = listOf(
                    navArgument(QuickSetupViewModel.ARG_GAME_ID) { type = NavType.IntType }
                )
            ) {
                val quickSetupViewModel: QuickSetupViewModel = viewModel(
                    factory = QuickSetupViewModel.factory(setupGuideRepository, appViewModel::isOnline, guideDraftService)
                )
                val setupCollection by appViewModel.collection.collectAsState()
                QuickSetupScreen(
                    viewModel = quickSetupViewModel,
                    thumbnailFor = { id -> setupCollection.firstOrNull { it.id == id }?.thumbnailUrl },
                    gameNameFor = { id -> setupCollection.firstOrNull { it.id == id }?.name ?: appViewModel.knownGameName(id) },
                    onStartGame = { gameId, gameName ->
                        appViewModel.startPlayTimer(gameId, gameName)
                        navController.navigate(AppRoutes.NEW_PLAY) {
                            popUpTo(AppRoutes.NEW_PLAY) { inclusive = false }
                            launchSingleTop = true
                        }
                    },
                    onEditGuide = { gameId ->
                        navController.navigate(AppRoutes.guideEditor(gameId)) { launchSingleTop = true }
                    },
                    onOpenGame = ::openGameOverlay,
                    onClose = { navController.popBackStack() }
                )
            }

            composable(
                route = AppRoutes.GUIDE_EDITOR,
                arguments = listOf(
                    navArgument(GuideEditorViewModel.ARG_GAME_ID) { type = NavType.IntType }
                )
            ) {
                val editorViewModel: GuideEditorViewModel = viewModel(
                    factory = GuideEditorViewModel.factory(setupGuideRepository, appViewModel::isOnline)
                )
                GuideEditorScreen(
                    viewModel = editorViewModel,
                    backRequests = guideEditorBackRequests,
                    onClose = { navController.popBackStack() }
                )
            }

            composable(AppRoutes.QR_IMPORT) {
                QrPlayImportScreen(
                    viewModel = appViewModel,
                    onDone = {
                        navController.popBackStack(AppRoutes.HISTORY, inclusive = false)
                    },
                    onCancel = {
                        appViewModel.clearPendingImportedPlay()
                        navController.popBackStack()
                    }
                )
            }

            composable(
                route = AppRoutes.PLAY_IMPORT,
                arguments = listOf(
                    navArgument("data") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = ""
                    }
                ),
                deepLinks = listOf(
                    navDeepLink {
                        uriPattern = "https://krul.cloud/boardflow/play-import?data={data}"
                    },
                    navDeepLink {
                        uriPattern = "boardflow://play-import?data={data}"
                    }
                )
            ) { backStack ->
                val rawData = backStack.arguments?.getString("data").orEmpty()
                val rawUrl = "boardflow://play-import?data=$rawData"
                QrPlayImportScreen(
                    viewModel = appViewModel,
                    initialRawData = rawUrl,
                    onDone = {
                        if (!navController.popBackStack(AppRoutes.HISTORY, inclusive = false)) {
                            navController.navigate(AppRoutes.HISTORY) {
                                popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    onCancel = {
                        appViewModel.clearPendingImportedPlay()
                        if (!navController.popBackStack()) {
                            navController.navigate(AppRoutes.HISTORY) {
                                popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                )
            }

            composable(
                route = AppRoutes.SESSION_IMPORT,
                arguments = listOf(
                    navArgument("data") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = ""
                    }
                ),
                deepLinks = listOf(
                    navDeepLink {
                        uriPattern = "boardflow://session-import?data={data}"
                    }
                )
            ) { backStack ->
                val rawData = backStack.arguments?.getString("data").orEmpty()
                val rawUrl = "boardflow://session-import?data=$rawData"
                QrPlayImportScreen(
                    viewModel = appViewModel,
                    initialRawData = rawUrl,
                    onDone = {
                        if (!navController.popBackStack(AppRoutes.HISTORY, inclusive = false)) {
                            navController.navigate(AppRoutes.HISTORY) {
                                popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    onCancel = {
                        appViewModel.clearPendingImportedSession()
                        if (!navController.popBackStack()) {
                            navController.navigate(AppRoutes.HISTORY) {
                                popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                )
            }
        }
    }

    overlayGame?.let { opened ->
        val gameId = opened.objectId.toIntOrNull() ?: 0
        // The collection's copy once a status edit adds the game, so the dialog follows it.
        val game = collectionGames.firstOrNull { it.objectId == opened.objectId } ?: opened
        run {
            fun closeAnd(action: () -> Unit) {
                overlayGame = null
                appViewModel.clearCollectionStatus()
                action()
            }
            fun showHistory(filter: () -> Unit) = closeAnd {
                filter()
                navController.navigate(AppRoutes.HISTORY) {
                    popUpTo(AppRoutes.NEW_PLAY) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
            GameDetailsDialog(
                game = game,
                onDismiss = { closeAnd {} },
                historyPlays = historyPlays,
                players = players,
                personalRating = personalRatings[game.objectId],
                onRateGame = { rating -> appViewModel.rateGame(gameId, game.objectId, rating) },
                onClearRating = { appViewModel.clearGameRating(game.objectId) },
                collectionStatus = collectionStatus.takeIf { it.gameId == gameId } ?: CollectionStatusUiState(),
                onLoadCollectionStatus = { appViewModel.loadCollectionStatus(gameId) },
                onSaveCollectionStatus = { status ->
                    appViewModel.saveCollectionStatus(gameId, status)
                    val wasInCollection = collectionStatus.takeIf { it.gameId == gameId }?.inCollection != false
                    messenger.show(if (wasInCollection) "Collection status saved" else "Added to your BGG collection")
                },
                onRemoveFromCollection = {
                    appViewModel.removeFromCollection(gameId)
                    messenger.show("Removed from your BGG collection")
                },
                onLogPlay = {
                    closeAnd {
                        appViewModel.setupLogPlayById(gameId, game.name, game.thumbnailUrl)
                        appViewModel.setExtractedPlayManual()
                        navController.navigate(AppRoutes.LOG_PLAY)
                    }
                },
                quickSetup = setupGuideAvailability[gameId],
                onOpenQuickSetup = { closeAnd { openQuickSetup(gameId) } },
                onViewHistory = { id -> showHistory { appViewModel.setPendingHistoryFilter(gameId = id) } },
                onViewHistoryPlayer = { id, playerName ->
                    showHistory { appViewModel.setPendingHistoryFilter(gameId = id, playerFilter = playerName) }
                },
                onViewPlayers = { playerName ->
                    showHistory { appViewModel.setPendingHistoryFilter(playerFilter = playerName, showPlayersTab = true) }
                }
            )
        }
    }

    AnimatedVisibility(
        visible = showIntro,
        enter = boardFlowFadeIn(),
        exit = boardFlowFadeOut()
    ) {
        IntroScreen(onDismiss = {
            appViewModel.prefs.introSeen = true
            showIntro = false
        })
    }
    } // end Box
    } // end messenger provider
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppHeader(
    title: String,
    onNavigateBack: (() -> Unit)? = null,
    showDivider: Boolean = false,
    actionContent: (@Composable () -> Unit)? = null,
    activeTimer: PlayTimer? = null,
    onTimerClick: () -> Unit = {},
    onTimerLongClick: () -> Unit = {},
) {
    var timerSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(activeTimer?.startedAt) {
        if (activeTimer == null) return@LaunchedEffect
        while (true) {
            timerSeconds = ((System.currentTimeMillis() - activeTimer.startedAt) / 1000L).toInt().coerceAtLeast(0)
            delay(1000)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = AppChromeTokens.HeaderHeight)
                .padding(
                    start = if (onNavigateBack != null) Spacing.xs else Spacing.lg,
                    end = Spacing.sm
                )
        ) {
            if (onNavigateBack != null) {
                BoardFlowIconButton(onClick = onNavigateBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(Dimens.IconLarge)
                    )
                }
            } else {
                Icon(
                    painter = painterResource(R.drawable.app_logo),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(AppChromeTokens.HeaderLogoSize)
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (activeTimer != null) {
                val h = timerSeconds / 3600
                val m = (timerSeconds % 3600) / 60
                val s = timerSeconds % 60
                val label = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
                // 48dp tall hit area around a smaller pill.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .heightIn(min = Dimens.MinTouchTarget)
                        .clip(BoardFlowShape.Pill)
                        .combinedClickable(
                            onClick = onTimerClick,
                            onLongClick = onTimerLongClick,
                        )
                ) {
                    Surface(
                        shape = BoardFlowShape.Pill,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                            modifier = Modifier.padding(horizontal = Spacing.md, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Timer,
                                contentDescription = "Open timed game",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(Dimens.IconSmall),
                            )
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge.withTabularNumbers(),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            actionContent?.invoke()
        }

        AnimatedVisibility(
            visible = showDivider,
            enter = boardFlowFadeIn(),
            exit = boardFlowFadeOut(),
        ) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = Dimens.Hairline,
            )
        }
    }
}

@Composable
private fun CollectionHeaderFilterAction(
    hasActiveFilters: Boolean,
    onClick: () -> Unit
) {
    Box {
        BoardFlowIconButton(
            onClick = onClick,
            modifier = Modifier.size(AppChromeTokens.HeaderCloseSize)
        ) {
            Icon(
                BoardFlowIcons.Filter,
                contentDescription = "Sort & filter",
                modifier = Modifier.size(20.dp),
                tint = if (hasActiveFilters) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        if (hasActiveFilters) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
                    .size(7.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
    }
}

@Composable
private fun HistoryHeaderActions(
    hasActiveFilters: Boolean,
    onImportQrClick: (() -> Unit)?,
    onFilterClick: (() -> Unit)?
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (onImportQrClick != null) {
            BoardFlowIconButton(
                onClick = onImportQrClick,
                modifier = Modifier.size(AppChromeTokens.HeaderCloseSize)
            ) {
                Icon(
                    Icons.Default.QrCodeScanner,
                    contentDescription = "Import QR",
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (onFilterClick != null) {
            CollectionHeaderFilterAction(
                hasActiveFilters = hasActiveFilters,
                onClick = onFilterClick
            )
        }
    }
}
