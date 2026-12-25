package cz.nicolsburg.boardflow.model

/**
 * Which stored game an update from BGG or the sheet belongs to, as an index into the stored list.
 *
 * The BGG id decides. The name is only a fallback for a row that has no id on one side (a game typed
 * into the sheet by hand): two entries that both have an id and differ in it are different games,
 * even when they share a name ("Dune" 1979 and "Dune" 2019), and must not be merged into one.
 */
internal fun collectionMergeTarget(
    updateId: String,
    updateName: String,
    indexById: Map<String, Int>,
    indexByName: Map<String, Int>,
    storedIdAt: (Int) -> String
): Int? {
    indexById[updateId]?.let { return it }
    val byName = indexByName[updateName.trim().lowercase()] ?: return null
    return byName.takeIf { updateId.isBlank() || storedIdAt(it).isBlank() }
}
