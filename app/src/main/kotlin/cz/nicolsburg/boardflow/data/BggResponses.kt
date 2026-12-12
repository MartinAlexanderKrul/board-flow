package cz.nicolsburg.boardflow.data

import org.json.JSONObject

/**
 * What BGG said was wrong with a play save, or null when the answer carries no error.
 * geekplay.php answers HTTP 200 either way; a refusal is a JSON object with a non-empty `error`
 * (for example `{"error":"you must login to save plays"}`), an accepted save has `"error":null`,
 * `false`, or no such key.
 */
internal fun bggPlaySaveError(body: String): String? {
    val trimmed = body.trim()
    if (!trimmed.startsWith("{")) return null
    val json = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
    if (!json.has("error") || json.isNull("error")) return null
    return when (val error = json.opt("error")) {
        is Boolean -> if (error) "BGG rejected the play" else null
        is String -> error.trim().takeIf { it.isNotEmpty() && !it.equals("false", ignoreCase = true) }
        else -> error?.toString()?.takeIf { it.isNotBlank() }
    }
}
