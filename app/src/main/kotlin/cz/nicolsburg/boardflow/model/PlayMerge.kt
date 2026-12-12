package cz.nicolsburg.boardflow.model

/**
 * Pure rules for showing local plays and BoardGameGeek plays as one history.
 *
 * A play saved on this device has a UUID id until BGG accepts it and it takes the BGG play id. BGG
 * does not echo the UUID back, so a local copy is tied to its BGG play by content (the keys below).
 * Content alone cannot tell the same play from a second, identical one (a co-op game played twice in
 * an evening), so every match here is one to one: a BGG play stands for one local play at most, and
 * never for a play when this device already holds that BGG play under its own id.
 */

private val LOCAL_UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-5][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$")

/** True for the id of a play that has not been given a BGG play id yet. */
internal fun String.isLikelyLocalUuid(): Boolean = LOCAL_UUID.matches(this)

/** Everything BGG stores about a play. Two plays with the same key look the same on BGG. */
internal fun LoggedPlay.signatureKey(): String {
    val normalizedPlayers = players.joinToString("|") { player ->
        listOf(
            player.name.trim().lowercase(),
            player.score.trim(),
            player.isWinner.toString(),
            player.rating.trim()
        ).joinToString("~")
    }
    return listOf(
        gameId.toString(),
        gameName.trim().lowercase(),
        date,
        durationMinutes.toString(),
        location.trim().lowercase(),
        comments.trim().lowercase(),
        quantity.toString(),
        incomplete.toString(),
        nowInStats.toString(),
        normalizedPlayers
    ).joinToString("||")
}

/** A lighter key that survives a comment or name-spelling difference between the local and BGG copy. */
internal fun LoggedPlay.historyCorrelationKey(): String {
    val normalizedPlayers = players.joinToString("|") { player ->
        listOf(
            player.name.trim().lowercase(),
            player.score.trim(),
            player.isWinner.toString(),
            player.color.trim().lowercase()
        ).joinToString("~")
    }
    return listOf(
        gameId.toString(),
        date,
        durationMinutes.toString(),
        quantity.toString(),
        incomplete.toString(),
        location.trim().lowercase(),
        normalizedPlayers
    ).joinToString("||")
}

/**
 * Ties local plays to the BGG play that is their posted copy: local id -> BGG play.
 *
 * Only local plays for which [isCandidate] holds are looked at. A BGG play whose id is also the id
 * of a local play is already accounted for and matches nothing; each remaining BGG play is used once,
 * an exact (signature) match before a looser (correlation) one.
 */
internal fun matchLocalCopies(
    local: List<LoggedPlay>,
    remote: List<LoggedPlay>,
    isCandidate: (LoggedPlay) -> Boolean
): Map<String, LoggedPlay> {
    val candidates = local.filter(isCandidate)
    if (candidates.isEmpty() || remote.isEmpty()) return emptyMap()

    val localIds = local.mapTo(hashSetOf()) { it.id }
    val free = remote.filter { it.id !in localIds }
    if (free.isEmpty()) return emptyMap()

    val bySignature = free.groupByTo(hashMapOf()) { it.signatureKey() }
    val byCorrelation = free.groupByTo(hashMapOf()) { it.historyCorrelationKey() }
    val used = hashSetOf<String>()
    fun take(queue: MutableList<LoggedPlay>?): LoggedPlay? {
        val play = queue?.firstOrNull { it.id !in used } ?: return null
        used += play.id
        return play
    }

    val matches = linkedMapOf<String, LoggedPlay>()
    val unmatched = mutableListOf<LoggedPlay>()
    // Exact matches first for every candidate, so a loose match cannot take another play's exact copy.
    candidates.forEach { play ->
        val match = take(bySignature[play.signatureKey()])
        if (match != null) matches[play.id] = match else unmatched += play
    }
    unmatched.forEach { play ->
        take(byCorrelation[play.historyCorrelationKey()])?.let { matches[play.id] = it }
    }
    return matches
}

/** Local and BGG plays as one list, newest first, with a local copy of a BGG play shown once. */
internal fun mergeHistorySources(local: List<LoggedPlay>, remote: List<LoggedPlay>): List<LoggedPlay> {
    val remoteIds = remote.mapTo(hashSetOf()) { it.id }
    val copies = matchLocalCopies(local, remote) { it.id.isLikelyLocalUuid() }
    val localOnly = local.filterNot { play -> play.id in remoteIds || play.id in copies }
    val combined = (localOnly + remote).sortedWith(compareByDescending<LoggedPlay> { it.date }.thenByDescending { it.id })
    // Guarantee unique IDs: LazyColumn keys must not repeat
    val seenIds = hashSetOf<String>()
    return combined.filter { seenIds.add(it.id) }
}

/**
 * Several lists of BGG plays (fresh, cached, optimistic) as one, newest first. A BGG play id is
 * listed once. Two plays with different BGG ids stay two plays even when they look the same; only a
 * play still under a local UUID is dropped in favour of a BGG play with the same signature.
 */
internal fun mergeBggPlayLists(vararg lists: List<LoggedPlay>): List<LoggedPlay> {
    val byId = linkedMapOf<String, LoggedPlay>()
    lists.asSequence().flatMap { it.asSequence() }.forEach { play ->
        val existing = byId[play.id]
        byId[play.id] = when {
            existing == null -> play
            play.postedToBgg && !existing.postedToBgg -> play
            else -> existing
        }
    }
    val (localCopies, remote) = byId.values.partition { it.id.isLikelyLocalUuid() }
    val kept = if (localCopies.isEmpty()) {
        remote
    } else {
        val remoteSignatures = remote.mapTo(hashSetOf()) { it.signatureKey() }
        val seen = hashSetOf<String>()
        remote + localCopies.filter { play ->
            val signature = play.signatureKey()
            signature !in remoteSignatures && seen.add(signature)
        }
    }
    return kept.sortedWith(compareByDescending<LoggedPlay> { it.date }.thenByDescending { it.id })
}

/**
 * Local plays to remove after a complete BGG play history fetch: posted plays whose BGG id is no
 * longer on BGG, so they were deleted there. Only ids in [postedBeforeFetch] (posted local plays as
 * they were when the fetch started) are considered: a play posted while the fetch was running is
 * missing from [freshBggPlays] for that reason alone.
 */
internal fun localPlaysDeletedOnBgg(
    local: List<LoggedPlay>,
    freshBggPlays: List<LoggedPlay>,
    postedBeforeFetch: Set<String>
): List<LoggedPlay> {
    val bggIds = freshBggPlays.mapTo(hashSetOf()) { it.id }
    return local.filter { play ->
        play.postedToBgg && !play.id.isLikelyLocalUuid() && play.id in postedBeforeFetch && play.id !in bggIds
    }
}

/** Ids of local plays that carry a BGG play id; take it before a history fetch for [localPlaysDeletedOnBgg]. */
internal fun postedLocalPlayIds(local: List<LoggedPlay>): Set<String> =
    local.filter { it.postedToBgg && !it.id.isLikelyLocalUuid() }.mapTo(hashSetOf()) { it.id }
