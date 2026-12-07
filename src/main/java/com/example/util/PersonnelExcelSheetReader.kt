package com.example.util

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

data class PersonnelExcelSheet(
    val headers: List<String>,
    val rows: List<Map<String, String>>
)

/** Minimal client-side XLSX reader for the personnel import workflow. */
object PersonnelXlsxImporter {
    private const val SHARED_STRINGS_PATH = "xl/sharedStrings.xml"

    fun read(context: Context, uri: Uri): PersonnelExcelSheet {
        val entries = linkedMapOf<String, ByteArray>()
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("تعذر فتح ملف Excel المحدد")
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory &&
                    (entry.name == SHARED_STRINGS_PATH ||
                        (entry.name.startsWith("xl/worksheets/") && entry.name.endsWith(".xml")))
                ) {
                    val output = ByteArrayOutputStream()
                    zip.copyTo(output)
                    entries[entry.name] = output.toByteArray()
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val worksheetPath = entries.keys
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sorted()
            .firstOrNull()
            ?: throw IllegalArgumentException("لم يتم العثور على ورقة بيانات داخل ملف Excel")
        val sharedStrings = entries[SHARED_STRINGS_PATH]?.let(::parseSharedStrings).orEmpty()
        val matrix = parseWorksheet(entries.getValue(worksheetPath), sharedStrings)
        if (matrix.isEmpty()) throw IllegalArgumentException("ورقة Excel فارغة")

        val headers = matrix.first().map { it.trim() }
        if (headers.isEmpty() || headers.all { it.isBlank() }) {
            throw IllegalArgumentException("لم يتم العثور على أسماء أعمدة في الصف الأول")
        }
        val nonBlankHeaders = headers.filter { it.isNotBlank() }
        if (nonBlankHeaders.distinct().size != nonBlankHeaders.size) {
            throw IllegalArgumentException("يوجد اسم عمود مكرر في الصف الأول من ملف Excel")
        }

        val rows = matrix.drop(1).mapNotNull { cells ->
            if (cells.all { it.isBlank() }) return@mapNotNull null
            headers.mapIndexedNotNull { index, header ->
                if (header.isBlank()) null else header to cells.getOrElse(index) { "" }.trim()
            }.toMap()
        }
        return PersonnelExcelSheet(headers, rows)
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        val result = mutableListOf<String>()
        var inString = false
        var inText = false
        val value = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> {
                        inString = true
                        value.clear()
                    }
                    "t" -> if (inString) inText = true
                }
                XmlPullParser.TEXT -> if (inText) value.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inText = false
                    "si" -> {
                        result += value.toString()
                        inString = false
                        inText = false
                    }
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun parseWorksheet(bytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        val rows = mutableListOf<List<String>>()
        var currentRow: MutableMap<Int, String>? = null
        var currentColumn = -1
        var currentType = ""
        var readingCellText = false
        val cellText = StringBuilder()
        var event = parser.eventType

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = linkedMapOf()
                    "c" -> {
                        currentColumn = columnIndex(parser.getAttributeValue(null, "r").orEmpty())
                        currentType = parser.getAttributeValue(null, "t").orEmpty()
                        cellText.clear()
                    }
                    "v" -> if (currentColumn >= 0) readingCellText = true
                    "t" -> if (currentColumn >= 0 && currentType == "inlineStr") readingCellText = true
                }
                XmlPullParser.TEXT -> if (readingCellText) cellText.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v", "t" -> readingCellText = false
                    "c" -> {
                        if (currentColumn >= 0) {
                            val raw = cellText.toString()
                            val resolved = if (currentType == "s") {
                                sharedStrings.getOrNull(raw.toIntOrNull() ?: -1).orEmpty()
                            } else raw
                            currentRow?.set(currentColumn, resolved)
                        }
                        currentColumn = -1
                        currentType = ""
                        cellText.clear()
                    }
                    "row" -> {
                        val row = currentRow
                        if (row != null && row.isNotEmpty()) {
                            val lastColumn = row.keys.maxOrNull() ?: -1
                            rows += (0..lastColumn).map { row[it].orEmpty() }
                        }
                        currentRow = null
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun columnIndex(reference: String): Int {
        val letters = reference.takeWhile { it.isLetter() }.uppercase()
        if (letters.isBlank()) return -1
        var column = 0
        letters.forEach { char ->
            if (char !in 'A'..'Z') return -1
            column = column * 26 + (char - 'A' + 1)
        }
        return column - 1
    }
}
