package cz.nicolsburg.boardflow.data

import cz.nicolsburg.boardflow.model.LoggedPlay
import kotlinx.coroutines.CancellationException

suspend fun refreshBggPlayCache(
    prefs: SecurePreferences,
    store: CanonicalCollectionStore,
    repository: BggRepository
): Result<List<LoggedPlay>> {
    val username = prefs.bggUsername.trim()
    if (username.isBlank()) {
        return Result.failure(IllegalStateException("Please set your BGG username in Settings first"))
    }

    // Failures come back as a Result: callers launch this without a try/catch, so a thrown login or
    // network error would take the app down.
    prefs.getCredentials()?.let { credentials ->
        repository.login(credentials).onFailure { return Result.failure(it) }
    }

    val plays = repository.getPlays(username).getOrElse { return Result.failure(it) }
    return try {
        store.saveBggPlaysCache(plays)
        Result.success(plays)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
