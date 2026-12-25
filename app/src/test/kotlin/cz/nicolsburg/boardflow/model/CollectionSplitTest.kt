package cz.nicolsburg.boardflow.model

import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionSplitTest {

    private fun game(id: Int, name: String, collectionType: String? = null): GameItem {
        val item = bggOnlyGameItem(id, name)
        return if (collectionType == null) item
        else item.copy(sources = item.sources.copy(bggValues = mapOf("objecttype" to collectionType)))
    }

    private fun ids(owned: List<GameItem>, types: Map<Int, String> = emptyMap(), bases: Map<Int, Set<Int>> = emptyMap()) =
        CollectionSplit.expansions(owned, types, bases).map { it.objectId.toInt() }

    @Test
    fun bggTypeWinsOverTheCollectionTypeAndTheName() {
        val owned = listOf(
            game(1, "Wingspan", "boardgame"),
            game(2, "Wingspan: European Expansion", "boardgame"),
            game(3, "Wingspan Asia", "boardgame"),
            game(4, "Bloodlines", "boardgame")
        )
        val types = mapOf(1 to "boardgame", 2 to "boardgameexpansion", 3 to "boardgame", 4 to "boardgameexpansion")
        assertEquals(listOf(2, 4), ids(owned, types))
    }

    @Test
    fun withoutATypeTheKnownLinksAndTheNameDecide() {
        val owned = listOf(
            game(1, "Wingspan", "boardgame"),
            game(2, "Wingspan: European Expansion", "boardgame"),
            game(3, "Bloodlines", "boardgame"),
            game(4, "Seafarers", "boardgameexpansion"),
            game(5, "Azul", "boardgame")
        )
        assertEquals(listOf(2, 3, 4), ids(owned, bases = mapOf(3 to setOf(99))))
    }

    @Test
    fun siblingTitlesAndBigBoxesAreBaseGames() {
        val owned = listOf(
            game(1, "Tainted Grail: The Fall of Avalon"),
            game(2, "Tainted Grail: The Last Knight"),
            game(3, "Catan"),
            game(4, "Catan: Big Box")
        )
        assertEquals(emptyList<Int>(), ids(owned, types = mapOf(4 to "boardgameexpansion")))
    }
}
