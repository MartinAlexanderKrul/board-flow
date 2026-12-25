package cz.nicolsburg.boardflow.data

import cz.nicolsburg.boardflow.model.BggGame
import cz.nicolsburg.boardflow.model.Challenge
import cz.nicolsburg.boardflow.model.ChallengeStatus
import cz.nicolsburg.boardflow.model.ChallengeType
import cz.nicolsburg.boardflow.model.GameItem
import cz.nicolsburg.boardflow.model.GameRecognitionHint
import cz.nicolsburg.boardflow.model.LoggedPlay
import cz.nicolsburg.boardflow.model.Player
import cz.nicolsburg.boardflow.model.PlayerRecognitionHint
import cz.nicolsburg.boardflow.model.PlayerResult
import org.json.JSONArray
import org.json.JSONObject

/** A section is null when the backup does not have it; the app then keeps what it holds. */
data class ImportedBackupData(
    val collectionSnapshot: List<GameItem>?,
    val loggedPlays: List<LoggedPlay>?,
    val cachedBggPlays: List<LoggedPlay>?,
    val players: List<Player> = emptyList(),
    val challenges: List<Challenge> = emptyList(),
    val gameRecognitionHints: List<GameRecognitionHint> = emptyList(),
    val playerRecognitionHints: List<PlayerRecognitionHint> = emptyList(),
    /** The user's own Quick Setup guides (JSON documents); null when the backup has none (format < 8). */
    val setupGuides: List<String>? = null,
    /** The user's own score sheets (JSON documents); null when the backup has none (format < 9). */
    val scoreSheets: List<String>? = null,
    /** Games marked as needing no score sheet (JSON objects); null when the backup has none (format < 10). */
    val scoreSheetsNotNeeded: List<String>? = null
)

object BackupSerializer {
    private const val CANONICAL_SNAPSHOT_ID = "__canonical_collection__"

