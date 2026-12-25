package cz.nicolsburg.boardflow

import android.accounts.Account
import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.nicolsburg.boardflow.BuildConfig
import cz.nicolsburg.boardflow.data.BggApiClient
import cz.nicolsburg.boardflow.data.BggCache
import cz.nicolsburg.boardflow.data.BggImageCache
import cz.nicolsburg.boardflow.data.BggRepository
import cz.nicolsburg.boardflow.data.CanonicalCollectionStore
import cz.nicolsburg.boardflow.data.refreshBggPlayCache
import cz.nicolsburg.boardflow.data.CsvParser
import cz.nicolsburg.boardflow.data.GoogleApiClient
import cz.nicolsburg.boardflow.data.SecurePreferences
import cz.nicolsburg.boardflow.data.SyncForegroundService
import cz.nicolsburg.boardflow.model.BggCredentials
import cz.nicolsburg.boardflow.model.CollectionStatusUpdate
import cz.nicolsburg.boardflow.model.collectionMergeTarget
import cz.nicolsburg.boardflow.model.GameItem
import cz.nicolsburg.boardflow.model.withSyncedCollectionEntry
import cz.nicolsburg.boardflow.model.hasSyncedCollectionStatus
import cz.nicolsburg.boardflow.model.sleeveTracking
import cz.nicolsburg.boardflow.model.syncedCollectionEntry
import cz.nicolsburg.boardflow.model.syncedSleeveMarker
import cz.nicolsburg.boardflow.model.withSyncedSleeveMarker
import cz.nicolsburg.boardflow.model.LogEntry
import cz.nicolsburg.boardflow.model.SleeveTrackingState
import cz.nicolsburg.boardflow.model.SpreadsheetDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SyncViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        private const val CANONICAL_SNAPSHOT_ID = "__canonical_collection__"
    }

    // Local extension for string-to-bool conversion (matches GoogleApiClient)
    private fun String?.toBoolFlag(): Boolean {
        if (this == null) return false
        val s = this.trim().lowercase()
        return s == "1" || s == "1.0" || s == "true" || s == "yes"
    }
    private val securePrefs = SecurePreferences(app)
    private val collectionStore = CanonicalCollectionStore.getInstance(app)
    private val bggRepository = BggRepository()

    private val _account = MutableStateFlow<Account?>(null)
    val account: StateFlow<Account?> = _account.asStateFlow()

    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _hasBggCredentials = MutableStateFlow(securePrefs.hasCredentials())
    val hasBggCredentials: StateFlow<Boolean> = _hasBggCredentials.asStateFlow()

    private var syncJob: Job? = null

    private val _lastSyncedAt = MutableStateFlow(securePrefs.lastSyncedAt)
    val lastSyncedAt: StateFlow<Long> = _lastSyncedAt.asStateFlow()

    private val _spreadsheetId = MutableStateFlow("")
    val spreadsheetId: StateFlow<String> = _spreadsheetId.asStateFlow()

    private val _spreadsheetTitle = MutableStateFlow(securePrefs.syncSpreadsheetTitle)
    val spreadsheetTitle: StateFlow<String> = _spreadsheetTitle.asStateFlow()

    private val _sheetTabName = MutableStateFlow(SyncConfig.SHEET_TAB_NAME)
    val sheetTabName: StateFlow<String> = _sheetTabName.asStateFlow()

    private val _collectionGames = MutableStateFlow<List<GameItem>>(emptyList())
    val collectionGames: StateFlow<List<GameItem>> = _collectionGames.asStateFlow()

    /** BoardGameGeek search from the My Shelf search field, for adding a game that is not on the shelf. */
    val shelfBggSearch = cz.nicolsburg.boardflow.data.BggGameSearch(bggRepository, viewModelScope)

    // Games opened from a BGG search, keyed by BGG id: added to the shelf when a status is saved for them.
    private val stagedShelfGames = java.util.concurrent.ConcurrentHashMap<Int, GameItem>()

    private val _collectionLoading = MutableStateFlow(false)
    val collectionLoading: StateFlow<Boolean> = _collectionLoading.asStateFlow()

    private val _collectionError = MutableStateFlow<String?>(null)
    val collectionError: StateFlow<String?> = _collectionError.asStateFlow()

    private val _sleevesExcludedGameIds = MutableStateFlow(securePrefs.getSleevesExcludedGameIds())
    val sleevesExcludedGameIds: StateFlow<Set<String>> = _sleevesExcludedGameIds.asStateFlow()

    private val _sleeveInventory = MutableStateFlow<Map<String, Int>>(emptyMap())
    val sleeveInventory: StateFlow<Map<String, Int>> = _sleeveInventory.asStateFlow()

    private val collectionMutex = Mutex()
    private val refreshMutex = Mutex()
    @Volatile private var suppressLog = false

    init {
        viewModelScope.launch(Dispatchers.IO) {
            _sleeveInventory.value = collectionStore.getSleeveInventory()
        }
    }

    private enum class CollectionUpdateSource {
        BGG,
        SHEET,
        SLEEVES,
        FULL
    }

    fun setAccount(account: Account?) {
        _account.value = account
        if (account != null) loadMissingSpreadsheetTitle(account)
    }

    fun setSpreadsheetId(id: String) {
        val normalizedId = extractSheetId(id)
        if (normalizedId != securePrefs.syncSpreadsheetId) {
            // Another sheet: its name is not known yet.
            _spreadsheetTitle.value = ""
            securePrefs.syncSpreadsheetTitle = ""
        }
        _spreadsheetId.value = normalizedId
        securePrefs.syncSpreadsheetId = normalizedId
        _account.value?.let(::loadMissingSpreadsheetTitle)
    }

    /**
     * Sheets connected before the name was stored only have an id: ask Google for the name once
     * signed in. Quiet on failure; the Sync screen then says "Connected sheet".
     */
    private fun loadMissingSpreadsheetTitle(account: Account) {
        val id = _spreadsheetId.value.ifBlank { securePrefs.syncSpreadsheetId }
        if (id.isBlank() || _spreadsheetTitle.value.isNotBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { GoogleApiClient(getApplication(), account, id).getSpreadsheetDetails() }
                .onSuccess { details ->
                    if (details.id == _spreadsheetId.value && details.title != details.id) {
                        _spreadsheetTitle.value = details.title
                        securePrefs.syncSpreadsheetTitle = details.title
                    }
                }
        }
    }

    fun setSheetTabName(name: String) {
        _sheetTabName.value = name.trim().ifBlank { SyncConfig.SHEET_TAB_NAME }
    }

    fun refreshCredentialState() {
        _hasBggCredentials.value = securePrefs.hasCredentials()
    }

    fun reloadLocalSyncPreferences() {
        _spreadsheetTitle.value = securePrefs.syncSpreadsheetTitle
        setSpreadsheetId(securePrefs.syncSpreadsheetId)
        setSheetTabName(securePrefs.syncSheetTabName)
        _sleevesExcludedGameIds.value = securePrefs.getSleevesExcludedGameIds()
        viewModelScope.launch(Dispatchers.IO) {
            _sleeveInventory.value = collectionStore.getSleeveInventory()
        }
    }

    fun toggleSleeveGameExclusion(objectId: String) {
        val updated = _sleevesExcludedGameIds.value.toMutableSet()
        if (objectId in updated) updated.remove(objectId) else updated.add(objectId)
        _sleevesExcludedGameIds.value = updated
        securePrefs.saveSleevesExcludedGameIds(updated)
    }

    fun excludeAllSleeveGames(ids: Set<String>) {
        val updated = _sleevesExcludedGameIds.value + ids
        _sleevesExcludedGameIds.value = updated
        securePrefs.saveSleevesExcludedGameIds(updated)
    }

    fun includeAllSleeveGames() {
        _sleevesExcludedGameIds.value = emptySet()
        securePrefs.saveSleevesExcludedGameIds(emptySet())
    }

    fun adjustSleeveInventory(genericName: String, delta: Int) {
        val current = _sleeveInventory.value[genericName] ?: 0
        val newCount = (current + delta).coerceAtLeast(0)
        _sleeveInventory.value = if (newCount == 0) {
            _sleeveInventory.value - genericName
        } else {
            _sleeveInventory.value + (genericName to newCount)
        }
        viewModelScope.launch(Dispatchers.IO) {
            collectionStore.setSleeveInventoryCount(genericName, newCount)
        }
    }

    fun setSleeveInventoryCount(genericName: String, count: Int) {
        val newCount = count.coerceAtLeast(0)
        _sleeveInventory.value = if (newCount == 0) {
            _sleeveInventory.value - genericName
        } else {
            _sleeveInventory.value + (genericName to newCount)
        }
        viewModelScope.launch(Dispatchers.IO) {
            collectionStore.setSleeveInventoryCount(genericName, newCount)
        }
    }

    fun canEditSleeveTracking(): Boolean = true

    fun updateSleeveTrackingStatus(
        game: GameItem,
        status: SleeveTrackingState,
        onSuccess: ((GameItem) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        if (status == SleeveTrackingState.UNKNOWN) {
            onError?.invoke("Pick a concrete sleeve status.")
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                collectionStore.saveSleeveTracking(game.objectId, status)
                val updatedGame = game.withSpreadsheetValue("sleeved", status.sheetValue)
                patchCollectionGame(updatedGame)
                withContext(Dispatchers.Main.immediate) {
                    onSuccess?.invoke(updatedGame)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entry("Sleeves", e.message ?: "Could not update sleeve status", LogEntry.Type.ERROR)
                withContext(Dispatchers.Main.immediate) {
                    onError?.invoke(e.message ?: "Could not update sleeve status")
                }
                return@launch
            }
            // The status is saved and showing; the sheet and BGG copies follow in the background
            // and report into the sync log rather than holding the UI.
            try {
                maybeMirrorSleeveTrackingToSheet(game.objectId, status, game.name)
                maybeMirrorSleeveTrackingToBgg(game.objectId, status)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entry("Sleeves", e.message ?: "Could not back up sleeve status", LogEntry.Type.ERROR)
            }
        }
    }

    fun connectExistingSpreadsheet(account: Account, input: String) = runSync("Connect spreadsheet") {
        val resolvedId = extractSheetId(input).trim()
        require(resolvedId.isNotBlank()) { "Paste a Google Sheets URL or spreadsheet ID first." }
        entry("Google Sheets", "Checking spreadsheet access", LogEntry.Type.INFO)
        // The tab is not known yet: a blank name makes the client use the sheet's first tab, the one
        // that is stored below. (The default name would only work for a tab called GAMES.)
        val api = GoogleApiClient(getApplication(), account, resolvedId, sheetTabName = "")
        val details = api.getSpreadsheetDetails()
        val headerMap = api.readHeaderMap()
        if (headerMap.isEmpty()) {
            api.writeHeaderRow(SyncConfig.DEFAULT_SHEET_HEADERS)
            entry("Google Sheets", "Added columns to ${details.firstSheetTitle}", LogEntry.Type.INFO)
        } else {
            entry("Google Sheets", "Using tab ${details.firstSheetTitle}", LogEntry.Type.INFO)
        }
        applySpreadsheet(details)
        entry("Connected", details.title, LogEntry.Type.DONE)
        loadCollection(account)
    }

    fun createSpreadsheetFromBgg(account: Account) = runSync("Create spreadsheet from BGG") {
        val username = requireBggCredentials().username
        val collection = loadBggCollection(forceRefresh = true)
        val details = GoogleApiClient.createSpreadsheet(
            context = getApplication(),
            account = account,
            title = "$username BGG Collection",
            sheetTitle = "Collection",
            headers = SyncConfig.DEFAULT_SHEET_HEADERS
        )
        applySpreadsheet(details)
        entry("Google Sheets", "Created ${details.title}", LogEntry.Type.INFO)
        val api = GoogleApiClient(getApplication(), account, details.id, details.firstSheetTitle)
        syncCollectionToSheet(api, collection)
        if (isActive) {
            loadCollection(account, forceRefresh = true)
        }
    }

    fun syncCsv(account: Account, resolver: ContentResolver, csvUri: Uri) =
        runSync("CSV Sync - tab: ${_sheetTabName.value}") {
            entry("CSV", "Reading file", LogEntry.Type.INFO)
            val table = CsvParser.parseTable(resolver, csvUri)
                ?: throw IllegalStateException("Could not open the file.")
            // Checked before anything is written: a file without ids would add one empty row per line.
            check("objectid" in table.headers) {
                "This file has no 'objectid' column. Export your collection from BoardGameGeek as CSV and pick that file."
            }
            val rows = table.rows.filter { !it["objectid"].isNullOrBlank() }
            val skippedNoId = table.rows.size - rows.size
            entry("CSV", "${rows.size} games found", LogEntry.Type.INFO)
            if (skippedNoId > 0) {
                entry("CSV", "$skippedNoId rows without an objectid skipped", LogEntry.Type.INFO)
            }
            entry("Google Sheets", "Connecting", LogEntry.Type.INFO)
            val api = GoogleApiClient(getApplication(), account, _spreadsheetId.value, _sheetTabName.value)
            val headerMap = api.readHeaderMap()
            val allRows = api.readAllColumns()
            val objectidCol = headerMap["objectid"]
                ?: throw IllegalStateException("No 'objectid' column in sheet header.")
            val sheetById = buildSheetById(allRows, objectidCol)
            // Sheet rows as read, by game: row numbers move when a row is inserted, the contents do not.
            val sheetRowsById = sheetById.mapValues { (_, idx) -> allRows.getOrNull(idx).orEmpty() }
            var updated = 0
            var appended = 0
            var failed = 0
            for (csvRow in rows) {
                if (!isActive) break
                val objectid = csvRow["objectid"]?.trim() ?: ""
                val name = csvRow["objectname"]?.trim()?.ifBlank { objectid } ?: objectid
                try {
                    val rowIdx = if (objectid.isBlank()) null else sheetById[objectid]
                    if (rowIdx != null) {
                        val existing = sheetRowsById[objectid].orEmpty()
                        api.writeCsvRow(rowIdx, csvRow, headerMap, existing)
                        entry(name, "Updated - row ${rowIdx + 1}", LogEntry.Type.UPDATED)
                        updated++
                    } else {
                        val newRowIdx = api.insertRowAfterHeader()
                        // Only once the row exists: a failed insert must not shift the known row numbers.
                        sheetById.replaceAll { _, v -> v + 1 }
                        api.writeCsvRow(newRowIdx, csvRow, headerMap, emptyList())
                        entry(name, "Added - row ${newRowIdx + 1}", LogEntry.Type.INSERTED)
                        if (objectid.isNotBlank()) sheetById[objectid] = newRowIdx
                        appended++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    entry(name, e.message ?: "Unknown error", LogEntry.Type.ERROR)
                    failed++
                }
            }
            val stopped = !isActive
            val summary = buildList {
                if (stopped) add("Stopped early")
                add("$updated updated")
                if (appended > 0) add("$appended new")
                if (failed > 0) add("$failed failed")
            }.joinToString(", ")
            entry("Sync complete", summary, if (stopped) LogEntry.Type.ERROR else LogEntry.Type.DONE)
        }

    fun createFolders(account: Account, saveQrToGallery: Boolean) = runSync("Create Folders & QR Codes") {
        entry("Google Sheets", "Reading sheet", LogEntry.Type.INFO)
        val api = GoogleApiClient(getApplication(), account, _spreadsheetId.value, _sheetTabName.value)
        val rows = api.readGameRows()
        val toProcess = rows.filter { it.shareUrl.isBlank() }
        val toSaveLocally = if (saveQrToGallery) rows.filter { it.shareUrl.isNotBlank() } else emptyList()
        entry(
            "Google Sheets",
            if (saveQrToGallery) {
                "${toProcess.size} need folders, ${toSaveLocally.size} can save locally"
            } else {
                "${toProcess.size} need folders"
            },
            LogEntry.Type.INFO
        )
        var created = 0
        var downloaded = 0
        var skipped = 0
        var failed = 0
        for (row in toProcess) {
            if (!isActive) break
            try {
                val shareUrl = api.createSharedFolder(row.gameName)
                val qrPng = cz.nicolsburg.boardflow.data.QrGenerator.generatePng(shareUrl, row.gameName)
                api.uploadQr(row.gameName, qrPng)
                val qrUrl = api.getLastQrFileUrl()
                api.writeResultToRow(row.rowIndex, shareUrl, qrUrl)
                val detail = if (saveQrToGallery) {
                    val saved = cz.nicolsburg.boardflow.data.QrGenerator.saveToGallery(getApplication(), row.gameName, qrPng)
                    if (saved) "Folder + QR created - saved to Gallery" else "Folder + QR created - QR already in Gallery"
                } else {
                    "Folder + QR created"
                }
                entry(row.gameName, detail, LogEntry.Type.DONE)
                created++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entry(row.gameName, e.message ?: "Unknown error", LogEntry.Type.ERROR)
                failed++
            }
        }
        for (row in toSaveLocally) {
            if (!isActive) break
            val alreadyLocal = cz.nicolsburg.boardflow.data.QrGenerator.isInGallery(
                getApplication(),
                cz.nicolsburg.boardflow.data.QrGenerator.fileName(row.gameName)
            )
            if (alreadyLocal) {
                skipped++
                continue
            }
            try {
                api.createSharedFolder(row.gameName)
                val qrBytes = api.downloadQrBytes()
                if (qrBytes != null) {
                    cz.nicolsburg.boardflow.data.QrGenerator.saveToGallery(getApplication(), row.gameName, qrBytes)
                    entry(row.gameName, "QR downloaded from Drive to Gallery", LogEntry.Type.UPDATED)
                    downloaded++
                } else {
                    entry(row.gameName, "QR not found on Drive", LogEntry.Type.INFO)
                    skipped++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entry(row.gameName, e.message ?: "Unknown error", LogEntry.Type.ERROR)
                failed++
            }
        }
        val summary = buildList {
            if (created > 0) add("$created new")
            if (downloaded > 0) add("$downloaded downloaded")
            if (skipped > 0) add("$skipped already local")
            if (failed > 0) add("$failed failed")
        }.joinToString(", ").ifBlank { "Nothing to do" }
        entry("Done", summary, if (failed > 0) LogEntry.Type.ERROR else LogEntry.Type.DONE)
    }

    fun syncBgg(account: Account, forceRefresh: Boolean) = runSync("BGG API Sync") {
        require(_spreadsheetId.value.isNotBlank()) { "Set a spreadsheet ID before syncing." }
        val collection = loadBggCollection(forceRefresh)
        val api = GoogleApiClient(getApplication(), account, _spreadsheetId.value, _sheetTabName.value)
        syncCollectionToSheet(api, collection)
        if (isActive) {
            loadCollection(account, forceRefresh = true)
        }
    }

    fun refreshCollection(forceRefresh: Boolean = true) = runSync("Refresh Collection") {
        refreshMutex.withLock {
            _collectionLoading.value = true
            _collectionError.value = null
            val logStart = _log.value.size
            try {
                refreshBggPlayHistory()
                val built = buildCanonicalCollectionSnapshot(forceRefresh = forceRefresh, refreshSleeves = true)
                val merged = applyCollectionStatuses(enrichPlayedGames(built))
                replaceCollectionSnapshot(merged)
                _collectionGames.value = merged
                saveSleevesToSheetIfAvailable(merged)
                entry("Done", "${merged.size} games ready", LogEntry.Type.DONE)
                // A refresh with a failed step leaves the time alone, so the next app start tries again.
                if (_log.value.drop(logStart).none { it.type == LogEntry.Type.ERROR }) {
                    securePrefs.lastSyncedAt = System.currentTimeMillis()
                }
                launch { BggImageCache.preloadAll(getApplication(), merged) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val cached = readCanonicalSnapshot()
                _collectionGames.value = cached
                entry("BGG", fallbackMessage(e, cached.size), fallbackLogType(e, cached))
            } finally {
                _collectionLoading.value = false
            }
        }
    }

    fun refreshCollectionSilentlyOnStartup(forceRefresh: Boolean = false) {
        if (!refreshMutex.tryLock()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                refreshCredentialState()
                if (!securePrefs.hasCredentials()) return@launch

                val lastSync = securePrefs.lastSyncedAt
                val staleThresholdMs = 4L * 60 * 60 * 1000
                if (lastSync > 0L && System.currentTimeMillis() - lastSync < staleThresholdMs) return@launch

                val errorsBefore = errorCount.get()
                withSuppressedLogging {
                    refreshBggPlayHistory()
                    val built = buildCanonicalCollectionSnapshot(
                        forceRefresh = forceRefresh,
                        refreshSleeves = true,
                        preferredAccount = _account.value
                    )
                    val merged = applyCollectionStatuses(enrichPlayedGames(built))
                    replaceCollectionSnapshot(merged)
                    _collectionGames.value = merged
                    saveSleevesToSheetIfAvailable(merged)
                    launch { BggImageCache.preloadAll(getApplication(), merged) }
                }
                // A step that failed (offline, BGG busy) leaves the time alone: the next start tries again.
                if (errorCount.get() == errorsBefore) {
                    val now = System.currentTimeMillis()
                    _lastSyncedAt.value = now
                    securePrefs.lastSyncedAt = now
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Silent startup refresh should fail quietly and leave cached data in place.
            } finally {
                refreshMutex.unlock()
            }
        }
    }

    fun refreshSleeveDataFromBgg(forceRefresh: Boolean = true) = runSync("BGG Sleeve Refresh") {
        refreshMutex.withLock {
            val existingGames = currentOrCachedCollection()
            require(existingGames.isNotEmpty()) { "Refresh your collection from BGG first." }
            val refreshed = fetchSleeveUpdates(existingGames, forceRefresh)
            val merged = mergeGameItems(existingGames, refreshed, CollectionUpdateSource.SLEEVES)
            replaceCollectionSnapshot(merged)
            _collectionGames.value = merged
            saveSleevesToSheetIfAvailable(merged)
        }
    }

    fun loadCollection(account: Account, forceRefresh: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            _collectionLoading.value = true
            _collectionError.value = null
            try {
                _account.value = account
                val cached = readCanonicalSnapshot()
                if (!forceRefresh && cached.isNotEmpty()) {
                    _collectionGames.value = cached
                    return@launch
                }
                refreshMutex.withLock {
                    val merged = applyCollectionStatuses(
                        buildCanonicalCollectionSnapshot(
                            forceRefresh = forceRefresh,
                            refreshSleeves = false,
                            preferredAccount = account
                        )
                    )
                    replaceCollectionSnapshot(merged)
                    _collectionGames.value = merged
                    launch { BggImageCache.preloadAll(getApplication(), merged) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val cached = readCanonicalSnapshot()
                _collectionGames.value = cached
                entry("BGG", fallbackMessage(e, cached.size), fallbackLogType(e, cached))
            } finally {
                _collectionLoading.value = false
            }
        }
    }

    fun loadCachedCollection() {
        viewModelScope.launch(Dispatchers.IO) {
            _collectionLoading.value = true
            _collectionError.value = null
            val cached = readCanonicalSnapshot()
            _collectionGames.value = cached
            _collectionLoading.value = false
        }
    }

    fun clearCollectionCache() {
        viewModelScope.launch(Dispatchers.IO) {
            collectionStore.clearAllGames()
            securePrefs.clearLegacyCollectionArtifacts()
            _collectionGames.value = emptyList()
        }
    }

    fun appendLog(name: String, status: String = "", type: LogEntry.Type = LogEntry.Type.INFO) {
        entry(name, status, type)
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    fun stopSync() {
        val activeJob = syncJob
        if (activeJob?.isActive == true) {
            activeJob.cancel()
            entry("Stopped", "Cancelled by user", LogEntry.Type.INFO)
        }
    }

    // Counts failed steps even while the log is silenced (the startup refresh), so a refresh that
    // fetched nothing is not recorded as a sync.
    private val errorCount = java.util.concurrent.atomic.AtomicInteger()

    private fun entry(name: String, status: String, type: LogEntry.Type) {
        if (type == LogEntry.Type.ERROR) errorCount.incrementAndGet()
        if (suppressLog) return
        // A stopped sync unwinds through steps that may still report the cancellation as a failure.
        if (type == LogEntry.Type.ERROR && syncJob?.isCancelled == true) return
        // Steps report from several threads; a plain read-then-write would drop entries.
        _log.update { it + LogEntry(name, status, type) }
    }

    private suspend fun <T> withSuppressedLogging(block: suspend () -> T): T {
        suppressLog = true
        return try {
            block()
        } finally {
            suppressLog = false
        }
    }

    private fun runSync(title: String, block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
        syncJob?.cancel()
        val app = getApplication<Application>()
        val label = sentenceCase(title)
        // Keeps the process alive (and its network) when the user switches apps mid-sync.
        SyncForegroundService.start(app, label)
        syncJob = viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            // Shown as "last synced"; the stored time that gates the automatic startup refresh is only
            // written by a collection refresh that went through (see refreshCollection).
            _lastSyncedAt.value = System.currentTimeMillis()
            refreshCredentialState()
            entry(title, "Starting...", LogEntry.Type.HEADER)
            val logStart = _log.value.size
            var cancelled = false
            try {
                block()
            } catch (_: CancellationException) {
                // User-initiated cancellation is already reflected in the sync log.
                cancelled = true
            } catch (e: Exception) {
                entry("Error", e.message ?: "Unknown error", LogEntry.Type.ERROR)
            } finally {
                if (syncJob == currentCoroutineContext()[Job]) {
                    _busy.value = false
                    SyncForegroundService.stop()
                    if (!cancelled) {
                        val error = _log.value.drop(logStart).lastOrNull { it.type == LogEntry.Type.ERROR }
                        SyncForegroundService.finished(app, label, error?.let { listOf(it.name, it.status).filter(String::isNotBlank).joinToString(": ") })
                    }
                }
            }
        }
    }

    /** "Refresh Collection" -> "Refresh collection"; words in capitals (BGG, QR) stay. */
    private fun sentenceCase(title: String): String =
        title.split(" ").mapIndexed { i, word ->
            if (i == 0 || word.any { it.isLowerCase() }.not()) word else word.lowercase()
        }.joinToString(" ")

    private suspend fun replaceCollectionSnapshot(games: List<GameItem>) {
        collectionMutex.withLock {
            writeCanonicalSnapshotLocked(games)
        }
    }

    private suspend fun patchCollectionGame(game: GameItem) {
        collectionMutex.withLock {
            val updatedGames = readCanonicalSnapshotLocked().map { existing ->
                if (existing.objectId == game.objectId) game else existing
            }
            writeCanonicalSnapshotLocked(updatedGames)
            _collectionGames.value = updatedGames
        }
    }

    private fun maybeMirrorSleeveTrackingToSheet(
        objectId: String,
        status: SleeveTrackingState,
        gameName: String
    ) {
        val account = _account.value
        val spreadsheetId = _spreadsheetId.value
        val sheetTabName = _sheetTabName.value
        if (account == null || spreadsheetId.isBlank()) {
            entry("Sleeves", "Saved locally for $gameName", LogEntry.Type.UPDATED)
            return
        }
        try {
            val api = GoogleApiClient(getApplication(), account, spreadsheetId, sheetTabName)
            val changed = api.writeFieldByObjectId(objectId, "sleeved", status.sheetValue)
            entry(
                "Google Sheets",
                if (changed) "Updated sleeve status for $gameName" else "Sleeve status already current for $gameName",
                LogEntry.Type.UPDATED
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("Google Sheets", e.message ?: "Could not mirror sleeve status", LogEntry.Type.ERROR)
        }
    }

    /**
     * Backs the sleeve status up into the game's BGG private comment. Games without a BGG
     * collection entry are skipped, and a failure here never fails the local save.
     */
    private suspend fun maybeMirrorSleeveTrackingToBgg(objectId: String, status: SleeveTrackingState) {
        val credentials = securePrefs.getCredentials() ?: return
        val gameId = objectId.toIntOrNull() ?: return
        val game = currentOrCachedCollection().firstOrNull { it.objectId == objectId } ?: return
        if (game.hasSyncedCollectionStatus && game.syncedCollectionEntry() == null) return
        try {
            bggRepository.login(credentials).getOrThrow()
            val written = bggRepository.saveSleeveMarker(gameId, status).getOrThrow()
            if (written) {
                // Patch the game as it is now: another edit may have landed while BGG was written.
                collectionMutex.withLock {
                    val updatedGames = readCanonicalSnapshotLocked().map { existing ->
                        if (existing.objectId == objectId) existing.withSyncedSleeveMarker(status) else existing
                    }
                    writeCanonicalSnapshotLocked(updatedGames)
                    _collectionGames.value = updatedGames
                }
                entry("BGG", "Backed up sleeve status for ${game.name}", LogEntry.Type.UPDATED)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("BGG", e.message ?: "Could not back up sleeve status", LogEntry.Type.ERROR)
        }
    }

    /**
     * Writes the sleeve status of every game whose BGG private comment marker is missing or out
     * of date. One read and one post per game, so it is a manual action rather than part of sync.
     */
    fun backupSleeveStatusToBgg() = runSync("Back Up Sleeve Status to BGG") {
        val credentials = requireBggCredentials()
        val games = currentOrCachedCollection()
        require(games.any { it.hasSyncedCollectionStatus }) { "Refresh your collection from BGG first." }
        val pending = games.filter { game ->
            game.sleeveTracking != SleeveTrackingState.UNKNOWN &&
                game.syncedCollectionEntry() != null &&
                game.syncedSleeveMarker != game.sleeveTracking
        }
        if (pending.isEmpty()) {
            entry("Done", "BGG already has every sleeve status", LogEntry.Type.DONE)
            return@runSync
        }
        bggRepository.login(credentials).getOrThrow()
        val written = mutableMapOf<String, SleeveTrackingState>()
        var skipped = 0
        var failed = 0
        var consecutiveFailures = 0
        for ((index, game) in pending.withIndex()) {
            if (!isActive) break
            if (index > 0) kotlinx.coroutines.delay(1_500)
            val gameId = game.objectId.toIntOrNull() ?: continue
            val state = game.sleeveTracking
            bggRepository.saveSleeveMarker(gameId, state)
                .onSuccess { saved ->
                    consecutiveFailures = 0
                    if (saved) written[game.objectId] = state else skipped++
                }
                .onFailure { error ->
                    failed++
                    consecutiveFailures++
                    entry(game.name, error.message ?: "Could not back up sleeve status", LogEntry.Type.ERROR)
                }
            if (consecutiveFailures >= 3) {
                entry("BGG", "Stopping after repeated failures", LogEntry.Type.ERROR)
                break
            }
        }
        if (written.isNotEmpty()) {
            collectionMutex.withLock {
                val updatedGames = readCanonicalSnapshotLocked().map { game ->
                    written[game.objectId]?.let(game::withSyncedSleeveMarker) ?: game
                }
                writeCanonicalSnapshotLocked(updatedGames)
                _collectionGames.value = updatedGames
            }
        }
        val summary = buildList {
            if (written.isNotEmpty()) add("${written.size} backed up")
            if (skipped > 0) add("$skipped not in collection")
            if (failed > 0) add("$failed failed")
        }.joinToString(", ").ifBlank { "Nothing to do" }
        entry("Done", summary, if (failed > 0) LogEntry.Type.ERROR else LogEntry.Type.DONE)
    }

    private fun applySpreadsheet(details: SpreadsheetDetails) {
        _spreadsheetId.value = details.id
        _spreadsheetTitle.value = details.title
        _sheetTabName.value = details.firstSheetTitle
        securePrefs.syncSpreadsheetId = details.id
        securePrefs.syncSpreadsheetTitle = details.title
        securePrefs.syncSheetTabName = details.firstSheetTitle
    }

    private suspend fun loadBggCollection(forceRefresh: Boolean): List<BggApiClient.BggGame> {
        val credentials = requireBggCredentials()
        val cache = BggCache(getApplication())
        if (!forceRefresh && cache.exists(credentials.username)) {
            entry("BGG", "Loading from cache", LogEntry.Type.INFO)
            val cached = cache.load(credentials.username)
            if (cached.none { it.bggbestplayers.isBlank() && it.bggrecplayers.isBlank() && it.bggrecagerange.isBlank() }) {
                return cached
            }
            entry("BGG", "Refreshing cached game details", LogEntry.Type.INFO)
            return enrichBggCollectionDetails(cached, BggApiClient(BuildConfig.BGG_XML_API_TOKEN))
                .also { cache.save(credentials.username, it) }
        }
        if (forceRefresh) cache.delete(credentials.username)
        entry("BGG", "Fetching collection", LogEntry.Type.INFO)
        val client = BggApiClient(BuildConfig.BGG_XML_API_TOKEN)
        val games = client.fetchCollection(credentials.username, credentials.password)
        entry("BGG", "${games.size} games, fetching details", LogEntry.Type.INFO)
        return enrichBggCollectionDetails(games, client).also { cache.save(credentials.username, it) }
    }

    private suspend fun enrichBggCollectionDetails(
        games: List<BggApiClient.BggGame>,
        client: BggApiClient
    ): List<BggApiClient.BggGame> {
        return try {
            val thingDetails = client.fetchThingDetails(games.map { it.objectid })
            // Keeps BGG's own item type: the collection lists owned expansions as "boardgame".
            collectionStore.saveBggGameDetails(thingDetails.values)
            val enriched = games.map { game ->
                val detail = thingDetails[game.objectid] ?: return@map game
                game.copy(
                    avgweight = detail.avgweight.ifBlank { game.avgweight },
                    bggbestplayers = detail.bggbestplayers.ifBlank { game.bggbestplayers },
                    bggrecplayers = detail.bggrecplayers.ifBlank { game.bggrecplayers },
                    bggnotrecplayers = detail.bggnotrecplayers.ifBlank { game.bggnotrecplayers },
                    bggrecagerange = detail.bggrecagerange.ifBlank { game.bggrecagerange },
                    bgglanguagedependence = detail.bgglanguagedependence.ifBlank { game.bgglanguagedependence }
                )
            }
            entry("BGG", "${enriched.size} games fetched", LogEntry.Type.INFO)
            enriched
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("BGG", "Could not fetch game details: ${e.message}", LogEntry.Type.ERROR)
            games
        }
    }

    private suspend fun syncCollectionToSheet(api: GoogleApiClient, collection: List<BggApiClient.BggGame>) {
        val headerMap = api.readHeaderMap()
        val allRows = api.readAllColumns()
        val objectidCol = headerMap["objectid"]
            ?: throw IllegalStateException("No 'objectid' column in the first sheet.")
        val sheetById = buildSheetById(allRows, objectidCol)
        // Sheet rows as read, by game: row numbers move when a row is inserted, the contents do not.
        val sheetRowsById = sheetById.mapValues { (_, idx) -> allRows.getOrNull(idx).orEmpty() }
        var updated = 0
        var appended = 0
        var failed = 0
        for (game in collection) {
            if (!currentCoroutineContext().isActive) break
            try {
                val rowIdx = sheetById[game.objectid]
                if (rowIdx != null) {
                    api.writeBggRow(
                        rowIdx,
                        game,
                        headerMap,
                        sheetRowsById[game.objectid].orEmpty()
                    )
                    entry(game.objectname, "Updated - row ${rowIdx + 1}", LogEntry.Type.UPDATED)
                    updated++
                } else {
                    val newRowIdx = api.insertRowAfterHeader()
                    // Only once the row exists: a failed insert must not shift the known row numbers.
                    sheetById.replaceAll { _, v -> v + 1 }
                    api.writeBggRow(newRowIdx, game, headerMap, emptyList())
                    entry(game.objectname, "Added - row ${newRowIdx + 1}", LogEntry.Type.INSERTED)
                    sheetById[game.objectid] = newRowIdx
                    appended++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entry(game.objectname, e.message ?: "Unknown error", LogEntry.Type.ERROR)
                failed++
            }
        }
        val syncSummary = buildList {
            add("$updated updated")
            if (appended > 0) add("$appended new")
            if (failed > 0) add("$failed failed")
        }.joinToString(", ")
        entry("Sync complete", syncSummary, if (failed > 0) LogEntry.Type.ERROR else LogEntry.Type.DONE)
    }

    private fun buildSheetById(allRows: List<List<Any>>, objectidCol: Int): MutableMap<String, Int> {
        val map = mutableMapOf<String, Int>()
        for (i in SyncConfig.HEADER_ROW_INDEX + 1 until allRows.size) {
            val id = allRows[i].getOrNull(objectidCol)?.toString()?.trim() ?: ""
            if (id.isNotBlank()) map[id] = i
        }
        return map
    }

    private fun extractSheetId(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return ""

        runCatching { Uri.parse(trimmed) }.getOrNull()?.let { uri ->
            val segments = uri.pathSegments
            val dIndex = segments.indexOf("d")
            if (dIndex >= 0) {
                segments.getOrNull(dIndex + 1)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            }
            uri.getQueryParameter("id")?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        }

        val slashDMatch = Regex("/d/([a-zA-Z0-9_-]+)").find(trimmed)
        if (slashDMatch != null) {
            return slashDMatch.groupValues[1]
        }

        return trimmed
    }

    private fun String?.meaningfulOr(fallback: String?): String? {
        return this?.trim()?.ifBlank { null } ?: fallback
    }

    private fun activeSnapshotId(): String {
        return CANONICAL_SNAPSHOT_ID
    }

    private fun mergeGameItem(
        old: GameItem,
        update: GameItem,
        source: CollectionUpdateSource
    ): GameItem {
        return when (source) {
            CollectionUpdateSource.BGG -> old.copy(
                identity = update.identity,
                stats = GameItem.Stats(
                    rank = update.stats.rank ?: old.stats.rank,
                    averageRating = update.stats.averageRating ?: old.stats.averageRating,
                    bayesAverage = update.stats.bayesAverage ?: old.stats.bayesAverage,
                    weight = update.stats.weight ?: old.stats.weight,
                    yearPublished = update.stats.yearPublished ?: old.stats.yearPublished,
                    playingTime = update.stats.playingTime ?: old.stats.playingTime,
                    minPlayTime = update.stats.minPlayTime ?: old.stats.minPlayTime,
                    maxPlayTime = update.stats.maxPlayTime ?: old.stats.maxPlayTime,
                    numOwned = update.stats.numOwned ?: old.stats.numOwned,
                    languageDependence = update.stats.languageDependence.meaningfulOr(old.stats.languageDependence),
                    language = update.stats.language.meaningfulOr(old.stats.language)
                ),
                players = GameItem.Players(
                    minPlayers = update.players.minPlayers ?: old.players.minPlayers,
                    maxPlayers = update.players.maxPlayers ?: old.players.maxPlayers,
                    bestPlayers = update.players.bestPlayers.meaningfulOr(old.players.bestPlayers),
                    recommendedPlayers = update.players.recommendedPlayers.meaningfulOr(old.players.recommendedPlayers),
                    notRecommendedPlayers = update.players.notRecommendedPlayers.meaningfulOr(old.players.notRecommendedPlayers),
                    recommendedAge = update.players.recommendedAge.meaningfulOr(old.players.recommendedAge)
                ),
                ownership = old.ownership.copy(
                    isOwned = update.ownership.isOwned,
                    isWishlisted = update.ownership.isWishlisted,
                    bggPlayCount = update.ownership.bggPlayCount ?: old.ownership.bggPlayCount
                ),
                media = old.media.copy(
                    thumbnailUrl = update.media.thumbnailUrl.meaningfulOr(old.media.thumbnailUrl)
                ),
                links = old.links.copy(
                    bggUrl = update.links.bggUrl.meaningfulOr(old.links.bggUrl)
                ),
                sources = old.sources.copy(
                    bggValues = if (update.sources.bggValues.isNotEmpty()) update.sources.bggValues else old.sources.bggValues
                ),
                lastCachedAt = System.currentTimeMillis()
            )

            CollectionUpdateSource.SHEET -> old.copy(
                identity = old.identity.copy(
                    objectId = old.objectId.ifBlank { update.objectId },
                    name = old.name.ifBlank { update.name }
                ),
                links = old.links.copy(
                    driveUrl = update.links.driveUrl ?: old.links.driveUrl,
                    qrImageUrl = update.links.qrImageUrl ?: old.links.qrImageUrl
                ),
                sources = old.sources.copy(
                    spreadsheetValues = update.sources.spreadsheetValues
                ),
                lastCachedAt = System.currentTimeMillis()
            )

            CollectionUpdateSource.SLEEVES -> old.copy(
                sleeves = update.sleeves,
                lastCachedAt = System.currentTimeMillis()
            )

            CollectionUpdateSource.FULL -> update.copy(
                lastCachedAt = System.currentTimeMillis()
            )
        }
    }

    private fun mergeGameItems(
        existing: List<GameItem>,
        updates: List<GameItem>,
        source: CollectionUpdateSource
    ): List<GameItem> {
        if (updates.isEmpty()) return existing
        if (source == CollectionUpdateSource.FULL) {
            return updates.map { it.copy(lastCachedAt = System.currentTimeMillis()) }
        }

        val merged = existing.toMutableList()
        val indexById = existing.withIndex()
            .filter { it.value.objectId.isNotBlank() }
            .associate { it.value.objectId to it.index }
            .toMutableMap()
        val indexByName = existing.withIndex()
            .associate { it.value.name.trim().lowercase() to it.index }
            .toMutableMap()

        updates.forEach { update ->
            val existingIndex = collectionMergeTarget(update.objectId, update.name, indexById, indexByName) { merged[it].objectId }
            val existingItem = existingIndex?.let { merged[it] }
            if (existingItem == null) {
                merged += update.copy(lastCachedAt = System.currentTimeMillis())
                val newIndex = merged.lastIndex
                if (update.objectId.isNotBlank()) indexById[update.objectId] = newIndex
                // The first game of a name keeps the name: a later namesake must not take it over.
                indexByName.putIfAbsent(update.name.trim().lowercase(), newIndex)
            } else {
                val mergedItem = mergeGameItem(existingItem, update, source)
                merged[existingIndex] = mergedItem
                if (mergedItem.objectId.isNotBlank()) indexById[mergedItem.objectId] = existingIndex
                indexByName[mergedItem.name.trim().lowercase()] = existingIndex
            }
        }

        return merged
    }

    private fun requireBggCredentials(): BggCredentials {
        refreshCredentialState()
        return securePrefs.getCredentials()
            ?: throw MissingBggAccountException()
    }

    /** No BGG account is a setup state, not a failed fetch: a sheet-only collection still refreshes cleanly. */
    private class MissingBggAccountException :
        IllegalStateException("Set your BGG username and password in Settings first.")

    private suspend fun currentOrCachedCollection(): List<GameItem> {
        val current = _collectionGames.value
        if (current.isNotEmpty()) return current
        return readCanonicalSnapshot()
    }

    private fun mergeSleeveData(games: List<GameItem>, cachedGames: List<GameItem>): List<GameItem> {
        if (games.isEmpty() || cachedGames.isEmpty()) return games
        val byObjectId = cachedGames.associateBy { it.objectId }
        val byName = cachedGames.associateBy { it.name.trim().lowercase() }
        return games.map { game ->
            val cached = byObjectId[game.objectId] ?: byName[game.name.trim().lowercase()]
            if (cached == null || cached.sleeveStatus == GameItem.SleeveStatus.UNKNOWN) {
                game
            } else {
                game.withSleeves(cached.sleeves)
            }
        }
    }

    private suspend fun buildBggCollection(forceRefresh: Boolean): List<GameItem> {
        val credentials = requireBggCredentials()
        val bggGames = loadBggCollection(forceRefresh)
        val ownedGames = bggGames.map { bggGame ->
            GameItem(
                identity = GameItem.Identity(
                    objectId = bggGame.objectid,
                    name = bggGame.objectname
                ),
                stats = GameItem.Stats(
                    rank = bggGame.rank.toIntOrNull(),
                    averageRating = bggGame.average.toDoubleOrNull(),
                    bayesAverage = bggGame.baverage.toDoubleOrNull(),
                    weight = bggGame.avgweight.toDoubleOrNull(),
                    yearPublished = bggGame.yearpublished.toIntOrNull(),
                    playingTime = bggGame.playingtime.toIntOrNull(),
                    minPlayTime = bggGame.minplaytime.toIntOrNull(),
                    maxPlayTime = bggGame.maxplaytime.toIntOrNull(),
                    numOwned = bggGame.numowned.toIntOrNull(),
                    languageDependence = bggGame.bgglanguagedependence.ifBlank { null },
                    language = null
                ),
                players = GameItem.Players(
                    minPlayers = bggGame.minplayers.toIntOrNull(),
                    maxPlayers = bggGame.maxplayers.toIntOrNull(),
                    bestPlayers = bggGame.bggbestplayers.ifBlank { null },
                    recommendedPlayers = bggGame.bggrecplayers.ifBlank { null },
                    notRecommendedPlayers = bggGame.bggnotrecplayers.ifBlank { null },
                    recommendedAge = bggGame.bggrecagerange.ifBlank { null }
                ),
                ownership = GameItem.Ownership(
                    isOwned = bggGame.own.toBoolFlag(),
                    isWishlisted = bggGame.wishlist.toBoolFlag(),
                    bggPlayCount = bggGame.numplays.toIntOrNull()
                ),
                sleeves = GameItem.Sleeves(),
                media = GameItem.Media(thumbnailUrl = bggGame.thumbnailUrl),
                links = GameItem.Links(bggUrl = bggGame.bggurl, driveUrl = null, qrImageUrl = null),
                sources = GameItem.Sources(spreadsheetValues = emptyMap(), bggValues = bggGame.asMap())
            )
        }

        // Wishlist — single client instance shared for fetch + thing-detail enrichment
        val wishlistClient = BggApiClient(BuildConfig.BGG_XML_API_TOKEN)
        val wishlistItems = try {
            wishlistClient.fetchWishlistGameItems(credentials.username, credentials.password)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("BGG Wishlist", e.message ?: "Could not load wishlist", LogEntry.Type.ERROR)
            emptyList()
        }
        val ownedIds = ownedGames.map { it.objectId }.toSet()
        val newWishlistItems = wishlistItems.filter { it.objectId !in ownedIds }

        val enrichedWishlistItems = if (newWishlistItems.isNotEmpty()) {
            try {
                val details = wishlistClient.fetchThingDetails(newWishlistItems.map { it.objectId })
                newWishlistItems.map { game ->
                    val d = details[game.objectId] ?: return@map game
                    game.copy(
                        stats = game.stats.copy(
                            weight = d.avgweight.toDoubleOrNull() ?: game.stats.weight,
                            languageDependence = d.bgglanguagedependence.ifBlank { game.stats.languageDependence }
                        ),
                        players = game.players.copy(
                            bestPlayers = d.bggbestplayers.ifBlank { game.players.bestPlayers },
                            recommendedPlayers = d.bggrecplayers.ifBlank { game.players.recommendedPlayers },
                            notRecommendedPlayers = d.bggnotrecplayers.ifBlank { game.players.notRecommendedPlayers },
                            recommendedAge = d.bggrecagerange.ifBlank { game.players.recommendedAge }
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entry("BGG Wishlist", e.message ?: "Could not fetch wishlist details", LogEntry.Type.ERROR)
                newWishlistItems
            }
        } else {
            newWishlistItems
        }

        return ownedGames + enrichedWishlistItems
    }

    private suspend fun buildCanonicalCollectionSnapshot(
        forceRefresh: Boolean,
        refreshSleeves: Boolean,
        preferredAccount: Account? = _account.value
    ): List<GameItem> {
        val mergeBase = readCanonicalSnapshot()
        var merged = mergeBase
        var sheetLoaded = false

        // BGG is the primary source — always fetch first
        try {
            val bggGames = buildBggCollection(forceRefresh)
            merged = mergeGameItems(merged, bggGames, CollectionUpdateSource.BGG)
            entry("BGG", "${bggGames.size} games merged", LogEntry.Type.INFO)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            merged = mergeGameItems(merged, mergeBase, CollectionUpdateSource.BGG)
            entry("BGG", fallbackMessage(e, mergeBase.size), fallbackLogType(e, mergeBase))
        }

        // Google Sheets is secondary — only used when user has Google account and sheet connected
        val account = preferredAccount
        val spreadsheetId = _spreadsheetId.value.ifBlank { securePrefs.syncSpreadsheetId }.trim()
        if (account != null && spreadsheetId.isNotBlank()) {
            entry("Google Sheets", "Fetching collection rows", LogEntry.Type.INFO)
            try {
                val api = GoogleApiClient(getApplication(), account, spreadsheetId, _sheetTabName.value)
                val sheetGames = api.readCollectionRows()
                merged = mergeGameItems(merged, sheetGames, CollectionUpdateSource.SHEET)
                sheetLoaded = true
                entry("Google Sheets", "${sheetGames.size} rows loaded", LogEntry.Type.INFO)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                entry("Google Sheets", fallbackMessage(e, mergeBase.size), fallbackLogType(e, mergeBase))
            }
        }

        if (!sheetLoaded) {
            merged = mergeGameItems(merged, mergeBase, CollectionUpdateSource.SHEET)
        }
        merged = mergeGameItems(merged, mergeBase, CollectionUpdateSource.SLEEVES)

        if (refreshSleeves && merged.isNotEmpty()) {
            try {
                val sleeveUpdates = fetchSleeveUpdates(merged, forceRefresh = false)
                merged = mergeGameItems(merged, sleeveUpdates, CollectionUpdateSource.SLEEVES)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                merged = mergeGameItems(merged, mergeBase, CollectionUpdateSource.SLEEVES)
                entry("BGG Sleeves", fallbackMessage(e, mergeBase.size), fallbackLogType(e, mergeBase))
            }
        }

        val (withHistoryCounts, backfilledCount) = backfillMissingBggPlayCountsFromHistory(merged)
        if (backfilledCount > 0) {
            entry("BGG History", "Filled missing play counts for $backfilledCount games", LogEntry.Type.INFO)
        }

        return withHistoryCounts
    }

    /**
     * Caches every game found in the play history (local + BGG plays) as a [GameItem] so that
     * played-but-not-owned games behave like the rest of the collection: searchable in Log Play,
     * openable as game info from a play, and listed under the Collection "Played" tab. Owned and
     * wishlisted games already present in [snapshot] are left untouched; only missing games are
     * fetched from BGG and added with isOwned/isWishlisted = false. Fails quietly on network error
     * and returns [snapshot] unchanged.
     */
    private suspend fun enrichPlayedGames(snapshot: List<GameItem>): List<GameItem> {
        val playedPlays = try {
            collectionStore.getBggPlaysCache() + collectionStore.getLoggedPlays()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return snapshot
        }
        if (playedPlays.isEmpty()) return snapshot

        val countsByGameId = mutableMapOf<Int, Int>()
        val namesByGameId = mutableMapOf<Int, String>()
        for (play in playedPlays) {
            if (play.gameId <= 0) continue
            countsByGameId.merge(play.gameId, play.quantity.coerceAtLeast(1), Int::plus)
            if (namesByGameId[play.gameId].isNullOrBlank() && play.gameName.isNotBlank()) {
                namesByGameId[play.gameId] = play.gameName
            }
        }

        val existingIds = snapshot.mapNotNull { it.objectId.toIntOrNull() }.toSet()
        val missingIds = countsByGameId.keys.filter { it !in existingIds }
        if (missingIds.isEmpty()) return snapshot

        val thumbnailCache = try {
            collectionStore.getThumbnailCache()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }

        val client = BggApiClient(BuildConfig.BGG_XML_API_TOKEN)
        val details = try {
            client.fetchThingDetails(missingIds.map { it.toString() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("Played Games", e.message ?: "Could not fetch played game details", LogEntry.Type.ERROR)
            return snapshot
        }

        val playedItems = missingIds.mapNotNull { id ->
            val d = details[id.toString()]
            val cachedName = thumbnailCache[id]?.first
            val name = d?.name?.ifBlank { null }
                ?: namesByGameId[id]?.ifBlank { null }
                ?: cachedName?.ifBlank { null }
                ?: return@mapNotNull null
            gameItemFromBgg(
                id = id,
                name = name,
                detail = d,
                thumbnailUrl = d?.thumbnailUrl ?: thumbnailCache[id]?.second,
                playCount = countsByGameId[id]
            )
        }
        if (playedItems.isEmpty()) return snapshot
        entry("Played Games", "${playedItems.size} played games cached", LogEntry.Type.INFO)
        return mergeGameItems(snapshot, playedItems, CollectionUpdateSource.BGG)
    }

    /**
     * Records every game's full BGG collection status and `collid` on the snapshot, so the status
     * editor reads synced data instead of going to BGG each time it opens. Runs after the played
     * games are added so they get a status too. Fails quietly and returns [games] unchanged; the
     * editor then falls back to a one-off live read.
     */
    private suspend fun applyCollectionStatuses(games: List<GameItem>): List<GameItem> {
        if (games.isEmpty()) return games
        val credentials = securePrefs.getCredentials() ?: return games
        if (credentials.username.isBlank()) return games
        val entries = try {
            BggApiClient(BuildConfig.BGG_XML_API_TOKEN)
                .fetchCollectionStatuses(credentials.username, credentials.password)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("BGG Collection Status", e.message ?: "Could not read collection status", LogEntry.Type.ERROR)
            return games
        }
        entry("BGG Collection Status", "${entries.size} collection entries read", LogEntry.Type.INFO)
        // The BGG marker only fills gaps: a local edit or a spreadsheet value always wins. Restored
        // values go into sleeve tracking so they survive a later sync that cannot reach BGG.
        val localTracking = collectionStore.getSleeveTrackingIds()
        var restored = 0
        val merged = games.map { game ->
            val synced = game.withSyncedCollectionEntry(entries[game.objectId])
            val marker = synced.syncedSleeveMarker
            if (marker == SleeveTrackingState.UNKNOWN ||
                synced.sleeveTracking != SleeveTrackingState.UNKNOWN ||
                game.objectId in localTracking
            ) {
                synced
            } else {
                collectionStore.saveSleeveTracking(game.objectId, marker)
                restored++
                synced.withSpreadsheetValue("sleeved", marker.sheetValue)
            }
        }
        if (restored > 0) {
            entry("BGG Collection Status", "$restored sleeve statuses restored from BGG", LogEntry.Type.UPDATED)
        }
        return merged
    }

    /**
     * Stores a status the editor just saved (or read live) on the local snapshot, so reopening the
     * game shows it without waiting for the next sync.
     */
    fun applyCollectionStatusUpdate(update: CollectionStatusUpdate) {
        viewModelScope.launch(Dispatchers.IO) {
            collectionMutex.withLock {
                var games = readCanonicalSnapshotLocked()
                val objectId = update.gameId.toString()
                if (games.none { it.objectId == objectId }) {
                    // A game found through the shelf's BGG search joins the shelf when the user saves a status for it.
                    val staged = stagedShelfGames[update.gameId]
                    if (staged == null || update.entry == null || !update.userEdit) return@withLock
                    games = games + staged
                    stagedShelfGames.remove(update.gameId)
                }
                val updatedGames = games.map { game ->
                    if (game.objectId == objectId) {
                        game.withSyncedCollectionEntry(update.entry, mirrorOwnership = update.userEdit)
                    } else {
                        game
                    }
                }
                writeCanonicalSnapshotLocked(updatedGames)
                _collectionGames.value = updatedGames
            }
        }
    }

    /**
     * Prepares a BGG search result for the game detail dialog: the game already in the snapshot
     * if it is there, otherwise a new [GameItem] built from BGG's details (or just the search
     * result when they cannot be read). A new game is staged and joins the shelf once a
     * collection status is saved for it ([applyCollectionStatusUpdate]).
     */
    fun openBggSearchResult(result: cz.nicolsburg.boardflow.model.BggGame, onReady: (GameItem) -> Unit) {
        _collectionGames.value.firstOrNull { it.objectId == result.id.toString() }?.let { return onReady(it) }
        shelfBggSearch.setOpening(result.id)
        loadGameItem(result.id, result.name, result.thumbnailUrl) { item ->
            shelfBggSearch.setOpening(null)
            onReady(item)
        }
    }

    /**
     * A game for its detail dialog wherever it is tapped: the collection's entry, or one built
     * from BGG's thing details for a game outside the collection. The built game is staged like
     * a shelf search result, so a status edit adds it to the collection. Offline it opens with
     * the name it was tapped with.
     */
    fun loadGameItem(id: Int, name: String, thumbnailUrl: String? = null, onReady: (GameItem) -> Unit) {
        _collectionGames.value.firstOrNull { it.objectId == id.toString() }?.let { return onReady(it) }
        stagedShelfGames[id]?.let { return onReady(it) }
        viewModelScope.launch {
            // Stored details first (bgg_game_details); BGG is asked only for a game seen the first time.
            val detail = collectionStore.getBggGameDetails(listOf(id))[id]
                ?: runCatching {
                    withContext(Dispatchers.IO) {
                        BggApiClient(BuildConfig.BGG_XML_API_TOKEN).fetchThingDetails(listOf(id.toString()))[id.toString()]
                    }
                }.getOrNull()?.also { collectionStore.saveBggGameDetails(listOf(it)) }
            val item = gameItemFromBgg(
                id = id,
                name = detail?.name?.ifBlank { null } ?: name,
                detail = detail,
                thumbnailUrl = detail?.thumbnailUrl ?: thumbnailUrl,
                playCount = null
            )
            if (detail != null) stagedShelfGames[id] = item
            onReady(item)
        }
    }

    /** A game that is not (yet) in the BGG collection, built from BGG's thing details. */
    private fun gameItemFromBgg(id: Int, name: String, detail: BggApiClient.ThingDetail?, thumbnailUrl: String?, playCount: Int?) = GameItem(
        identity = GameItem.Identity(objectId = id.toString(), name = name),
        stats = GameItem.Stats(
            rank = null,
            averageRating = null,
            bayesAverage = null,
            weight = detail?.avgweight?.toDoubleOrNull(),
            yearPublished = detail?.yearpublished?.toIntOrNull(),
            playingTime = detail?.playingtime?.toIntOrNull(),
            minPlayTime = detail?.minplaytime?.toIntOrNull(),
            maxPlayTime = detail?.maxplaytime?.toIntOrNull(),
            numOwned = null,
            languageDependence = detail?.bgglanguagedependence?.ifBlank { null },
            language = null
        ),
        players = GameItem.Players(
            minPlayers = detail?.minplayers?.toIntOrNull(),
            maxPlayers = detail?.maxplayers?.toIntOrNull(),
            bestPlayers = detail?.bggbestplayers?.ifBlank { null },
            recommendedPlayers = detail?.bggrecplayers?.ifBlank { null },
            notRecommendedPlayers = detail?.bggnotrecplayers?.ifBlank { null },
            recommendedAge = detail?.bggrecagerange?.ifBlank { null }
        ),
        ownership = GameItem.Ownership(
            isOwned = false,
            isWishlisted = false,
            bggPlayCount = playCount
        ),
        sleeves = GameItem.Sleeves(),
        media = GameItem.Media(thumbnailUrl = thumbnailUrl),
        links = GameItem.Links(
            bggUrl = "https://boardgamegeek.com/boardgame/$id",
            driveUrl = null,
            qrImageUrl = null
        ),
        sources = GameItem.Sources(spreadsheetValues = emptyMap(), bggValues = emptyMap())
    )

    private suspend fun backfillMissingBggPlayCountsFromHistory(games: List<GameItem>): Pair<List<GameItem>, Int> {
        if (games.isEmpty()) return games to 0

        val cachedPlays = collectionStore.getBggPlaysCache()
        if (cachedPlays.isEmpty()) return games to 0
        return backfillMissingBggPlayCountsFrom(cachedPlays, games)
    }

    private fun backfillMissingBggPlayCountsFrom(
        cachedPlays: List<cz.nicolsburg.boardflow.model.LoggedPlay>,
        games: List<GameItem>
    ): Pair<List<GameItem>, Int> {
        if (cachedPlays.isEmpty()) return games to 0

        val countsByGameId = mutableMapOf<Int, Int>()
        val countsByName = mutableMapOf<String, Int>()
        for (play in cachedPlays) {
            val qty = play.quantity.coerceAtLeast(1)
            countsByGameId.merge(play.gameId, qty, Int::plus)
            countsByName.merge(play.gameName.trim().lowercase(), qty, Int::plus)
        }

        var backfilledCount = 0
        val updatedGames = games.map { game ->
            if (game.ownership.bggPlayCount != null) {
                game
            } else {
                val historyCount = game.objectId.toIntOrNull()
                    ?.let { countsByGameId[it] }
                    ?: countsByName[game.name.trim().lowercase()]

                if (historyCount == null) {
                    game
                } else {
                    backfilledCount++
                    game.copy(
                        ownership = game.ownership.copy(bggPlayCount = historyCount),
                        lastCachedAt = System.currentTimeMillis()
                    )
                }
            }
        }

        return updatedGames to backfilledCount
    }

    private suspend fun fetchSleeveUpdates(
        games: List<GameItem>,
        forceRefresh: Boolean
    ): List<GameItem> {
        val credentials = requireBggCredentials()
        val client = BggApiClient(BuildConfig.BGG_XML_API_TOKEN)
        client.loginIfNeeded(credentials.username, credentials.password)
        entry("BGG Sleeves", "Checking ${games.size} games", LogEntry.Type.INFO)

        var updated = 0
        var missing = 0
        var failed = 0
        val refreshed = mutableListOf<GameItem>()
        for (game in games) {
            if (!currentCoroutineContext().isActive || game.objectId.isBlank()) {
                refreshed += game
                continue
            }
            val hasCachedSleeves = game.sleeveStatus == GameItem.SleeveStatus.FOUND ||
                game.sleeveStatus == GameItem.SleeveStatus.MISSING
            if (!forceRefresh && hasCachedSleeves) {
                refreshed += game
                continue
            }
            try {
                val info = client.fetchSleeveInfo(
                    gameId = game.objectId,
                    gameName = game.name,
                    bggUrl = game.bggUrl,
                    objectType = game.spreadsheetValues["objecttype"] ?: game.bggValues["objecttype"]
                )
                val sleeves = GameItem.Sleeves(
                    status = info.status,
                    cardSets = info.cardSets,
                    sourceUrl = info.sourceUrl,
                    note = info.note,
                    lastFetchedAt = System.currentTimeMillis()
                )
                when (info.status) {
                    GameItem.SleeveStatus.FOUND -> {
                        updated++
                        entry(game.name, "Sleeve data updated", LogEntry.Type.UPDATED)
                    }
                    GameItem.SleeveStatus.MISSING -> {
                        missing++
                        entry(game.name, "No BGG sleeve data yet", LogEntry.Type.INFO)
                    }
                    GameItem.SleeveStatus.ERROR,
                    GameItem.SleeveStatus.UNKNOWN -> {
                        failed++
                        entry(game.name, info.note ?: "Could not parse sleeve data", LogEntry.Type.ERROR)
                    }
                }
                refreshed += game.withSleeves(sleeves)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                entry(game.name, e.message ?: "Sleeve refresh failed", LogEntry.Type.ERROR)
                refreshed += game
            }
        }

        val sleeveSummary = buildList {
            if (updated > 0) add("$updated updated")
            if (missing > 0) add("$missing missing")
            if (failed > 0) add("$failed failed")
        }.joinToString(", ").ifBlank { "No changes" }
        entry("BGG Sleeves", sleeveSummary, if (failed > 0) LogEntry.Type.ERROR else LogEntry.Type.DONE)
        return refreshed
    }

    private suspend fun refreshBggPlayHistory() {
        entry("BGG History", "Fetching plays", LogEntry.Type.INFO)
        try {
            refreshBggPlayCache(securePrefs, collectionStore, bggRepository)
                .onSuccess { plays ->
                    entry("BGG History", "${plays.size} plays cached", LogEntry.Type.DONE)
                }
                .onFailure {
                    entry("BGG History", it.message ?: "Failed to refresh play history", LogEntry.Type.ERROR)
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("BGG History", e.message ?: "Failed to refresh play history", LogEntry.Type.ERROR)
        }
    }

    private fun fallbackMessage(error: Exception, cachedCount: Int): String {
        val reason = error.message?.takeIf { it.isNotBlank() } ?: "Refresh failed"
        return if (cachedCount > 0) {
            "$reason - using $cachedCount cached games"
        } else {
            "$reason - no cached games available"
        }
    }

    // A source that could not be fetched is an error even when cached games stand in for it: the run
    // must not end as a clean "Done" (and "finished" notification) when nothing new was read.
    private fun fallbackLogType(error: Exception, cachedGames: List<GameItem>): LogEntry.Type {
        return if (error is MissingBggAccountException && cachedGames.isNotEmpty()) LogEntry.Type.INFO else LogEntry.Type.ERROR
    }

    private fun saveSleevesToSheetIfAvailable(games: List<GameItem>) {
        val account = _account.value ?: return
        val spreadsheetId = _spreadsheetId.value
        val sheetTabName = _sheetTabName.value
        if (spreadsheetId.isBlank()) return
        val gamesWithSleeves = games.filter { it.sleeveStatus != GameItem.SleeveStatus.UNKNOWN }
        if (gamesWithSleeves.isEmpty()) return
        try {
            val api = GoogleApiClient(getApplication(), account, spreadsheetId, sheetTabName)
            val changedRows = api.writeSleevesJsonByObjectId(gamesWithSleeves)
            if (changedRows > 0) {
                entry("Google Sheets", "Saved sleeves for $changedRows games", LogEntry.Type.DONE)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entry("Google Sheets", e.message ?: "Could not save sleeves to sheet", LogEntry.Type.ERROR)
        }
    }

    private suspend fun readCanonicalSnapshot(): List<GameItem> {
        val games = collectionStore.getAllGames()
        return games
    }

    private suspend fun readCanonicalSnapshotLocked(): List<GameItem> {
        val games = collectionStore.getAllGames()
        return games
    }

    private suspend fun writeCanonicalSnapshotLocked(games: List<GameItem>) {
        collectionStore.replaceAllGames(games)
    }
}
