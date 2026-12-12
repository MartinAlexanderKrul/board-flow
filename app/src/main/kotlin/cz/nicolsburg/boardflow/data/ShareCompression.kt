package cz.nicolsburg.boardflow.data

import cz.nicolsburg.boardflow.model.LoggedPlay
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.Inflater

/**
 * Limits for play and session shares. They arrive from QR codes and links, so from anyone: a share
 * is a few kilobytes, and anything far larger is not one.
 */
internal object ShareLimits {
    /** Encoded payload as it sits in the QR code or link. */
    const val MAX_ENCODED_CHARS = 64 * 1024
    /** The JSON after decompression; a tiny payload can otherwise unpack into hundreds of megabytes. */
    const val MAX_INFLATED_BYTES = 512 * 1024
    const val MAX_SESSION_PLAYS = 100
    const val MAX_PLAYERS = 100
    const val MAX_TEXT = 2_000
}

/** Decompresses a share, refusing one that unpacks beyond [maxBytes]. */
internal fun inflateBounded(input: ByteArray, maxBytes: Int = ShareLimits.MAX_INFLATED_BYTES): ByteArray {
    val inflater = Inflater()
    try {
        inflater.setInput(input)
        val out = ByteArrayOutputStream(minOf(input.size * 4 + 1024, maxBytes))
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0) break
            require(out.size() + n <= maxBytes) { "This share is too large." }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    } finally {
        inflater.end()
    }
}

/**
 * A shared play made safe to store and to post later: the date must be a real date (the outbox
 * parses it when it posts), numbers are brought into range, and fields a share has no business
 * setting on this device (session, memory) are dropped by the callers that do not want them.
 */
internal fun LoggedPlay.validatedShare(): LoggedPlay {
    require(runCatching { LocalDate.parse(date) }.isSuccess) { "This share has a date that is not a date." }
    require(gameId > 0 && gameName.isNotBlank()) { "This share does not name a game." }
    require(players.size <= ShareLimits.MAX_PLAYERS) { "This share has too many players." }
    return copy(
        gameName = gameName.take(200),
        quantity = quantity.coerceIn(1, 99),
        durationMinutes = durationMinutes.coerceIn(0, 7 * 24 * 60),
        location = location.take(200),
        comments = comments.take(ShareLimits.MAX_TEXT),
        players = players.map {
            it.copy(name = it.name.take(100), score = it.score.take(40), color = it.color.take(40), rating = it.rating.take(10))
        }
    )
}
