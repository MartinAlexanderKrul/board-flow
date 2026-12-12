package cz.nicolsburg.boardflow.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CollectionMergeTest {

    // Stored: index 0 "Dune" (2019, id 283355), index 1 "House rules game" typed into the sheet, no id.
    private val ids = listOf("283355", "")
    private val byId = mapOf("283355" to 0)
    private val byName = mapOf("dune" to 0, "house rules game" to 1)

    private fun target(id: String, name: String) = collectionMergeTarget(id, name, byId, byName) { ids[it] }

    @Test
    fun sameIdIsTheSameGameWhateverTheName() {
        assertEquals(0, target("283355", "Dune (2019)"))
    }

    @Test
    fun aNamesakeWithItsOwnIdIsAnotherGame() {
        // "Dune" from 1979 played once: must not rewrite the owned 2019 game.
        assertNull(target("121", "Dune"))
    }

    @Test
    fun aSheetRowWithoutAnIdFindsItsGameByName() {
        assertEquals(0, target("", " dune "))
    }

    @Test
    fun aStoredGameWithoutAnIdTakesTheIdOfItsNamesake() {
        assertEquals(1, target("999", "House rules game"))
    }

    @Test
    fun unknownGameHasNoTarget() {
        assertNull(target("13", "Catan"))
    }
}
