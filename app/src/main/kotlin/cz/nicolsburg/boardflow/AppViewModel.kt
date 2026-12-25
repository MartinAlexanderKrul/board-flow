package cz.nicolsburg.boardflow

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import cz.nicolsburg.boardflow.data.scoresheet.ScoreSheetDraftService
import cz.nicolsburg.boardflow.data.scoresheet.ScoreSheetRepository
import kotlinx.coroutines.sync.withLock
import cz.nicolsburg.boardflow.data.PlayPostLock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cz.nicolsburg.boardflow.BuildConfig
import cz.nicolsburg.boardflow.core.di.AppContainer
import cz.nicolsburg.boardflow.data.BggApiClient
import cz.nicolsburg.boardflow.data.GameRecognitionEngine
import cz.nicolsburg.boardflow.data.GeminiModels
import cz.nicolsburg.boardflow.data.PlayerRecognitionEngine
import cz.nicolsburg.boardflow.data.chronicle.ChronicleAiConfig
import cz.nicolsburg.boardflow.data.normalizeForRecognition
import cz.nicolsburg.boardflow.model.PickTimeSlot
import cz.nicolsburg.boardflow.model.ScoreSheet
import cz.nicolsburg.boardflow.model.ScoreSheetDraft
import cz.nicolsburg.boardflow.model.ScoreSheetScoring
import cz.nicolsburg.boardflow.model.BggCollectionEntry
import cz.nicolsburg.boardflow.model.BggCollectionStatus
import cz.nicolsburg.boardflow.model.CollectionStatusUiState
import cz.nicolsburg.boardflow.model.CollectionStatusUpdate
import cz.nicolsburg.boardflow.model.hasSyncedCollectionStatus
import cz.nicolsburg.boardflow.model.syncedCollectionEntry
import cz.nicolsburg.boardflow.model.BggCredentials
import cz.nicolsburg.boardflow.model.BggGame
import cz.nicolsburg.boardflow.model.ExpansionPlays
import cz.nicolsburg.boardflow.model.BasePlayFix
import cz.nicolsburg.boardflow.model.BasePlayFixes
import cz.nicolsburg.boardflow.model.trimMemorySuffix
import cz.nicolsburg.boardflow.model.expansionGameIds
import cz.nicolsburg.boardflow.model.includesGame
import cz.nicolsburg.boardflow.model.sessionPlays
import cz.nicolsburg.boardflow.model.Challenge
import cz.nicolsburg.boardflow.model.ChallengeProgress
import cz.nicolsburg.boardflow.model.ChallengeStatus
import cz.nicolsburg.boardflow.model.ChallengeType
import cz.nicolsburg.boardflow.model.ExtractedPlay
import cz.nicolsburg.boardflow.model.GameCandidate
import cz.nicolsburg.boardflow.model.GameRecognitionHint
import cz.nicolsburg.boardflow.model.PlayerRecognitionHint
import cz.nicolsburg.boardflow.model.ScanRecognitionResult
import cz.nicolsburg.boardflow.model.GameItem
import cz.nicolsburg.boardflow.model.BigBox
import cz.nicolsburg.boardflow.model.CollectionSplit
import cz.nicolsburg.boardflow.model.GameRelations
import cz.nicolsburg.boardflow.model.LogPlayPrefill
import cz.nicolsburg.boardflow.model.PlayTimer
import cz.nicolsburg.boardflow.model.LoggedPlay
import cz.nicolsburg.boardflow.model.historyCorrelationKey
import cz.nicolsburg.boardflow.model.isLikelyLocalUuid
import cz.nicolsburg.boardflow.model.localPlaysDeletedOnBgg
import cz.nicolsburg.boardflow.model.matchLocalCopies
import cz.nicolsburg.boardflow.model.mergeBggPlayLists
import cz.nicolsburg.boardflow.model.mergeHistorySources
import cz.nicolsburg.boardflow.model.postedLocalPlayIds
import cz.nicolsburg.boardflow.model.signatureKey
import cz.nicolsburg.boardflow.model.PlaySession
import cz.nicolsburg.boardflow.model.Player
import cz.nicolsburg.boardflow.model.RecommendationLane
import cz.nicolsburg.boardflow.model.RecommendationPick
import cz.nicolsburg.boardflow.model.PlayerResult
import cz.nicolsburg.boardflow.model.RecordMoment
import cz.nicolsburg.boardflow.model.SessionContext
import cz.nicolsburg.boardflow.model.SessionMemory
import cz.nicolsburg.boardflow.model.SleeveManufacturer
import cz.nicolsburg.boardflow.model.trimMemorySuffix
import cz.nicolsburg.boardflow.util.toFlexibleLocalDateOrNull
import cz.nicolsburg.boardflow.model.StatsPlayScope
import cz.nicolsburg.boardflow.ui.history.PlayStats
import cz.nicolsburg.boardflow.ui.history.StatsTimeRange
import cz.nicolsburg.boardflow.ui.history.computePlayStats
import cz.nicolsburg.boardflow.ui.history.filterByTimeRange
import cz.nicolsburg.boardflow.ui.history.resolveCurrentPlayerName
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.UUID