    fun export(
        includeSensitiveData: Boolean,
        bggUsername: String,
        bggPassword: String,
        geminiApiKey: String,
        geminiExtraApiKeys: List<String>,
        geminiModelEndpoint: String,
        appTheme: String,
        statsPlayScope: String,
        recommendationsEnabled: Boolean,
        chronicleEnabled: Boolean,
        sleevePreferredManufacturer: String,
        sheetTabName: String,
        syncSpreadsheetId: String,
        syncSheetTabName: String,
        googleAuthorizedEmail: String,
        sleevesExcludedGameIds: Set<String>,
        players: List<Player>,
        recentGames: List<BggGame>,
        availableModels: List<String>,
        recognitionHints: List<GameRecognitionHint>,
        playerRecognitionHints: List<PlayerRecognitionHint>,
        customMoods: List<String>,
        moodUsageOrder: List<String>,
        challenges: List<Challenge>,
        collectionSnapshot: List<GameItem>,
        loggedPlays: List<LoggedPlay>,
        cachedBggPlays: List<LoggedPlay>,
        setupGuides: List<String> = emptyList(),
        scoreSheets: List<String> = emptyList(),
        scoreSheetsNotNeeded: List<String> = emptyList(),
        showPlayerAvatarsInPlays: Boolean? = null,
        expansionPlaysInWinStats: Boolean? = null
    ): String {
        val root = JSONObject()
        root.put("version", 10)
        root.put("exportDate", java.time.LocalDate.now().toString())
        root.put("includesSensitiveData", includeSensitiveData)
        root.put("settings", JSONObject().apply {
            put("bggUsername", bggUsername)
            put("geminiModel", geminiModelEndpoint)
            put("appTheme", appTheme)
            put("statsPlayScope", statsPlayScope)
            put("recommendationsEnabled", recommendationsEnabled)
            put("chronicleEnabled", chronicleEnabled)
            showPlayerAvatarsInPlays?.let { put("showPlayerAvatarsInPlays", it) }
            expansionPlaysInWinStats?.let { put("expansionPlaysInWinStats", it) }
            put("sleevePreferredManufacturer", sleevePreferredManufacturer)
            put("sheetTabName", sheetTabName)
            put("syncSpreadsheetId", syncSpreadsheetId)
            put("googleSpreadsheetId", syncSpreadsheetId)
            put("syncSheetTabName", syncSheetTabName)
            put("googleAuthorizedEmail", googleAuthorizedEmail)
            put("sleevesExcludedGameIds", JSONArray().also { arr ->
                sleevesExcludedGameIds.sorted().forEach { arr.put(it) }
            })
        })
        if (includeSensitiveData) {
            root.put("secureSettings", JSONObject().apply {
                put("bggPassword", bggPassword)
                put("geminiApiKey", geminiApiKey)
                put("geminiExtraApiKeys", JSONArray().also { arr -> geminiExtraApiKeys.forEach { arr.put(it) } })
            })
        }
        root.put("players", JSONArray().also { arr ->
            players.forEach { p ->
                arr.put(JSONObject().apply {
                    put("id", p.id)
                    put("displayName", p.displayName)
                    put("bggUsername", p.bggUsername)
                    put("aliases", JSONArray().also { a -> p.aliases.forEach { a.put(it) } })
                    if (p.isHidden) put("isHidden", true)
                    if (p.color.isNotBlank()) put("color", p.color)
                })
            }
        })
        root.put("loggedPlays", JSONArray().also { arr ->
            loggedPlays.forEach { p -> arr.put(playToJson(p)) }
        })
        root.put("recentGames", JSONArray().also { arr ->
            recentGames.forEach { g ->
                arr.put(JSONObject().apply {
                    put("id", g.id)
                    put("name", g.name)
                    put("year", g.yearPublished ?: "")
                })
            }
        })
        root.put("cachedCollection", JSONArray().also { arr ->
            collectionSnapshot.mapNotNull { game ->
                game.objectId.toIntOrNull()?.let { id ->
                    BggGame(
                        id = id,
                        name = game.name,
                        yearPublished = game.yearPublished?.toString(),
                        thumbnailUrl = game.thumbnailUrl
                    )
                }
            }.forEach { g ->
                arr.put(JSONObject().apply {
                    put("id", g.id)
                    put("name", g.name)
                    put("year", g.yearPublished ?: "")
                })
            }
        })
        root.put("cachedCollectionTimestamp", System.currentTimeMillis())
        root.put("cachedBggPlays", JSONArray().also { arr ->
            cachedBggPlays.forEach { p -> arr.put(playToJson(p)) }
        })
        root.put("cachedBggPlaysTimestamp", System.currentTimeMillis())
        root.put("availableModels", JSONArray().also { arr ->
            availableModels.forEach { model -> arr.put(model) }
        })
        root.put("recognitionHints", JSONArray().also { arr ->
            recognitionHints.forEach { h ->
                arr.put(JSONObject().apply {
                    put("gameObjectId", h.gameObjectId)
                    put("gameName", h.gameName)
                    put("normalizedTitles", JSONArray().also { a -> h.normalizedTitles.forEach { a.put(it) } })
                    put("normalizedCategories", JSONArray().also { a -> h.normalizedCategories.forEach { a.put(it) } })
                    put("confirmedAt", h.confirmedAt)
                    put("timesConfirmed", h.timesConfirmed)
                })
            }
        })
        root.put("playerRecognitionHints", JSONArray().also { arr ->
            playerRecognitionHints.forEach { h ->
                arr.put(JSONObject().apply {
                    put("scannedNameNormalized", h.scannedNameNormalized)
                    put("confirmedRosterPlayerId", h.confirmedRosterPlayerId)
                    put("playerDisplayName", h.playerDisplayName)
                    put("timesConfirmed", h.timesConfirmed)
                    put("lastConfirmedAt", h.lastConfirmedAt)
                })
            }
        })
        root.put("customMoods", JSONArray().also { arr -> customMoods.forEach { arr.put(it) } })
        root.put("moodUsageOrder", JSONArray().also { arr -> moodUsageOrder.forEach { arr.put(it) } })
        root.put("challenges", JSONArray().also { arr ->
            challenges.forEach { c ->
                arr.put(JSONObject().apply {
                    put("id", c.id)
                    put("title", c.title)
                    put("type", c.type.name)
                    put("targetCount", c.targetCount)
                    c.gameId?.let { put("gameId", it) }
                    c.gameName?.let { put("gameName", it) }
                    if (c.playerIds.isNotEmpty()) put("playerIds", JSONArray().also { a -> c.playerIds.forEach(a::put) })
                    if (c.playerNames.isNotEmpty()) put("playerNames", JSONArray().also { a -> c.playerNames.forEach(a::put) })
                    c.startDate?.let { put("startDate", it) }
                    c.endDate?.let { put("endDate", it) }
                    put("createdAt", c.createdAt)
                    c.streakPeriod?.let { put("streakPeriod", it) }
                    put("status", c.status.name)
                })
            }
        })
        // Format 8: the user's own setup guides, each stored as its guide document.
        root.put("setupGuides", JSONArray().also { arr ->
            setupGuides.forEach { json -> runCatching { arr.put(JSONObject(json)) } }
        })
        // Format 9: the user's own score sheets (AI drafts and imports), each as its sheet document.
        root.put("scoreSheets", JSONArray().also { arr ->
            scoreSheets.forEach { json -> runCatching { arr.put(JSONObject(json)) } }
        })
        // Format 10: games marked as needing no score sheet ({gameId, reason, source}).
        root.put("scoreSheetsNotNeeded", JSONArray().also { arr ->
            scoreSheetsNotNeeded.forEach { json -> runCatching { arr.put(JSONObject(json)) } }
        })
        root.put("collectionSnapshots", JSONObject().also { snapshots ->
            snapshots.put(CANONICAL_SNAPSHOT_ID, JSONArray().also { arr ->
                collectionSnapshot.forEach { game -> arr.put(gameItemToJson(game)) }
            }.toString())
            snapshots.put("${CANONICAL_SNAPSHOT_ID}__ts", System.currentTimeMillis())
        })
        return root.toString(2)
    }

