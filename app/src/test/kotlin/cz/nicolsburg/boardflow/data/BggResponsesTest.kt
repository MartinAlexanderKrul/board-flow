package cz.nicolsburg.boardflow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BggResponsesTest {

    @Test
    fun acceptedSavesCarryNoError() {
        assertNull(bggPlaySaveError("""{"playid":"98765432","numplays":3,"html":"Plays: 3"}"""))
        assertNull(bggPlaySaveError("""{"playid":"98765432","error":null}"""))
        assertNull(bggPlaySaveError("""{"error":false}"""))
        assertNull(bggPlaySaveError("""{"error":""}"""))
        assertNull(bggPlaySaveError(""))
        assertNull(bggPlaySaveError("<html>saved</html>"))
    }

    @Test
    fun aRefusalIsReportedWithBggsOwnWords() {
        assertEquals("you must login to save plays", bggPlaySaveError("""{"error":"you must login to save plays"}"""))
        assertEquals("BGG rejected the play", bggPlaySaveError(""" {"error":true} """))
    }

    @Test
    fun debugLogHidesPasswordsCookiesAndTokens() {
        val json = redactBggPassword("""{"credentials":{"username":"martin","password":"ab\"cd,ef"}}""")
        assertFalse(json, json.contains("cd,ef"))
        assertTrue(json, json.contains("martin"))

        val form = redactBggPassword("credentials%5Busername%5D=martin&credentials%5Bpassword%5D=hunter2&x=1")
        assertFalse(form, form.contains("hunter2"))
        assertTrue(form, form.endsWith("&x=1"))
    }
}
