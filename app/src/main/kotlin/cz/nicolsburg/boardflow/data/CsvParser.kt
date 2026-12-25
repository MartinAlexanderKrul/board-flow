package cz.nicolsburg.boardflow.data

import android.content.ContentResolver
import android.net.Uri

object CsvParser {

    /** A parsed file: lower-cased header names and one map per data row. */
    data class Table(val headers: List<String>, val rows: List<Map<String, String>>)

    /** Returns null when the file cannot be opened. */
    fun parseTable(resolver: ContentResolver, uri: Uri): Table? =
        resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { parseText(it.readText()) }

    fun parse(resolver: ContentResolver, uri: Uri): List<Map<String, String>> =
        parseTable(resolver, uri)?.rows.orEmpty()

    /**
     * Parses CSV text. Handles a UTF-8 byte order mark, comma / semicolon / tab delimiters (picked from
     * the header line, since spreadsheet apps in many locales export semicolons), CRLF, doubled quotes,
     * and delimiters and line breaks inside quoted fields. Blank lines are skipped, short rows are padded.
     */
    fun parseText(text: String): Table {
        val content = text.removePrefix("\uFEFF")
        val delimiter = detectDelimiter(content)
        val records = parseRecords(content, delimiter)
        val headers = records.firstOrNull()?.map { it.trim().lowercase() } ?: return Table(emptyList(), emptyList())
        val rows = records.drop(1).map { values ->
            val row = LinkedHashMap<String, String>()
            headers.forEachIndexed { i, header -> row[header] = values.getOrNull(i)?.trim().orEmpty() }
            row
        }
        return Table(headers, rows)
    }

    /** The delimiter that occurs most often outside quotes in the first line; comma when none does. */
    private fun detectDelimiter(content: String): Char {
        val counts = mutableMapOf(',' to 0, ';' to 0, '\t' to 0)
        var inQuotes = false
        for (c in content) {
            when {
                c == '"' -> inQuotes = !inQuotes
                inQuotes -> Unit
                c == '\n' || c == '\r' -> break
                c in counts -> counts[c] = counts.getValue(c) + 1
            }
        }
        // maxByOrNull keeps the first of equal counts, so a tie (or no delimiter at all) stays a comma.
        return counts.entries.maxByOrNull { it.value }?.key ?: ','
    }

    private fun parseRecords(content: String, delimiter: Char): List<List<String>> {
        val records = mutableListOf<List<String>>()
        var fields = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0

        fun endRecord() {
            fields.add(sb.toString())
            sb.clear()
            // A line with nothing on it is not a record.
            if (fields.size > 1 || fields[0].isNotBlank()) records.add(fields)
            fields = mutableListOf()
        }

        while (i < content.length) {
            val c = content[i]
            when {
                inQuotes && c == '"' && i + 1 < content.length && content[i + 1] == '"' -> { sb.append('"'); i++ }
                inQuotes && c == '"' -> inQuotes = false
                // A Windows line break inside a quoted field becomes a plain one.
                inQuotes && c == '\r' && i + 1 < content.length && content[i + 1] == '\n' -> Unit
                inQuotes -> sb.append(c)
                c == '"' -> inQuotes = true
                c == delimiter -> { fields.add(sb.toString()); sb.clear() }
                c == '\r' -> Unit
                c == '\n' -> endRecord()
                else -> sb.append(c)
            }
            i++
        }
        if (sb.isNotEmpty() || fields.isNotEmpty()) endRecord()
        return records
    }
}