    fun import(
        json: String,
        onSettings: (JSONObject) -> Unit,
        onSecureSettings: (JSONObject) -> Unit,
        onRecentGamesJson: (String) -> Unit,
        onAvailableModelsJson: (String) -> Unit,
        onCustomMoods: (List<String>) -> Unit = {},
        onMoodUsageOrder: (List<String>) -> Unit = {},
        clearLegacyCachedCollection: () -> Unit
    ): ImportedBackupData {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            throw IllegalArgumentException("This file is not a BoardFlow backup.")
        }
        require(BACKUP_KEYS.any(root::has)) { "This file is not a BoardFlow backup." }

        // Everything is read first and the settings callbacks run last, so a backup that turns out to
        // be damaged halfway changes nothing (not the BGG account or keys either).
        val applySettings = mutableListOf<() -> Unit>()
        root.optJSONObject("settings")?.let { applySettings += { onSettings(it) } }
        root.optJSONObject("secureSettings")?.let { applySettings += { onSecureSettings(it) } }

        val importedPlayers = root.optJSONArray("players")?.let { arr ->
            (0 until arr.length()).map { i ->
                val obj = readItem("player", i) { arr.getJSONObject(i) }
                val aliasArr = obj.optJSONArray("aliases") ?: JSONArray()
                readItem("player", i) { Player(
                    id = obj.getString("id"),
                    displayName = obj.getString("displayName"),
                    aliases = (0 until aliasArr.length()).map { aliasArr.getString(it) },
                    bggUsername = obj.optString("bggUsername", ""),
                    isHidden = obj.optBoolean("isHidden", false),
                    color = obj.optString("color", "")
                ) }
            }
        } ?: emptyList()

        root.optJSONArray("recentGames")?.let { arr -> applySettings += { onRecentGamesJson(arr.toString()) } }
        root.optJSONArray("cachedCollection")?.let { applySettings += { clearLegacyCachedCollection() } }
        root.optJSONArray("availableModels")?.let { arr -> applySettings += { onAvailableModelsJson(arr.toString()) } }

