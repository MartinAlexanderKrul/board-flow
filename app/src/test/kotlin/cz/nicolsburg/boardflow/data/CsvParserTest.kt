package cz.nicolsburg.boardflow.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvParserTest {

    @Test
    fun plainFile() {
        val table = CsvParser.parseText("objectname,objectid,rating\nCatan,13,7.5\nAzul,230802,8\n")
        assertEquals(listOf("objectname", "objectid", "rating"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals("13", table.rows[0]["objectid"])
        assertEquals("Azul", table.rows[1]["objectname"])
    }

    @Test
    fun byteOrderMarkDoesNotHideTheFirstColumn() {
        val table = CsvParser.parseText("\uFEFFobjectid,objectname\n13,Catan\n")
        assertEquals("13", table.rows.single()["objectid"])
    }

    @Test
    fun semicolonAndTabDelimitersAreDetected() {
        val semicolon = CsvParser.parseText("ObjectName;ObjectID;comment\r\nCatan;13;\"a, b\"\r\n")
        assertEquals(listOf("objectname", "objectid", "comment"), semicolon.headers)
        assertEquals("13", semicolon.rows.single()["objectid"])
        assertEquals("a, b", semicolon.rows.single()["comment"])

        val tab = CsvParser.parseText("objectname\tobjectid\nCatan\t13\n")
        assertEquals("13", tab.rows.single()["objectid"])
    }

    @Test
    fun aCommaInsideAQuotedHeaderIsNotADelimiterVote() {
        val table = CsvParser.parseText("\"a,b,c\";objectid\nx;13\n")
        assertEquals(listOf("a,b,c", "objectid"), table.headers)
    }

    @Test
    fun quotedFieldsKeepDelimitersQuotesAndLineBreaks() {
        val text = "objectname,objectid,comment\r\n" +
            "\"Dune: Imperium, Uprising\",397598,\"first line\r\nsecond \"\"quoted\"\" line\"\r\n" +
            "Azul,230802,\r\n"
        val table = CsvParser.parseText(text)
        assertEquals(2, table.rows.size)
        assertEquals("Dune: Imperium, Uprising", table.rows[0]["objectname"])
        assertEquals("first line\nsecond \"quoted\" line", table.rows[0]["comment"])
        assertEquals("230802", table.rows[1]["objectid"])
    }

    @Test
    fun blankLinesAreSkippedAndShortRowsPadded() {
        val table = CsvParser.parseText("objectname,objectid,rating\n\nCatan,13\n\n\n")
        assertEquals(1, table.rows.size)
        assertEquals("", table.rows[0]["rating"])
    }

    @Test
    fun lastLineWithoutLineBreakIsRead() {
        val table = CsvParser.parseText("objectname,objectid\nCatan,13")
        assertEquals("13", table.rows.single()["objectid"])
    }

    @Test
    fun emptyTextHasNoHeaders() {
        val table = CsvParser.parseText("")
        assertTrue(table.headers.isEmpty())
        assertTrue(table.rows.isEmpty())
    }
}
