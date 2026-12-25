package cz.nicolsburg.boardflow.ui.settings

import cz.nicolsburg.boardflow.ui.common.BoardFlowSwitch
import cz.nicolsburg.boardflow.ui.common.BoardFlowTabContent
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.CloudOff
import cz.nicolsburg.boardflow.data.setupguide.GuideImportResult
import cz.nicolsburg.boardflow.data.setupguide.SetupGuideCounts
import cz.nicolsburg.boardflow.data.setupguide.SetupGuideRepository
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.ContentCopy
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.delay
import androidx.compose.material.icons.filled.Key
import cz.nicolsburg.boardflow.ui.common.LocalBoardFlowMessenger
import cz.nicolsburg.boardflow.ui.common.BoardFlowSectionTitle
import cz.nicolsburg.boardflow.ui.common.BoardFlowSettingValue
import cz.nicolsburg.boardflow.ui.common.BoardFlowSettingRow
import cz.nicolsburg.boardflow.ui.theme.BoardFlowShape
import androidx.compose.material3.IconButtonDefaults
import cz.nicolsburg.boardflow.ui.common.BoardFlowIconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.RowScope
import cz.nicolsburg.boardflow.ui.common.BoardFlowFormDivider
import cz.nicolsburg.boardflow.ui.common.BoardFlowFormGroup
import cz.nicolsburg.boardflow.ui.common.BoardFlowIcons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Casino
import cz.nicolsburg.boardflow.ui.common.BoardFlowSecondaryButton
import cz.nicolsburg.boardflow.ui.common.BoardFlowDestructiveButton
import cz.nicolsburg.boardflow.ui.theme.Spacing
import cz.nicolsburg.boardflow.ui.theme.Dimens
import cz.nicolsburg.boardflow.ui.common.BoardFlowTextField
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.focusable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import cz.nicolsburg.boardflow.ui.common.AnimatedDialog
import cz.nicolsburg.boardflow.ui.common.BoardFlowAnimatedVisibility
import cz.nicolsburg.boardflow.AppViewModel
import cz.nicolsburg.boardflow.data.GeminiModels
import cz.nicolsburg.boardflow.SyncViewModel
import cz.nicolsburg.boardflow.ui.common.BoardFlowButton
import cz.nicolsburg.boardflow.ui.common.BoardFlowConfirmationDialog
import cz.nicolsburg.boardflow.ui.common.BoardFlowConfirmationKind
import cz.nicolsburg.boardflow.ui.common.BoardFlowInlineAction
import cz.nicolsburg.boardflow.ui.common.BoardFlowPickerField
import cz.nicolsburg.boardflow.ui.common.BoardFlowPickerSheet
import cz.nicolsburg.boardflow.ui.common.ScreenTabRow
import cz.nicolsburg.boardflow.ui.common.SectionCard
import cz.nicolsburg.boardflow.ui.common.SectionHeader
import cz.nicolsburg.boardflow.ui.common.clickableRow
import cz.nicolsburg.boardflow.ui.common.swipeToNavigateTabs
import kotlinx.coroutines.flow.collect
import cz.nicolsburg.boardflow.ui.sync.SpreadsheetConnectDialog
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.SuggestionChip
import cz.nicolsburg.boardflow.BuildConfig
import cz.nicolsburg.boardflow.model.GameRecognitionHint
import cz.nicolsburg.boardflow.model.SleeveManufacturer
import cz.nicolsburg.boardflow.model.StatsPlayScope
import java.time.LocalDate