        val importedGameHints = if (root.has("recognitionHints")) {
            val arr = root.optJSONArray("recognitionHints") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                runCatching {
                    val obj = arr.getJSONObject(i)
                    val titlesArr = obj.optJSONArray("normalizedTitles") ?: JSONArray()
                    val catsArr = obj.optJSONArray("normalizedCategories") ?: JSONArray()
                    GameRecognitionHint(
                        gameObjectId = obj.getString("gameObjectId"),
                        gameName = obj.getString("gameName"),
                        normalizedTitles = (0 until titlesArr.length()).map { titlesArr.getString(it) },
                        normalizedCategories = (0 until catsArr.length()).map { catsArr.getString(it) },
                        confirmedAt = obj.getLong("confirmedAt"),
                        timesConfirmed = obj.getInt("timesConfirmed")
                    )
                }.getOrNull()
            }
        } else emptyList()

        val importedPlayerHints = if (root.has("playerRecognitionHints")) {
            val arr = root.optJSONArray("playerRecognitionHints") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                runCatching {
                    val obj = arr.getJSONObject(i)
                    PlayerRecognitionHint(
                        scannedNameNormalized   = obj.getString("scannedNameNormalized"),
                        confirmedRosterPlayerId = obj.getString("confirmedRosterPlayerId"),
                        playerDisplayName       = obj.getString("playerDisplayName"),
                        timesConfirmed          = obj.getInt("timesConfirmed"),
                        lastConfirmedAt         = obj.getLong("lastConfirmedAt")
                    )
                }.getOrNull()
            }
        } else emptyList()

        if (root.has("customMoods")) {
            val arr = root.optJSONArray("customMoods") ?: JSONArray()
            val moods = (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotBlank() }
            applySettings += { onCustomMoods(moods) }
        }
        if (root.has("moodUsageOrder")) {
            val arr = root.optJSONArray("moodUsageOrder") ?: JSONArray()
            val order = (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotBlank() }
            applySettings += { onMoodUsageOrder(order) }
        }

        val importedChallenges = if (root.has("challenges")) {
            val arr = root.optJSONArray("challenges") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                runCatching {
                    val obj = arr.getJSONObject(i)
                    val type = ChallengeType.valueOf(obj.getString("type"))
                    val status = runCatching {
                        ChallengeStatus.valueOf(obj.optString("status", ChallengeStatus.ACTIVE.name))
                    }.getOrDefault(ChallengeStatus.ACTIVE)
                    val playerIds = obj.optJSONArray("playerIds")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
                    val playerNames = obj.optJSONArray("playerNames")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
                    Challenge(
                        id = obj.getString("id"),
                        title = obj.getString("title"),
                        type = type,
                        targetCount = obj.getInt("targetCount"),
                        gameId = obj.optInt("gameId", -1).takeIf { it > 0 },
                        gameName = obj.optString("gameName", "").takeIf { it.isNotBlank() },
                        playerIds = playerIds,
                        playerNames = playerNames,
                        startDate = obj.optString("startDate", "").takeIf { it.isNotBlank() },
                        endDate = obj.optString("endDate", "").takeIf { it.isNotBlank() },
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        streakPeriod = obj.optString("streakPeriod", "").takeIf { it.isNotBlank() },
                        status = status
                    )
                }.getOrNull()
            }
        } else emptyList()

        // Plays and the collection replace what the app holds, so one unreadable entry stops the import
        // instead of quietly restoring less than was there.
        val importedLoggedPlays = root.optJSONArray("loggedPlays")?.let { arr ->
            (0 until arr.length()).map { i -> readItem("play", i) { jsonToPlay(arr.getJSONObject(i)) } }
        }
        val importedBggPlays = root.optJSONArray("cachedBggPlays")?.let { arr ->
            (0 until arr.length()).map { i -> readItem("BGG play", i) { jsonToPlay(arr.getJSONObject(i)) } }
        }
        val importedCollection = root.optJSONObject("collectionSnapshots")
            ?.takeIf { it.has(CANONICAL_SNAPSHOT_ID) }
            ?.let { snapshots ->
                val array = try {
                    JSONArray(snapshots.getString(CANONICAL_SNAPSHOT_ID))
                } catch (e: Exception) {
                    throw IllegalArgumentException("The backup is damaged: the collection could not be read.")
                }
                (0 until array.length()).map { index -> readItem("game", index) { jsonToGameItem(array.getJSONObject(index)) } }
            }

        applySettings.forEach { it() }

        return ImportedBackupData(
            collectionSnapshot = importedCollection,
            loggedPlays = importedLoggedPlays,
            cachedBggPlays = importedBggPlays,
            players = importedPlayers,
            challenges = importedChallenges,
            gameRecognitionHints = importedGameHints,
            playerRecognitionHints = importedPlayerHints,
            setupGuides = root.optJSONArray("setupGuides")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toString() }
            },
            scoreSheets = root.optJSONArray("scoreSheets")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toString() }
            },
            scoreSheetsNotNeeded = root.optJSONArray("scoreSheetsNotNeeded")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toString() }
            }
        )
    }

    private val BACKUP_KEYS = listOf(
        "version", "settings", "players", "loggedPlays", "cachedBggPlays", "collectionSnapshots", "challenges"
    )

    private inline fun <T> readItem(what: String, index: Int, read: () -> T): T =
        try {
            read()
        } catch (e: Exception) {
            throw IllegalArgumentException("The backup is damaged: $what ${index + 1} could not be read.")
        }

    fun playToJson(p: LoggedPlay): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("gameId", p.gameId)
        put("gameName", p.gameName)
        put("date", p.date)
        p.playedAt?.let { put("playedAt", it) }
        p.sessionId?.takeIf { it.isNotBlank() }?.let { put("sessionId", it) }
        put("durationMinutes", p.durationMinutes)
        put("location", p.location)
        put("postedToBgg", p.postedToBgg)
        put("comments", p.comments)
        put("quantity", p.quantity)
        put("incomplete", p.incomplete)
        put("nowInStats", p.nowInStats)
        put("players", JSONArray().also { arr ->
            p.players.forEach { pl ->
                arr.put(JSONObject().apply {
                    put("name", pl.name)
                    put("score", pl.score)
                    put("isWinner", pl.isWinner)
                    put("color", pl.color)
                    put("rating", pl.rating)
                    put("isNew", pl.isNew)
                })
            }
        })
        p.memory?.let { put("memory", it.toJsonObject()) }
    }

    fun jsonToPlay(obj: JSONObject): LoggedPlay {
        val pa = obj.optJSONArray("players") ?: JSONArray()
        return LoggedPlay(
            id = obj.getString("id"),
            gameId = obj.getInt("gameId"),
            gameName = obj.getString("gameName"),
            date = obj.getString("date"),
            playedAt = obj.opt("playedAt")?.toString()?.toLongOrNull(),
            sessionId = obj.optString("sessionId").ifBlank { null },
            players = (0 until pa.length()).map { j ->
                val p = pa.getJSONObject(j)
                PlayerResult(
                    name = p.getString("name"),
                    score = p.getString("score"),
                    isWinner = p.getBoolean("isWinner"),
                    color = p.optString("color", ""),
                    rating = p.optString("rating", ""),
                    isNew = p.optBoolean("isNew", false)
                )
            },
            durationMinutes = obj.optInt("durationMinutes", 0),
            location = obj.optString("location", ""),
            postedToBgg = obj.optBoolean("postedToBgg", true),
            comments = obj.optString("comments", ""),
            quantity = obj.optInt("quantity", 1),
            incomplete = obj.optBoolean("incomplete", false),
            nowInStats = obj.optBoolean("nowInStats", true),
            memory = obj.optJSONObject("memory")?.toSessionMemoryOrNull()
        )
    }

    fun gameItemToJson(game: GameItem): JSONObject = JSONObject().apply {
        put("lastCachedAt", game.lastCachedAt)
        put("identity", JSONObject().apply {
            put("objectId", game.identity.objectId)
            put("name", game.identity.name)
        })
        put("stats", JSONObject().apply {
            put("rank", game.stats.rank)
            put("averageRating", game.stats.averageRating)
            put("bayesAverage", game.stats.bayesAverage)
            put("weight", game.stats.weight)
            put("yearPublished", game.stats.yearPublished)
            put("playingTime", game.stats.playingTime)
            put("minPlayTime", game.stats.minPlayTime)
            put("maxPlayTime", game.stats.maxPlayTime)
            put("numOwned", game.stats.numOwned)
            put("languageDependence", game.stats.languageDependence)
            put("language", game.stats.language)
        })
        put("players", JSONObject().apply {
            put("minPlayers", game.players.minPlayers)
            put("maxPlayers", game.players.maxPlayers)
            put("bestPlayers", game.players.bestPlayers)
            put("recommendedPlayers", game.players.recommendedPlayers)
            put("notRecommendedPlayers", game.players.notRecommendedPlayers)
            put("recommendedAge", game.players.recommendedAge)
        })
        put("ownership", JSONObject().apply {
            put("isOwned", game.ownership.isOwned)
            put("isWishlisted", game.ownership.isWishlisted)
            put("bggPlayCount", game.ownership.bggPlayCount)
        })
        put("sleeves", JSONObject().apply {
            put("status", game.sleeves.status.name)
            put("sourceUrl", game.sleeves.sourceUrl)
            put("note", game.sleeves.note)
            put("lastFetchedAt", game.sleeves.lastFetchedAt)
            put("cardSets", JSONArray().also { arr ->
                game.sleeves.cardSets.forEach { cardSet ->
                    arr.put(JSONObject().apply {
                        put("label", cardSet.label)
                        put("count", cardSet.count)
                        put("size", cardSet.size)
                        put("notes", cardSet.notes)
                    })
                }
            })
        })
        put("media", JSONObject().apply {
            put("thumbnailUrl", game.media.thumbnailUrl)
        })
        put("links", JSONObject().apply {
            put("bggUrl", game.links.bggUrl)
            put("driveUrl", game.links.driveUrl)
            put("qrImageUrl", game.links.qrImageUrl)
        })
        put("sources", JSONObject().apply {
            put("spreadsheetValues", mapToJson(game.sources.spreadsheetValues))
            put("bggValues", mapToJson(game.sources.bggValues))
        })
    }

    fun jsonToGameItem(obj: JSONObject): GameItem {
        val identity = obj.optJSONObject("identity") ?: JSONObject()
        val stats = obj.optJSONObject("stats") ?: JSONObject()
        val players = obj.optJSONObject("players") ?: JSONObject()
        val ownership = obj.optJSONObject("ownership") ?: JSONObject()
        val sleeves = obj.optJSONObject("sleeves") ?: JSONObject()
        val media = obj.optJSONObject("media") ?: JSONObject()
        val links = obj.optJSONObject("links") ?: JSONObject()
        val sources = obj.optJSONObject("sources") ?: JSONObject()
        return GameItem(
            identity = GameItem.Identity(
                objectId = identity.optString("objectId", ""),
                name = identity.optString("name", "")
            ),
            stats = GameItem.Stats(
                rank = stats.optNullableInt("rank"),
                averageRating = stats.optNullableDouble("averageRating"),
                bayesAverage = stats.optNullableDouble("bayesAverage"),
                weight = stats.optNullableDouble("weight"),
                yearPublished = stats.optNullableInt("yearPublished"),
                playingTime = stats.optNullableInt("playingTime"),
                minPlayTime = stats.optNullableInt("minPlayTime"),
                maxPlayTime = stats.optNullableInt("maxPlayTime"),
                numOwned = stats.optNullableInt("numOwned"),
                languageDependence = stats.optNullableString("languageDependence"),
                language = stats.optNullableString("language")
            ),
            players = GameItem.Players(
                minPlayers = players.optNullableInt("minPlayers"),
                maxPlayers = players.optNullableInt("maxPlayers"),
                bestPlayers = players.optNullableString("bestPlayers"),
                recommendedPlayers = players.optNullableString("recommendedPlayers"),
                notRecommendedPlayers = players.optNullableString("notRecommendedPlayers"),
                recommendedAge = players.optNullableString("recommendedAge")
            ),
            ownership = GameItem.Ownership(
                isOwned = ownership.optBoolean("isOwned", false),
                isWishlisted = ownership.optBoolean("isWishlisted", false),
                bggPlayCount = ownership.optNullableInt("bggPlayCount")
                    ?: ownership.optNullableInt("sheetPlayCount")
            ),
            sleeves = GameItem.Sleeves(
                status = sleeves.optString("status", GameItem.SleeveStatus.UNKNOWN.name)
                    .let { value -> runCatching { GameItem.SleeveStatus.valueOf(value) }.getOrDefault(GameItem.SleeveStatus.UNKNOWN) },
                cardSets = sleeves.optJSONArray("cardSets")?.let { array ->
                    (0 until array.length()).map { index ->
                        val cardSet = array.optJSONObject(index) ?: JSONObject()
                        GameItem.Sleeves.CardSet(
                            label = cardSet.optString("label", ""),
                            count = cardSet.optNullableInt("count"),
                            size = cardSet.optNullableString("size"),
                            notes = cardSet.optNullableString("notes")
                        )
                    }.filter { it.label.isNotBlank() || !it.size.isNullOrBlank() || it.count != null }
                } ?: emptyList(),
                sourceUrl = sleeves.optNullableString("sourceUrl"),
                note = sleeves.optNullableString("note"),
                lastFetchedAt = sleeves.optNullableLong("lastFetchedAt")
            ),
            media = GameItem.Media(
                thumbnailUrl = media.optNullableString("thumbnailUrl")
            ),
            links = GameItem.Links(
                bggUrl = links.optNullableString("bggUrl"),
                driveUrl = links.optNullableString("driveUrl"),
                qrImageUrl = links.optNullableString("qrImageUrl")
            ),
            sources = GameItem.Sources(
                spreadsheetValues = jsonToMap(sources.optJSONObject("spreadsheetValues")),
                bggValues = jsonToMap(sources.optJSONObject("bggValues"))
            ),
            lastCachedAt = obj.optLong("lastCachedAt", System.currentTimeMillis())
        )
    }

    private fun mapToJson(values: Map<String, String>): JSONObject = JSONObject().apply {
        values.forEach { (key, value) -> put(key, value) }
    }

    private fun jsonToMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = obj.optString(key, "")
        }
        return map
    }

    private fun JSONObject.optNullableString(key: String): String? =
        optString(key, "").trim().ifBlank { null }

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (has(key) && !isNull(key)) optDouble(key) else null

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null
}
