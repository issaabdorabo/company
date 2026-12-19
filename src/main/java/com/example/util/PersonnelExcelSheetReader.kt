package com.example.util

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.zip.ZipInputStream

data class PersonnelExcelSheet(
    val headers: List<String>,
    val rows: List<Map<String, String>>,
    val sheetName: String = ""
)

private data class PersonnelWorkbookSheet(val name: String, val path: String)
private data class PersonnelWorkbookEntries(
    val sharedStrings: List<String>,
    val sheets: List<PersonnelWorkbookSheet>,
    val worksheets: Map<String, ByteArray>
)

/** Minimal client-side XLSX reader that preserves workbook sheet names and order. */
object PersonnelXlsxImporter {
    private const val SHARED_STRINGS_PATH = "xl/sharedStrings.xml"
    private const val WORKBOOK_PATH = "xl/workbook.xml"
    private const val WORKBOOK_RELS_PATH = "xl/_rels/workbook.xml.rels"
    private const val RELATIONSHIP_NAMESPACE =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    /** Returns the visible sheet names in the same order as Excel displays them. */
    fun listSheetNames(context: Context, uri: Uri): List<String> {
        return readWorkbookEntries(context, uri).sheets.map { it.name }
    }

    fun read(context: Context, uri: Uri, sheetName: String? = null): PersonnelExcelSheet {
        val workbook = readWorkbookEntries(context, uri)
        val selected = if (sheetName.isNullOrBlank()) {
            workbook.sheets.firstOrNull()
        } else {
            workbook.sheets.firstOrNull { it.name == sheetName }
                ?: throw IllegalArgumentException("ورقة Excel «$sheetName» غير موجودة في الملف المحدد.")
        } ?: throw IllegalArgumentException("لم يتم العثور على ورقة بيانات داخل ملف Excel")

        val matrix = parseWorksheet(
            workbook.worksheets[selected.path]
                ?: throw IllegalArgumentException("تعذر قراءة ورقة Excel «${selected.name}»."),
            workbook.sharedStrings
        )
        if (matrix.isEmpty()) throw IllegalArgumentException("ورقة Excel «${selected.name}» فارغة.")

        val headers = matrix.first().map { it.trim() }
        if (headers.isEmpty() || headers.all { it.isBlank() }) {
            throw IllegalArgumentException("لم يتم العثور على أسماء أعمدة في الورقة «${selected.name}» في الصف الأول.")
        }
        val nonBlankHeaders = headers.filter { it.isNotBlank() }
        if (nonBlankHeaders.distinct().size != nonBlankHeaders.size) {
            throw IllegalArgumentException("يوجد اسم عمود مكرر في الصف الأول من الورقة «${selected.name}».")
        }

        val rows = matrix.drop(1).mapNotNull { cells ->
            if (cells.all { it.isBlank() }) return@mapNotNull null
            headers.mapIndexedNotNull { index, header ->
                if (header.isBlank()) null else header to cells.getOrElse(index) { "" }.trim()
            }.toMap()
        }
        return PersonnelExcelSheet(headers, rows, selected.name)
    }

    private fun readWorkbookEntries(context: Context, uri: Uri): PersonnelWorkbookEntries {
        val entries = linkedMapOf<String, ByteArray>()
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("تعذر فتح ملف Excel المحدد")
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name
                val isWorksheet = name.startsWith("xl/worksheets/") &&
                    name.endsWith(".xml") && !name.contains("/_rels/")
                if (!entry.isDirectory &&
                    (name == SHARED_STRINGS_PATH || name == WORKBOOK_PATH ||
                        name == WORKBOOK_RELS_PATH || isWorksheet)
                ) {
                    val output = ByteArrayOutputStream()
                    zip.copyTo(output)
                    entries[name] = output.toByteArray()
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val worksheetEntries = entries.filterKeys {
            it.startsWith("xl/worksheets/") && it.endsWith(".xml") && !it.contains("/_rels/")
        }
        if (worksheetEntries.isEmpty()) {
            throw IllegalArgumentException("لم يتم العثور على أوراق بيانات داخل ملف Excel")
        }

        val sheetDefinitions = parseWorkbookSheets(
            entries[WORKBOOK_PATH],
            entries[WORKBOOK_RELS_PATH],
            worksheetEntries.keys
        )
        val sharedStrings = entries[SHARED_STRINGS_PATH]?.let(::parseSharedStrings).orEmpty()
        return PersonnelWorkbookEntries(sharedStrings, sheetDefinitions, worksheetEntries)
    }

    private fun parseWorkbookSheets(
        workbookXml: ByteArray?,
        relationshipsXml: ByteArray?,
        worksheetPaths: Set<String>
    ): List<PersonnelWorkbookSheet> {
        if (workbookXml == null) {
            return worksheetPaths.sorted().mapIndexed { index, path ->
                PersonnelWorkbookSheet("ورقة ${index + 1}", path)
            }
        }

        val relationshipTargets = mutableMapOf<String, String>()
        if (relationshipsXml != null) {
            val parser = Xml.newPullParser()
            parser.setInput(ByteArrayInputStream(relationshipsXml), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                    val id = parser.getAttributeValue(null, "Id").orEmpty()
                    val target = parser.getAttributeValue(null, "Target").orEmpty()
                    if (id.isNotBlank() && target.isNotBlank()) {
                        relationshipTargets[id] = resolveWorkbookTarget(target)
                    }
                }
                event = parser.next()
            }
        }

        val declaredSheets = mutableListOf<PersonnelWorkbookSheet>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(workbookXml), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                val name = parser.getAttributeValue(null, "name").orEmpty()
                var relationshipId = parser.getAttributeValue(RELATIONSHIP_NAMESPACE, "id").orEmpty()
                if (relationshipId.isBlank()) {
                    for (index in 0 until parser.attributeCount) {
                        val localName = parser.getAttributeName(index)
                        val namespace = parser.getAttributeNamespace(index).orEmpty()
                        if (localName == "id" && namespace == RELATIONSHIP_NAMESPACE) {
                            relationshipId = parser.getAttributeValue(index).orEmpty()
                            break
                        }
                    }
                }
                val target = relationshipTargets[relationshipId]
                if (name.isNotBlank() && target != null && target in worksheetPaths) {
                    declaredSheets += PersonnelWorkbookSheet(name, target)
                }
            }
            event = parser.next()
        }

        if (declaredSheets.isNotEmpty()) return declaredSheets.distinctBy { it.path }
        return worksheetPaths.sorted().mapIndexed { index, path ->
            PersonnelWorkbookSheet("ورقة ${index + 1}", path)
        }
    }

    private fun resolveWorkbookTarget(target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val stack = ArrayDeque<String>()
        stack.addLast("xl")
        target.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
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
