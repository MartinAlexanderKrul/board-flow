package cz.nicolsburg.boardflow.model

/**
 * Splits a shelf into base games and expansions. BGG's collection reports owned expansions as
 * "boardgame", so the type BGG gives for the game itself decides ([bggTypes], stored by a
 * collection refresh). A game without a stored type falls back to what is known about it: the
 * collection's own type, the base games BGG named for it, then its name extending another owned
 * game's name ("Wingspan: European Expansion" next to "Wingspan"). A big box is a base game.
 */
object CollectionSplit {

    private const val EXPANSION = "boardgameexpansion"

    fun expansions(
        owned: List<GameItem>,
        bggTypes: Map<Int, String> = emptyMap(),
        baseGamesOf: Map<Int, Set<Int>> = emptyMap()
    ): List<GameItem> {
        val listedAsExpansion = owned.expansionGameIds()
        return owned.filter { game ->
            if (BigBox.isBigBox(game.name)) return@filter false
            val id = game.objectId.toIntOrNull()
            val type = bggTypes[id]?.takeIf { it.isNotBlank() }
            if (type != null) return@filter type.equals(EXPANSION, ignoreCase = true)
            id in listedAsExpansion || id in baseGamesOf || owned.any { other ->
                other !== game && ExpansionPlays.extendsName(game.name, other.name) &&
                    !ExpansionPlays.extendsName(other.name, game.name)
            }
        }
    }
}
