package cz.nicolsburg.boardflow.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupImportTest {

    private class Applied {
        var settings: JSONObject? = null
        var secure: JSONObject? = null
        var recentGames: String? = null
    }

    private fun import(json: String, applied: Applied = Applied()) = BackupSerializer.import(
        json = json,
        onSettings = { applied.settings = it },
        onSecureSettings = { applied.secure = it },
        onRecentGamesJson = { applied.recentGames = it },
        onAvailableModelsJson = {},
        clearLegacyCachedCollection = {}
    )

    private val goodPlay = """{"id":"1","gameId":13,"gameName":"Catan","date":"2026-10-01",
        "players":[{"name":"Martin","score":"10","isWinner":true}]}"""

    @Test
    fun aFileThatIsNotJsonIsRefusedWithAReadableMessage() {
        try {
            import("objectname,objectid\nCatan,13")
            fail("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertEquals("This file is not a BoardFlow backup.", e.message)
        }
    }

    @Test
    fun someOtherJsonDocumentIsRefused() {
        try {
            import("""{"gameId": 13, "sections": []}""")
            fail("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertEquals("This file is not a BoardFlow backup.", e.message)
        }
    }

    @Test
    fun aDamagedPlayStopsTheImportBeforeSettingsAreApplied() {
        val applied = Applied()
        val json = """{"version":10,
            "settings":{"bggUsername":"someone-else"},
            "secureSettings":{"bggPassword":"x"},
            "recentGames":[],
            "loggedPlays":[$goodPlay, {"id":"2","gameId":13,"gameName":"Catan","date":"2026-10-02",
                "players":[{"name":"Eva","score":"8"}]}]}"""
        try {
            import(json, applied)
            fail("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertEquals("The backup is damaged: play 2 could not be read.", e.message)
        }
        assertNull(applied.settings)
        assertNull(applied.secure)
        assertNull(applied.recentGames)
    }

    @Test
    fun sectionsTheBackupLacksComeBackAsNull() {
        val applied = Applied()
        val imported = import("""{"version":10,"settings":{"bggUsername":"martin"}}""", applied)

        assertNull(imported.loggedPlays)
        assertNull(imported.cachedBggPlays)
        assertNull(imported.collectionSnapshot)
        assertEquals("martin", applied.settings?.getString("bggUsername"))
    }

    @Test
    fun anEmptySectionIsStillASection() {
        val imported = import("""{"version":10,"loggedPlays":[],"cachedBggPlays":[$goodPlay],
            "collectionSnapshots":{"__canonical_collection__":"[]"}}""")

        assertTrue(imported.loggedPlays!!.isEmpty())
        assertEquals("Catan", imported.cachedBggPlays!!.single().gameName)
        assertTrue(imported.collectionSnapshot!!.isEmpty())
        assertFalse(imported.cachedBggPlays!!.single().players.isEmpty())
    }

    @Test
    fun anUnreadableCollectionIsRefusedInsteadOfEmptyingTheShelf() {
        try {
            import("""{"version":10,"collectionSnapshots":{"__canonical_collection__":"[{\"identity\":"}}""")
            fail("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertEquals("The backup is damaged: the collection could not be read.", e.message)
        }
    }

    @Test
    fun playsSurviveAnExportAndImport() {
        val play = BackupSerializer.jsonToPlay(JSONObject(goodPlay))
        val json = JSONObject().put("version", 10)
            .put("loggedPlays", org.json.JSONArray().put(BackupSerializer.playToJson(play)))
            .toString()

        assertEquals(listOf(play), import(json).loggedPlays)
    }
}