private enum class SettingsSection(val title: String) {
    SYNC("Sync"),
    PREFERENCES("Preferences"),
    SCAN("Scan"),
    DATA("Data")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: AppViewModel,
    syncViewModel: SyncViewModel,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onActiveTabChange: (String?) -> Unit = {},
    // Sync lives here as the first tab; the shell passes the Sync screen in.
    syncContent: @Composable () -> Unit = {},
    // Quick Guides: counts, refresh, import and clearing downloaded copies (Preferences tab).
    setupGuides: SetupGuideRepository? = null
) {
    val prefs = viewModel.prefs
    val context = LocalContext.current
    val messenger = LocalBoardFlowMessenger.current

    var username by remember { mutableStateOf(prefs.bggUsername) }
    var password by remember { mutableStateOf(prefs.bggPassword) }
    var apiKey by remember { mutableStateOf(prefs.geminiApiKey) }
    var extraKeys by remember { mutableStateOf(prefs.getGeminiExtraApiKeys()) }
    var modelEndpoint by remember { mutableStateOf(prefs.geminiModelEndpoint) }
    var showPwd by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var manufacturerExpanded by remember { mutableStateOf(false) }
    var statsScopeExpanded by remember { mutableStateOf(false) }
    var selectedSection by rememberSaveable { mutableStateOf(SettingsSection.SYNC) }

    val currentManufacturer by viewModel.sleevePreferredManufacturer.collectAsState()
    val currentStatsPlayScope by viewModel.statsPlayScope.collectAsState()
    val recommendationsEnabled by viewModel.recommendationsEnabled.collectAsState()
    val chronicleEnabled by viewModel.chronicleEnabled.collectAsState()
    val showPlayerAvatarsInPlays by viewModel.showPlayerAvatarsInPlays.collectAsState()
    val expansionPlaysInWinStats by viewModel.expansionPlaysInWinStats.collectAsState()
    val googleAccount by syncViewModel.account.collectAsState()
    val spreadsheetId by syncViewModel.spreadsheetId.collectAsState()
    val spreadsheetTitle by syncViewModel.spreadsheetTitle.collectAsState()
    val cachedCollection by syncViewModel.collectionGames.collectAsState()

    var showSheetModal by remember { mutableStateOf(false) }
    var showBasePlayFixes by remember { mutableStateOf(false) }
    var showImportConfirm by remember { mutableStateOf<String?>(null) }
    var includeSensitiveBackup by remember { mutableStateOf(false) }
    var modelListLoading by remember { mutableStateOf(false) }
    var availableModels by remember {
        mutableStateOf(GeminiModels.candidates(GeminiModels.AUTO, prefs.getAvailableModels()).takeIf { prefs.getAvailableModels().isNotEmpty() })
    }
    var showGoogleSignOutConfirm by remember { mutableStateOf(false) }
    var showSetupGuide by remember { mutableStateOf(false) }
    var showClearCollectionConfirm by remember { mutableStateOf(false) }
    var templateCount by remember { mutableStateOf(viewModel.getGameRecognitionHints().size) }
    var showClearTemplatesConfirm by remember { mutableStateOf(false) }
    var showTemplatesDialog by remember { mutableStateOf(false) }
    var playerHintCount by remember { mutableStateOf(viewModel.getPlayerRecognitionHintCount()) }
    var showClearPlayerHintsConfirm by remember { mutableStateOf(false) }
    val customMoods by viewModel.customMoods.collectAsState()
    var showCustomMoodsDialog by remember { mutableStateOf(false) }
    val hasCollection = cachedCollection.isNotEmpty()
    val guideScope = androidx.compose.runtime.rememberCoroutineScope()
    var guideCounts by remember { mutableStateOf<SetupGuideCounts?>(null) }
    var guidesBusy by remember { mutableStateOf(false) }
    var showClearGuidesConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(setupGuides) { guideCounts = setupGuides?.counts() }
    var scoreSheetCount by remember { mutableStateOf(viewModel.scoreSheetCounts()) }
    var scoreSheetsBusy by remember { mutableStateOf(false) }
    val guideImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val repo = setupGuides ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val json = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
        if (json == null) {
            messenger.show("Could not read that file")
            return@rememberLauncherForActivityResult
        }
        guideScope.launch {
            when (val result = repo.importUserGuide(json)) {
                is GuideImportResult.Imported -> messenger.show(
                    if (result.replacedYours) "Replaced your ${result.gameName} guide"
                    else "${result.gameName} guide added"
                )
                is GuideImportResult.Invalid -> messenger.show("Not imported: ${result.reason}")
            }
            guideCounts = repo.counts()
        }
    }

    // One list state per tab: during the tab slide both tabs are on screen.
    val listStates = SettingsSection.entries.associateWith { rememberLazyListState() }
    val listState = listStates.getValue(selectedSection)
    var controlsVisible by remember { mutableStateOf(true) }
    val collectionSize = cachedCollection.size

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            // Reading the database and writing the file can take a while: not on the main thread.
            guideScope.launch {
                try {
                    val json = viewModel.exportData(includeSensitiveBackup)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        (context.contentResolver.openOutputStream(uri) ?: throw Exception("Could not open the file"))
                            .use { it.write(json.toByteArray()) }
                    }
                    messenger.show("Data exported successfully")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    messenger.show("Export failed: ${e.message}")
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val json = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: throw Exception("Could not read file!")
                showImportConfirm = json
            } catch (e: Exception) {
                messenger.show("Import failed: ${e.message}")
            }
        }
    }

    if (showClearGuidesConfirm && setupGuides != null) {
        BoardFlowConfirmationDialog(
            title = "Clear downloaded guides?",
            message = "Removes guides downloaded after this app version. Built-in guides and your own stay; " +
                "downloaded ones come back the next time the app is online.",
            confirmLabel = "Clear",
            kind = BoardFlowConfirmationKind.DESTRUCTIVE,
            onConfirm = {
                showClearGuidesConfirm = false
                guideScope.launch {
                    setupGuides.clearDownloadedGuides()
                    guideCounts = setupGuides.counts()
                    messenger.show("Downloaded guides cleared")
                }
            },
            onDismiss = { showClearGuidesConfirm = false }
        )
    }

    showImportConfirm?.let { pendingJson ->
        BoardFlowConfirmationDialog(
            title = "Import backup and replace current data?",
            message = "This replaces local players, history, and non-sensitive settings on this device.",
            confirmLabel = "Import",
            dismissLabel = "Cancel",
            kind = BoardFlowConfirmationKind.DESTRUCTIVE,
            onConfirm = {
                viewModel.importData(pendingJson) { error ->
                    if (error != null) {
                        messenger.show("Import failed: $error")
                    } else {
                        username = prefs.bggUsername
                        password = prefs.bggPassword
                        apiKey = prefs.geminiApiKey
                        extraKeys = prefs.getGeminiExtraApiKeys()
                        modelEndpoint = prefs.geminiModelEndpoint
                        syncViewModel.reloadLocalSyncPreferences()
                        syncViewModel.loadCachedCollection()
                        messenger.show("Data imported successfully")
                    }
                }
                showImportConfirm = null
            },
            onDismiss = { showImportConfirm = null }
        )
    }

    if (showGoogleSignOutConfirm) {
        BoardFlowConfirmationDialog(
            title = "Sign out of Google?",
            message = "Google Sheets and Drive sync will be unavailable until you sign in again.",
            confirmLabel = "Sign out",
            dismissLabel = "Cancel",
            kind = BoardFlowConfirmationKind.NEUTRAL,
            onConfirm = {
                showGoogleSignOutConfirm = false
                onSignOut()
            },
            onDismiss = { showGoogleSignOutConfirm = false }
        )
    }

    if (showBasePlayFixes) {
        BasePlayFixesDialog(
            viewModel = viewModel,
            onDismiss = { showBasePlayFixes = false },
            onDone = { count ->
                messenger.show(if (count == 0) "No plays changed" else "Added $count base-game play${if (count == 1) "" else "s"}")
            }
        )
    }

    if (showClearCollectionConfirm) {
        BoardFlowConfirmationDialog(
            title = "Clear collection cache?",
            message = "This removes the cached collection from this device. You can refresh it again later from Sync.",
            confirmLabel = "Clear cache",
            dismissLabel = "Cancel",
            kind = BoardFlowConfirmationKind.DESTRUCTIVE,
            onConfirm = {
                showClearCollectionConfirm = false
                syncViewModel.clearCollectionCache()
            },
            onDismiss = { showClearCollectionConfirm = false }
        )
    }

    if (showClearTemplatesConfirm) {
        BoardFlowConfirmationDialog(
            title = "Clear recognition templates?",
            message = "This removes all saved game scoring layouts used to improve scan recognition. Your plays, roster, and collection are not affected.",
            confirmLabel = "Clear templates",
            dismissLabel = "Cancel",
            kind = BoardFlowConfirmationKind.DESTRUCTIVE,
            onConfirm = {
                showClearTemplatesConfirm = false
                viewModel.clearGameRecognitionHints()
                templateCount = 0
                messenger.show("Recognition templates cleared.")
            },
            onDismiss = { showClearTemplatesConfirm = false }
        )
    }

    if (showClearPlayerHintsConfirm) {
        BoardFlowConfirmationDialog(
            title = "Clear player recognition hints?",
            message = "This removes all saved scan-name-to-player mappings. Future scans will rely on aliases and fuzzy matching until hints are re-learned.",
            confirmLabel = "Clear hints",
            dismissLabel = "Cancel",
            kind = BoardFlowConfirmationKind.DESTRUCTIVE,
            onConfirm = {
                showClearPlayerHintsConfirm = false
                viewModel.clearPlayerRecognitionHints()
                playerHintCount = 0
                messenger.show("Player recognition hints cleared.")
            },
            onDismiss = { showClearPlayerHintsConfirm = false }
        )
    }

    // Sheets opened from rows of a lazy list live out here: inside an item they only exist
    // while that item is composed, so a sheet in an off-screen item opened late.
    if (statsScopeExpanded) {
        BoardFlowPickerSheet(
            title = "Choose stats source",
            options = StatsPlayScope.entries,
            selectedOption = currentStatsPlayScope,
            optionLabel = { it.label },
            onSelect = { scope ->
                viewModel.setStatsPlayScope(scope)
                statsScopeExpanded = false
            },
            onDismiss = { statsScopeExpanded = false }
        )
    }
    if (manufacturerExpanded) {
        BoardFlowPickerSheet(
            title = "Choose sleeve brand",
            options = SleeveManufacturer.entries,
            selectedOption = currentManufacturer,
            optionLabel = { it.label },
            onSelect = { manufacturer ->
                viewModel.setSleevePreferredManufacturer(manufacturer)
                manufacturerExpanded = false
            },
            onDismiss = { manufacturerExpanded = false }
        )
    }
    if (showCustomMoodsDialog) {
        CustomMoodsDialog(
            viewModel = viewModel,
            onDismiss = { showCustomMoodsDialog = false }
        )
    }

    if (showSetupGuide) {
        AnimatedDialog(onDismissRequest = { showSetupGuide = false }) {
            androidx.compose.foundation.lazy.LazyColumn(
                contentPadding = PaddingValues(24.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                item { cz.nicolsburg.boardflow.ui.intro.SetupGuideContent() }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        BoardFlowInlineAction(
                            onClick = { showSetupGuide = false },
                            neutral = true,
                            large = true
                        ) { Text("Close") }
                    }
                }
            }
        }
    }

    if (showSheetModal) {
        SpreadsheetConnectDialog(
            currentSheetName = spreadsheetTitle.ifBlank { null },
            onDismiss = { showSheetModal = false },
            onConnect = { input ->
                val acc = googleAccount ?: return@SpreadsheetConnectDialog
                showSheetModal = false
                syncViewModel.connectExistingSpreadsheet(acc, input)
            },
            onCreateNew = googleAccount?.let { acc -> {
                showSheetModal = false
                syncViewModel.createSpreadsheetFromBgg(acc)
            }}
        )
    }

    LaunchedEffect(listState) {
        var lastIndex = 0
        var lastOffset = 0
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val scrollingDown = index > lastIndex || (index == lastIndex && offset > lastOffset)
                val atTop = index == 0 && offset < 8
                controlsVisible = atTop || !scrollingDown
                lastIndex = index
                lastOffset = offset
            }
    }

    LaunchedEffect(selectedSection) {
        controlsVisible = true
    }

    LaunchedEffect(controlsVisible, selectedSection) {
        onActiveTabChange(if (controlsVisible) null else selectedSection.title)
    }

    DisposableEffect(Unit) {
        onDispose { onActiveTabChange(null) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // On the whole screen, like the other tabbed screens, so Sync (its own screen) swipes too.
                .swipeToNavigateTabs(
                    tabCount = SettingsSection.entries.size,
                    selectedIndex = selectedSection.ordinal,
                    onNavigate = { selectedSection = SettingsSection.entries[it] }
                )
        ) {
            BoardFlowAnimatedVisibility(visible = controlsVisible) {
                ScreenTabRow(
                    tabs = SettingsSection.entries.map { it.title },
                    selectedIndex = selectedSection.ordinal,
                    onTabSelected = { selectedSection = SettingsSection.entries[it] }
                )
            }
            BoardFlowTabContent(
                target = selectedSection,
                order = { it.ordinal },
                modifier = Modifier.fillMaxSize()
            ) { section ->
            if (section == SettingsSection.SYNC) {
                syncContent()
            } else LazyColumn(
                state = listStates.getValue(section),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {

            if (section == SettingsSection.PREFERENCES) {
                // Sections of rows, like Sync: a title, then one group.
                item { BoardFlowSectionTitle(title = "Stats") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.BarChart,
                            title = "Stats source",
                            detail = currentStatsPlayScope.description,
                            onClick = { statsScopeExpanded = true }
                        ) { BoardFlowSettingValue(currentStatsPlayScope.label) }
                    }
                }
                item { BoardFlowSectionTitle(title = "Logging plays") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.Lightbulb,
                            title = "Recommendations",
                            detail = "Suggest what to play next after you log a play",
                            onClick = { viewModel.setRecommendationsEnabled(!recommendationsEnabled) }
                        ) {
                            BoardFlowSwitch(
                                checked = recommendationsEnabled,
                                onCheckedChange = { viewModel.setRecommendationsEnabled(it) }
                            )
                        }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.AutoStories,
                            title = "Chronicles",
                            detail = "A story line for each session, written by AI",
                            onClick = { viewModel.setChronicleEnabled(!chronicleEnabled) }
                        ) {
                            BoardFlowSwitch(
                                checked = chronicleEnabled,
                                onCheckedChange = { viewModel.setChronicleEnabled(it) }
                            )
                        }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.Palette,
                            title = "Player colors in plays",
                            detail = "Show each player's colored initials in the Journal",
                            onClick = { viewModel.setShowPlayerAvatarsInPlays(!showPlayerAvatarsInPlays) }
                        ) {
                            BoardFlowSwitch(
                                checked = showPlayerAvatarsInPlays,
                                onCheckedChange = { viewModel.setShowPlayerAvatarsInPlays(it) }
                            )
                        }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.Extension,
                            title = "Expansion plays in BGG win stats",
                            detail = "An expansion logged with its base game is its own play on BGG. Off marks it \"don't count win stats\" so wins are not counted twice",
                            onClick = { viewModel.setExpansionPlaysInWinStats(!expansionPlaysInWinStats) }
                        ) {
                            BoardFlowSwitch(
                                checked = expansionPlaysInWinStats,
                                onCheckedChange = { viewModel.setExpansionPlaysInWinStats(it) }
                            )
                        }
                        BoardFlowFormDivider()
                        val moodCount = customMoods.size
                        BoardFlowSettingRow(
                            icon = Icons.Default.Bookmark,
                            title = "Mood templates",
                            detail = if (moodCount == 0) "Moods you add to a session appear here"
                                     else "$moodCount custom mood${if (moodCount == 1) "" else "s"}",
                            onClick = if (moodCount > 0) ({ showCustomMoodsDialog = true }) else null
                        ) {
                            if (moodCount > 0) BoardFlowSettingValue("Manage")
                        }
                    }
                }
                item { BoardFlowSectionTitle(title = "Collection") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = BoardFlowIcons.Sleeves,
                            title = "Sleeve brand",
                            detail = "Shown first in sleeve recommendations",
                            onClick = { manufacturerExpanded = true }
                        ) { BoardFlowSettingValue(currentManufacturer.label) }
                    }
                }
                if (setupGuides != null) {
                    item { BoardFlowSectionTitle(title = "Quick guides", supporting = "Every guide works offline.") }
                    item {
                        val counts = guideCounts
                        BoardFlowFormGroup {
                            BoardFlowSettingRow(
                                icon = Icons.Default.Checklist,
                                title = "Update guides",
                                detail = when {
                                    guidesBusy -> "Checking for new and updated guides..."
                                    counts == null -> "Checks for new and updated guides"
                                    counts.yours > 0 -> "${counts.total} guides, ${counts.yours} of them yours"
                                    else -> "${counts.total} guides"
                                },
                                enabled = !guidesBusy,
                                onClick = {
                                    if (!viewModel.isOnline()) {
                                        messenger.show("You're offline. Guides update when you're online.")
                                    } else {
                                        guidesBusy = true
                                        guideScope.launch {
                                            val updated = setupGuides.refreshCatalogIfStale(isOnline = true, force = true)
                                            guideCounts = setupGuides.counts()
                                            guidesBusy = false
                                            messenger.show(
                                                when (updated) {
                                                    0 -> "Guides are up to date"
                                                    1 -> "1 guide updated"
                                                    else -> "$updated guides updated"
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                            BoardFlowSettingRow(
                                icon = Icons.Default.NoteAdd,
                                title = "Import a guide",
                                detail = "Add a guide file someone shared, or your own edited copy",
                                onClick = { guideImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                            )
                            BoardFlowSettingRow(
                                icon = Icons.Default.CloudOff,
                                title = "Clear downloaded guides",
                                detail = when (val n = counts?.downloaded ?: 0) {
                                    0 -> "No downloaded guides. Built-in guides are part of the app."
                                    1 -> "1 downloaded. Built-in guides and your own stay."
                                    else -> "$n downloaded. Built-in guides and your own stay."
                                },
                                destructive = true,
                                enabled = (counts?.downloaded ?: 0) > 0,
                                onClick = { showClearGuidesConfirm = true }
                            )
                        }
                    }
                }
                item { BoardFlowSectionTitle(title = "Score sheets", supporting = "Shared sheets download once a day. Update score sheets checks now.") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.Checklist,
                            title = "Update score sheets",
                            detail = if (scoreSheetsBusy) "Checking for new and updated sheets..." else "$scoreSheetCount score sheets",
                            enabled = !scoreSheetsBusy,
                            onClick = {
                                if (!viewModel.isOnline()) {
                                    messenger.show("You're offline. Score sheets update when you're online.")
                                } else {
                                    scoreSheetsBusy = true
                                    guideScope.launch {
                                        val updated = viewModel.refreshScoreSheetCatalog()
                                        scoreSheetCount = viewModel.scoreSheetCounts()
                                        scoreSheetsBusy = false
                                        messenger.show(
                                            when (updated) {
                                                0 -> "Score sheets are up to date"
                                                1 -> "1 score sheet updated"
                                                else -> "$updated score sheets updated"
                                            }
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
                item { BoardFlowSectionTitle(title = "Help") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.Info,
                            title = "Setup guide",
                            detail = "How to connect BGG, Google and Gemini",
                            onClick = { showSetupGuide = true }
                        )
                    }
                }
            }

            if (section == SettingsSection.SCAN) {
                item { BoardFlowSectionTitle(title = "Gemini", supporting = "Optional. Reads score sheet photos and writes chronicles.") }
                item {
                    var showKeyDialog by remember { mutableStateOf(false) }
                    var modelPickerOpen by remember { mutableStateOf(false) }
                    val autoLabel = "Automatic"
                    val keyCount = (listOf(apiKey) + extraKeys).count { it.isNotBlank() }
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.Key,
                            title = "API keys",
                            detail = "From Google AI Studio. Backups take over when a key hits its limit",
                            onClick = { showKeyDialog = true }
                        ) {
                            BoardFlowSettingValue(
                                when (keyCount) {
                                    0 -> "Not set"
                                    1 -> "1 key"
                                    else -> "$keyCount keys"
                                }
                            )
                        }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.Tune,
                            title = "Model",
                            detail = "Automatic picks the newest Flash model",
                            onClick = { modelPickerOpen = true }
                        ) { BoardFlowSettingValue(modelEndpoint.ifBlank { autoLabel }) }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.Refresh,
                            title = "Refresh available models",
                            detail = "Ask Google which models your key can use",
                            enabled = apiKey.isNotBlank() && !modelListLoading,
                            onClick = {
                                modelListLoading = true
                                viewModel.checkAvailableModels { models ->
                                    availableModels = models
                                    modelListLoading = false
                                    messenger.show(
                                        if (models.isEmpty()) "No models found. Check your API key."
                                        else "${models.size} model${if (models.size == 1) "" else "s"} available"
                                    )
                                }
                            }
                        ) {
                            if (modelListLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(Dimens.Icon), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (showKeyDialog) {
                        GeminiKeysDialog(
                            initial = (listOf(apiKey) + extraKeys).filter { it.isNotBlank() },
                            onSave = { keys ->
                                apiKey = keys.firstOrNull().orEmpty()
                                extraKeys = keys.drop(1)
                                prefs.geminiApiKey = apiKey
                                prefs.saveGeminiExtraApiKeys(extraKeys)
                                showKeyDialog = false
                                messenger.show(if (keys.isEmpty()) "API keys removed" else "API keys saved")
                            },
                            onDismiss = { showKeyDialog = false }
                        )
                    }
                    if (modelPickerOpen) {
                        BoardFlowPickerSheet(
                            title = "Choose Gemini model",
                            options = listOf(GeminiModels.AUTO) + (availableModels ?: emptyList()),
                            selectedOption = modelEndpoint,
                            optionLabel = { it.ifBlank { "$autoLabel (recommended)" } },
                            onSelect = { model ->
                                modelEndpoint = model
                                prefs.geminiModelEndpoint = model.trim()
                                modelPickerOpen = false
                            },
                            onDismiss = { modelPickerOpen = false }
                        )
                    }
                }

                item { BoardFlowSectionTitle(title = "Learned from scans", supporting = "Built up from the scans you confirm.") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.DocumentScanner,
                            title = "Recognition templates",
                            detail = "Scoring layouts that help recognise the game",
                            onClick = if (templateCount > 0) ({ showTemplatesDialog = true }) else null
                        ) {
                            BoardFlowSettingValue(
                                if (templateCount == 0) "None" else "$templateCount saved",
                                chevron = templateCount > 0
                            )
                        }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.Person,
                            title = "Player recognition hints",
                            detail = "Scanned names matched to your players"
                        ) {
                            BoardFlowSettingValue(if (playerHintCount == 0) "None" else "$playerHintCount saved", chevron = false)
                        }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.Delete,
                            title = "Clear recognition templates",
                            detail = "Scans start learning game layouts again",
                            destructive = true,
                            enabled = templateCount > 0,
                            onClick = { showClearTemplatesConfirm = true }
                        )
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.Delete,
                            title = "Clear player recognition hints",
                            detail = "Scans go back to names and aliases only",
                            destructive = true,
                            enabled = playerHintCount > 0,
                            onClick = { showClearPlayerHintsConfirm = true }
                        )
                    }
                    if (showTemplatesDialog) {
                        RecognitionTemplatesDialog(
                            viewModel = viewModel,
                            onDismiss = { showTemplatesDialog = false },
                            onTemplatesChanged = { newCount -> templateCount = newCount }
                        )
                    }
                }
            }

            if (section == SettingsSection.DATA) {
                item { BoardFlowSectionTitle(title = "Backup and restore", supporting = "Move everything to a new phone: players, plays, challenges and settings.") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.Key,
                            title = "Include passwords and API keys",
                            detail = "Adds your BGG password and Gemini keys to the backup",
                            onClick = { includeSensitiveBackup = !includeSensitiveBackup }
                        ) {
                            BoardFlowSwitch(
                                checked = includeSensitiveBackup,
                                onCheckedChange = { includeSensitiveBackup = it }
                            )
                        }
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.FileUpload,
                            title = "Export data",
                            detail = "Save a backup file",
                            onClick = { exportLauncher.launch("boardflow-backup-${LocalDate.now()}.json") }
                        )
                        BoardFlowFormDivider()
                        BoardFlowSettingRow(
                            icon = Icons.Default.FileDownload,
                            title = "Import data",
                            detail = "Replace this phone's data with a backup",
                            onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                        )
                    }
                }
                item { BoardFlowSectionTitle(title = "Plays") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.Extension,
                            title = "Add missing base games",
                            detail = "Checks your plays on BGG, pairs expansion plays with their base game and adds a base-game play where one is missing",
                            onClick = { showBasePlayFixes = true }
                        )
                    }
                }
                item { BoardFlowSectionTitle(title = "Storage") }
                item {
                    BoardFlowFormGroup {
                        BoardFlowSettingRow(
                            icon = Icons.Default.Storage,
                            title = "Clear collection cache",
                            detail = if (hasCollection) "$collectionSize games cached. The next refresh downloads them again."
                                     else "No collection cached",
                            destructive = true,
                            enabled = hasCollection,
                            onClick = { showClearCollectionConfirm = true }
                        )
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        "BoardFlow",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                    Text(
                        "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    )
                }
            }
            }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecognitionTemplatesDialog(
    viewModel: AppViewModel,
    onDismiss: () -> Unit,
    onTemplatesChanged: (Int) -> Unit
) {
    var templates by remember { mutableStateOf(viewModel.getGameRecognitionHints()) }
    var editingHint by remember { mutableStateOf<GameRecognitionHint?>(null) }

    AnimatedDialog(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            item { SettingsDialogHeader("Recognition templates", "What a scan of each game looked like. Edit the categories or delete a template.") }
            if (templates.isEmpty()) {
                item { SettingsDialogEmpty("No templates saved.") }
            } else item {
                BoardFlowFormGroup(raised = true) {
                    templates.forEachIndexed { index, hint ->
                        if (index > 0) BoardFlowFormDivider()
                        Column(
                            modifier = Modifier.padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.md),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(hint.gameName, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                                    Text(
                                        if (hint.timesConfirmed == 1) "Confirmed once" else "Confirmed ${hint.timesConfirmed} times",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                BoardFlowIconButton(
                                    onClick = {
                                        viewModel.deleteGameRecognitionHint(hint.gameObjectId)
                                        templates = viewModel.getGameRecognitionHints()
                                        onTemplatesChanged(templates.size)
                                    },
                                    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete template", modifier = Modifier.size(Dimens.Icon))
                                }
                                BoardFlowIconButton(onClick = { editingHint = hint }) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Edit template",
                                        modifier = Modifier.size(Dimens.Icon),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (hint.normalizedCategories.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.padding(end = Spacing.md),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                                ) {
                                    hint.normalizedCategories.forEach { cat -> CategoryTag(cat) }
                                }
                            } else {
                                Text(
                                    "No categories saved",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingHint?.let { hint ->
        EditTemplateDialog(
            hint = hint,
            onSave = { updated ->
                viewModel.replaceGameRecognitionHint(updated)
                templates = viewModel.getGameRecognitionHints()
                editingHint = null
            },
            onDismiss = { editingHint = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditTemplateDialog(
    hint: GameRecognitionHint,
    onSave: (GameRecognitionHint) -> Unit,
    onDismiss: () -> Unit
) {
    var categories by remember { mutableStateOf(hint.normalizedCategories.toMutableList()) }
    var newCatInput by remember { mutableStateOf("") }

    AnimatedDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                hint.gameName,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Scoring categories",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (categories.isEmpty()) {
                Text(
                    "No categories yet. Add one below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { cat ->
                        SuggestionChip(
                            onClick = {
                                categories = categories.toMutableList().also { it.remove(cat) }
                            },
                            label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                            icon = {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove",
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BoardFlowTextField(
                    value = newCatInput,
                    onValueChange = { newCatInput = it },
                    label = { Text("Add category") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        val normalized = newCatInput.trim()
                            .lowercase()
                            .replace(Regex("[^a-z0-9 ]"), " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                        if (normalized.isNotBlank() && !categories.contains(normalized)) {
                            categories = categories.toMutableList().also { it.add(normalized) }
                        }
                        newCatInput = ""
                    },
                    enabled = newCatInput.isNotBlank()
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BoardFlowInlineAction(onClick = onDismiss, neutral = true, large = true) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                BoardFlowButton(
                    onClick = { onSave(hint.copy(normalizedCategories = categories.toList())) }
                ) { Text("Save") }
            }
        }
    }
}

@Composable
private fun CustomMoodsDialog(
    viewModel: AppViewModel,
    onDismiss: () -> Unit
) {
    val moods by viewModel.customMoods.collectAsState()
    var moodPendingDelete by remember { mutableStateOf<String?>(null) }

    moodPendingDelete?.let { mood ->
        BoardFlowConfirmationDialog(
            title = "Delete mood?",
            message = "\"$mood\" will be removed from your templates and from every play that uses it. This cannot be undone.",
            confirmLabel = "Delete",
            dismissLabel = "Cancel",
            kind = BoardFlowConfirmationKind.DESTRUCTIVE,
            onConfirm = {
                viewModel.deleteCustomMood(mood)
                moodPendingDelete = null
            },
            onDismiss = { moodPendingDelete = null }
        )
    }

    AnimatedDialog(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            item { SettingsDialogHeader("Mood templates", "Custom moods you've added while logging session memories.") }
            if (moods.isEmpty()) {
                item { SettingsDialogEmpty("No custom moods saved.") }
            } else item {
                BoardFlowFormGroup(raised = true) {
                    moods.forEachIndexed { index, mood ->
                        if (index > 0) BoardFlowFormDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(start = Spacing.lg, end = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                mood,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            BoardFlowIconButton(
                                onClick = { moodPendingDelete = mood },
                                colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete $mood", modifier = Modifier.size(Dimens.Icon))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Title and one line of explanation at the top of a Settings dialog. */
@Composable
private fun SettingsDialogHeader(title: String, description: String) {
    Column(
        modifier = Modifier.padding(top = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsDialogEmpty(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = Spacing.md)
    )
}

/** A scoring category saved in a recognition template. Read-only, so grey. */
@Composable
private fun CategoryTag(label: String) {
    Surface(shape = BoardFlowShape.Pill, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * Every Gemini key in one list: the first is the main key, the rest are backups the app
 * moves to when a key hits its limit. Edits are a draft until Save; no keys turns scanning
 * and chronicles off.
 */
@Composable
private fun GeminiKeysDialog(initial: List<String>, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var keys by remember { mutableStateOf(initial) }
    var newKey by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var copiedIndex by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(copiedIndex) {
        if (copiedIndex != null) {
            delay(1500)
            copiedIndex = null
        }
    }
    fun withNewKey(): List<String> {
        val typed = newKey.trim()
        return if (typed.isBlank() || typed in keys) keys else keys + typed
    }
    AnimatedDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            SettingsDialogHeader(
                "Gemini API keys",
                "Create a key in Google AI Studio (your profile, API keys) and paste it here. " +
                    "When a key hits its limit and every model is busy, the app moves to the next one."
            )
            if (keys.isNotEmpty()) {
                BoardFlowFormGroup(raised = true) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Dimens.MinTouchTarget)
                            .padding(start = Spacing.lg, end = Spacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Show keys",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        BoardFlowSwitch(checked = visible, onCheckedChange = { visible = it })
                    }
                    keys.forEachIndexed { index, key ->
                        BoardFlowFormDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(start = Spacing.lg, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (index == 0) "Main" else "Backup $index",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(72.dp)
                            )
                            Text(
                                if (visible) key else "•••• " + key.takeLast(4),
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            BoardFlowIconButton(
                                onClick = {
                                    copySensitiveText(context, "Gemini API key", key)
                                    copiedIndex = index
                                }
                            ) {
                                Icon(
                                    if (copiedIndex == index) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = if (copiedIndex == index) "Copied" else "Copy key",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(Dimens.Icon)
                                )
                            }
                            BoardFlowIconButton(
                                onClick = {
                                    keys = keys.filterIndexed { i, _ -> i != index }
                                    copiedIndex = null
                                },
                                colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove key", modifier = Modifier.size(Dimens.Icon))
                            }
                        }
                    }
                }
            }
            BoardFlowTextField(
                value = newKey,
                onValueChange = { newKey = it },
                label = { Text(if (keys.isEmpty()) "API key" else "Add a backup key") },
                singleLine = true,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(
                        onClick = {
                            keys = withNewKey()
                            newKey = ""
                        },
                        enabled = newKey.isNotBlank()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add key")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BoardFlowInlineAction(onClick = { uriHandler.openUri("https://aistudio.google.com") }) {
                    Text("Open AI Studio")
                }
                Spacer(Modifier.weight(1f))
                BoardFlowInlineAction(onClick = onDismiss, neutral = true, large = true) { Text("Cancel") }
                Spacer(Modifier.width(Spacing.sm))
                BoardFlowButton(onClick = { onSave(withNewKey()) }) { Text("Save") }
            }
        }
    }
}

/** Copies [text] and flags it as sensitive so Android does not preview it on screen. */
private fun copySensitiveText(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply {
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    clipboard.setPrimaryClip(clip)
}
