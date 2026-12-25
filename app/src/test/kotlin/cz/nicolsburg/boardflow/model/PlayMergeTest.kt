package cz.nicolsburg.boardflow.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayMergeTest {

    private val table = listOf(PlayerResult("Martin", "", true), PlayerResult("Eva", "", true))
    private val uuidA = "3f2b8c1e-6a4d-4c7b-9e2f-1a2b3c4d5e6f"
    private val uuidB = "7d9e0f1a-2b3c-4d5e-8f6a-0b1c2d3e4f5a"

    private fun play(
        id: String,
        posted: Boolean,
        date: String = "2026-10-10",
        comments: String = "",
        gameId: Int = 161936
    ) = LoggedPlay(
        id = id, gameId = gameId, gameName = "Pandemic Legacy", date = date, players = table,
        durationMinutes = 0, location = "Home", postedToBgg = posted, comments = comments
    )

    @Test
    fun secondIdenticalPlayLoggedOfflineStaysInHistory() {
        // Play 1 was posted and holds BGG id 111 locally; play 2 is the same game again, not posted yet.
        val local = listOf(play("111", posted = true), play(uuidA, posted = false))
        val remote = listOf(play("111", posted = true))

        val merged = mergeHistorySources(local, remote)

        assertEquals(setOf("111", uuidA), merged.map { it.id }.toSet())
        assertTrue(matchLocalCopies(local, remote) { !it.postedToBgg }.isEmpty())
    }

    @Test
    fun localCopyOfAPostedPlayIsShownOnce() {
        // Posted, but the app was closed before the local row took the BGG id.
        val local = listOf(play(uuidA, posted = false))
        val remote = listOf(play("111", posted = true))

        assertEquals(listOf("111"), mergeHistorySources(local, remote).map { it.id })
        assertEquals("111", matchLocalCopies(local, remote) { !it.postedToBgg }[uuidA]?.id)
    }

    @Test
    fun oneBggPlayStandsForOneLocalPlayOnly() {
        val local = listOf(play(uuidA, posted = false), play(uuidB, posted = false))
        val remote = listOf(play("111", posted = true))

        val copies = matchLocalCopies(local, remote) { !it.postedToBgg }

        assertEquals(1, copies.size)
        assertEquals(2, mergeHistorySources(local, remote).size)
    }

    @Test
    fun exactCopyWinsOverALooseOne() {
        // Same play apart from the comment; the BGG play with the matching comment belongs to each.
        val local = listOf(play(uuidA, posted = false, comments = "first"), play(uuidB, posted = false, comments = "second"))
        val remote = listOf(play("222", posted = true, comments = "second"), play("111", posted = true, comments = "first"))

        val copies = matchLocalCopies(local, remote) { !it.postedToBgg }

        assertEquals("111", copies[uuidA]?.id)
        assertEquals("222", copies[uuidB]?.id)
    }

    @Test
    fun twoBggPlaysThatLookTheSameAreTwoPlays() {
        val fresh = listOf(play("111", posted = true), play("112", posted = true))

        assertEquals(listOf("112", "111"), mergeBggPlayLists(fresh).map { it.id })
    }

    @Test
    fun sameBggPlayFromTwoListsIsListedOnce() {
        val first = play("111", posted = true, comments = "with memory")
        val merged = mergeBggPlayLists(listOf(first), listOf(play("111", posted = true), play("90", posted = true, date = "2026-01-01")))

        assertEquals(listOf("111", "90"), merged.map { it.id })
        assertEquals("with memory", merged.first().comments)
    }

    @Test
    fun unpromotedCopyGivesWayToItsBggPlay() {
        val merged = mergeBggPlayLists(listOf(play(uuidA, posted = true)), listOf(play("111", posted = true)))

        assertEquals(listOf("111"), merged.map { it.id })
    }

    @Test
    fun playPostedDuringTheFetchIsNotPruned() {
        val local = listOf(play("111", posted = true), play("222", posted = true), play(uuidA, posted = false))
        val fresh = listOf(play("90", posted = true, date = "2026-01-01"))

        // 222 took its BGG id while the fetch was running, so the fetch could not contain it.
        val pruned = localPlaysDeletedOnBgg(local, fresh, postedBeforeFetch = setOf("111"))

        assertEquals(listOf("111"), pruned.map { it.id })
    }

    @Test
    fun postedLocalPlayIdsLeavesOutUnpostedPlays() {
        val local = listOf(play("111", posted = true), play(uuidA, posted = false), play(uuidB, posted = true))

        assertEquals(setOf("111"), postedLocalPlayIds(local))
    }
}