class AppViewModel(private val container: AppContainer) : ViewModel() {
    companion object {
        private const val CANONICAL_SNAPSHOT_ID = "__canonical_collection__"
        private const val RECOMMENDATION_DISMISS_DAYS = 7
        private val QUICK_PICK_MINUTES = listOf(30, 45, 60)
        private const val PICKS_PER_LANE = 2
        /** Candidates each lane hands over, so it still has [PICKS_PER_LANE] after games shown in an earlier lane are dropped. */
        private const val LANE_CANDIDATES = 12
        private const val TAG_SCAN = "QuickScan"
        private const val TAG_AUTO_SWITCH = "AutoSwitch"
        private const val TAG_PLAYER = "PlayerRecognition"
        private const val BACKGROUND_SCAN_RETRY_ATTEMPTS = 3
        private const val BACKGROUND_SCAN_RETRY_DELAY_MS = 1200L
        private const val GEMINI_MODELS_MAX_AGE_MS = 24 * 60 * 60 * 1000L

        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>) = AppViewModel(container) as T
        }
    }

    val prefs get() = container.securePreferences

    // --- Sleeve preferred manufacturer ---
    private val _sleevePreferredManufacturer = MutableStateFlow(
        try { SleeveManufacturer.valueOf(container.securePreferences.sleevePreferredManufacturer) }
        catch (_: Exception) { SleeveManufacturer.AUTO }
    )
    val sleevePreferredManufacturer: StateFlow<SleeveManufacturer> = _sleevePreferredManufacturer.asStateFlow()

    fun setSleevePreferredManufacturer(manufacturer: SleeveManufacturer) {
        _sleevePreferredManufacturer.value = manufacturer
        prefs.sleevePreferredManufacturer = manufacturer.name
    }

    // --- History stats source ---
    private val _statsPlayScope = MutableStateFlow(
        try { StatsPlayScope.valueOf(container.securePreferences.statsPlayScope) }
        catch (_: Exception) { StatsPlayScope.ALL_PLAYS }
    )
    val statsPlayScope: StateFlow<StatsPlayScope> = _statsPlayScope.asStateFlow()

    fun setStatsPlayScope(scope: StatsPlayScope) {
        _statsPlayScope.value = scope
        prefs.statsPlayScope = scope.name
    }

    private val _statsTimeRange = MutableStateFlow(StatsTimeRange.ALL)
    val statsTimeRange: StateFlow<StatsTimeRange> = _statsTimeRange.asStateFlow()
    fun setStatsTimeRange(range: StatsTimeRange) { _statsTimeRange.value = range }

    private val _recommendationsEnabled = MutableStateFlow(prefs.recommendationsEnabled)
    val recommendationsEnabled: StateFlow<Boolean> = _recommendationsEnabled.asStateFlow()

    fun setRecommendationsEnabled(enabled: Boolean) {
        _recommendationsEnabled.value = enabled
        prefs.recommendationsEnabled = enabled
    }

    /** Games the user swiped out of "Good picks right now": BGG id -> when they may show again. */
    private val _recommendationDismissals = MutableStateFlow(prefs.getRecommendationDismissals())
    val recommendationDismissals: StateFlow<Map<Int, Long>> = _recommendationDismissals.asStateFlow()

    fun dismissRecommendation(gameId: Int) {
        val until = System.currentTimeMillis() + RECOMMENDATION_DISMISS_DAYS * 24L * 60 * 60 * 1000
        _recommendationDismissals.value = prefs.getRecommendationDismissals() + (gameId to until)
        prefs.saveRecommendationDismissals(_recommendationDismissals.value)
    }

    fun undoDismissRecommendation(gameId: Int) {
        _recommendationDismissals.value = prefs.getRecommendationDismissals() - gameId
        prefs.saveRecommendationDismissals(_recommendationDismissals.value)
    }

    /** Fixed per app run so "Quick to table" reshuffles on each launch but does not jump while the screen recomposes. */
    private val quickPickSeed = System.nanoTime()

    private val _showPlayerAvatarsInPlays = MutableStateFlow(prefs.showPlayerAvatarsInPlays)
    val showPlayerAvatarsInPlays: StateFlow<Boolean> = _showPlayerAvatarsInPlays.asStateFlow()

    fun setShowPlayerAvatarsInPlays(show: Boolean) {
        _showPlayerAvatarsInPlays.value = show
        prefs.showPlayerAvatarsInPlays = show
    }

    private val _expansionPlaysInWinStats = MutableStateFlow(prefs.expansionPlaysInWinStats)
    val expansionPlaysInWinStats: StateFlow<Boolean> = _expansionPlaysInWinStats.asStateFlow()

    fun setExpansionPlaysInWinStats(count: Boolean) {
        _expansionPlaysInWinStats.value = count
        prefs.expansionPlaysInWinStats = count
    }

    private val _chronicleEnabled = MutableStateFlow(prefs.chronicleEnabled)
    val chronicleEnabled: StateFlow<Boolean> = _chronicleEnabled.asStateFlow()

    fun setChronicleEnabled(enabled: Boolean) {
        _chronicleEnabled.value = enabled
        prefs.chronicleEnabled = enabled
        if (!enabled) {
            synchronized(chronicleGenerationLock) {
                chronicleJobs.values.forEach { it.cancel() }
                chronicleJobs.clear()
                chronicleInFlightSourceKeys.clear()
                _chroniclePendingPlayIds.value = emptySet()
            }
        }
    }

    // --- Settings save callback ---
    var settingsSaveCallback: (() -> Unit)? = null

    // --- Network ---
    fun isOnline(): Boolean = container.isOnline()

    // --- Pending players (upfront selection before game pick) ---
    private val _pendingPlayers = MutableStateFlow<List<String>>(emptyList())
    val pendingPlayers: StateFlow<List<String>> = _pendingPlayers.asStateFlow()

    fun addPendingPlayer(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank() || _pendingPlayers.value.any { it.equals(trimmed, ignoreCase = true) }) return
        _pendingPlayers.value = _pendingPlayers.value + trimmed
    }

    fun removePendingPlayer(name: String) {
        _pendingPlayers.value = _pendingPlayers.value.filter { !it.equals(name, ignoreCase = true) }
    }

    // --- Game search ---
    private val _recentGames = MutableStateFlow<List<BggGame>>(emptyList())
    private val _allGames = MutableStateFlow<List<BggGame>>(emptyList())
    val collection: StateFlow<List<BggGame>> = _allGames.asStateFlow()
    private val _collectionItems = MutableStateFlow<List<GameItem>>(emptyList())
    val collectionItems: StateFlow<List<GameItem>> = _collectionItems.asStateFlow()
    private val _searchResults = MutableStateFlow<List<BggGame>>(emptyList())
    val searchResults: StateFlow<List<BggGame>> = _searchResults.asStateFlow()
    private val _searchLoading = MutableStateFlow(false)
    val searchLoading: StateFlow<Boolean> = _searchLoading.asStateFlow()
    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()
    private val _collectionLoaded = MutableStateFlow(false)
    val collectionLoaded: StateFlow<Boolean> = _collectionLoaded.asStateFlow()

    // Log Play search pool — owned games plus games from play history; excludes wishlist-only items
    private val _ownedGames = MutableStateFlow<List<BggGame>>(emptyList())
    private val _logPlaySearchResults = MutableStateFlow<List<BggGame>>(emptyList())
    val logPlaySearchResults: StateFlow<List<BggGame>> = _logPlaySearchResults.asStateFlow()
    private val _logPlayHasUnsavedChanges = MutableStateFlow(false)
    val logPlayHasUnsavedChanges: StateFlow<Boolean> = _logPlayHasUnsavedChanges.asStateFlow()

    private val _logPlayPostSaveShowing = MutableStateFlow(false)
    val logPlayPostSaveShowing: StateFlow<Boolean> = _logPlayPostSaveShowing.asStateFlow()
    fun setLogPlayPostSaveShowing(showing: Boolean) { _logPlayPostSaveShowing.value = showing }

    fun loadRecentGames() {
        _recentGames.value = prefs.getRecentGames()
        if (_allGames.value.isNotEmpty()) return
        viewModelScope.launch {
            val cachedCollection = container.canonicalCollectionStore.getAllGames()
            if (cachedCollection.isNotEmpty()) {
                updateFromCollection(cachedCollection)
            } else {
                _searchResults.value = _recentGames.value
            }
        }
    }

    fun loadCollection() {
        val username = prefs.bggUsername
        if (username.isBlank()) { _searchError.value = "Please set your BGG username in Settings first"; return }
        viewModelScope.launch {
            _searchLoading.value = true; _searchError.value = null
            val creds = prefs.getCredentials()
            val result = if (creds != null) container.bggRepository.getUserCollectionAuthenticated(creds)
                         else container.bggRepository.getUserCollection(username)
            result.onSuccess { games ->
                _allGames.value = games.sortedBy { it.name }
                _searchResults.value = _allGames.value
                _collectionLoaded.value = true
            }.onFailure { _searchError.value = it.message; _collectionLoaded.value = false }
            _searchLoading.value = false
        }
    }

    fun updateFromCollection(games: List<GameItem>) {
        _collectionItems.value = games
        if (games.isEmpty()) {
            _allGames.value = emptyList()
            _ownedGames.value = emptyList()
            _searchResults.value = _recentGames.value
            _logPlaySearchResults.value = _recentGames.value
            _collectionLoaded.value = false
            return
        }
        val bggGames = games.toSearchGames()
        if (bggGames.isEmpty()) return
        _allGames.value = bggGames
        _searchResults.value = bggGames
        val logPlayGames = logPlayPool(games)
        _ownedGames.value = logPlayGames
        _logPlaySearchResults.value = logPlayGames.ifEmpty { _recentGames.value }
        _collectionLoaded.value = true
    }

    // Log Play search pool: owned games plus any game that appears in play history (the
    // "Played" collection), so played-but-not-owned games are searchable when logging.
    private fun logPlayPool(items: List<GameItem> = _collectionItems.value): List<BggGame> {
        val playedIds = (_playHistory.value + _bggPlays.value)
            .map { it.gameId }
            .filter { it > 0 }
            .toSet()
        return items
            .filter { it.isOwned || it.objectId.toIntOrNull() in playedIds }
            .toSearchGames()
    }

    private fun List<GameItem>.toSearchGames(): List<BggGame> =
        mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            BggGame(
                id = id,
                name = item.name,
                yearPublished = item.yearPublished?.toString(),
                thumbnailUrl = item.thumbnailUrl
            )
        }.sortedBy { it.name }

    /**
     * BoardGameGeek search for Log Play, Quick Guides and the challenge game picker. Game searches
     * look only in the collection; BGG is asked only when the user taps "Search BoardGameGeek".
     */
    val bggGameSearch = cz.nicolsburg.boardflow.data.BggGameSearch(container.bggRepository, viewModelScope)

    // Names of games picked from a BGG search, for screens that only get an id (Quick Setup).
    private val searchedGameNames = java.util.concurrent.ConcurrentHashMap<Int, String>()

    fun rememberSearchedGame(game: BggGame) {
        searchedGameNames[game.id] = game.name
    }

    /** A game's name from the collection, recent games or a BGG search, or null if none knows it. */
    fun knownGameName(gameId: Int): String? =
        _collectionItems.value.firstOrNull { it.objectId == gameId.toString() }?.name
            ?: _recentGames.value.firstOrNull { it.id == gameId }?.name
            ?: searchedGameNames[gameId]

    fun loadLogPlayGames() {
        _recentGames.value = prefs.getRecentGames()
        if (_collectionItems.value.isNotEmpty()) _ownedGames.value = logPlayPool()
        if (_ownedGames.value.isNotEmpty()) {
            _logPlaySearchResults.value = _ownedGames.value
            return
        }
        viewModelScope.launch {
            val cachedCollection = container.canonicalCollectionStore.getAllGames()
            if (cachedCollection.isNotEmpty()) {
                updateFromCollection(cachedCollection)
            } else {
                _ownedGames.value = emptyList()
                _logPlaySearchResults.value = _recentGames.value
            }
        }
    }

    fun filterLogPlayGames(query: String) {
        if (_collectionItems.value.isNotEmpty()) _ownedGames.value = logPlayPool()
        if (query.isBlank()) {
            _searchError.value = null
            _logPlaySearchResults.value = _ownedGames.value.ifEmpty { _recentGames.value }
            return
        }
        val localMatches = _ownedGames.value.filter { it.name.contains(query, ignoreCase = true) }
        if (localMatches.isNotEmpty()) {
            _searchError.value = null
            _logPlaySearchResults.value = localMatches
            return
        }
        // Nothing in the collection: the screen offers "Search BoardGameGeek" (bggGameSearch).
        _searchError.value = null
        _logPlaySearchResults.value = emptyList()
    }

    fun selectGame(picked: BggGame) {
        // Search results and recent games can lack a cover; borrow it from the collection.
        val game = if (picked.thumbnailUrl.isNullOrBlank()) gameForLogPlay(picked.id, picked.name).copy(yearPublished = picked.yearPublished) else picked
        selectedGame = game
        _logPlayHasUnsavedChanges.value = false
        prefs.addRecentGame(game)
        _recentGames.value = prefs.getRecentGames()
        _additionalGames.value = emptyList()
        _gameRelations.value = findRelatedGames(game, _allGames.value)

        // In correction mode applyDetectedGameCorrection runs immediately after and
        // handles _extractedPlay / _editablePlayers itself — don't clear them here.
        if (_quickScanCorrectionMode.value) return

        _extractedPlay.value = null

        val pending = _changeGameSession?.takeIf { it.isActive() }
        _changeGameSession = null
        _changeGameSessionActive.value = false
        when {
            pending != null -> {
                _editablePlayers.value = pending.players.map { it.copy(score = "0", isWinner = false) }
                _logPlayPrefill = LogPlayPrefill(location = pending.location)
            }
            _pendingPlayers.value.isNotEmpty() -> {
                _editablePlayers.value = _pendingPlayers.value.map { PlayerResult(name = it, score = "0", isWinner = false) }
            }
            _sessionContext.value?.isRecent() == true && _sessionContext.value?.gameId == game.id -> {
                val session = _sessionContext.value!!
                _editablePlayers.value = session.players.map { it.copy(score = "0", isWinner = false) }
                _logPlayPrefill = LogPlayPrefill(location = session.location)
            }
            else -> _editablePlayers.value = emptyList()
        }
    }

    // --- Game relations ---
    private val _gameRelations = MutableStateFlow<GameRelations?>(null)
    val gameRelations: StateFlow<GameRelations?> = _gameRelations.asStateFlow()

    // --- Additional games ---
    private val _additionalGames = MutableStateFlow<List<BggGame>>(emptyList())
    val additionalGames: StateFlow<List<BggGame>> = _additionalGames.asStateFlow()

    fun toggleAdditionalGame(game: BggGame) {
        val current = _additionalGames.value
        _additionalGames.value = if (current.any { it.id == game.id }) current.filter { it.id != game.id } else current + game
    }

    // --- Scan / extraction ---
    private var sessionModel: String? = null
    private var sessionModelExpiry: Long = 0L
    private fun effectiveModel(): String {
        val now = System.currentTimeMillis()
        return if (sessionModel != null && now < sessionModelExpiry) sessionModel!! else prefs.getGeminiModelCandidates().first()
    }

    private fun onGeminiModelUnavailable(model: String) {
        Log.d(TAG_SCAN, "Gemini model no longer available, dropping it: $model")
        prefs.markGeminiModelUnavailable(model)
        refreshGeminiModels()
    }

    private fun refreshGeminiModels() {
        if (!prefs.hasGeminiKey() || !isOnline()) return
        viewModelScope.launch {
            container.geminiRepo.listAvailableModels(prefs.geminiApiKey).onSuccess { models ->
                prefs.saveAvailableModels(models)
                prefs.geminiModelsRefreshedAt = System.currentTimeMillis()
            }
        }
    }

    /** Keeps the cached model list from going stale as Google adds and retires models. */
    private fun refreshGeminiModelsIfStale() {
        if (System.currentTimeMillis() - prefs.geminiModelsRefreshedAt > GEMINI_MODELS_MAX_AGE_MS) refreshGeminiModels()
    }

    private val _extractedPlay = MutableStateFlow<ExtractedPlay?>(null)
    val extractedPlay: StateFlow<ExtractedPlay?> = _extractedPlay.asStateFlow()
    private val _scanLoading = MutableStateFlow(false)
    val scanLoading: StateFlow<Boolean> = _scanLoading.asStateFlow()
    private val _scanStreaming = MutableStateFlow(false)
    val scanStreaming: StateFlow<Boolean> = _scanStreaming.asStateFlow()
    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError.asStateFlow()

    private val recognitionEngine = GameRecognitionEngine()
    private val _gameCandidates = MutableStateFlow<List<GameCandidate>>(emptyList())
    val gameCandidates: StateFlow<List<GameCandidate>> = _gameCandidates.asStateFlow()
    private val _scanRecognitionResult = MutableStateFlow<ScanRecognitionResult?>(null)
    val scanRecognitionResult: StateFlow<ScanRecognitionResult?> = _scanRecognitionResult.asStateFlow()
    private var _retryJob: Job? = null
    private val _scanRetryResult = MutableStateFlow<ExtractedPlay?>(null)
    val scanRetryResult: StateFlow<ExtractedPlay?> = _scanRetryResult.asStateFlow()
    private val _quickScanCorrectionMode = MutableStateFlow(false)
    val quickScanCorrectionMode: StateFlow<Boolean> = _quickScanCorrectionMode.asStateFlow()
    private val _pendingWidgetQuickScan = MutableStateFlow(false)
    val pendingWidgetQuickScan: StateFlow<Boolean> = _pendingWidgetQuickScan.asStateFlow()
    private val _pendingWidgetOpenGameId = MutableStateFlow<Int?>(null)
    val pendingWidgetOpenGameId: StateFlow<Int?> = _pendingWidgetOpenGameId.asStateFlow()
    /** True when the scan was started after a game was explicitly pre-selected (id != 0). */
    private val _scanStartedWithGame = MutableStateFlow(false)
    val scanStartedWithGame: StateFlow<Boolean> = _scanStartedWithGame.asStateFlow()

    var selectedGame: BggGame? = null

    /**
     * Switches the active game for an in-progress scan without disturbing the
     * extracted play data (players/scores/date). Used by game-detection auto-switch
     * and user-confirmed suggestion acceptance.
     */
    private fun applyDetectedGame(game: BggGame) {
        selectedGame = game
        _gameRelations.value = findRelatedGames(game, _allGames.value)
        _logPlayHasUnsavedChanges.value = false
        prefs.addRecentGame(game)
        _recentGames.value = prefs.getRecentGames()
    }

    private fun saveHintForGame(game: BggGame, extracted: ExtractedPlay) {
        val normTitle = extracted.detectedGameTitle?.let { normalizeForRecognition(it) }
        val normCats = extracted.detectedScoringCategories.map { normalizeForRecognition(it) }.filter { it.isNotBlank() }
        val titles = listOfNotNull(normalizeForRecognition(game.name).takeIf { it.isNotBlank() }, normTitle).distinct()
        val hint = GameRecognitionHint(
            gameObjectId = game.id.toString(),
            gameName = game.name,
            normalizedTitles = titles,
            normalizedCategories = normCats,
            confirmedAt = System.currentTimeMillis(),
            timesConfirmed = 1
        )
        viewModelScope.launch {
            container.canonicalCollectionStore.saveGameRecognitionHint(hint)
            _gameRecognitionHintsCache = container.canonicalCollectionStore.getGameRecognitionHints()
        }
    }

    /** User confirmed a game suggestion from the detected candidates list. */
    fun acceptGameSuggestion(game: BggGame) {
        _extractedPlay.value?.let { saveHintForGame(game, it) }
        applyDetectedGame(game)
        _gameCandidates.value = emptyList()
    }

    fun getGameRecognitionHints(): List<GameRecognitionHint> = _gameRecognitionHintsCache

    fun clearGameRecognitionHints() {
        _gameRecognitionHintsCache = emptyList()
        viewModelScope.launch { container.canonicalCollectionStore.clearGameRecognitionHints() }
    }

    fun deleteGameRecognitionHint(gameObjectId: String) {
        _gameRecognitionHintsCache = _gameRecognitionHintsCache.filter { it.gameObjectId != gameObjectId }
        viewModelScope.launch { container.canonicalCollectionStore.deleteGameRecognitionHint(gameObjectId) }
    }

    fun replaceGameRecognitionHint(hint: GameRecognitionHint) {
        _gameRecognitionHintsCache = _gameRecognitionHintsCache.map {
            if (it.gameObjectId == hint.gameObjectId) hint else it
        }
        viewModelScope.launch { container.canonicalCollectionStore.upsertGameRecognitionHint(hint) }
    }

    /** User dismissed the game suggestion banner without accepting any candidate. */
    fun dismissGameSuggestion() {
        _gameCandidates.value = emptyList()
    }

    fun dismissScanRecognitionResult() {
        _scanRecognitionResult.value = null
        clearQuickScanCorrectionMode("recognition result dismissed by user")
    }

    private fun cancelBackgroundRetry() {
        _retryJob?.cancel()
        _retryJob = null
        _scanRetryResult.value = null
    }

    // The scan being read by Gemini. It is cancelled when the user leaves the scan or the play it
    // was for, so its answer cannot land in a later play (or switch that play's game).
    private var scanJob: Job? = null

    fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        _scanLoading.value = false
        _scanStreaming.value = false
    }

    fun acceptRetryResult() {
        val retried = _scanRetryResult.value ?: return
        _scanRetryResult.value = null
        _extractedPlay.value = retried
        if (retried.players.isNotEmpty()) initEditablePlayers(retried.players)
    }

    fun dismissRetryResult() {
        _scanRetryResult.value = null
        _retryJob?.cancel()
        _retryJob = null
    }

    private fun findNextScanRetryModel(currentModel: String, availableModels: List<String>): String? {
        return GeminiModels.next(currentModel, availableModels)
    }

    private fun launchBackgroundScanRetry(imageFile: File) {
        _retryJob?.cancel()
        _retryJob = viewModelScope.launch {
            var retryModel = effectiveModel()
            repeat(BACKGROUND_SCAN_RETRY_ATTEMPTS) { attemptIndex ->
                val attempt = attemptIndex + 1
                var cleanResult: ExtractedPlay? = null
                container.geminiRepo.extractScoresFromImage(
                    imageFile = imageFile,
                    apiKey = prefs.geminiApiKey,
                    modelName = retryModel,
                    availableModels = prefs.getGeminiModelCandidates(),
                    availableApiKeys = prefs.getGeminiExtraApiKeys(),
                    onModelChanged = { newModel ->
                        sessionModel = newModel
                        sessionModelExpiry = System.currentTimeMillis() + 5 * 60 * 1000L
                        retryModel = newModel
                    },
                    onModelUnavailable = ::onGeminiModelUnavailable,
                    onModelExhausted = { exhaustedModel ->
                        prefs.markModelExhausted(exhaustedModel)
                        Log.d(TAG_SCAN, "Marked model exhausted with 24h TTL: $exhaustedModel")
                    }
                ).onSuccess { retried ->
                    if (!retried.isMalformed) {
                        Log.d(TAG_SCAN, "Background scan retry succeeded attempt=$attempt/$BACKGROUND_SCAN_RETRY_ATTEMPTS model=${retried.modelUsed ?: retryModel}")
                        cleanResult = retried
                    } else {
                        val nextModel = findNextScanRetryModel(retryModel, prefs.getGeminiModelCandidates())
                        if (nextModel != null && nextModel != retryModel) {
                            Log.d(TAG_SCAN, "Background scan retry malformed attempt=$attempt/$BACKGROUND_SCAN_RETRY_ATTEMPTS; rotating model from=$retryModel to=$nextModel")
                            retryModel = nextModel
                        } else {
                            Log.d(TAG_SCAN, "Background scan retry malformed attempt=$attempt/$BACKGROUND_SCAN_RETRY_ATTEMPTS; no alternate model available")
                        }
                    }
                }.onFailure { error ->
                    Log.d(TAG_SCAN, "Background scan retry failed attempt=$attempt/$BACKGROUND_SCAN_RETRY_ATTEMPTS model=$retryModel error=${error.message}")
                    val nextModel = findNextScanRetryModel(retryModel, prefs.getGeminiModelCandidates())
                    if (nextModel != null && nextModel != retryModel) {
                        Log.d(TAG_SCAN, "Background scan retry rotating model after failure from=$retryModel to=$nextModel")
                        retryModel = nextModel
                    }
                }
                if (cleanResult != null) {
                    _scanRetryResult.value = cleanResult
                    return@launch
                }
                if (attempt < BACKGROUND_SCAN_RETRY_ATTEMPTS) delay(BACKGROUND_SCAN_RETRY_DELAY_MS)
            }
            Log.d(TAG_SCAN, "Background scan retry exhausted attempts=$BACKGROUND_SCAN_RETRY_ATTEMPTS")
        }
    }

    /** Enters the mode where the next game selection from NewPlayScreen returns to LogPlay without a new scan. */
    fun enterQuickScanCorrectionMode() {
        Log.d(TAG_SCAN, "Entering correction mode; extractedPlay preserved=${_extractedPlay.value != null}")
        _quickScanCorrectionMode.value = true
    }

    /** Called by AppShell when the user presses back from NewPlayScreen while correction mode is active. */
    fun exitQuickScanCorrectionMode() {
        clearQuickScanCorrectionMode("back pressed from NewPlay without game selection")
    }

    /** Signal from MainActivity that the widget tapped — AppShell will consume and navigate. */
    fun requestWidgetQuickScan() {
        _pendingWidgetQuickScan.value = true
    }

    fun consumeWidgetQuickScan() {
        _pendingWidgetQuickScan.value = false
    }

    // A play-import or session-import link that arrived while the app was already open.
    private val _pendingDeepLink = MutableStateFlow<android.net.Uri?>(null)
    val pendingDeepLink: StateFlow<android.net.Uri?> = _pendingDeepLink.asStateFlow()
    fun requestOpenDeepLink(uri: android.net.Uri) { _pendingDeepLink.value = uri }
    fun consumeDeepLink() { _pendingDeepLink.value = null }

    // Notification taps: a drafted guide opens its Quick Setup, a sync result opens Sync.
    private val _pendingOpenQuickSetup = MutableStateFlow<Int?>(null)
    val pendingOpenQuickSetup: StateFlow<Int?> = _pendingOpenQuickSetup.asStateFlow()
    private val _pendingOpenSync = MutableStateFlow(false)
    val pendingOpenSync: StateFlow<Boolean> = _pendingOpenSync.asStateFlow()

    fun requestOpenQuickSetup(gameId: Int, gameName: String?) {
        if (!gameName.isNullOrBlank()) searchedGameNames[gameId] = gameName
        _pendingOpenQuickSetup.value = gameId
    }

    fun consumeOpenQuickSetup() {
        _pendingOpenQuickSetup.value = null
    }

    fun requestOpenSync() {
        _pendingOpenSync.value = true
    }

    fun consumeOpenSync() {
        _pendingOpenSync.value = false
    }

    fun requestWidgetOpenPlay(gameId: Int) {
        _pendingWidgetOpenGameId.value = gameId
    }

    fun consumeWidgetOpenPlay() {
        _pendingWidgetOpenGameId.value = null
    }

    /** Called when the user selects a correction game. Applies it without clearing extracted scan data. */
    fun applyDetectedGameCorrection(game: BggGame) {
        val extracted = _extractedPlay.value
        Log.d(TAG_SCAN, "Correction game selected: ${game.name}; extractedDataPreserved=${extracted != null} players=${extracted?.players?.size ?: 0}")
        // Manual entry has no scan evidence, so it must not create a recognition template.
        extracted
            ?.takeIf { !it.detectedGameTitle.isNullOrBlank() || it.detectedScoringCategories.isNotEmpty() }
            ?.let { saveHintForGame(game, it) }
        if (extracted != null && extracted.players.isNotEmpty()) {
            initEditablePlayers(extracted.players)
            Log.d(TAG_SCAN, "Re-initialized ${extracted.players.size} player(s) from extracted play")
        }
        applyDetectedGame(game)
        _gameCandidates.value = emptyList()
        _scanRecognitionResult.value = null
        clearQuickScanCorrectionMode("game selection confirmed")
    }

    private fun clearQuickScanCorrectionMode(reason: String) {
        if (_quickScanCorrectionMode.value) {
            Log.d(TAG_SCAN, "Correction mode cleared: $reason")
            _quickScanCorrectionMode.value = false
        }
    }

    /** Turns a raw Gemini failure into a sentence the user can act on; the raw text stays in Logcat. */
    private fun scanErrorMessage(raw: String?): String {
        val text = raw.orEmpty()
        val summary = when {
            listOf("401", "403", "PERMISSION_DENIED", "API key", "API_KEY").any { text.contains(it, ignoreCase = true) } ->
                "Gemini rejected the API key. Check it in Settings > Scan, or enter the play manually."
            listOf("429", "RESOURCE_EXHAUSTED", "quota").any { text.contains(it, ignoreCase = true) } ->
                "Gemini's quota is used up for now. Try again later, or enter the play manually."
            else -> "The score sheet could not be read. Try again, or enter the play manually."
        }
        val detail = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120)
        return if (detail.isNullOrBlank()) summary else "$summary\n\nDetails: $detail"
    }

    fun extractScores(imageFile: File) {
        if (!prefs.hasGeminiKey()) {
            _extractedPlay.value = null
            _scanError.value = "Scanning needs a Gemini API key. Add one in Settings > Scan, or enter the play manually."
            return
        }
        if (!isOnline()) {
            _extractedPlay.value = null
            _scanError.value = "You are offline. Connect to the internet to scan, or enter the play manually."
            return
        }
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _scanStartedWithGame.value = (selectedGame?.id ?: 0) != 0
            Log.d(TAG_AUTO_SWITCH, "Scan started; preselectedGame=${selectedGame?.name ?: "none"} scanStartedWithGame=${_scanStartedWithGame.value}")
            _scanLoading.value = true; _scanStreaming.value = false; _scanError.value = null; _extractedPlay.value = null
            _gameCandidates.value = emptyList(); _scanRecognitionResult.value = null
            clearQuickScanCorrectionMode("new scan started")
            refreshGeminiModelsIfStale()
            container.geminiRepo.extractScoresFromImage(
                imageFile = imageFile, apiKey = prefs.geminiApiKey,
                modelName = effectiveModel(), availableModels = prefs.getGeminiModelCandidates(),
                availableApiKeys = prefs.getGeminiExtraApiKeys(),
                onModelUnavailable = ::onGeminiModelUnavailable,
                onModelChanged = { newModel ->
                    sessionModel = newModel
                    sessionModelExpiry = System.currentTimeMillis() + 5 * 60 * 1000L
                },
                onModelExhausted = { exhaustedModel ->
                    prefs.markModelExhausted(exhaustedModel)
                    Log.d(TAG_SCAN, "Marked model exhausted with 24h TTL: $exhaustedModel")
                },
                onStreamingStarted = {
                    _scanStreaming.value = true
                }
            ).onSuccess { extracted ->
                _extractedPlay.value = extracted
                val hints = _gameRecognitionHintsCache
                val candidates = recognitionEngine.rankCandidates(extracted, _collectionItems.value, hints)
                val geminiConfidence = extracted.detectedGameConfidence ?: 0f
                val top = candidates.firstOrNull()
                val second = candidates.getOrNull(1)
                val margin = if (top != null && second != null) top.score - second.score else top?.score ?: 0f
                val condMargin = second == null || margin >= 0.15f
                val condTitlePresent = !extracted.detectedGameTitle.isNullOrBlank()

                // TITLE_GATE: classic path — title drove the match, high score required.
                val condTitleScore = top != null && top.score >= 0.90f
                // Strong-title lowered threshold: allow 90% Gemini confidence when the local
                // title match is unambiguous (topScore >= 98%, margin >= 25%).
                val isStrongTitleMatch = top != null
                    && top.primarySignal == "title"
                    && condTitlePresent
                    && top.score >= 0.98f
                    && margin >= 0.25f
                val requiredGeminiConfForTitle = if (isStrongTitleMatch) 0.90f else 0.95f
                val condConfidenceTitle = geminiConfidence >= requiredGeminiConfForTitle
                val titleGate = top != null && condConfidenceTitle && condTitleScore && condMargin && condTitlePresent
                    && top.primarySignal != "category-template"

                // TEMPLATE_CATEGORY_GATE: category template drove the match — lower score
                // threshold compensates for the fact that category-only scores peak at 0.75.
                val condTemplateScore = top != null && top.score >= 0.75f
                val condTemplateOverlap = top != null && top.templateOverlap >= 3
                val condConfidenceTemplate = geminiConfidence >= 0.95f
                val templateCategoryGate = top != null && condConfidenceTemplate && condTemplateScore
                    && condMargin && condTemplateOverlap
                    && top.primarySignal == "category-template"

                val autoSwitch = titleGate || templateCategoryGate
                val gateUsed = when {
                    titleGate            -> if (isStrongTitleMatch) "TITLE_GATE(strong)" else "TITLE_GATE"
                    templateCategoryGate -> "TEMPLATE_CATEGORY_GATE"
                    else                 -> "BLOCKED"
                }
                Log.d(TAG_AUTO_SWITCH, buildString {
                    append("gate=$gateUsed ")
                    val reqPct = if (titleGate || !templateCategoryGate) (requiredGeminiConfForTitle * 100).toInt() else 95
                    append("geminiConf=${(geminiConfidence * 100).toInt()}%(need>=$reqPct strongTitle=$isStrongTitleMatch ok=${titleGate || templateCategoryGate}) ")
                    append("topScore=${top?.let { (it.score * 100).toInt() } ?: "none"}% ")
                    append("margin=${(margin * 100).toInt()}%(need>=15 ok=$condMargin) ")
                    append("primarySignal=${top?.primarySignal ?: "n/a"} ")
                    append("templateOverlap=${top?.templateOverlap ?: 0}(need>=3 ok=$condTemplateOverlap) ")
                    append("titlePresent=$condTitlePresent ")
                    append("top='${top?.game?.name}' second='${second?.game?.name}' ")
                    append("-> autoSwitch=$autoSwitch")
                })
                if (autoSwitch) {
                    // top is guaranteed non-null by the autoSwitch condition above
                    if (selectedGame?.id != top!!.game.id) applyDetectedGame(top.game)
                    saveHintForGame(top.game, extracted)
                    _gameCandidates.value = emptyList()
                    _scanRecognitionResult.value = ScanRecognitionResult.AutoSwitched(top.game.name)
                } else {
                    _gameCandidates.value = candidates
                    if (candidates.isEmpty()) {
                        val detectedTitle = extracted.detectedGameTitle
                        _scanRecognitionResult.value = if (!detectedTitle.isNullOrBlank()) {
                            ScanRecognitionResult.NoCollectionMatch(detectedTitle)
                        } else {
                            ScanRecognitionResult.LowConfidence
                        }
                    } else {
                        // Suggestion banner handles this case; no extra banner needed.
                        _scanRecognitionResult.value = null
                    }
                }

                if (extracted.isMalformed) {
                    launchBackgroundScanRetry(imageFile)
                }
            }.onFailure {
                Log.e(TAG_AUTO_SWITCH, "Scan failed: ${it.message}")
                _scanError.value = scanErrorMessage(it.message)
            }
            _scanLoading.value = false
            _scanStreaming.value = false
        }
    }

    fun checkAvailableModels(onResult: (List<String>) -> Unit) {
        viewModelScope.launch {
            container.geminiRepo.listAvailableModels(prefs.geminiApiKey)
                .onSuccess { models ->
                    prefs.saveAvailableModels(models)
                    prefs.geminiModelsRefreshedAt = System.currentTimeMillis()
                    onResult(models)
                }
                .onFailure { onResult(emptyList()) }
        }
    }

    // --- Review / edit ---
    private val _editablePlayers = MutableStateFlow<List<PlayerResult>>(emptyList())
    val editablePlayers: StateFlow<List<PlayerResult>> = _editablePlayers.asStateFlow()
    // Raw scanned names recorded at init time; used to build player hints on successful log.
    private var _originalScannedNames: List<String> = emptyList()

    fun initEditablePlayers(players: List<PlayerResult>) {
        _originalScannedNames = players.map { it.name }
        val hints = _playerRecognitionHintsCache
        val roster = _players.value
        val resolved = players.map { pr ->
            val match = PlayerRecognitionEngine.resolve(pr.name, roster, hints)
            if (match != null && match.confidence >= 0.70f && match.source != "fuzzy") {
                pr.copy(name = match.player.displayName)
            } else pr
        }
        _editablePlayers.value = resolved.toMutableList()
    }
    fun updatePlayer(index: Int, updated: PlayerResult) { _editablePlayers.value = _editablePlayers.value.toMutableList().also { it[index] = updated } }
    fun addPlayer() { _editablePlayers.value = _editablePlayers.value + PlayerResult("", "", false) }
    fun removePlayer(index: Int) { _editablePlayers.value = _editablePlayers.value.toMutableList().also { it.removeAt(index) } }

    // --- Score sheet ---
    // The sheet being filled in for the play on the form. It lives as long as the form does, so
    // going back to the form and in again keeps what was typed.
    private val _scoreSheetDraft = MutableStateFlow<ScoreSheetDraft?>(null)
    val scoreSheetDraft: StateFlow<ScoreSheetDraft?> = _scoreSheetDraft.asStateFlow()

    private fun logPlayGameIds(): List<Int> =
        listOfNotNull(selectedGame?.id?.takeIf { it != 0 }) + _additionalGames.value.map { it.id }

    /** The user's own score sheets (AI drafts, imports); a form showing a game follows them. */
    val userScoreSheets: StateFlow<List<ScoreSheet>> = container.scoreSheetRepository.userSheets

    /** Shared sheets from the repo's catalog; a form showing a game follows them too. */
    val catalogScoreSheets: StateFlow<List<ScoreSheet>> = container.scoreSheetRepository.catalogSheets

    fun scoreSheetById(id: String): ScoreSheet? = container.scoreSheetRepository.byId(id)

    /** The score sheet for the game on the form (or one of its expansions), if it has one. */
    fun scoreSheetForLogPlay(): ScoreSheet? = container.scoreSheetRepository.forGames(logPlayGameIds())

    /** Drafting needs a Gemini key; without one Log Play does not offer it. */
    fun canDraftScoreSheet(): Boolean = container.scoreSheetDraftService.hasGeminiKey()

    fun scoreSheetCounts(): Int = container.scoreSheetRepository.counts()

    /** Forces an immediate check for new and updated catalog score sheets. Returns how many changed. */
    suspend fun refreshScoreSheetCatalog(): Int = container.scoreSheetRepository.refreshCatalog(isOnline(), force = true)

    /** Games marked as needing no sheet (by an AI draft or the user); Log Play follows them. */
    val noScoreSheetMarks = container.scoreSheetRepository.noSheetMarks

    /** Why the game needs no score sheet (built in, or marked), or null when one may be drafted. */
    fun noScoreSheetReason(gameId: Int): String? = container.scoreSheetRepository.noSheetReason(gameId)

    /** The user says the game needs no sheet: stop offering a draft for it. */
    fun markNoScoreSheet(gameId: Int) {
        viewModelScope.launch {
            container.scoreSheetRepository.markNoSheet(gameId, "You marked it as needing no score sheet", ScoreSheetRepository.SOURCE_USER)
        }
    }

    fun clearNoScoreSheet(gameId: Int) {
        viewModelScope.launch { container.scoreSheetRepository.clearNoSheet(gameId) }
    }

    fun scoreSheetDraftState(gameId: Int): Flow<ScoreSheetDraftService.DraftState> =
        container.scoreSheetDraftService.state(gameId)

    /** Queues a draft from the rulebook PDF; null when queued, or a message for the user. */
    suspend fun startScoreSheetDraft(pdf: Uri, gameId: Int, gameName: String): String? =
        container.scoreSheetDraftService.start(pdf, gameId, gameName)

    fun markScoreSheetReviewed(id: String) {
        viewModelScope.launch { container.scoreSheetRepository.markReviewed(id) }
    }

    /** Deletes the user's sheet; values typed on it go too, since its rows are gone. */
    fun deleteScoreSheet(id: String) {
        if (_scoreSheetDraft.value?.sheetId == id) _scoreSheetDraft.value = null
        viewModelScope.launch { container.scoreSheetRepository.delete(id) }
    }

    /** Starts or resumes the sheet with the form's players as columns; false when there is no sheet. */
    fun openScoreSheet(): Boolean {
        val sheet = scoreSheetForLogPlay() ?: return false
        val gameId = selectedGame?.id ?: 0
        val names = _editablePlayers.value.map { it.name.trim() }.filter { it.isNotEmpty() }
        val current = _scoreSheetDraft.value?.takeIf { it.sheetId == sheet.id && it.gameId == gameId }
        _scoreSheetDraft.value = if (current == null) {
            val columns = names.ifEmpty { listOf("", "") }
            ScoreSheetDraft(
                sheetId = sheet.id,
                gameId = gameId,
                players = columns,
                enabledModules = sheet.modulesFor(logPlayGameIds()),
                values = columns.map { emptyMap() }
            )
        } else {
            // Players follow the form by name; columns added on the sheet itself stay after them.
            // Each column is (name, index of its column in the current sheet or null).
            val byName = current.players.indices.associateBy { current.players[it].trim().lowercase() }
            val formColumns = names.map { name -> name to byName[name.lowercase()] }
            val sheetOnly = current.players.indices
                .filter { i -> names.none { it.equals(current.players[i].trim(), ignoreCase = true) } }
                .filter { i -> current.players[i].isNotBlank() || current.values.getOrNull(i).orEmpty().isNotEmpty() }
                .map { i -> current.players[i] to i }
            val columns = (formColumns + sheetOnly).ifEmpty { listOf<Pair<String, Int?>>("" to null, "" to null) }
            current.copy(
                players = columns.map { it.first },
                values = columns.map { (_, i) -> i?.let { current.values.getOrNull(it) }.orEmpty() },
                entries = columns.map { (_, i) -> i?.let { current.entries.getOrNull(it) }.orEmpty() }
            )
        }
        return true
    }

    fun updateScoreSheetDraft(draft: ScoreSheetDraft) { _scoreSheetDraft.value = draft }

    fun clearScoreSheetValues() {
        _scoreSheetDraft.value = _scoreSheetDraft.value?.let { it.copy(values = it.players.map { emptyMap() }, entries = emptyList()) }
    }

    /** Writes the sheet's totals and winners to the form's players, adding any the form lacks. */
    fun applyScoreSheet() {
        val draft = _scoreSheetDraft.value ?: return
        val sheet = scoreSheetById(draft.sheetId) ?: return
        val result = ScoreSheetScoring.score(sheet, draft)
        val form = _editablePlayers.value
        val fromSheet = draft.players.mapIndexed { i, raw ->
            val name = raw.trim().ifEmpty { "Player ${i + 1}" }
            val existing = form.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
            (existing ?: PlayerResult(name = name, score = "", isWinner = false))
                .copy(score = result.totals[i].toString(), isWinner = i in result.winners)
        }
        val untouched = form.filter { p -> fromSheet.none { it.name.trim().equals(p.name.trim(), ignoreCase = true) } }
        _editablePlayers.value = fromSheet + untouched
    }

    // --- Player roster ---
    private val _players = MutableStateFlow<List<Player>>(emptyList())
    val players: StateFlow<List<Player>> = _players.asStateFlow()
    val visiblePlayers: StateFlow<List<Player>> = _players
        .map { list -> list.filter { !it.isHidden } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var _gameRecognitionHintsCache: List<GameRecognitionHint> = emptyList()
    private var _playerRecognitionHintsCache: List<PlayerRecognitionHint> = emptyList()

    private fun persistPlayers(players: List<Player>) {
        viewModelScope.launch { container.canonicalCollectionStore.replacePlayers(players) }
    }

    private fun persistChallenges(challenges: List<Challenge>) {
        viewModelScope.launch { container.canonicalCollectionStore.replaceChallenges(challenges) }
    }

    fun loadPlayers() {
        viewModelScope.launch {
            val store = container.canonicalCollectionStore
            val fromRoom = store.getPlayers()
            if (fromRoom.isEmpty()) {
                val fromPrefs = withContext(Dispatchers.IO) { prefs.getPlayers() }
                if (fromPrefs.isNotEmpty()) {
                    store.replacePlayers(fromPrefs)
                    _players.value = fromPrefs
                }
            } else {
                _players.value = fromRoom
            }
            _gameRecognitionHintsCache = store.getGameRecognitionHints()
            _playerRecognitionHintsCache = store.getPlayerRecognitionHints()
        }
    }

    fun getPlayerSuggestions(input: String): List<Player> {
        if (input.length < 2) return emptyList()
        val lower = input.lowercase().trim(); val threshold = maxOf(2, lower.length / 3)
        return _players.value
            .filter { p -> (listOf(p.displayName) + p.aliases).any { levenshtein(lower, it.lowercase()) <= threshold } }
            .sortedBy { p -> (listOf(p.displayName) + p.aliases).minOf { levenshtein(lower, it.lowercase()) } }
            .take(5)
    }

    fun recordPlayerName(name: String) {
        if (name.isBlank()) return
        val lower = name.lowercase().trim()
        val list = _players.value.toMutableList()
        val alreadyKnown = list.any { p ->
            (listOf(p.displayName) + p.aliases).any { it.lowercase().trim() == lower }
        }
        if (!alreadyKnown) {
            list.add(Player(UUID.randomUUID().toString(), name.trim(), emptyList()))
            _players.value = list
            persistPlayers(list)
        }
    }

    /**
     * A fresh install connected to BGG has a full play history but no roster, which leaves the
     * Players tab and every roster-based stat empty. Seed the roster once from the names in
     * that history; an install that already has players is never touched.
     */
    private suspend fun seedRosterFromBggHistoryIfEmpty(plays: List<LoggedPlay>) {
        if (prefs.rosterSeededFromHistory || plays.isEmpty()) return
        val store = container.canonicalCollectionStore
        val hasRoster = store.getPlayers().isNotEmpty() ||
            withContext(Dispatchers.IO) { prefs.getPlayers() }.isNotEmpty()
        if (hasRoster) {
            prefs.rosterSeededFromHistory = true
            return
        }

        val spellings = mutableMapOf<String, MutableMap<String, Int>>()
        val lastPlayed = mutableMapOf<String, Long>()
        plays.forEach { play ->
            val ts = play.playedAt ?: play.date.toLocalDateOrNull()?.toEpochDay()?.times(86400000L)
            play.players.forEach { pr ->
                val name = pr.name.trim()
                if (name.isBlank()) return@forEach
                val key = name.lowercase()
                spellings.getOrPut(key) { mutableMapOf() }.merge(name, 1, Int::plus)
                if (ts != null) lastPlayed[key] = maxOf(lastPlayed[key] ?: 0L, ts)
            }
        }
        if (spellings.isEmpty()) return

        val seeded = spellings.map { (key, counts) ->
            Player(
                id = UUID.randomUUID().toString(),
                displayName = counts.maxByOrNull { it.value }?.key ?: key,
                aliases = emptyList(),
                lastPlayedAt = lastPlayed[key]
            )
        }.sortedBy { it.displayName.lowercase() }
        store.replacePlayers(seeded)
        _players.value = seeded
        prefs.rosterSeededFromHistory = true
    }

    fun addNewPlayer(displayName: String) {
        if (displayName.isBlank()) return
        val list = (_players.value + Player(UUID.randomUUID().toString(), displayName.trim(), emptyList())).sortedBy { it.displayName.lowercase() }
        _players.value = list; persistPlayers(list)
    }

    fun updatePlayerDisplayName(id: String, displayName: String) {
        if (displayName.isBlank()) return
        val list = _players.value.toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) list[idx] = list[idx].copy(displayName = displayName.trim())
        _players.value = list.sortedBy { it.displayName.lowercase() }
        persistPlayers(_players.value)
    }

    fun addPlayerAlias(id: String, alias: String) {
        val trimmed = alias.trim(); if (trimmed.isEmpty()) return
        val currentList = _players.value; val idx = currentList.indexOfFirst { it.id == id }; if (idx < 0) return
        val player = currentList[idx]
        if (player.aliases.any { it.lowercase() == trimmed.lowercase() }) return
        val newList = currentList.toMutableList(); newList[idx] = player.copy(aliases = player.aliases + trimmed)
        _players.value = newList.toList(); persistPlayers(_players.value)
    }

    fun removePlayerAlias(id: String, alias: String) {
        val currentList = _players.value; val idx = currentList.indexOfFirst { it.id == id }; if (idx < 0) return
        val player = currentList[idx]
        val newList = currentList.toMutableList(); newList[idx] = player.copy(aliases = player.aliases.filter { it != alias })
        _players.value = newList.toList(); persistPlayers(_players.value)
    }

    fun updatePlayerBggUsername(id: String, bggUsername: String) {
        val list = _players.value.toMutableList(); val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) list[idx] = list[idx].copy(bggUsername = bggUsername.trim())
        _players.value = list.toList(); persistPlayers(_players.value)
    }

    /** [color] is "#RRGGBB", or blank to go back to the automatic colour. */
    fun updatePlayerColor(id: String, color: String) {
        val list = _players.value.toMutableList(); val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) list[idx] = list[idx].copy(color = color.trim())
        _players.value = list.toList(); persistPlayers(_players.value)
    }

    fun updatePlayerHidden(id: String, isHidden: Boolean) {
        val list = _players.value.toMutableList(); val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) list[idx] = list[idx].copy(isHidden = isHidden)
        _players.value = list.toList(); persistPlayers(_players.value)
    }

    /** Puts back a player removed with [deletePlayer] (Undo). */
    fun restorePlayer(player: Player) {
        if (_players.value.any { it.id == player.id }) return
        val list = (_players.value + player).sortedBy { it.displayName.lowercase() }
        _players.value = list; persistPlayers(list)
    }

    fun deletePlayer(id: String) { _players.value = _players.value.filter { it.id != id }; persistPlayers(_players.value) }

    // --- Challenges ---
    private val _challenges = MutableStateFlow<List<Challenge>>(emptyList())
    val challenges: StateFlow<List<Challenge>> = _challenges.asStateFlow()

    fun loadChallenges() {
        viewModelScope.launch {
            val store = container.canonicalCollectionStore
            val fromRoom = store.getChallenges()
            if (fromRoom.isEmpty()) {
                val fromPrefs = withContext(Dispatchers.IO) { prefs.getChallenges() }
                if (fromPrefs.isNotEmpty()) {
                    store.replaceChallenges(fromPrefs)
                    _challenges.value = fromPrefs
                }
            } else {
                _challenges.value = fromRoom
            }
            ensureMonthlyChallenge()
        }
    }

    private fun ensureMonthlyChallenge() {
        val today = LocalDate.now()
        val monthId = "auto_monthly_${today.year}-${today.monthValue.toString().padStart(2, '0')}"
        if (_challenges.value.none { it.id == monthId }) {
            val monthName = today.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
            addChallenge(
                Challenge(
                    id = monthId,
                    title = "Play 10 games in $monthName",
                    type = ChallengeType.PLAY_N_TIMES,
                    targetCount = 10,
                    startDate = today.withDayOfMonth(1).toString(),
                    endDate = today.withDayOfMonth(today.lengthOfMonth()).toString()
                )
            )
        }
    }

    fun addChallenge(challenge: Challenge) {
        val updated = _challenges.value + challenge
        _challenges.value = updated
        persistChallenges(updated)
    }

    fun updateChallenge(challenge: Challenge) {
        val updated = _challenges.value.map { existing ->
            if (existing.id == challenge.id) challenge else existing
        }
        _challenges.value = updated
        persistChallenges(updated)
    }

    fun setChallengeStatus(id: String, status: ChallengeStatus) {
        val updated = _challenges.value.map { challenge ->
            if (challenge.id == id) challenge.copy(status = status) else challenge
        }
        _challenges.value = updated
        persistChallenges(updated)
    }

    fun pauseChallenge(id: String) = setChallengeStatus(id, ChallengeStatus.PAUSED)

    fun resumeChallenge(id: String) = setChallengeStatus(id, ChallengeStatus.ACTIVE)

    fun archiveChallenge(id: String) = setChallengeStatus(id, ChallengeStatus.ARCHIVED)

    fun restoreChallenge(id: String) = setChallengeStatus(id, ChallengeStatus.ACTIVE)

    fun deleteChallenge(id: String) {
        val updated = _challenges.value.filter { it.id != id }
        _challenges.value = updated
        persistChallenges(updated)
    }

    fun getChallengeProgressList(): List<ChallengeProgress> {
        val history = ExpansionPlays.link(_playHistory.value, _collectionItems.value.expansionGameIds(), _expansionBaseGames.value).sessionPlays()
        val roster = _players.value
        return _challenges.value.map { challenge ->
            val plays = history.filter { play ->
                val afterStart = challenge.startDate == null || play.date >= challenge.startDate
                val beforeEnd = challenge.endDate == null || play.date <= challenge.endDate
                afterStart && beforeEnd
            }
            val progress = when (challenge.type) {
                ChallengeType.PLAY_N_TIMES -> {
                    val count = plays.sumOf { it.quantity.coerceAtLeast(1) }
                    ChallengeProgress(
                        challenge = challenge,
                        currentCount = count,
                        goalCount = challenge.targetCount,
                        countedGameNames = plays.countedGameNames()
                    )
                }
                ChallengeType.PLAY_SPECIFIC_GAME -> {
                    val matchingPlays = plays.filter { it.includesGame(challenge.gameId) }
                    val count = matchingPlays.sumOf { it.quantity.coerceAtLeast(1) }
                    ChallengeProgress(
                        challenge = challenge,
                        currentCount = count,
                        goalCount = challenge.targetCount,
                        countedGameNames = matchingPlays.countedGameNames()
                    )
                }
                ChallengeType.PLAY_N_DISTINCT -> {
                    val count = plays.map { it.gameId }.distinct().size
                    ChallengeProgress(
                        challenge = challenge,
                        currentCount = count,
                        goalCount = challenge.targetCount,
                        countedGameNames = plays.countedGameNames()
                    )
                }
                ChallengeType.PLAYER_WIN_STREAK -> {
                    val playerNames = challenge.resolveTrackedPlayerNames(roster)
                    val bestStreak = plays.bestWinStreak(playerNames)
                    val remainingText = when {
                        playerNames.isEmpty() -> "Pick a roster player for this goal"
                        bestStreak >= challenge.targetCount -> "Win streak reached"
                        else -> "${challenge.targetCount - bestStreak} more consecutive wins to go"
                    }
                    ChallengeProgress(
                        challenge = challenge,
                        currentCount = bestStreak,
                        goalCount = challenge.targetCount,
                        remainingText = remainingText,
                        countedGameNames = plays.bestWinStreakGameNames(playerNames)
                    )
                }
                ChallengeType.PLAY_WITH_GROUP_N_TIMES -> {
                    val playerTargets = challenge.resolveTrackedPlayers(roster)
                    val matchingPlays = plays.filter { play ->
                        play.matchesTrackedGroup(playerTargets)
                    }
                    val count = matchingPlays.sumOf { play ->
                        play.quantity.coerceAtLeast(1)
                    }
                    val remainingText = when {
                        playerTargets.isEmpty() -> "Pick at least two roster players for this goal"
                        count >= challenge.targetCount -> "Group goal complete"
                        else -> "${challenge.targetCount - count} more group plays to go"
                    }
                    ChallengeProgress(
                        challenge = challenge,
                        currentCount = count,
                        goalCount = challenge.targetCount,
                        remainingText = remainingText,
                        countedGameNames = matchingPlays.countedGameNames()
                    )
                }
                ChallengeType.PLAY_STREAK -> {
                    val period = challenge.streakPeriod ?: "WEEKLY"
                    val best = plays.bestPlayStreak(period)
                    val periodLabel = when (period) {
                        "DAILY" -> "day"
                        "MONTHLY" -> "month"
                        else -> "week"
                    }
                    val remainingText = if (best >= challenge.targetCount)
                        "${challenge.targetCount}-$periodLabel streak reached"
                    else
                        "${challenge.targetCount - best} more consecutive ${periodLabel}s to go"
                    ChallengeProgress(
                        challenge = challenge,
                        currentCount = best,
                        goalCount = challenge.targetCount,
                        remainingText = remainingText,
                        countedGameNames = plays.bestPlayStreakGameNames(period)
                    )
                }
                ChallengeType.PLAY_N_UNPLAYED -> {
                    val ownedIds = _collectionItems.value
                        .filter { it.isOwned }
                        .mapNotNull { it.objectId.toIntOrNull() }
                        .toSet()
                    val effectiveStart = challenge.startDate
                        ?: LocalDate.ofEpochDay(challenge.createdAt / 86_400_000L).toString()
                    // An expansion played with its base game is a first play of that expansion too.
                    fun LoggedPlay.gamesPlayed() = listOf(gameId to gameName) + expansions.map { it.gameId to it.gameName }
                    val playedBefore = history.filter { it.date < effectiveStart }
                        .flatMap { it.gamesPlayed() }.mapTo(hashSetOf()) { (id, _) -> id }
                    val firstPlays = plays.flatMap { it.gamesPlayed() }
                        .filter { (id, _) -> id in ownedIds && id !in playedBefore }
                        .distinctBy { (id, _) -> id }
                    ChallengeProgress(
                        challenge = challenge,
                        currentCount = firstPlays.size,
                        goalCount = challenge.targetCount,
                        countedGameNames = firstPlays.map { (_, name) -> name.trim() }.filter { it.isNotBlank() }
                    )
                }
            }

            progress
        }
    }

    private data class ChallengeTrackedPlayer(
        val id: String? = null,
        val names: Set<String>
    )

    private fun Challenge.resolveTrackedPlayers(roster: List<Player>): List<ChallengeTrackedPlayer> {
        val byId = roster.associateBy { it.id }
        val resolved = mutableListOf<ChallengeTrackedPlayer>()

        playerIds.forEachIndexed { index, playerId ->
            val rosterPlayer = byId[playerId]
            val storedName = playerNames.getOrNull(index)?.trim().orEmpty()
            val names = buildSet {
                rosterPlayer?.let { player ->
                    add(player.displayName.trim().lowercase())
                    player.aliases.mapTo(this) { it.trim().lowercase() }
                    player.bggUsername.trim().takeIf { it.isNotBlank() }?.lowercase()?.let(::add)
                }
                storedName.takeIf { it.isNotBlank() }?.lowercase()?.let(::add)
            }.filter { it.isNotBlank() }.toSet()
            if (names.isNotEmpty()) resolved += ChallengeTrackedPlayer(id = playerId, names = names)
        }

        playerNames.forEach { rawName ->
            val normalized = rawName.trim().lowercase()
            if (normalized.isBlank()) return@forEach
            val alreadyCovered = resolved.any { normalized in it.names }
            if (!alreadyCovered) {
                val rosterPlayer = roster.firstOrNull { player ->
                    player.displayName.trim().lowercase() == normalized ||
                        player.aliases.any { it.trim().lowercase() == normalized } ||
                        player.bggUsername.trim().lowercase() == normalized
                }
                val names = buildSet {
                    add(normalized)
                    rosterPlayer?.let { player ->
                        add(player.displayName.trim().lowercase())
                        player.aliases.mapTo(this) { it.trim().lowercase() }
                        player.bggUsername.trim().takeIf { it.isNotBlank() }?.lowercase()?.let(::add)
                    }
                }.filter { it.isNotBlank() }.toSet()
                resolved += ChallengeTrackedPlayer(id = rosterPlayer?.id, names = names)
            }
        }

        return resolved.distinctBy { it.id ?: it.names.sorted().joinToString("|") }
    }

    private fun Challenge.resolveTrackedPlayerNames(roster: List<Player>): Set<String> =
        resolveTrackedPlayers(roster).flatMapTo(linkedSetOf()) { it.names }

    private fun LoggedPlay.matchesTrackedGroup(targets: List<ChallengeTrackedPlayer>): Boolean {
        if (targets.isEmpty()) return false
        val playNames = players.mapNotNull { player ->
            player.name.trim().lowercase().takeIf { it.isNotBlank() }
        }.toSet()
        return targets.all { tracked -> tracked.names.any(playNames::contains) }
    }

    private fun List<LoggedPlay>.bestWinStreak(playerNames: Set<String>): Int {
        if (playerNames.isEmpty()) return 0
        val relevantPlays = filter { play ->
            play.players.any { it.name.trim().lowercase() in playerNames }
        }.sortedWith(compareBy<LoggedPlay>({ it.date }, { it.playedAt ?: 0L }, { it.id }))

        var best = 0
        var current = 0
        relevantPlays.forEach { play ->
            val won = play.players.any { it.name.trim().lowercase() in playerNames && it.isWinner }
            if (won) {
                current += 1
                if (current > best) best = current
            } else {
                current = 0
            }
        }
        return best
    }

    private fun List<LoggedPlay>.bestWinStreakGameNames(playerNames: Set<String>): List<String> {
        if (playerNames.isEmpty()) return emptyList()
        val relevantPlays = filter { play ->
            play.players.any { it.name.trim().lowercase() in playerNames }
        }.sortedWith(compareBy<LoggedPlay>({ it.date }, { it.playedAt ?: 0L }, { it.id }))
        if (relevantPlays.isEmpty()) return emptyList()

        var bestStart = -1
        var bestLength = 0
        var currentStart = 0
        var currentLength = 0

        relevantPlays.forEachIndexed { index, play ->
            val won = play.players.any { it.name.trim().lowercase() in playerNames && it.isWinner }
            if (won) {
                if (currentLength == 0) currentStart = index
                currentLength += 1
                if (currentLength > bestLength) {
                    bestLength = currentLength
                    bestStart = currentStart
                }
            } else {
                currentLength = 0
            }
        }

        return if (bestStart == -1 || bestLength == 0) emptyList()
        else relevantPlays.subList(bestStart, bestStart + bestLength).countedGameNames()
    }

    private fun List<LoggedPlay>.bestPlayStreak(period: String): Int {
        if (isEmpty()) return 0
        val keys = mapNotNull { play ->
            runCatching { LocalDate.parse(play.date) }.getOrNull()?.let { date ->
                when (period) {
                    "DAILY" -> play.date
                    "MONTHLY" -> "${date.year}-${date.monthValue.toString().padStart(2, '0')}"
                    else -> {
                        val weekYear = date.get(WeekFields.ISO.weekBasedYear())
                        val week = date.get(WeekFields.ISO.weekOfWeekBasedYear())
                        "$weekYear-${week.toString().padStart(2, '0')}"
                    }
                }
            }
        }.distinct().sorted()
        if (keys.isEmpty()) return 0
        var best = 1
        var current = 1
        for (i in 1 until keys.size) {
            if (areConsecutivePeriods(keys[i - 1], keys[i], period)) {
                current++
                if (current > best) best = current
            } else {
                current = 1
            }
        }
        return best
    }

    private fun List<LoggedPlay>.bestPlayStreakGameNames(period: String): List<String> {
        if (isEmpty()) return emptyList()
        val playsByKey = sortedWith(compareBy<LoggedPlay>({ it.date }, { it.playedAt ?: 0L }, { it.id }))
            .groupBy { play -> play.periodKey(period) ?: return emptyList() }
        val keys = playsByKey.keys.sorted()
        if (keys.isEmpty()) return emptyList()

        var bestStart = 0
        var bestLength = 1
        var currentStart = 0
        var currentLength = 1

        for (i in 1 until keys.size) {
            if (areConsecutivePeriods(keys[i - 1], keys[i], period)) {
                currentLength += 1
                if (currentLength > bestLength) {
                    bestLength = currentLength
                    bestStart = currentStart
                }
            } else {
                currentStart = i
                currentLength = 1
            }
        }

        return keys.subList(bestStart, bestStart + bestLength)
            .flatMap { key -> playsByKey[key].orEmpty() }
            .countedGameNames()
    }

    private fun LoggedPlay.periodKey(period: String): String? {
        val date = runCatching { LocalDate.parse(this.date) }.getOrNull() ?: return null
        return when (period) {
            "DAILY" -> this.date
            "MONTHLY" -> "${date.year}-${date.monthValue.toString().padStart(2, '0')}"
            else -> {
                val weekYear = date.get(WeekFields.ISO.weekBasedYear())
                val week = date.get(WeekFields.ISO.weekOfWeekBasedYear())
                "$weekYear-${week.toString().padStart(2, '0')}"
            }
        }
    }

    private fun List<LoggedPlay>.countedGameNames(): List<String> =
        mapNotNull { play ->
            play.gameName.trim().takeIf { it.isNotBlank() }
        }.distinctBy { it.lowercase() }

    private fun areConsecutivePeriods(a: String, b: String, period: String): Boolean {
        if (period == "DAILY") {
            val da = runCatching { LocalDate.parse(a) }.getOrNull() ?: return false
            val db = runCatching { LocalDate.parse(b) }.getOrNull() ?: return false
            return ChronoUnit.DAYS.between(da, db) == 1L
        }
        val (ay, an) = a.split("-").map { it.toInt() }
        val (by, bn) = b.split("-").map { it.toInt() }
        return if (period == "MONTHLY") {
            (by * 12 + bn) - (ay * 12 + an) == 1
        } else {
            when {
                ay == by -> bn - an == 1
                by == ay + 1 && bn == 1 -> {
                    val lastWeek = LocalDate.of(ay, 12, 28).get(WeekFields.ISO.weekOfWeekBasedYear())
                    an == lastWeek
                }
                else -> false
            }
        }
    }

    private fun stampPlayerLastPlayed(players: List<PlayerResult>, playedAt: Long) {
        val names = players.map { it.name.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        val updated = _players.value.map { roster ->
            val matches = (listOf(roster.displayName) + roster.aliases).any { it.trim().lowercase() in names }
            if (matches && (roster.lastPlayedAt == null || playedAt > roster.lastPlayedAt)) {
                roster.copy(lastPlayedAt = playedAt)
            } else roster
        }
        if (updated != _players.value) {
            _players.value = updated
            persistPlayers(updated)
        }
    }

    // --- Custom moods ---
    private val _customMoods = MutableStateFlow(prefs.getCustomMoods())
    val customMoods: StateFlow<List<String>> = _customMoods.asStateFlow()
    private val _moodUsageOrder = MutableStateFlow(prefs.getMoodUsageOrder())
    val moodUsageOrder: StateFlow<List<String>> = _moodUsageOrder.asStateFlow()
    private val _chroniclePendingPlayIds = MutableStateFlow<Set<String>>(emptySet())
    val chroniclePendingPlayIds: StateFlow<Set<String>> = _chroniclePendingPlayIds.asStateFlow()
    private val chronicleJobs = mutableMapOf<String, Job>()
    private val chronicleInFlightSourceKeys = mutableMapOf<String, String>()
    private val chronicleGenerationLock = Any()

    private fun addCustomMoodIfNew(mood: String, presets: List<String>) {
        if (mood.isBlank() || presets.any { it.equals(mood, ignoreCase = true) }) return
        val current = _customMoods.value
        if (current.any { it.equals(mood, ignoreCase = true) }) return
        val updated = (current + mood).distinct()
        _customMoods.value = updated
        prefs.saveCustomMoods(updated)
    }

    fun deleteCustomMood(mood: String) {
        val updated = _customMoods.value.filter { !it.equals(mood, ignoreCase = true) }
        _customMoods.value = updated
        prefs.saveCustomMoods(updated)
        viewModelScope.launch {
            container.canonicalCollectionStore.removeMoodFromAllMemories(mood)
            _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            val cached = container.canonicalCollectionStore.getBggPlaysCache()
            if (cached.isNotEmpty()) _bggPlays.value = cached
        }
    }

    // --- Play history (local) ---
    private val _playHistory = MutableStateFlow<List<LoggedPlay>>(emptyList())
    val playHistory: StateFlow<List<LoggedPlay>> = _playHistory.asStateFlow()
    private val _bggPlaysCacheAgeMinutes = MutableStateFlow(Long.MAX_VALUE)
    val bggPlaysCacheAgeMinutes: StateFlow<Long> = _bggPlaysCacheAgeMinutes.asStateFlow()

    fun loadPlayHistory() {
        viewModelScope.launch {
            _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            backfillPlayerLastPlayed()
            loadHistoryThumbnailCache()
            fetchMissingHistoryThumbnails()
        }
    }

    private fun backfillPlayerLastPlayed() {
        val roster = _players.value.takeIf { it.isNotEmpty() } ?: return
        if (roster.none { it.lastPlayedAt == null }) return
        val history = _playHistory.value.takeIf { it.isNotEmpty() } ?: return

        val latestByName = mutableMapOf<String, Long>()
        history.forEach { play ->
            val ts = play.playedAt
                ?: play.date.toLocalDateOrNull()?.toEpochDay()?.times(86400000L)
                ?: return@forEach
            play.players.forEach { pr ->
                val key = pr.name.trim().lowercase()
                if (key.isNotBlank()) latestByName[key] = maxOf(latestByName[key] ?: 0L, ts)
            }
        }

        val updated = roster.map { player ->
            if (player.lastPlayedAt != null) return@map player
            val names = (listOf(player.displayName) + player.aliases).map { it.trim().lowercase() }
            val ts = names.mapNotNull { latestByName[it] }.maxOrNull() ?: return@map player
            player.copy(lastPlayedAt = ts)
        }
        if (updated != roster) {
            _players.value = updated
            persistPlayers(updated)
        }
    }
    fun clearPlayHistory() {
        viewModelScope.launch {
            container.canonicalCollectionStore.clearLoggedPlays()
            prefs.clearLegacyLoggedPlayArtifacts()
            _playHistory.value = emptyList()
        }
    }

    // --- Play history (from BGG) ---
    private val _bggPlays = MutableStateFlow<List<LoggedPlay>>(emptyList())
    val bggPlays: StateFlow<List<LoggedPlay>> = _bggPlays.asStateFlow()
    private val _bggPlaysLoading = MutableStateFlow(false)
    val bggPlaysLoading: StateFlow<Boolean> = _bggPlaysLoading.asStateFlow()
    private val _bggPlaysError = MutableStateFlow<String?>(null)
    val bggPlaysError: StateFlow<String?> = _bggPlaysError.asStateFlow()
    private val _deletingBggPlayId = MutableStateFlow<String?>(null)
    val deletingBggPlayId: StateFlow<String?> = _deletingBggPlayId.asStateFlow()
    private val _bggDeleteError = MutableStateFlow<String?>(null)
    val bggDeleteError: StateFlow<String?> = _bggDeleteError.asStateFlow()
    fun clearBggDeleteError() { _bggDeleteError.value = null }
    private val _bggEditError = MutableStateFlow<String?>(null)
    val bggEditError: StateFlow<String?> = _bggEditError.asStateFlow()
    fun clearBggEditError() { _bggEditError.value = null }
    // Local plays whose BGG post is running in the background. They are shown as posted, the
    // expected outcome, and drop back into the unposted outbox only if the post fails.
    private val _expectedPostedPlayIds = MutableStateFlow<Set<String>>(emptySet())

    // Expansion -> base games BGG named in thing data (Add missing base games, history thumbnails).
    private val _expansionBaseGames = MutableStateFlow(prefs.getExpansionBaseGames())

    private fun rememberExpansionBaseGames(details: Collection<BggApiClient.ThingDetail>) {
        val links = details.filter { it.type == "boardgameexpansion" && it.baseGames.isNotEmpty() }
            .mapNotNull { detail -> detail.objectid.toIntOrNull()?.let { it to detail.baseGames.mapTo(hashSetOf()) { (id, _) -> id } } }
            .toMap()
        if (links.isEmpty()) return
        prefs.addExpansionBaseGames(links)
        _expansionBaseGames.value = prefs.getExpansionBaseGames()
    }

    // Every play, with expansion plays linked to the base-game play of the same sitting
    // (see ExpansionPlays). Per-game counts read this list.
    val historyPlays: StateFlow<List<LoggedPlay>> = combine(_playHistory, _bggPlays, _expectedPostedPlayIds, _collectionItems, _expansionBaseGames) { local, remote, expected, collection, baseGamesOf ->
        val shown = if (expected.isEmpty()) local else local.map { if (it.id in expected) it.copy(postedToBgg = true) else it }
        ExpansionPlays.link(mergeHistorySources(shown, remote), collection.expansionGameIds(), baseGamesOf)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** BGG ids of the owned games that are expansions (Journal > Stats > Collection). */
    val ownedExpansionIds: StateFlow<Set<String>> = combine(_collectionItems, _expansionBaseGames) { collection, baseGamesOf ->
        val owned = collection.filter { it.isOwned }
        // A game's type does not change, so stored details count however old they are.
        val types = container.canonicalCollectionStore
            .getBggGameDetails(owned.mapNotNull { it.objectId.toIntOrNull() }, maxAgeMs = Long.MAX_VALUE)
            .mapValues { (_, detail) -> detail.type }
        CollectionSplit.expansions(owned, types, baseGamesOf).mapTo(hashSetOf<String>()) { it.objectId }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** One play per sitting: the Journal, stats and challenges count a base game and its expansions once. */
    val sessionPlays: StateFlow<List<LoggedPlay>> = historyPlays
        .map { it.sessionPlays() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private data class StatsInputs(
        val plays: List<LoggedPlay>,
        val roster: List<Player>,
        val range: StatsTimeRange,
        val scope: StatsPlayScope
    )

    // Stats read the merged history, not just local plays: on a fresh install every play
    // lives in the BGG cache and the local table is empty.
    val playStats: StateFlow<PlayStats?> = combine(
        sessionPlays, _players, _statsTimeRange, _statsPlayScope
    ) { plays, roster, range, scope -> StatsInputs(plays, roster, range, scope) }
        .mapLatest { inputs ->
            val scopedPlays = when (inputs.scope) {
                StatsPlayScope.ALL_PLAYS    -> inputs.plays
                StatsPlayScope.COUNTED_ONLY -> inputs.plays.filter { it.nowInStats }
            }
            computePlayStats(
                sourcePlays      = scopedPlays,
                filteredPlays     = scopedPlays.filterByTimeRange(inputs.range),
                roster            = inputs.roster,
                timeRange         = inputs.range,
                scope             = inputs.scope,
                currentPlayerName = resolveCurrentPlayerName(prefs.bggUsername, inputs.roster)
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** [onFailed] lets the Journal say so when it keeps showing the plays it already has. */
    fun fetchBggPlays(onFailed: () -> Unit = {}) {
        viewModelScope.launch {
            _bggPlaysLoading.value = true; _bggPlaysError.value = null
            val postedBeforeFetch = postedLocalPlayIds(container.canonicalCollectionStore.getLoggedPlays())
            cz.nicolsburg.boardflow.data.refreshBggPlayCache(prefs, container.canonicalCollectionStore, container.bggRepository)
                .onSuccess { rawPlays ->
                    val reconciled = reconcileSessionMetadataForRemote(rawPlays)
                    container.canonicalCollectionStore.saveBggPlaysCache(reconciled)
                    val withMemory = container.canonicalCollectionStore.getBggPlaysCache()
                    _bggPlays.value = mergeBggPlayLists(withMemory)
                    seedRosterFromBggHistoryIfEmpty(_bggPlays.value)
                    reconcilePendingLocalPlays(_bggPlays.value)
                    pruneLocalPlaysDeletedOnBgg(rawPlays, postedBeforeFetch)
                    _bggPlaysCacheAgeMinutes.value = container.canonicalCollectionStore.getBggPlaysCacheAgeMinutes()
                    fetchMissingHistoryThumbnails()
                }
                .onFailure { _bggPlaysError.value = it.message; onFailed() }
            _bggPlaysLoading.value = false
        }
    }

    fun loadCachedBggPlays() {
        viewModelScope.launch {
            val cached = container.canonicalCollectionStore.getBggPlaysCache()
            val reconciled = reconcileSessionMetadataForRemote(cached)
            if (reconciled != cached) {
                container.canonicalCollectionStore.saveBggPlaysCache(reconciled)
            }
            _bggPlaysCacheAgeMinutes.value = container.canonicalCollectionStore.getBggPlaysCacheAgeMinutes()
            if (reconciled.isNotEmpty()) {
                _bggPlays.value = mergeBggPlayLists(_bggPlays.value, reconciled)
                seedRosterFromBggHistoryIfEmpty(_bggPlays.value)
                reconcilePendingLocalPlays(_bggPlays.value)
                fetchMissingHistoryThumbnails()
            }
        }
    }
    fun isBggPlaysCacheStale(): Boolean = _bggPlaysCacheAgeMinutes.value > 4 * 60
    fun bggPlaysCacheAgeLabel(): String {
        val minutes = _bggPlaysCacheAgeMinutes.value
        return when { minutes == Long.MAX_VALUE -> ""; minutes < 60 -> "updated ${minutes}m ago"; else -> "updated ${minutes / 60}h ago" }
    }

    // --- Thumbnail cache for non-collection games in play history ---
    private val _historyThumbnailCache = MutableStateFlow<Map<Int, String?>>(emptyMap())
    val historyThumbnailCache: StateFlow<Map<Int, String?>> = _historyThumbnailCache.asStateFlow()

    fun loadHistoryThumbnailCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val cached = container.canonicalCollectionStore.getThumbnailCache()
            _historyThumbnailCache.value = cached.mapValues { it.value.second }
        }
    }

    fun fetchMissingHistoryThumbnails() {
        if (!container.isOnline()) return
        viewModelScope.launch(Dispatchers.IO) {
            val collectionIds = _allGames.value.map { it.id }.toSet()
            val cachedIds = container.canonicalCollectionStore.getThumbnailCacheGameIds().toSet()
            val missingIds = (_playHistory.value + _bggPlays.value)
                .map { it.gameId }
                .filter { it != 0 && it !in collectionIds && it !in cachedIds }
                .distinct()
                .map { it.toString() }
            if (missingIds.isEmpty()) return@launch
            try {
                val client = BggApiClient(BuildConfig.BGG_XML_API_TOKEN)
                val details = client.fetchThingDetails(missingIds)
                container.canonicalCollectionStore.saveBggGameDetails(details.values)
                withContext(Dispatchers.Main) { rememberExpansionBaseGames(details.values) }
                val toSave = details.entries
                    .mapNotNull { (idStr, detail) -> idStr.toIntOrNull()?.let { id -> id to (detail.name to detail.thumbnailUrl) } }
                    .toMap()
                container.canonicalCollectionStore.saveThumbnailCache(toSave)
                val updated = container.canonicalCollectionStore.getThumbnailCache()
                _historyThumbnailCache.value = updated.mapValues { it.value.second }
            } catch (e: Exception) {
                Log.w("AppViewModel", "fetchMissingHistoryThumbnails failed: ${e.message}")
            }
        }
    }

    private fun addOptimisticBggPlays(plays: List<LoggedPlay>) {
        if (plays.isEmpty()) return
        viewModelScope.launch {
            val reconciled = reconcileSessionMetadataForRemote(plays)
            _bggPlays.value = mergeBggPlayLists(reconciled, _bggPlays.value)
            container.canonicalCollectionStore.saveBggPlaysCache(_bggPlays.value)
            reconcilePendingLocalPlays(_bggPlays.value)
            _bggPlaysCacheAgeMinutes.value = 0L
        }
    }

    private suspend fun reconcileSessionMetadataForRemote(remote: List<LoggedPlay>): List<LoggedPlay> {
        if (remote.isEmpty()) return remote
        val localKnown = container.canonicalCollectionStore.getLoggedPlays()
            .filter { !it.sessionId.isNullOrBlank() || it.playedAt != null }
        val cachedKnown = container.canonicalCollectionStore.getBggPlaysCache()
            .filter { !it.sessionId.isNullOrBlank() || it.playedAt != null }
        val inMemoryKnown = _bggPlays.value.filter { !it.sessionId.isNullOrBlank() || it.playedAt != null }
        val known = (localKnown + cachedKnown + inMemoryKnown)
            .distinctBy { "${it.id}||${it.signatureKey()}" }

        if (known.isEmpty()) return remote

        val signatureMatches = known.groupBy { it.signatureKey() }
        val correlationMatches = known.groupBy { it.historyCorrelationKey() }

        fun preferredCandidate(candidates: List<LoggedPlay>): LoggedPlay? =
            candidates.maxWithOrNull(
                compareBy<LoggedPlay>(
                    { if (!it.sessionId.isNullOrBlank()) 1 else 0 },
                    { if (it.playedAt != null) 1 else 0 },
                    { if (it.postedToBgg) 1 else 0 },
                    { if (!it.id.isLikelyLocalUuid()) 1 else 0 }
                )
            )

        return remote.map { play ->
            val candidate = preferredCandidate(signatureMatches[play.signatureKey()].orEmpty())
                ?: preferredCandidate(correlationMatches[play.historyCorrelationKey()].orEmpty())
                ?: return@map play
            if (play.sessionId == candidate.sessionId && play.playedAt == candidate.playedAt) {
                play
            } else {
                play.copy(
                    sessionId = play.sessionId ?: candidate.sessionId,
                    playedAt = play.playedAt ?: candidate.playedAt
                )
            }
        }
    }

    private suspend fun reconcilePendingLocalPlays(remote: List<LoggedPlay>) {
        if (remote.isEmpty()) return
        val local = container.canonicalCollectionStore.getLoggedPlays()
        // One to one: a second, identical play logged offline is not the posted copy of the first.
        val copies = matchLocalCopies(local, remote) { !it.postedToBgg }
        val pendingMatches = local.mapNotNull { play -> copies[play.id]?.let { play to it } }
        if (pendingMatches.isEmpty()) return
        pendingMatches.forEach { (play, remoteMatch) ->
            promoteLoggedPlayToPosted(play, remoteMatch.id, play.players)
        }
        _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
    }

    // After a full BGG play refresh, remove local plays that carry a real BGG ID but no
    // longer exist on BGG — they were deleted externally (e.g. via the BGG website).
    // [postedBeforeFetch] is postedLocalPlayIds() taken before the fetch began, so a play posted while
    // the fetch was running is not mistaken for a deleted one.
    private suspend fun pruneLocalPlaysDeletedOnBgg(freshBggPlays: List<LoggedPlay>, postedBeforeFetch: Set<String>) {
        val local = container.canonicalCollectionStore.getLoggedPlays()
        val pruned = localPlaysDeletedOnBgg(local, freshBggPlays, postedBeforeFetch)
        if (pruned.isEmpty()) return
        pruned.forEach { container.canonicalCollectionStore.deleteLoggedPlay(it.id) }
        _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
    }

    fun deleteBggPlay(play: LoggedPlay, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!isOnline()) { onError("Go online to delete plays from BGG"); return }
        val creds = prefs.getCredentials() ?: run { onError("BGG credentials not set"); return }
        val username = prefs.bggUsername.trim()
        if (username.isBlank()) { onError("BGG username not set"); return }

        // Optimistic removal: remove from both in-memory state flows immediately so the UI
        // updates without waiting for the BGG network round-trip.
        // Only this play goes: an identical play (same game, day, players and result) is another play.
        val deletedPlay = _bggPlays.value.firstOrNull { it.id == play.id }
            ?: _bggPlays.value.firstOrNull { play.id.isLikelyLocalUuid() && it.signatureKey() == play.signatureKey() }
            ?: play
        _bggPlays.value = _bggPlays.value.filterNot { it.id == play.id || it.id == deletedPlay.id }
        val localCopyIds = matchLocalCopies(_playHistory.value, listOf(deletedPlay)) { it.id.isLikelyLocalUuid() }.keys +
            play.id + deletedPlay.id
        _playHistory.value = _playHistory.value.filter { local -> local.id !in localCopyIds }
        clearActiveSessionIfMatchingPlay(deletedPlay)
        onSuccess()

        viewModelScope.launch {
            suspend fun restore() {
                deletedPlay?.let { _bggPlays.value = listOf(it) + _bggPlays.value }
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            }

            container.bggRepository.login(creds).onFailure {
                restore()
                _bggDeleteError.value = it.message ?: "Login failed"
                return@launch
            }

            val remotePlayId = if (play.id.isLikelyLocalUuid()) {
                resolveBggPlayIdForEdit(play)
            } else {
                play.id
            }
            if (remotePlayId == null) {
                restore()
                _bggDeleteError.value =
                    "BoardFlow couldn't find the matching BGG play to delete. Refresh BGG history and try again."
                return@launch
            }

            val deleteResult = container.bggRepository.deletePlay(remotePlayId)

            // If delete "failed" with an unexpected-response error, the play may have already
            // been deleted on BGG externally. Verify by re-fetching and treat as success if gone.
            if (deleteResult.isFailure) {
                val mightBeAlreadyGone = deleteResult.exceptionOrNull()?.message
                    ?.contains("Unexpected BGG confirm-delete") == true
                if (mightBeAlreadyGone) {
                    val postedBeforeFetch = postedLocalPlayIds(container.canonicalCollectionStore.getLoggedPlays())
                    container.bggRepository.getPlays(username)
                        .onSuccess { refreshed ->
                            if (!refreshed.any { it.id == remotePlayId }) {
                                val reconciled = reconcileSessionMetadataForRemote(refreshed)
                                container.canonicalCollectionStore.saveBggPlaysCache(reconciled)
                                _bggPlays.value = container.canonicalCollectionStore.getBggPlaysCache()
                                removeLocalCopyOfDeletedBggPlay(remotePlayId, deletedPlay)
                                pruneLocalPlaysDeletedOnBgg(refreshed, postedBeforeFetch)
                                _bggPlaysCacheAgeMinutes.value = 0L
                                return@launch
                            }
                        }
                }
                restore()
                _bggDeleteError.value = deleteResult.exceptionOrNull()?.message ?: "Failed to delete play"
                return@launch
            }

            // Delete accepted — refresh cache and clean up local DB copies.
            val postedBeforeFetch = postedLocalPlayIds(container.canonicalCollectionStore.getLoggedPlays())
            container.bggRepository.getPlays(username)
                .onSuccess { refreshed ->
                    val reconciled = reconcileSessionMetadataForRemote(refreshed)
                    container.canonicalCollectionStore.saveBggPlaysCache(reconciled)
                    _bggPlays.value = container.canonicalCollectionStore.getBggPlaysCache()
                    removeLocalCopyOfDeletedBggPlay(remotePlayId, deletedPlay)
                    pruneLocalPlaysDeletedOnBgg(refreshed, postedBeforeFetch)
                    _bggPlaysCacheAgeMinutes.value = 0L
                }
        }
    }

    fun savePlayMemory(
        play: LoggedPlay,
        memory: SessionMemory,
        presetMoods: List<String>,
        onMemoryUpdated: (SessionMemory) -> Unit = {}
    ) {
        viewModelScope.launch {
            @Suppress("NAME_SHADOWING")
            val play = currentPlayFor(play)
            val plan = container.chronicleService.plan(play, memory, play.memory)
            reconcileChronicleGeneration(play.id, if (plan.needsGeneration) plan.sourceKey else null)
            val plannedMemory = plan.memory
            persistMemoryUpdate(play, plannedMemory, presetMoods)
            onMemoryUpdated(plannedMemory)
            if (_chronicleEnabled.value && plan.needsGeneration) {
                if (tryReserveChronicleGeneration(play.id, plan.sourceKey)) {
                    launchChronicleGeneration(
                        play = play.copy(memory = plannedMemory),
                        plan = plan,
                        onMemoryUpdated = onMemoryUpdated
                    )
                }
            }
        }
    }

    fun ensureChronicleForPlay(
        play: LoggedPlay,
        onMemoryUpdated: (SessionMemory) -> Unit = {}
    ) {
        if (!_chronicleEnabled.value) return
        val memory = play.memory ?: return

        val plan = container.chronicleService.plan(play, memory, play.memory)
        if (!plan.needsGeneration || plan.sourceKey == null) return
        if (!tryReserveChronicleGeneration(play.id, plan.sourceKey)) return
        launchChronicleGeneration(play = play, plan = plan, onMemoryUpdated = onMemoryUpdated)
    }

    private suspend fun persistMemoryUpdate(
        play: LoggedPlay,
        memory: SessionMemory,
        presetMoods: List<String>
    ) {
        persistMemoryOverlay(play.id, memory)
        memory.moods.forEach { addCustomMoodIfNew(it, presetMoods) }
        if (memory.moods.isNotEmpty()) {
            prefs.recordMoodsUsed(memory.moods)
            _moodUsageOrder.value = prefs.getMoodUsageOrder()
        }

        val moodText = memory.moods.filter { it.isNotBlank() }.joinToString(", ")
        val newComments = buildMemoryComments(play.comments, moodText, memory.quote.trim())
        if (newComments != play.comments) {
            container.canonicalCollectionStore.updateLoggedPlay(play.id) { it.copy(comments = newComments) }
            if (play.postedToBgg) syncMoodToBgg(play, newComments)
        }

        _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
        val cached = container.canonicalCollectionStore.getBggPlaysCache()
        if (cached.isNotEmpty()) _bggPlays.value = cached
    }

    private suspend fun persistMemoryOverlay(playId: String, memory: SessionMemory) {
        container.canonicalCollectionStore.savePlayMemory(playId, memory)
    }

    private fun reconcileChronicleGeneration(playId: String, desiredSourceKey: String?) {
        synchronized(chronicleGenerationLock) {
            val currentSourceKey = chronicleInFlightSourceKeys[playId]
            if (desiredSourceKey == currentSourceKey) return
            chronicleJobs.remove(playId)?.cancel()
            chronicleInFlightSourceKeys.remove(playId)
            _chroniclePendingPlayIds.value = _chroniclePendingPlayIds.value - playId
        }
    }

    private fun tryReserveChronicleGeneration(playId: String, sourceKey: String?): Boolean {
        if (sourceKey == null) return false
        synchronized(chronicleGenerationLock) {
            val currentSourceKey = chronicleInFlightSourceKeys[playId]
            // Reject if this sourceKey is already reserved or in-flight, regardless of whether
            // the job coroutine has launched yet (prevents the race between ensureChronicle and savePlayMemory).
            if (currentSourceKey == sourceKey) return false
            chronicleInFlightSourceKeys[playId] = sourceKey
            return true
        }
    }

    private fun launchChronicleGeneration(
        play: LoggedPlay,
        plan: cz.nicolsburg.boardflow.data.chronicle.ChroniclePlan,
        onMemoryUpdated: (SessionMemory) -> Unit
    ) {
        chronicleJobs[play.id] = viewModelScope.launch {
            persistMemoryOverlay(play.id, plan.memory)
            onMemoryUpdated(plan.memory)
            _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            val cachedBeforeCompose = container.canonicalCollectionStore.getBggPlaysCache()
            if (cachedBeforeCompose.isNotEmpty()) _bggPlays.value = cachedBeforeCompose

            _chroniclePendingPlayIds.value = _chroniclePendingPlayIds.value + play.id
            val aiConfig = if (isOnline() && prefs.hasGeminiKey()) {
                val candidates = prefs.getGeminiModelCandidates(preferLite = true)
                ChronicleAiConfig(
                    apiKey = prefs.geminiApiKey,
                    modelName = candidates.first(),
                    availableModels = candidates,
                    availableApiKeys = prefs.getGeminiExtraApiKeys(),
                    onModelExhausted = { exhaustedModel -> prefs.markModelExhausted(exhaustedModel) },
                    onModelUnavailable = ::onGeminiModelUnavailable
                )
            } else {
                null
            }
            val composedMemory = runCatching {
                container.chronicleService.compose(play, plan, aiConfig)
            }.getOrElse { plan.memory }
            persistMemoryOverlay(play.id, composedMemory)
            onMemoryUpdated(composedMemory)
            _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            val cached = container.canonicalCollectionStore.getBggPlaysCache()
            if (cached.isNotEmpty()) _bggPlays.value = cached
        }.also { job ->
            job.invokeOnCompletion {
                _chroniclePendingPlayIds.value = _chroniclePendingPlayIds.value - play.id
                synchronized(chronicleGenerationLock) {
                    chronicleJobs.remove(play.id)
                    chronicleInFlightSourceKeys.remove(play.id)
                }
            }
        }
    }

    private fun buildMemoryComments(existingComments: String, moodText: String, quoteText: String): String {
        val stripped = existingComments.trimMemorySuffix()
        val lines = buildList {
            if (moodText.isNotBlank()) add("\$\$mood: $moodText")
            if (quoteText.isNotBlank()) add("\$\$quote: $quoteText")
        }
        if (lines.isEmpty()) return stripped
        val block = lines.joinToString("\n")
        return if (stripped.isBlank()) block else "$stripped\n\n$block"
    }

    private suspend fun syncMoodToBgg(play: LoggedPlay, newComments: String) {
        runCatching {
            if (!isOnline()) return
            val creds = prefs.getCredentials() ?: return
            container.bggRepository.login(creds).getOrThrow()
            val bggPlayId = resolveBggPlayIdForEdit(play) ?: return
            container.bggRepository.logPlay(
                gameId = play.gameId,
                date = LocalDate.parse(play.date),
                players = play.players,
                playerBggUsernames = buildBggUsernameMap(play.players),
                durationMinutes = play.durationMinutes,
                location = play.location,
                comments = newComments,
                quantity = play.quantity,
                incomplete = play.incomplete,
                nowInStats = play.nowInStats,
                playId = bggPlayId
            ).getOrThrow()
        }
    }

    fun deleteLocalPlay(playId: String, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            // Under the post lock: a post in flight finishes first, and a play it has just put on
            // BGG is not quietly removed here while it stays on BGG.
            val result = playPostMutex.withLock {
                runCatching {
                    val stored = container.canonicalCollectionStore.getLoggedPlays().firstOrNull { it.id == playId }
                    if (stored == null && promotedPlayIds.containsKey(playId)) {
                        _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
                        error("This play was just posted to BGG. Open it again to delete it there.")
                    }
                    val deletedPlay = stored ?: _playHistory.value.firstOrNull { it.id == playId }
                    container.canonicalCollectionStore.deleteLoggedPlay(playId)
                    _playHistory.value = _playHistory.value.filter { it.id != playId }
                    clearActiveSessionIfMatchingPlay(deletedPlay)
                }
            }
            result.onSuccess { onSuccess() }
                .onFailure { onError(it.message ?: "Failed to delete local play") }
        }
    }

    /** Puts back a local play removed with [deleteLocalPlay] (Undo). */
    fun restoreLocalPlay(play: LoggedPlay) {
        viewModelScope.launch {
            runCatching {
                container.canonicalCollectionStore.saveLoggedPlay(play)
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            }
        }
    }

    private fun clearActiveSessionIfMatchingPlay(play: LoggedPlay?) {
        val activeSessionId = _sessionContext.value?.sessionId?.takeIf { it.isNotBlank() } ?: return
        val deletedSessionId = play?.sessionId?.takeIf { it.isNotBlank() } ?: return
        if (activeSessionId == deletedSessionId) {
            clearSession()
        }
    }

    private suspend fun removeLocalCopyOfDeletedBggPlay(playId: String, deletedPlay: LoggedPlay?) {
        // The row under the BGG id, or the one local copy that never took it; not an identical other play.
        val local = container.canonicalCollectionStore.getLoggedPlays()
        val copyIds = deletedPlay
            ?.let { matchLocalCopies(local, listOf(it.copy(id = playId))) { play -> play.id.isLikelyLocalUuid() }.keys }
            .orEmpty()
        val toRemove = local.filter { localPlay -> localPlay.id == playId || localPlay.id in copyIds }
        toRemove.forEach { container.canonicalCollectionStore.deleteLoggedPlay(it.id) }
        if (toRemove.isNotEmpty()) {
            val removedIds = toRemove.mapTo(hashSetOf()) { it.id }
            _playHistory.value = _playHistory.value.filter { it.id !in removedIds }
        }
    }

    // --- Post to BGG ---
    private val _postLoading = MutableStateFlow(false)
    val postLoading: StateFlow<Boolean> = _postLoading.asStateFlow()
    private val _postResult = MutableStateFlow<String?>(null)
    val postResult: StateFlow<String?> = _postResult.asStateFlow()
    private val _pendingImportedPlay = MutableStateFlow<LoggedPlay?>(null)
    val pendingImportedPlay: StateFlow<LoggedPlay?> = _pendingImportedPlay.asStateFlow()
    private val _pendingImportedSession = MutableStateFlow<List<LoggedPlay>?>(null)
    val pendingImportedSession: StateFlow<List<LoggedPlay>?> = _pendingImportedSession.asStateFlow()

    /**
     * Saves the play locally and reports success straight away. When BGG is reachable the play is
     * then posted in the background (see [postPlaysInBackground]) and shown as posted meanwhile;
     * if that post fails it simply stays in the unposted outbox in History.
     */
    fun postPlay(date: LocalDate, durationMinutes: Int, location: String, comments: String, quantity: Int = 1, incomplete: Boolean = false, nowInStats: Boolean = true, onSuccess: (LoggedPlay, List<ChallengeProgress>) -> Unit, onError: (String) -> Unit) {
        val game = selectedGame ?: run { onError("No game selected"); return }
        val playersSnapshot = normalizePlayersForPosting(_editablePlayers.value)
        val creds = if (isOnline()) {
            prefs.getCredentials() ?: run { onError("BGG credentials not set"); return }
        } else {
            null
        }
        playersSnapshot.forEach { recordPlayerName(it.name) }
        viewModelScope.launch {
            val playedAt = System.currentTimeMillis()
            val session = resolveSessionForNewPlay(date, location, playedAt)
            val extras = _additionalGames.value; _additionalGames.value = emptyList()
            val plays = (listOf(game) + extras).map { loggedGame ->
                LoggedPlay(
                    id = UUID.randomUUID().toString(),
                    gameId = loggedGame.id,
                    gameName = loggedGame.name,
                    date = date.toString(),
                    playedAt = playedAt,
                    sessionId = session.id,
                    players = playersSnapshot,
                    durationMinutes = durationMinutes,
                    location = location,
                    postedToBgg = false,
                    comments = comments,
                    quantity = quantity,
                    incomplete = incomplete,
                    nowInStats = nowInStats
                )
            }.let { logged ->
                // An expansion logged with its base game is a second BGG play of the same sitting;
                // keep it out of BGG win stats unless the user wants it counted.
                ExpansionPlays.link(logged, _collectionItems.value.expansionGameIds(), _expansionBaseGames.value).map { play ->
                    val counted = if (play.expansionOf != null) nowInStats && prefs.expansionPlaysInWinStats else play.nowInStats
                    play.copy(nowInStats = counted, expansionOf = null, expansions = emptyList())
                }
            }
            plays.forEach { container.canonicalCollectionStore.saveLoggedPlay(it) }
            val mainPlay = plays.first()
            if (creds != null) _expectedPostedPlayIds.value = _expectedPostedPlayIds.value + plays.map { it.id }
            saveSession(session.id, session.startedAt, game, playersSnapshot, location, playedAt, session.title)
            prefs.addRecentGame(game)
            _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            val challengeProgressAfter = getChallengeProgressList()
            savePlayerHintsFromCurrentPlay()
            stampPlayerLastPlayed(playersSnapshot, playedAt)
            cancelBackgroundRetry()
            _logPlayHasUnsavedChanges.value = false
            stopPlayTimer()
            onSuccess(if (creds != null) mainPlay.copy(postedToBgg = true) else mainPlay, challengeProgressAfter)
            if (creds != null) postPlaysInBackground(plays.map { it.id }, creds)
            else container.scheduleUnpostedPlayPost()
        }
    }

    // Play posts run one at a time, so a "post all" started during a background post waits and
    // then no longer sees the plays that post has just promoted.
    // Shared with BggPlayPostWorker, which posts unposted plays when the network comes back.
    private val playPostMutex = PlayPostLock.mutex

    // Local play id -> the BGG id it was promoted to, for callers still holding the local copy.
    private val promotedPlayIds = PlayPostLock.promotedIds

    init {
        viewModelScope.launch {
            container.scoreSheetRepository.load()
            // Shared sheets and fixes from the repo's catalog, at most once a day.
            container.scoreSheetRepository.refreshCatalog(isOnline())
        }
        // Widgets read the stored plays: redraw them when a play is saved, edited or deleted instead of
        // leaving them on their own timer. The pause lets a burst of changes settle into one redraw.
        viewModelScope.launch {
            _playHistory.drop(1).collectLatest {
                delay(1_500)
                container.refreshWidgets()
            }
        }
        // The worker posted plays while the app is open: show them as posted straight away.
        viewModelScope.launch {
            PlayPostLock.postedInBackground.collect {
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            }
        }
    }

    /**
     * Posts locally saved plays to BGG without holding the UI. The ids must already be in
     * [_expectedPostedPlayIds]; they leave it when the attempt ends, at which point a play that
     * could not be posted shows up as unposted again.
     */
    private fun postPlaysInBackground(playIds: List<String>, creds: BggCredentials) {
        viewModelScope.launch {
            var failed = 0
            playPostMutex.lock()
            try {
                val loggedIn = container.bggRepository.login(creds).isSuccess
                playIds.forEach { playId -> if (!loggedIn || !postLocalPlay(playId)) failed++ }
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
            } finally {
                playPostMutex.unlock()
                _expectedPostedPlayIds.value = _expectedPostedPlayIds.value - playIds.toSet()
            }
            if (failed > 0) {
                _postResult.value = "Saved locally. $failed play(s) could not be posted to BGG yet. They will be posted when BGG can be reached, or post them from History."
                container.scheduleUnpostedPlayPost()
            }
        }
    }

    /** Posts one unposted local play. Needs a prior login and [playPostMutex]; false if BGG refused it. */
    private suspend fun postLocalPlay(playId: String): Boolean {
        val store = container.canonicalCollectionStore
        val play = store.getLoggedPlays().firstOrNull { it.id == playId } ?: return true
        if (play.postedToBgg) return true
        val players = normalizePlayersForPosting(play.players)
        // A play imported with a date that is not a date stays unposted; it must not stop the others.
        val date = play.date.toFlexibleLocalDateOrNull() ?: return false
        val savedPlayId = container.bggRepository.logPlay(gameId = play.gameId, date = date, players = players, playerBggUsernames = buildBggUsernameMap(players), durationMinutes = play.durationMinutes, location = play.location, comments = play.comments, quantity = play.quantity, incomplete = play.incomplete, nowInStats = play.nowInStats)
            .getOrElse { return false }
        // Moods or a quote may have been added while the post was in flight, so promote the
        // play as it is now and carry its memory over to the BGG id.
        val fresh = store.getLoggedPlays().firstOrNull { it.id == playId } ?: play
        promoteLoggedPlayToPosted(fresh, savedPlayId, players)
        val postedId = savedPlayId ?: playId
        if (postedId != playId) {
            fresh.memory?.let { store.savePlayMemory(postedId, it) }
            promotedPlayIds[playId] = postedId
        }
        val posted = fresh.copy(id = postedId, players = players, postedToBgg = true)
        addOptimisticBggPlays(listOf(posted))
        if (fresh.comments != play.comments) syncMoodToBgg(posted, fresh.comments)
        return true
    }

    /** The stored version of a local play, following its id if a background post has promoted it. */
    private suspend fun currentPlayFor(play: LoggedPlay): LoggedPlay {
        if (!play.id.isLikelyLocalUuid()) return play
        val id = promotedPlayIds[play.id] ?: play.id
        return container.canonicalCollectionStore.getLoggedPlays().firstOrNull { it.id == id } ?: play
    }

    private suspend fun resolveSessionForNewPlay(date: LocalDate, location: String, playedAt: Long): PlaySession {
        val activeContext = _sessionContext.value?.takeIf { it.isActive() }
        val sessionId = activeContext?.sessionId ?: UUID.randomUUID().toString()
        val startedAt = activeContext?.startedAt ?: playedAt
        val session = PlaySession(
            id = sessionId,
            startedAt = startedAt,
            endedAt = playedAt,
            sessionDate = date.toString(),
            location = location,
            title = activeContext?.title.orEmpty()
        )
        container.canonicalCollectionStore.savePlaySession(session)
        return session
    }

    private fun buildBggUsernameMap(players: List<PlayerResult>): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        players.forEachIndexed { index, pr ->
            val match = resolveRosterPlayer(pr.name) ?: return@forEachIndexed
            if (match.bggUsername.isNotBlank()) result[index] = match.bggUsername
        }
        return result
    }

    // --- Edit existing play ---
    private val _editPlayLoading = MutableStateFlow(false)
    val editPlayLoading: StateFlow<Boolean> = _editPlayLoading.asStateFlow()

    fun editPlay(
        play: LoggedPlay,
        date: String,
        durationMinutes: Int,
        location: String,
        comments: String,
        players: List<PlayerResult>,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
        // The expansions played with it after the edit; null leaves them as they are.
        expansions: List<BggGame>? = null
    ) {
        // The expansion plays of this sitting take the same edits, so they stay one sitting.
        // Expansions taken off the play lose their play; new ones get one with the edited result.
        val attached = historyPlays.value.filter { it.expansionOf == play.id }
        val keptIds = expansions?.mapTo(hashSetOf()) { it.id }
        attached.forEach { expansionPlay ->
            if (keptIds != null && expansionPlay.gameId !in keptIds) {
                if (expansionPlay.postedToBgg) deleteBggPlay(expansionPlay) else deleteLocalPlay(expansionPlay.id)
            } else {
                editPlay(expansionPlay, date, durationMinutes, location, comments, players, onSuccess = {}, onError = {})
            }
        }
        val added = expansions.orEmpty().filter { expansion -> attached.none { it.gameId == expansion.id } }
        val normalizedPlayers = normalizePlayersForPosting(players)
        val resolvedDate = date.toFlexibleLocalDateOrNull()
            ?: play.date.toFlexibleLocalDateOrNull()
            ?: LocalDate.now()
        val normalizedDate = resolvedDate.toString()
        val memory = play.memory
        val moodText = memory?.moods?.filter { it.isNotBlank() }?.joinToString(", ") ?: ""
        val quoteText = memory?.quote?.trim() ?: ""
        val finalComments = buildMemoryComments(comments, moodText, quoteText)
        val updatedPlay = play.copy(
            date = normalizedDate,
            durationMinutes = durationMinutes,
            location = location,
            comments = finalComments,
            players = normalizedPlayers
        )

        // Optimistic in-memory update so UI reflects changes immediately.
        val editedBggId = _bggPlays.value.firstOrNull { it.id == play.id }?.id
            ?: _bggPlays.value.firstOrNull { play.id.isLikelyLocalUuid() && it.signatureKey() == play.signatureKey() }?.id
        _bggPlays.value = _bggPlays.value.map { if (it.id == editedBggId) updatedPlay else it }
        _playHistory.value = _playHistory.value.map { if (it.id == play.id) updatedPlay else it }

        viewModelScope.launch {
            // Persist to local DB.
            runCatching {
                container.canonicalCollectionStore.updateLoggedPlay(play.id) {
                    it.copy(
                        date = normalizedDate,
                        durationMinutes = durationMinutes,
                        location = location,
                        comments = finalComments,
                        players = normalizedPlayers
                    )
                }
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
                normalizedPlayers.forEach { recordPlayerName(it.name) }
            }.onFailure { e ->
                // Revert optimistic update on local DB failure.
                _bggPlays.value = _bggPlays.value.map { if (it.id == updatedPlay.id) play else it }
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
                onError(e.message ?: "Failed to update play")
                return@launch
            }

            if (added.isNotEmpty()) addExpansionPlays(updatedPlay, added)
            onSuccess()

            // BGG sync runs in the background — the dialog is already closed.
            if (!play.postedToBgg) return@launch
            if (!isOnline()) {
                _bggEditError.value = "Play updated locally. Connect to BGG to sync."
                return@launch
            }
            val creds = prefs.getCredentials() ?: run {
                _bggEditError.value = "BGG credentials not set. Local changes saved."
                return@launch
            }
            runCatching {
                container.bggRepository.login(creds).getOrThrow()
                val bggPlayId = resolveBggPlayIdForEdit(play)
                if (bggPlayId == null) {
                    _bggEditError.value =
                        "Play updated locally, but BoardFlow couldn't find the matching BGG play to sync. Refresh BGG history and try again."
                    return@launch
                }
                val savedPlayId = container.bggRepository.logPlay(
                    gameId = play.gameId,
                    date = resolvedDate,
                    players = normalizedPlayers,
                    playerBggUsernames = buildBggUsernameMap(normalizedPlayers),
                    durationMinutes = durationMinutes,
                    location = location,
                    comments = finalComments,
                    quantity = play.quantity,
                    incomplete = play.incomplete,
                    nowInStats = play.nowInStats,
                    playId = bggPlayId
                ).getOrThrow()
                updateCachedBggPlay(play, updatedPlay.copy(id = savedPlayId ?: bggPlayId, postedToBgg = true))
            }.onFailure { e ->
                _bggEditError.value = e.message ?: "BGG sync failed. Local changes saved."
            }
        }
    }

    /**
     * New plays of [expansions] for the sitting of [basePlay] (same date, players, scores,
     * length and location), saved locally and posted like a new play. They follow the
     * "Expansion plays in BGG win stats" setting.
     */
    private suspend fun addExpansionPlays(basePlay: LoggedPlay, expansions: List<BggGame>) {
        val store = container.canonicalCollectionStore
        val plays = expansions.map { expansion ->
            basePlay.copy(
                id = UUID.randomUUID().toString(),
                gameId = expansion.id,
                gameName = expansion.name,
                postedToBgg = false,
                comments = "",
                memory = null,
                nowInStats = basePlay.nowInStats && prefs.expansionPlaysInWinStats,
                expansionOf = null,
                expansions = emptyList()
            )
        }
        plays.forEach { store.saveLoggedPlay(it) }
        _playHistory.value = store.getLoggedPlays()
        val creds = if (isOnline()) prefs.getCredentials() else null
        if (creds != null) {
            _expectedPostedPlayIds.value = _expectedPostedPlayIds.value + plays.map { it.id }
            postPlaysInBackground(plays.map { it.id }, creds)
        } else {
            container.scheduleUnpostedPlayPost()
        }
    }

    private suspend fun resolveBggPlayIdForEdit(play: LoggedPlay): String? {
        if (!play.id.isLikelyLocalUuid()) return play.id

        val originalSignature = play.signatureKey()
        val originalCorrelation = play.historyCorrelationKey()
        val cachedMatch = (_bggPlays.value + container.canonicalCollectionStore.getBggPlaysCache())
            .firstOrNull {
                !it.id.isLikelyLocalUuid() && (
                    it.signatureKey() == originalSignature ||
                        it.historyCorrelationKey() == originalCorrelation
                    )
            }
        if (cachedMatch != null) return cachedMatch.id

        val username = prefs.bggUsername.trim()
        if (username.isBlank()) return null

        val refreshed = container.bggRepository.getPlays(username).getOrNull() ?: return null
        if (refreshed.isNotEmpty()) {
            val reconciled = reconcileSessionMetadataForRemote(refreshed)
            container.canonicalCollectionStore.saveBggPlaysCache(reconciled)
            val withMemory = container.canonicalCollectionStore.getBggPlaysCache()
            _bggPlays.value = mergeBggPlayLists(withMemory, _bggPlays.value)
            _bggPlaysCacheAgeMinutes.value = 0L
        }

        return refreshed.firstOrNull {
            !it.id.isLikelyLocalUuid() && (
                it.signatureKey() == originalSignature ||
                    it.historyCorrelationKey() == originalCorrelation
                )
        }?.id
    }

    private suspend fun updateCachedBggPlay(originalPlay: LoggedPlay, updatedPlay: LoggedPlay) {
        val originalSignature = originalPlay.signatureKey()
        val cached = container.canonicalCollectionStore.getBggPlaysCache()
        // A play with a BGG id is replaced by id alone, so an identical other play is left as it is.
        val bySignature = originalPlay.id.isLikelyLocalUuid()
        fun isOriginal(play: LoggedPlay) =
            play.id == originalPlay.id || play.id == updatedPlay.id || (bySignature && play.signatureKey() == originalSignature)
        val remoteWithoutOriginal = _bggPlays.value.filterNot(::isOriginal)
        val cachedWithoutOriginal = cached.filterNot(::isOriginal)
        val merged = mergeBggPlayLists(listOf(updatedPlay), remoteWithoutOriginal, cachedWithoutOriginal)
        val reconciled = reconcileSessionMetadataForRemote(merged)
        _bggPlays.value = reconciled
        container.canonicalCollectionStore.saveBggPlaysCache(reconciled)
        _bggPlaysCacheAgeMinutes.value = 0L
    }

    private suspend fun promoteLoggedPlayToPosted(
        originalPlay: LoggedPlay,
        remotePlayId: String?,
        normalizedPlayers: List<PlayerResult>
    ) {
        val updatedPlay = originalPlay.copy(
            id = remotePlayId ?: originalPlay.id,
            players = normalizedPlayers,
            postedToBgg = true
        )
        container.canonicalCollectionStore.saveLoggedPlay(updatedPlay)
        if (updatedPlay.id != originalPlay.id) {
            container.canonicalCollectionStore.deleteLoggedPlay(originalPlay.id)
        }
    }

    // --- Export / Import ---
    /** The backup document. Reads the whole database, so it runs off the main thread. */
    suspend fun exportData(includeSensitiveData: Boolean = false): String = withContext(Dispatchers.IO) {
        val store = container.canonicalCollectionStore
        val collection = store.getAllGames()
        val loggedPlays = store.getLoggedPlays()
        val bggPlays = store.getBggPlaysCache()
        val players = store.getPlayers()
        val challenges = store.getChallenges()
        val gameHints = store.getGameRecognitionHints()
        val playerHints = store.getPlayerRecognitionHints()
        val userGuides = container.setupGuideRepository.userGuidesJson()
        val userSheets = container.scoreSheetRepository.exportJson()
        val noSheetMarks = container.scoreSheetRepository.exportNoSheetMarks()
        prefs.exportAll(
            includeSensitiveData = includeSensitiveData,
            collectionSnapshot = collection,
            loggedPlays = loggedPlays,
            cachedBggPlays = bggPlays,
            players = players,
            challenges = challenges,
            recognitionHints = gameHints,
            playerRecognitionHints = playerHints,
            setupGuides = userGuides,
            scoreSheets = userSheets,
            scoreSheetsNotNeeded = noSheetMarks
        )
    }

    // --- Sync unposted plays ---
    private val _postingPlayId = MutableStateFlow<String?>(null)
    val postingPlayId: StateFlow<String?> = _postingPlayId.asStateFlow()
    private val _syncingUnpostedPlays = MutableStateFlow(false)
    val syncingUnpostedPlays: StateFlow<Boolean> = _syncingUnpostedPlays.asStateFlow()

    fun postSinglePlay(playId: String) {
        if (!isOnline()) return
        val creds = prefs.getCredentials() ?: return
        _expectedPostedPlayIds.value = _expectedPostedPlayIds.value + playId
        postPlaysInBackground(listOf(playId), creds)
    }

    fun syncUnpostedPlays() {
        if (!isOnline()) return
        val creds = prefs.getCredentials() ?: return
        viewModelScope.launch {
            val unposted = container.canonicalCollectionStore.getLoggedPlays()
                .filter { !it.postedToBgg && it.id !in _expectedPostedPlayIds.value }
                .map { it.id }
            if (unposted.isEmpty()) return@launch
            Log.i(TAG_AUTO_SWITCH, "Syncing ${unposted.size} unposted play(s) to BGG")
            _expectedPostedPlayIds.value = _expectedPostedPlayIds.value + unposted
            postPlaysInBackground(unposted, creds)
        }
    }

    /**
     * Restores a backup. [onResult] gets null when it worked, or what was wrong with the file; a file
     * that cannot be read changes nothing. Sections the backup does not have are left as they are.
     */
    fun importData(json: String, onResult: (error: String?) -> Unit = {}) {
        viewModelScope.launch {
            val imported = try {
                prefs.importAll(json)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(e.message ?: "This file could not be read.")
                return@launch
            }
            val importedCollection = imported.collectionSnapshot
            if (importedCollection == null) {
                // The backup has no collection: keep the current one.
            } else if (importedCollection.isEmpty()) {
                container.canonicalCollectionStore.clearAllGames()
                container.canonicalCollectionStore.clearSleeveTracking()
                _allGames.value = emptyList()
                _searchResults.value = _recentGames.value
                _collectionLoaded.value = false
            } else {
                container.canonicalCollectionStore.replaceAllGames(importedCollection)
                container.canonicalCollectionStore.replaceSleeveTrackingFromGames(importedCollection)
                updateFromCollection(importedCollection)
            }
            val store = container.canonicalCollectionStore
            imported.loggedPlays?.let { plays ->
                store.replaceLoggedPlays(plays)
                _playHistory.value = plays
            }
            imported.cachedBggPlays?.let { plays ->
                store.saveBggPlaysCache(plays)
                _bggPlays.value = mergeBggPlayLists(plays)
                _bggPlaysCacheAgeMinutes.value = store.getBggPlaysCacheAgeMinutes()
            }
            if (imported.loggedPlays != null || imported.cachedBggPlays != null) {
                // Memories ride on the plays; a section the backup lacks keeps the memories it has now.
                store.replaceAllPlayMemories(
                    (imported.loggedPlays ?: store.getLoggedPlays()) + (imported.cachedBggPlays ?: store.getBggPlaysCache())
                )
            }
            if (imported.players.isNotEmpty())
                container.canonicalCollectionStore.replacePlayers(imported.players)
            if (imported.challenges.isNotEmpty())
                container.canonicalCollectionStore.replaceChallenges(imported.challenges)
            if (imported.gameRecognitionHints.isNotEmpty())
                container.canonicalCollectionStore.replaceGameRecognitionHints(imported.gameRecognitionHints)
            if (imported.playerRecognitionHints.isNotEmpty())
                container.canonicalCollectionStore.replacePlayerRecognitionHints(imported.playerRecognitionHints)
            imported.setupGuides?.let { container.setupGuideRepository.restoreUserGuides(it) }
            imported.scoreSheets?.let { container.scoreSheetRepository.importJson(it) }
            imported.scoreSheetsNotNeeded?.let { container.scoreSheetRepository.importNoSheetMarks(it) }

            try {
                _statsPlayScope.value = StatsPlayScope.valueOf(prefs.statsPlayScope)
            } catch (_: Exception) {
                _statsPlayScope.value = StatsPlayScope.ALL_PLAYS
            }
            _recommendationsEnabled.value = prefs.recommendationsEnabled
            _chronicleEnabled.value = prefs.chronicleEnabled
            _showPlayerAvatarsInPlays.value = prefs.showPlayerAvatarsInPlays
            _expansionPlaysInWinStats.value = prefs.expansionPlaysInWinStats
            try {
                _sleevePreferredManufacturer.value = SleeveManufacturer.valueOf(prefs.sleevePreferredManufacturer)
            } catch (_: Exception) {
                _sleevePreferredManufacturer.value = SleeveManufacturer.AUTO
            }
            _moodUsageOrder.value = prefs.getMoodUsageOrder()
            loadPlayers()
            loadRecentGames()
            loadChallenges()
            onResult(null)
        }
    }

    /**
     * The form is opening the scanner. Drop the manual placeholder so the scanner waits for
     * a real result, but keep the players already entered.
     */
    fun prepareScanFromLogPlay() {
        cancelScan()
        cancelBackgroundRetry()
        _extractedPlay.value = null
        _scanError.value = null
    }

    fun setExtractedPlayManual() {
        _extractedPlay.value = ExtractedPlay(players = emptyList(), rawText = "Manual entry", date = java.time.LocalDate.now().toString())
    }

    fun clearExtractedPlay() {
        cancelScan()
        cancelBackgroundRetry()
        _extractedPlay.value = null
        _editablePlayers.value = emptyList()
        _additionalGames.value = emptyList()
        _scanError.value = null
        _gameCandidates.value = emptyList()
        _scanRecognitionResult.value = null
        _originalScannedNames = emptyList()
        clearQuickScanCorrectionMode("log play flow cleared")
    }

    fun setPendingImportedPlay(play: LoggedPlay) {
        _pendingImportedPlay.value = play
    }

    fun clearPendingImportedPlay() {
        _pendingImportedPlay.value = null
    }

    fun saveImportedPlay(play: LoggedPlay, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            runCatching {
                val normalizedPlayers = normalizePlayersForPosting(play.players)
                normalizedPlayers.forEach { recordPlayerName(it.name) }
                container.canonicalCollectionStore.saveLoggedPlay(
                    play.copy(
                        id = UUID.randomUUID().toString(),
                        players = normalizedPlayers,
                        postedToBgg = false
                    )
                )
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
                _pendingImportedPlay.value = null
            }.onSuccess { onSuccess() }
                .onFailure { onError(it.message ?: "Failed to save imported play") }
        }
    }

    fun setPendingImportedSession(plays: List<LoggedPlay>) {
        _pendingImportedSession.value = plays
    }

    fun clearPendingImportedSession() {
        _pendingImportedSession.value = null
    }

    fun saveImportedSession(plays: List<LoggedPlay>, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            runCatching {
                plays.forEach { play ->
                    val normalizedPlayers = normalizePlayersForPosting(play.players)
                    normalizedPlayers.forEach { recordPlayerName(it.name) }
                    container.canonicalCollectionStore.saveLoggedPlay(
                        play.copy(
                            id = UUID.randomUUID().toString(),
                            players = normalizedPlayers,
                            postedToBgg = false
                        )
                    )
                }
                _playHistory.value = container.canonicalCollectionStore.getLoggedPlays()
                _pendingImportedSession.value = null
            }.onSuccess { onSuccess() }
                .onFailure { onError(it.message ?: "Failed to save imported session") }
        }
    }

    fun clearLogPlayFlow() {
        selectedGame = null
        _gameRelations.value = null
        _logPlayHasUnsavedChanges.value = false
        _logPlayPrefill = null
        _scoreSheetDraft.value = null
        clearExtractedPlay()
    }

    fun setLogPlayHasUnsavedChanges(hasChanges: Boolean) {
        _logPlayHasUnsavedChanges.value = hasChanges
    }

    // --- Play timer ---
    private val _activeTimer = MutableStateFlow<PlayTimer?>(null)
    val activeTimer: StateFlow<PlayTimer?> = _activeTimer.asStateFlow()

    fun loadPlayTimer() {
        _activeTimer.value = prefs.loadPlayTimer()
    }

    fun startPlayTimer(gameId: Int?, gameName: String) {
        val timer = PlayTimer(startedAt = System.currentTimeMillis(), gameId = gameId, gameName = gameName)
        _activeTimer.value = timer
        prefs.savePlayTimer(timer)
    }

    fun stopPlayTimer() {
        _activeTimer.value = null
        prefs.clearPlayTimer()
    }

    // --- Personal BGG ratings ---
    private val _personalRatings = MutableStateFlow<Map<String, Int>>(emptyMap())
    val personalRatings: StateFlow<Map<String, Int>> = _personalRatings.asStateFlow()

    fun loadPersonalRatings() {
        _personalRatings.value = prefs.loadPersonalRatings()
    }

    fun rateGame(gameId: Int, objectId: String, rating: Int) {
        prefs.savePersonalRating(objectId, rating)
        _personalRatings.value = prefs.loadPersonalRatings()
        viewModelScope.launch {
            val creds = prefs.getCredentials()
            if (creds != null) {
                container.bggRepository.login(creds).onSuccess {
                    container.bggRepository.rateGame(gameId, rating)
                    Unit
                }
            }
        }
    }

    fun clearGameRating(objectId: String) {
        prefs.clearPersonalRating(objectId)
        _personalRatings.value = prefs.loadPersonalRatings()
    }

    // --- BGG collection status ---
    // BGG has no documented write API for collections, so this drives the same undocumented
    // endpoint the site's own status checkboxes use and needs stored credentials.
    private val _collectionStatus = MutableStateFlow(CollectionStatusUiState())
    val collectionStatus: StateFlow<CollectionStatusUiState> = _collectionStatus.asStateFlow()

    /** Resets the editor state, e.g. when the game detail dialog closes. */
    fun clearCollectionStatus() {
        _collectionStatus.value = CollectionStatusUiState()
    }

    /**
     * Statuses to store on the collection snapshot. AppShell forwards them to SyncViewModel, which
     * owns the snapshot, so the synced status stays current without another sync.
     */
    private val _collectionStatusUpdates = MutableSharedFlow<CollectionStatusUpdate>(extraBufferCapacity = 8)
    val collectionStatusUpdates: SharedFlow<CollectionStatusUpdate> = _collectionStatusUpdates.asSharedFlow()

    /**
     * Shows the game's collection status from the synced snapshot. BGG is only read when this game
     * has no synced status yet (before the first sync that records it, or a failed status read).
     */
    fun loadCollectionStatus(gameId: Int) {
        val creds = collectionCredentials(gameId) ?: return
        val game = _collectionItems.value.firstOrNull { it.objectId == gameId.toString() }
        if (game != null && game.hasSyncedCollectionStatus) {
            val entry = game.syncedCollectionEntry()
            _collectionStatus.value = CollectionStatusUiState(
                gameId = gameId,
                loaded = true,
                inCollection = entry != null,
                collectionId = entry?.collectionId,
                status = entry?.status ?: BggCollectionStatus()
            )
            return
        }
        _collectionStatus.value = CollectionStatusUiState(gameId = gameId, loading = true)
        viewModelScope.launch {
            val repo = container.bggRepository
            repo.login(creds)
                .mapCatching { repo.getCollectionEntry(creds.username, gameId).getOrThrow() }
                .onSuccess { entry ->
                    _collectionStatus.value = CollectionStatusUiState(
                        gameId = gameId,
                        loaded = true,
                        inCollection = entry != null,
                        collectionId = entry?.collectionId,
                        status = entry?.status ?: BggCollectionStatus()
                    )
                    // Store it so the next open does not have to read BGG again.
                    _collectionStatusUpdates.tryEmit(CollectionStatusUpdate(gameId, entry, userEdit = false))
                }
                .onFailure { error ->
                    _collectionStatus.value = CollectionStatusUiState(
                        gameId = gameId,
                        error = error.message ?: "Could not load collection status"
                    )
                }
        }
    }

    // Collection writes run one at a time: a save that follows another has to see the collid the
    // first one resolved, or BGG would create a duplicate entry.
    private val collectionWriteMutex = kotlinx.coroutines.sync.Mutex()
    private val resolvedCollectionIds = mutableMapOf<Int, String>()

    /**
     * Saves the status flags. The new status is shown and stored on the snapshot straight away and
     * BGG is written in the background; a failed write puts the previous status back and flags it.
     *
     * The entry's collid has to be sent or BGG creates a duplicate instead of updating, and a
     * freshly created entry comes back without one, so it is resolved on both sides of the write.
     */
    fun saveCollectionStatus(gameId: Int, status: BggCollectionStatus) {
        val creds = collectionCredentials(gameId) ?: return
        val before = (_collectionStatus.value.takeIf { it.gameId == gameId } ?: CollectionStatusUiState(gameId = gameId))
            .copy(saving = false, error = null)
        _collectionStatus.value = before.copy(loaded = true, inCollection = true, status = status)
        _collectionStatusUpdates.tryEmit(
            CollectionStatusUpdate(gameId, BggCollectionEntry(before.collectionId, status), userEdit = true)
        )
        viewModelScope.launch {
            val repo = container.bggRepository
            collectionWriteMutex.lock()
            try {
                repo.login(creds)
                    .mapCatching {
                        val existingId = resolvedCollectionIds[gameId] ?: before.collectionId
                            ?: repo.getCollectionEntry(creds.username, gameId).getOrThrow()?.collectionId
                        repo.setCollectionStatus(gameId, status, existingId).getOrThrow()
                        existingId ?: repo.getCollectionEntry(creds.username, gameId).getOrThrow()?.collectionId
                    }
                    .onSuccess { savedId ->
                        if (savedId != null) resolvedCollectionIds[gameId] = savedId
                        val current = _collectionStatus.value
                        if (current.gameId == gameId) _collectionStatus.value = current.copy(collectionId = savedId)
                        _collectionStatusUpdates.tryEmit(CollectionStatusUpdate(gameId, BggCollectionEntry(savedId, status), userEdit = true))
                    }
                    .onFailure { error ->
                        revertCollectionStatus(gameId, before, error.message ?: "Could not save collection status")
                    }
            } finally {
                collectionWriteMutex.unlock()
            }
        }
    }

    /**
     * Removes the game from the collection, optimistically like [saveCollectionStatus]. Clearing
     * every flag only zeroes the entry and leaves it in place, so removal is its own call and
     * needs the collid.
     */
    fun removeFromCollection(gameId: Int) {
        val creds = collectionCredentials(gameId) ?: return
        val before = (_collectionStatus.value.takeIf { it.gameId == gameId } ?: CollectionStatusUiState(gameId = gameId))
            .copy(saving = false, error = null)
        if (!before.inCollection) {
            _collectionStatus.value = before.copy(error = "This game is not in your BGG collection.")
            return
        }
        _collectionStatus.value = CollectionStatusUiState(gameId = gameId, loaded = true, inCollection = false)
        _collectionStatusUpdates.tryEmit(CollectionStatusUpdate(gameId, null, userEdit = true))
        viewModelScope.launch {
            val repo = container.bggRepository
            collectionWriteMutex.lock()
            try {
                repo.login(creds)
                    .mapCatching {
                        // A save still in flight when Remove was tapped may only now have resolved the id.
                        val collectionId = resolvedCollectionIds[gameId] ?: before.collectionId
                            ?: throw Exception("This game is not in your BGG collection.")
                        repo.deleteCollectionEntry(gameId, collectionId).getOrThrow()
                    }
                    .onSuccess { resolvedCollectionIds.remove(gameId) }
                    .onFailure { error ->
                        revertCollectionStatus(gameId, before, error.message ?: "Could not remove the game from your collection")
                    }
            } finally {
                collectionWriteMutex.unlock()
            }
        }
    }

    /** Puts back the status shown before a background collection write that then failed. */
    private fun revertCollectionStatus(gameId: Int, before: CollectionStatusUiState, message: String) {
        val collectionId = resolvedCollectionIds[gameId] ?: before.collectionId
        if (_collectionStatus.value.gameId == gameId) {
            _collectionStatus.value = before.copy(collectionId = collectionId, error = message)
        }
        val previousEntry = if (before.inCollection) BggCollectionEntry(collectionId, before.status) else null
        _collectionStatusUpdates.tryEmit(CollectionStatusUpdate(gameId, previousEntry, userEdit = true))
    }

    /** Credentials for the collection endpoints, reporting the missing-setup case into the state. */
    private fun collectionCredentials(gameId: Int): BggCredentials? {
        val creds = prefs.getCredentials()
        if (gameId <= 0) {
            _collectionStatus.value = CollectionStatusUiState(
                gameId = gameId,
                error = "This game has no BGG id, so its collection status cannot be edited."
            )
            return null
        }
        if (creds == null || creds.username.isBlank()) {
            _collectionStatus.value = CollectionStatusUiState(
                gameId = gameId,
                error = "Add your BGG username and password in Settings to edit collection status."
            )
            return null
        }
        return creds
    }

    // --- Session context ---
    private val _sessionContext = MutableStateFlow<SessionContext?>(null)
    val sessionContext: StateFlow<SessionContext?> = _sessionContext.asStateFlow()

    private val _sessionBannerDismissed = MutableStateFlow(false)
    val sessionBannerVisible: StateFlow<Boolean> = combine(_sessionContext, _sessionBannerDismissed) { ctx, dismissed ->
        ctx != null && ctx.isActive() && !dismissed
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Consumed by selectGame to pre-populate players when user changes game mid-session.
    private var _changeGameSession: SessionContext? = null
    private val _changeGameSessionActive = MutableStateFlow(false)
    val changeGameSessionActive: StateFlow<Boolean> = _changeGameSessionActive.asStateFlow()

    // Consumed once by LogPlayScreen on first composition for location/duration prefill.
    private var _logPlayPrefill: LogPlayPrefill? = null

    // Captured before postPlay so detectRecord can compare against prior history.
    private var _historySnapshot: List<LoggedPlay>? = null

    fun loadSessionContext() {
        val ctx = prefs.loadSessionContext()
        _sessionContext.value = if (ctx != null && ctx.isActive()) ctx else null
    }

    fun saveSession(sessionId: String, sessionStartedAt: Long, game: BggGame, players: List<PlayerResult>, location: String, lastPlayTimestamp: Long = System.currentTimeMillis(), title: String = "") {
        val ctx = SessionContext(
            sessionId          = sessionId,
            gameId            = game.id,
            gameName          = game.name,
            players           = players,
            location          = location,
            title             = title,
            startedAt         = sessionStartedAt,
            lastPlayTimestamp = lastPlayTimestamp
        )
        _sessionContext.value = ctx
        _sessionBannerDismissed.value = false
        prefs.saveSessionContext(ctx)
    }

    suspend fun getSessionTitle(sessionId: String?): String? {
        if (sessionId.isNullOrBlank()) return null
        return container.canonicalCollectionStore.getPlaySession(sessionId)?.title?.trim()?.ifBlank { null }
    }

    fun renameSession(sessionId: String, newTitle: String, onSuccess: (String) -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            runCatching {
                val session = container.canonicalCollectionStore.getPlaySession(sessionId)
                    ?: throw IllegalStateException("Session not found")
                val trimmed = newTitle.trim()
                container.canonicalCollectionStore.savePlaySession(session.copy(title = trimmed))
                if (_sessionContext.value?.sessionId == sessionId) {
                    _sessionContext.value = _sessionContext.value?.copy(title = trimmed)
                    _sessionContext.value?.let { prefs.saveSessionContext(it) }
                }
                trimmed
            }.onSuccess(onSuccess)
                .onFailure { onError(it.message ?: "Failed to rename session") }
        }
    }

    fun clearSession() {
        _sessionContext.value = null
        _sessionBannerDismissed.value = false
        _changeGameSession = null
        _changeGameSessionActive.value = false
        _pendingPlayers.value = emptyList()
        prefs.clearSessionContext()
    }

    fun dismissSessionBannerForSession() {
        _sessionBannerDismissed.value = true
    }

    fun takePrefill(): LogPlayPrefill? {
        val explicit = _logPlayPrefill
        _logPlayPrefill = null
        if (explicit != null) return explicit

        val timer = _activeTimer.value ?: return null
        val game = selectedGame ?: return null
        if (timer.gameId != null && timer.gameId != game.id) return null
        val elapsedMin = ((System.currentTimeMillis() - timer.startedAt) / 60_000L).coerceAtLeast(1)
        return LogPlayPrefill(location = "", durationSuggestion = elapsedMin.toString())
    }

    /**
     * A game for Log Play from just an id and name (play again, timer, links): the cover comes from
     * the collection, or the history thumbnail cache for games outside it, so the form shows the
     * real box art instead of the initial.
     */
    private fun gameForLogPlay(gameId: Int, gameName: String, thumbnailUrl: String? = null): BggGame {
        val known = _allGames.value.firstOrNull { it.id == gameId }
        val art = thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: known?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: _historyThumbnailCache.value[gameId]?.takeIf { it.isNotBlank() }
        return BggGame(gameId, gameName, known?.yearPublished, art)
    }

    // Play again opens the same form as picking a game: a manual entry (so ready player cards
    // fold to one line), with the expansions that were played with it.
    fun setupPlayAgain(ctx: SessionContext) {
        val game = gameForLogPlay(ctx.gameId, ctx.gameName)
        selectedGame = game
        _editablePlayers.value = ctx.players.map { it.copy(score = "0", isWinner = false) }
        setExtractedPlayManual()
        // The session context does not keep expansions: take them from its last play of the game.
        val lastSitting = historyPlays.value
            .filter { it.gameId == ctx.gameId && (ctx.sessionId.isBlank() || it.sessionId == ctx.sessionId) }
            .maxByOrNull { it.playedAt ?: 0L }
        _additionalGames.value = lastSitting?.expansions.orEmpty().map { gameForLogPlay(it.gameId, it.gameName) }
        _gameRelations.value = findRelatedGames(game, _allGames.value)
        _logPlayPrefill = LogPlayPrefill(location = ctx.location)
        _logPlayHasUnsavedChanges.value = false
    }

    fun setupChangeGameSession(ctx: SessionContext) {
        _changeGameSession = ctx
        _changeGameSessionActive.value = true
    }

    fun setupPlayAgainFromSession(plays: List<LoggedPlay>) {
        val first = plays.firstOrNull() ?: return
        val primaryGame = gameForLogPlay(first.gameId, first.gameName)
        selectedGame = primaryGame
        _editablePlayers.value = first.players.map { it.copy(score = "0", isWinner = false) }
        setExtractedPlayManual()
        val expansions = first.expansions.map { gameForLogPlay(it.gameId, it.gameName) }
        _additionalGames.value = (expansions + plays.drop(1).map { gameForLogPlay(it.gameId, it.gameName) })
            .filter { it.id != primaryGame.id }
            .distinctBy { it.id }
        _gameRelations.value = findRelatedGames(primaryGame, _allGames.value)
        _logPlayPrefill = LogPlayPrefill(location = first.location)
        _logPlayHasUnsavedChanges.value = false
    }

    fun setupPlayAgainFromPlay(play: LoggedPlay) = setupPlayAgainFromSession(listOf(play))

    // --- Expansions of a game (Log Play and Edit play "Add expansion") ---

    /**
     * The expansions BGG lists for [gameId], owned ones first. Stored details first
     * (bgg_game_details), BGG once otherwise; null when neither has them (offline, first time).
     */
    suspend fun expansionsOf(gameId: Int): List<BggGame>? {
        if (gameId <= 0) return null
        val store = container.canonicalCollectionStore
        val detail = store.getBggGameDetails(listOf(gameId))[gameId]?.takeIf { it.expansions != null }
            ?: runCatching {
                withContext(Dispatchers.IO) {
                    BggApiClient(BuildConfig.BGG_XML_API_TOKEN).fetchThingDetails(listOf(gameId.toString()))[gameId.toString()]
                }
            }.getOrNull()?.also { store.saveBggGameDetails(listOf(it)) }
        // The base game's list is also an expansion -> base link for pairing their plays.
        detail?.expansions?.takeIf { it.isNotEmpty() }?.let { list ->
            prefs.addExpansionBaseGames(list.associate { (id, _) -> id to setOf(gameId) })
            _expansionBaseGames.value = prefs.getExpansionBaseGames()
        }
        // A big box also takes the expansions of the base game it holds: BGG links them there only.
        val boxName = _allGames.value.firstOrNull { it.id == gameId }?.name.orEmpty()
        val heldBaseIds = _allGames.value.filter { it.id != gameId && BigBox.holds(boxName, it.name) }.map { it.id }
        val held = heldBaseIds.mapNotNull { baseId -> expansionsOf(baseId) }.flatten()
        if (detail == null && held.isEmpty()) return null
        val owned = ownedGameIds()
        return (detail?.expansions.orEmpty().map { (id, name) -> gameForLogPlay(id, name) } + held)
            .filter { !BigBox.isBigBox(it.name) }
            .distinctBy { it.id }
            .sortedWith(compareByDescending<BggGame> { it.id in owned }.thenBy { it.name.lowercase() })
    }

    fun ownedGameIds(): Set<Int> =
        _collectionItems.value.filter { it.isOwned }.mapNotNullTo(hashSetOf()) { it.objectId.toIntOrNull() }

    // --- Missing base-game plays (Settings > Data) ---

    /**
     * Expansion plays with no base-game play of their sitting. BGG's thing data decides which
     * played games are expansions and what they expand. Every unpaired played game is asked:
     * BGG's collection lists owned expansions as "boardgame", so the collection cannot rule any out.
     */
    suspend fun findBasePlayFixes(): Result<List<BasePlayFix>> = runCatching {
        val plays = historyPlays.value
        val collection = _collectionItems.value
        val ids = plays.filter { it.expansionOf == null && it.expansions.isEmpty() && it.gameId != 0 }
            .map { it.gameId }.distinct()
        // Stored details first; BGG is asked only for games without them.
        val store = container.canonicalCollectionStore
        val stored = store.getBggGameDetails(ids).mapKeys { (id, _) -> id.toString() }
        val fetched = withContext(Dispatchers.IO) {
            BggApiClient(BuildConfig.BGG_XML_API_TOKEN).fetchThingDetails(ids.map { it.toString() }.filter { it !in stored })
        }
        store.saveBggGameDetails(fetched.values)
        val details = stored + fetched
        rememberExpansionBaseGames(details.values)
        val baseGamesOf = details.values
            .filter { it.type == "boardgameexpansion" && it.baseGames.isNotEmpty() }
            .associate { detail -> detail.objectid.toInt() to detail.baseGames.map { (id, name) -> BggGame(id, name, null, null) } }
        val known = collection.filter { it.isOwned }.mapNotNullTo(hashSetOf()) { it.objectId.toIntOrNull() } +
            plays.map { it.gameId }
        // Pair again with the links just learned: sibling names (Uprising and Bloodlines) only pair through them.
        val relinked = ExpansionPlays.link(plays, collection.expansionGameIds(), _expansionBaseGames.value)
        BasePlayFixes.find(relinked, baseGamesOf, known)
    }

    /**
     * Adds a base-game play for each chosen fix (posted to BGG like any new play) and gives an
     * existing base play the expansion play's result where the fix says so. Reports how many plays changed.
     */
    fun applyBasePlayFixes(choices: List<Pair<BasePlayFix, BggGame?>>, onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val store = container.canonicalCollectionStore
            val added = choices.mapNotNull { (fix, base) ->
                if (fix.existingBasePlay != null || base == null) null
                else BasePlayFixes.basePlayFor(fix.expansionPlay, base, UUID.randomUUID().toString())
            }
            added.forEach { store.saveLoggedPlay(it) }
            _playHistory.value = store.getLoggedPlays()
            val matched = choices.mapNotNull { (fix, _) -> fix.existingBasePlay?.let { it to fix.expansionPlay } }
            matched.forEach { (basePlay, expansionPlay) ->
                editPlay(
                    play = basePlay,
                    date = expansionPlay.date,
                    durationMinutes = expansionPlay.durationMinutes,
                    location = expansionPlay.location,
                    comments = basePlay.comments.trimMemorySuffix(),
                    players = expansionPlay.players,
                    onSuccess = {},
                    onError = {}
                )
            }
            if (added.isNotEmpty()) {
                val creds = if (isOnline()) prefs.getCredentials() else null
                if (creds != null) {
                    _expectedPostedPlayIds.value = _expectedPostedPlayIds.value + added.map { it.id }
                    postPlaysInBackground(added.map { it.id }, creds)
                } else {
                    container.scheduleUnpostedPlayPost()
                }
            }
            onDone(added.size + matched.size)
        }
    }

    fun setupLogPlayById(gameId: Int, gameName: String, thumbnailUrl: String?) {
        val game = gameForLogPlay(gameId, gameName, thumbnailUrl)
        selectedGame = game
        _editablePlayers.value = emptyList()
        _extractedPlay.value = null
        _additionalGames.value = emptyList()
        _gameRelations.value = findRelatedGames(game, _allGames.value)
        _logPlayPrefill = null
        _logPlayHasUnsavedChanges.value = false
    }

    // ── Pending cross-tab navigation ─────────────────────────────────────────
    data class PendingHistoryNavigation(
        val gameId: Int? = null,
        val playerFilter: String? = null,
        val showPlayersTab: Boolean = false,
        val openEditPlayId: String? = null
    )

    private val _pendingHistoryNavigation = MutableStateFlow<PendingHistoryNavigation?>(null)
    val pendingHistoryNavigation: StateFlow<PendingHistoryNavigation?> = _pendingHistoryNavigation.asStateFlow()

    fun setPendingHistoryFilter(gameId: Int? = null, playerFilter: String? = null, showPlayersTab: Boolean = false) {
        _pendingHistoryNavigation.value = PendingHistoryNavigation(gameId, playerFilter, showPlayersTab)
    }
    fun setPendingEditPlay(playId: String) {
        _pendingHistoryNavigation.value = PendingHistoryNavigation(openEditPlayId = playId)
    }
    fun consumePendingHistoryFilter() { _pendingHistoryNavigation.value = null }

    fun addPlayerFromRoster(player: Player) {
        _editablePlayers.value = _editablePlayers.value + PlayerResult(player.displayName, "0", false)
    }

    fun captureHistorySnapshot() {
        _historySnapshot = historyPlays.value.toList()
    }

    fun detectRecord(gameId: Int, gameName: String, savedPlayers: List<PlayerResult>): RecordMoment? {
        val snapshot = _historySnapshot ?: return null
        val gamePlays = snapshot.filter { it.gameId == gameId }

        // Priority 1: first win (player had 0 wins in snapshot → this is their first)
        for (pr in savedPlayers) {
            if (!pr.isWinner) continue
            val lower = pr.name.trim().lowercase()
            val hadPriorWin = gamePlays.any { play ->
                play.players.any { it.name.trim().lowercase() == lower && it.isWinner }
            }
            if (!hadPriorWin) return RecordMoment.FirstWin(pr.name.trim(), gameName)
        }

        // Priority 2: new high score (score > prior max in snapshot)
        for (pr in savedPlayers) {
            val newScore = pr.score.trim().toDoubleOrNull() ?: continue
            if (newScore <= 0) continue
            val lower = pr.name.trim().lowercase()
            val priorMax = gamePlays
                .flatMap { it.players }
                .filter { it.name.trim().lowercase() == lower }
                .mapNotNull { it.score.trim().toDoubleOrNull() }
                .maxOrNull()
            if (priorMax == null || newScore > priorMax) {
                return RecordMoment.NewHighScore(pr.name.trim(), gameName)
            }
        }

        // Priority 3: win streak of 2+ (prior consecutive wins + current win)
        for (pr in savedPlayers) {
            if (!pr.isWinner) continue
            val lower = pr.name.trim().lowercase()
            val playerGamingHistory = gamePlays
                .filter { play -> play.players.any { it.name.trim().lowercase() == lower } }
                .sortedByDescending { it.date }
            var priorStreak = 0
            for (play in playerGamingHistory) {
                val p = play.players.firstOrNull { it.name.trim().lowercase() == lower }
                if (p?.isWinner == true) priorStreak++ else break
            }
            val totalStreak = priorStreak + 1  // +1 for the current win
            if (totalStreak >= 2) return RecordMoment.WinStreak(pr.name.trim(), totalStreak)
        }

        return null
    }

    fun getRecentPlayers(excludeNames: Set<String>): List<Player> {
        val lowerExclude = excludeNames.map { it.lowercase().trim() }.toSet()
        val seen = hashSetOf<String>()
        return sessionPlays.value
            .take(20)
            .flatMap { it.players }
            .mapNotNull { pr ->
                val trimmed = pr.name.trim()
                if (trimmed.isBlank() || trimmed.lowercase() in lowerExclude) return@mapNotNull null
                resolveRosterPlayer(trimmed)
            }
            .filter { seen.add(it.id) }
            .take(4)
    }

    fun getFrequentPlayers(gameId: Int, excludeNames: Set<String>): List<Player> {
        val gamePlays = (historyPlays.value).filter { it.gameId == gameId }
        if (gamePlays.isEmpty()) return emptyList()

        val counts = mutableMapOf<String, Int>()
        gamePlays.forEach { play ->
            play.players.forEach { pr ->
                val trimmed = pr.name.trim()
                if (trimmed.isNotBlank()) counts[trimmed] = (counts[trimmed] ?: 0) + 1
            }
        }
        val lowerExclude = excludeNames.map { it.lowercase().trim() }.toSet()
        return counts.entries
            .sortedByDescending { it.value }
            .mapNotNull { (name, _) ->
                if (name.lowercase().trim() in lowerExclude) return@mapNotNull null
                resolveRosterPlayer(name)
            }
            .distinctBy { it.id }
            .take(5)
    }

    fun getLogPlayRecommendations(): List<RecommendationLane> {
        val now = System.currentTimeMillis()
        val dismissed = _recommendationDismissals.value.filterValues { it > now }.keys
        val slot = PickTimeSlot.at(LocalDateTime.now())
        // In the evening and at night no lane suggests a game over that time's length or weight.
        val owned = _collectionItems.value.filter {
            it.isOwned && it.objectId.toIntOrNull() !in dismissed && slot.allows(it.weight, it.longestPlayTime())
        }
        if (owned.isEmpty()) return emptyList()

        val pendingNames = _pendingPlayers.value
        val effectivePlayers: List<String> = when {
            pendingNames.isNotEmpty() -> pendingNames
            else -> _sessionContext.value?.players?.map { it.name }.orEmpty()
        }
        val playerCount = effectivePlayers.size.takeIf { it > 0 }
        val groupNames = effectivePlayers.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        val history = historyPlays.value
        val gameById = _allGames.value.associateBy { it.id }
        val stats = playStatsByGame(history)
        val lanes = buildList {
            buildTimeOfDayLane(slot, owned, gameById, playerCount, stats)?.let(::add)
            buildBestForTonightLane(owned, gameById, playerCount, stats)?.let(::add)
            buildGroupFavoritesLane(owned, gameById, groupNames, playerCount)?.let(::add)
            buildNeverPlayedLane(owned, gameById, playerCount, stats)?.let(::add)
            buildNeglectedFavoritesLane(owned, gameById, playerCount, stats)?.let(::add)
            buildQuickOptionLane(owned, gameById, playerCount, stats)?.let(::add)
        }
        // A game shows in one lane only: the first that lists it. Lanes bring spare candidates
        // so a lane further down still fills up after its duplicates are dropped.
        val shown = mutableSetOf<Int>()
        return lanes.map { lane ->
            val picks = lane.picks.filter { it.game.id !in shown }.take(PICKS_PER_LANE)
            shown += picks.map { it.game.id }
            lane.copy(picks = picks)
        }.filter { it.picks.isNotEmpty() }
    }

    fun getPostSaveRecommendations(anchorPlay: LoggedPlay, limit: Int = 3): List<RecommendationPick> {
        val owned = _collectionItems.value.filter { it.isOwned && it.objectId.toIntOrNull() != anchorPlay.gameId }
        if (owned.isEmpty()) return emptyList()
        val gameById = _allGames.value.associateBy { it.id }
        val groupNames = anchorPlay.players.map { it.name.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        val playerCount = anchorPlay.players.size.takeIf { it > 0 }
        val history = historyPlays.value

        val exactGroup = scoreGamesForGroup(owned, groupNames, playerCount)
            .filter { it.score > 0.85 }
            .sortedByDescending { it.score }
        val rematch = owned.mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            if (!fitsPlayerCount(item, playerCount)) return@mapNotNull null
            val rematchScore = scoreRematchCandidate(anchorPlay, item, history)
            if (rematchScore <= 0.0) return@mapNotNull null
            val game = gameById[id] ?: BggGame(id, item.name, item.yearPublished?.toString(), item.thumbnailUrl)
            ScoredRecommendation(game, rematchScore, "Good rematch for this table")
        }.sortedByDescending { it.score }

        return (exactGroup + rematch)
            .distinctBy { it.game.id }
            .take(limit)
            .map { RecommendationPick(it.game, it.reason) }
    }

    private data class ScoredRecommendation(
        val game: BggGame,
        val score: Double,
        val reason: String
    )

    private data class GamePlayStats(val plays: Int, val lastPlayed: LocalDate?)

    private fun playStatsByGame(history: List<LoggedPlay>): Map<Int, GamePlayStats> =
        history.groupBy { it.gameId }.mapValues { (_, plays) ->
            GamePlayStats(plays.size, plays.mapNotNull { it.date.toLocalDateOrNull() }.maxOrNull())
        }

    /** "last played 47 days ago" or "never played", for the note under a pick. */
    private fun lastPlayedClause(stats: GamePlayStats?): String {
        val last = stats?.lastPlayed ?: return "never played"
        return "last played ${daysAgoText(ChronoUnit.DAYS.between(last, LocalDate.now()).toInt())}"
    }

    private fun daysAgoText(days: Int): String = when {
        days <= 0 -> "today"
        days == 1 -> "yesterday"
        days < 60 -> "$days days ago"
        days < 365 -> "${days / 30} months ago"
        days < 730 -> "over a year ago"
        else -> "${days / 365} years ago"
    }

    private fun playsText(count: Int): String = if (count == 1) "1 play" else "$count plays"

    private fun buildBestForTonightLane(
        owned: List<GameItem>,
        gameById: Map<Int, BggGame>,
        playerCount: Int?,
        stats: Map<Int, GamePlayStats>
    ): RecommendationLane? {
        if (playerCount == null) return null
        val picks = owned.mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            val fit = playerCountFitScore(item, playerCount)
            if (fit <= 0.0) return@mapNotNull null
            val recencyPenalty = recentlyPlayedPenalty(id)
            val score = fit + recencyPenalty + (item.numPlays ?: 0).coerceAtMost(12) * 0.04
            val game = gameById[id] ?: BggGame(id, item.name, item.yearPublished?.toString(), item.thumbnailUrl)
            val reason = "${recommendationReasonForPlayerCount(item, playerCount)}, ${lastPlayedClause(stats[id])}"
            ScoredRecommendation(game, score, reason)
        }.sortedByDescending { it.score }
            .take(LANE_CANDIDATES)
            .map { RecommendationPick(it.game, it.reason) }
        if (picks.isEmpty()) return null
        return RecommendationLane("best_tonight", "Best for tonight", "$playerCount players at the table", picks)
    }

    private fun buildGroupFavoritesLane(
        owned: List<GameItem>,
        gameById: Map<Int, BggGame>,
        groupNames: Set<String>,
        playerCount: Int?
    ): RecommendationLane? {
        if (groupNames.isEmpty()) return null
        val picks = scoreGamesForGroup(owned, groupNames, playerCount)
            .sortedByDescending { it.score }
            .take(LANE_CANDIDATES)
            .map { RecommendationPick(it.game, it.reason) }
        if (picks.isEmpty()) return null
        return RecommendationLane("group_favorites", "Great with this group", "Based on your shared history", picks)
    }

    private fun buildNeglectedFavoritesLane(
        owned: List<GameItem>,
        gameById: Map<Int, BggGame>,
        playerCount: Int?,
        stats: Map<Int, GamePlayStats>
    ): RecommendationLane? {
        val today = LocalDate.now()
        val picks = owned.mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            if (!fitsPlayerCount(item, playerCount)) return@mapNotNull null
            val gameStats = stats[id] ?: return@mapNotNull null
            if (gameStats.plays < 2) return@mapNotNull null
            val lastPlayed = gameStats.lastPlayed ?: return@mapNotNull null
            val daysSince = ChronoUnit.DAYS.between(lastPlayed, today).toInt()
            if (daysSince < 21) return@mapNotNull null
            val score = gameStats.plays * 0.45 + (daysSince / 14.0)
            val game = gameById[id] ?: BggGame(id, item.name, item.yearPublished?.toString(), item.thumbnailUrl)
            ScoredRecommendation(game, score, "Last played ${daysAgoText(daysSince)}, ${playsText(gameStats.plays)}")
        }.sortedByDescending { it.score }
            .take(LANE_CANDIDATES)
            .map { RecommendationPick(it.game, it.reason) }
        if (picks.isEmpty()) return null
        return RecommendationLane("neglected_favorites", "Neglected favorites", "Loved before, due for a return", picks)
    }

    private fun buildQuickOptionLane(
        owned: List<GameItem>,
        gameById: Map<Int, BggGame>,
        playerCount: Int?,
        stats: Map<Int, GamePlayStats>
    ): RecommendationLane? {
        val weekAgo = LocalDate.now().minusDays(7)
        val candidates = owned.mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            if (!fitsPlayerCount(item, playerCount)) return@mapNotNull null
            val time = item.longestPlayTime() ?: return@mapNotNull null
            if (time <= 0 || time > QUICK_PICK_MINUTES.last()) return@mapNotNull null
            val playedThisWeek = stats[id]?.lastPlayed?.isAfter(weekAgo) == true
            val game = gameById[id] ?: BggGame(id, item.name, item.yearPublished?.toString(), item.thumbnailUrl)
            time to ScoredRecommendation(game, if (playedThisWeek) 0.0 else 1.0, "About $time min, ${lastPlayedClause(stats[id])}")
        }
        // Up to 30 minutes, widened to 45 and then 60 only when too few games fit.
        // Every game in that range is equally quick, so shuffle them (once per app run) and
        // only move the ones played this past week to the back.
        val limit = QUICK_PICK_MINUTES.firstOrNull { limit -> candidates.count { it.first <= limit } >= PICKS_PER_LANE }
            ?: QUICK_PICK_MINUTES.last()
        val picks = shuffledPicks(candidates.filter { it.first <= limit }.map { it.second })
        if (picks.isEmpty()) return null
        return RecommendationLane("quick_option", "Quick to table", "Shorter picks for this group size", picks)
    }

    /** Heavier games on a weekend afternoon, light and quick ones in the evening ([PickTimeSlot]). */
    private fun buildTimeOfDayLane(
        slot: PickTimeSlot,
        owned: List<GameItem>,
        gameById: Map<Int, BggGame>,
        playerCount: Int?,
        stats: Map<Int, GamePlayStats>
    ): RecommendationLane? {
        val weekAgo = LocalDate.now().minusDays(7)
        val candidates = owned.mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            if (!fitsPlayerCount(item, playerCount)) return@mapNotNull null
            if (!slot.matches(item.weight, item.longestPlayTime())) return@mapNotNull null
            val playedThisWeek = stats[id]?.lastPlayed?.isAfter(weekAgo) == true
            val game = gameById[id] ?: BggGame(id, item.name, item.yearPublished?.toString(), item.thumbnailUrl)
            val reason = listOfNotNull(
                gameLengthAndWeight(item)?.replaceFirstChar { it.uppercase() },
                lastPlayedClause(stats[id])
            ).joinToString(", ")
            ScoredRecommendation(game, if (playedThisWeek) 0.0 else 1.0, reason)
        }
        val picks = shuffledPicks(candidates)
        if (picks.isEmpty()) return null
        return RecommendationLane("time_${slot.name.lowercase()}", slot.laneTitle, slot.laneSubtitle, picks)
    }

    /** Owned games with no play in the history or on BGG; expansions are left out. */
    private fun buildNeverPlayedLane(
        owned: List<GameItem>,
        gameById: Map<Int, BggGame>,
        playerCount: Int?,
        stats: Map<Int, GamePlayStats>
    ): RecommendationLane? {
        val expansionIds = _expansionBaseGames.value.keys
        val candidates = owned.mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            if (id in stats || (item.numPlays ?: 0) > 0 || id in expansionIds) return@mapNotNull null
            if (!fitsPlayerCount(item, playerCount)) return@mapNotNull null
            val game = gameById[id] ?: BggGame(id, item.name, item.yearPublished?.toString(), item.thumbnailUrl)
            val reason = listOfNotNull("Never played", gameLengthAndWeight(item)).joinToString(", ")
            // Games best at this player count first, shuffled among themselves.
            ScoredRecommendation(game, playerCountFitScore(item, playerCount), reason)
        }
        val picks = shuffledPicks(candidates)
        if (picks.isEmpty()) return null
        return RecommendationLane("never_played", "Never played", "Still waiting on your shelf", picks)
    }

    /** BGG's playing time, or its upper bound when that is longer (a "30-90 min" game counts as 90). */
    private fun GameItem.longestPlayTime(): Int? =
        listOfNotNull(playingTime, maxPlayTime).filter { it > 0 }.maxOrNull()

    /** "about 45 min, complexity 2.4", either part left out when BGG has no value. */
    private fun gameLengthAndWeight(item: GameItem): String? = listOfNotNull(
        item.playingTime?.takeIf { it > 0 }?.let { "about $it min" },
        item.weight?.takeIf { it > 0.0 }?.let { "complexity ${String.format(Locale.US, "%.1f", it)}" }
    ).joinToString(", ").ifBlank { null }

    /**
     * Highest score first; equal scores in a random order that stays the same for this app run.
     * Each game gets its own random rank (from the run's seed and its id) instead of shuffling the
     * list, so hiding one game leaves the others where they were and only its spot is refilled.
     */
    private fun shuffledPicks(candidates: List<ScoredRecommendation>): List<RecommendationPick> =
        candidates.sortedWith(
            compareByDescending<ScoredRecommendation> { it.score }
                .thenBy { java.util.Random(quickPickSeed xor it.game.id.toLong()).nextLong() }
        )
            .take(LANE_CANDIDATES)
            .map { RecommendationPick(it.game, it.reason) }

    private fun scoreGamesForGroup(
        owned: List<GameItem>,
        groupNames: Set<String>,
        playerCount: Int?
    ): List<ScoredRecommendation> {
        val history = historyPlays.value
        val gameById = _allGames.value.associateBy { it.id }
        return owned.mapNotNull { item ->
            val id = item.objectId.toIntOrNull() ?: return@mapNotNull null
            if (!fitsPlayerCount(item, playerCount)) return@mapNotNull null
            val matchingPlays = history.filter { play ->
                if (play.gameId != id) return@filter false
                val playNames = play.players.map { it.name.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
                val overlap = playNames.intersect(groupNames).size
                overlap >= groupOverlapThreshold(groupNames.size, playNames.size)
            }
            if (matchingPlays.isEmpty()) return@mapNotNull null
            val avgOverlap = matchingPlays.map { play ->
                val playNames = play.players.map { it.name.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
                playNames.intersect(groupNames).size.toDouble()
            }.average()
            val score = matchingPlays.size * 0.7 + avgOverlap + recentlyPlayedPenalty(id)
            val game = gameById[id] ?: BggGame(id, item.name, item.yearPublished?.toString(), item.thumbnailUrl)
            val lastTogether = matchingPlays.mapNotNull { it.date.toLocalDateOrNull() }.maxOrNull()
            val reason = buildString {
                append("Played ${matchingPlays.size}x with this group")
                if (lastTogether != null) {
                    append(", last ${daysAgoText(ChronoUnit.DAYS.between(lastTogether, LocalDate.now()).toInt())}")
                }
            }
            ScoredRecommendation(game, score, reason)
        }.filter { it.score > 0.0 }
    }

    private fun scoreRematchCandidate(anchorPlay: LoggedPlay, item: GameItem, history: List<LoggedPlay>): Double {
        val relationBonus = when {
            item.name.equals(anchorPlay.gameName, ignoreCase = true) -> 1.5
            item.name.contains(anchorPlay.gameName, ignoreCase = true) ||
                anchorPlay.gameName.contains(item.name, ignoreCase = true) -> 1.0
            else -> 0.0
        }
        val sameGroupPlays = history.count { play ->
            val anchorNames = anchorPlay.players.map { it.name.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
            val playNames = play.players.map { it.name.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
            play.gameId == item.objectId.toIntOrNull() && playNames.intersect(anchorNames).size >= groupOverlapThreshold(anchorNames.size, playNames.size)
        }
        return relationBonus + sameGroupPlays * 0.35
    }

    private fun recentlyPlayedPenalty(gameId: Int): Double {
        val lastPlayed = historyPlays.value
            .filter { it.gameId == gameId }
            .mapNotNull { it.date.toLocalDateOrNull() }
            .maxOrNull() ?: return 0.0
        val days = ChronoUnit.DAYS.between(lastPlayed, LocalDate.now()).toInt()
        return when {
            days < 7 -> -1.4
            days < 21 -> -0.6
            days > 90 -> 0.9
            else -> 0.0
        }
    }

    private fun fitsPlayerCount(item: GameItem, playerCount: Int?): Boolean =
        playerCount == null || playerCountFitScore(item, playerCount) > 0.0

    private fun playerCountFitScore(item: GameItem, playerCount: Int?): Double {
        if (playerCount == null) return 0.5
        fun String?.containsCount(n: Int) =
            this?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.contains(n) == true
        if (item.notRecommendedPlayers.containsCount(playerCount)) return 0.0
        val inBest = item.bestPlayers.containsCount(playerCount)
        val inRecommended = item.recommendedPlayers.containsCount(playerCount)
        val min = item.minPlayers
        val max = item.maxPlayers
        val inOfficialRange = (min == null || playerCount >= min) && (max == null || playerCount <= max)
        return when {
            inBest -> 2.0
            inRecommended -> 1.6
            inOfficialRange -> 1.2
            else -> 0.0
        }
    }

    private fun recommendationReasonForPlayerCount(item: GameItem, playerCount: Int): String =
        when {
            item.bestPlayers?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.contains(playerCount) == true ->
                "Best at $playerCount ${if (playerCount == 1) "player" else "players"}"
            item.recommendedPlayers?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.contains(playerCount) == true ->
                "Recommended for $playerCount ${if (playerCount == 1) "player" else "players"}"
            item.minPlayers != null && item.maxPlayers != null ->
                "Fits ${item.minPlayers}-${item.maxPlayers} players"
            else -> "Good fit for $playerCount players"
        }

    private fun groupOverlapThreshold(groupSize: Int, playSize: Int): Int = when {
        groupSize <= 1 || playSize <= 1 -> 1
        minOf(groupSize, playSize) <= 2 -> 2
        else -> 3
    }

    private fun normalizePlayersForPosting(players: List<PlayerResult>): List<PlayerResult> {
        return players.map { player ->
            val trimmedName = player.name.trim()
            if (trimmedName.isBlank()) {
                player.copy(name = trimmedName)
            } else {
                val match = resolveRosterPlayer(trimmedName)
                if (match != null) player.copy(name = match.displayName) else player.copy(name = trimmedName)
            }
        }
    }

    private fun resolveRosterPlayer(name: String): Player? {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return null
        val lower = trimmed.lowercase()
        return _players.value.firstOrNull { player ->
            (listOf(player.displayName) + player.aliases).any { it.lowercase().trim() == lower }
        }
    }

    private suspend fun savePlayerHintsFromCurrentPlay() {
        val originals = _originalScannedNames
        if (originals.isEmpty()) return
        val finalPlayers = _editablePlayers.value
        val now = System.currentTimeMillis()
        val store = container.canonicalCollectionStore
        finalPlayers.forEachIndexed { i, pr ->
            val originalName = originals.getOrNull(i) ?: return@forEachIndexed
            val rosterPlayer = resolveRosterPlayer(pr.name) ?: return@forEachIndexed
            val normalizedOriginal = normalizeForRecognition(originalName)
            val normalizedFinal = normalizeForRecognition(rosterPlayer.displayName)
            if (normalizedOriginal != normalizedFinal) {
                val hint = PlayerRecognitionHint(
                    scannedNameNormalized   = normalizedOriginal,
                    confirmedRosterPlayerId = rosterPlayer.id,
                    playerDisplayName       = rosterPlayer.displayName,
                    timesConfirmed          = 1,
                    lastConfirmedAt         = now
                )
                store.savePlayerRecognitionHint(hint)
                Log.d(TAG_PLAYER, "saved hint '${originalName}' -> '${rosterPlayer.displayName}'")
            }
        }
        _playerRecognitionHintsCache = store.getPlayerRecognitionHints()
        _originalScannedNames = emptyList()
    }

    fun getPlayerRecognitionHintCount(): Int = _playerRecognitionHintsCache.size

    fun clearPlayerRecognitionHints() {
        viewModelScope.launch {
            container.canonicalCollectionStore.clearPlayerRecognitionHints()
            _playerRecognitionHintsCache = emptyList()
            Log.d(TAG_PLAYER, "all player recognition hints cleared")
        }
    }

}

private fun String.toLocalDateOrNull(): LocalDate? =
    toFlexibleLocalDateOrNull()

private fun findRelatedGames(game: BggGame, collection: List<BggGame>): GameRelations {
    val name = game.name.trim()
    fun separatorIndex(s: String): Int? = listOf(
        s.indexOf(':').takeIf { it > 0 },
        s.indexOf(" \u2013 ").takeIf { it > 0 },
        s.indexOf(" \u2014 ").takeIf { it > 0 },
        s.indexOf(" - ").takeIf { it > 0 }
    ).filterNotNull().minOrNull()

    // True when `candidate` is an expansion of `root` \u2014 either via separator ("Root: Sub")
    // or via space-separated prefix ("Root Sub" where Sub is not the root itself).
    fun isExpansionOf(candidate: String, root: String): Boolean {
        val c = candidate.trim(); val r = root.trim()
        if (c.equals(r, ignoreCase = true)) return false
        val sep = separatorIndex(c)
        return if (sep != null) c.substring(0, sep).trim().equals(r, ignoreCase = true)
        else c.lowercase().startsWith(r.lowercase() + " ")
    }

    // A big box is a base game: the expansions of the game it holds are its own. Other big boxes
    // are base games too, never chips to log alongside.
    if (BigBox.isBigBox(name)) {
        val expansions = collection.filter { other -> other.id != game.id && BigBox.covers(name, other.name) }
        return GameRelations(isExpansion = false, baseGames = emptyList(), expansions = expansions)
    }
    val mySepIdx = separatorIndex(name)
    val relations = if (mySepIdx != null) {
        // Separator present \u2014 this is an expansion.
        val root = name.substring(0, mySepIdx).trim()
        val baseGames = collection.filter { other ->
            other.id != game.id && separatorIndex(other.name.trim()) == null &&
            other.name.trim().equals(root, ignoreCase = true)
        }
        val siblings = collection.filter { other -> other.id != game.id && isExpansionOf(other.name, root) }
        GameRelations(isExpansion = true, baseGames = baseGames, expansions = siblings)
    } else {
        // No separator \u2014 could be a base game or a space-separated expansion ("Wingspan Expansion").
        val lowerName = name.lowercase()
        val possibleBase = collection.firstOrNull { other ->
            other.id != game.id && separatorIndex(other.name.trim()) == null &&
            lowerName.startsWith(other.name.trim().lowercase() + " ")
        }
        if (possibleBase != null) {
            // Space-separated expansion detected.
            val siblings = collection.filter { other -> other.id != game.id && isExpansionOf(other.name, possibleBase.name) }
            GameRelations(isExpansion = true, baseGames = listOf(possibleBase), expansions = siblings)
        } else {
            // Base game \u2014 find all expansions (separator-based and space-separated).
            val expansions = collection.filter { other -> other.id != game.id && isExpansionOf(other.name, name) }
            GameRelations(isExpansion = false, baseGames = emptyList(), expansions = expansions)
        }
    }
    if (!relations.isExpansion) return relations.copy(expansions = relations.expansions.filterNot { BigBox.isBigBox(it.name) })
    // An expansion can be played with any big box that holds its base game.
    val bigBoxes = collection.filter { other -> other.id != game.id && BigBox.covers(other.name, name) }
    return relations.copy(
        baseGames = relations.baseGames + bigBoxes.filter { box -> relations.baseGames.none { it.id == box.id } },
        expansions = relations.expansions.filterNot { BigBox.isBigBox(it.name) }
    )
}

private fun levenshtein(a: String, b: String): Int {
    val m = a.length; val n = b.length
    val dp = Array(m + 1) { i -> IntArray(n + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
    for (i in 1..m) for (j in 1..n) {
        dp[i][j] = if (a[i - 1] == b[j - 1]) dp[i - 1][j - 1] else 1 + minOf(dp[i - 1][j], dp[i][j - 1], dp[i - 1][j - 1])
    }
    return dp[m][n]
}
