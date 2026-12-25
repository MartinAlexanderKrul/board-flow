package cz.nicolsburg.boardflow.data

import cz.nicolsburg.boardflow.model.LoggedPlay
import cz.nicolsburg.boardflow.model.PlayerResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class ShareCompressionTest {

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        return out.toByteArray()
    }

    private fun play(date: String = "2026-10-01", quantity: Int = 1) = LoggedPlay(
        id = "x", gameId = 13, gameName = "Catan", date = date,
        players = listOf(PlayerResult("Martin", "10", true)),
        durationMinutes = 60, location = "Home", postedToBgg = false, quantity = quantity
    )

    @Test
    fun anOrdinaryShareUnpacksUnchanged() {
        val json = """{"type":"boardflow-play","play":{"gameName":"Catan"}}""".toByteArray()

        assertArrayEquals(json, inflateBounded(deflate(json)))
    }

    @Test
    fun aSmallPayloadThatUnpacksHugeIsRefused() {
        // 20 MB of zeros packs into about 20 KB.
        val bomb = deflate(ByteArray(20 * 1024 * 1024))
        assertTrue(bomb.size < ShareLimits.MAX_ENCODED_CHARS)

        try {
            inflateBounded(bomb)
            fail("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertEquals("This share is too large.", e.message)
        }
    }

    @Test
    fun aDateThatIsNotADateIsRefused() {
        listOf("2026-13-40", "5.3.2026", "", "tomorrow").forEach { date ->
            try {
                play(date = date).validatedShare()
                fail("expected a refusal for '$date'")
            } catch (e: IllegalArgumentException) {
                assertEquals("This share has a date that is not a date.", e.message)
            }
        }
    }

    @Test
    fun numbersAreBroughtIntoRange() {
        val checked = play(quantity = 100000).copy(durationMinutes = -5).validatedShare()

        assertEquals(99, checked.quantity)
        assertEquals(0, checked.durationMinutes)
        assertEquals("Catan", checked.gameName)
    }
}
