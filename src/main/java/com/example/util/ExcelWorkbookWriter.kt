package com.example.util

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A small OOXML writer so reports are real .xlsx workbooks without a large
 * third-party spreadsheet runtime dependency.
 */
object ExcelWorkbookWriter {
    fun create(
        context: Context,
        title: String,
        headers: List<String>,
        rows: List<List<String>>,
        totalRowIndices: Set<Int> = emptySet(),
        mergeTotalLabelAcrossFirstTwoColumns: Boolean = true,
        headerRows: List<List<String>> = emptyList(),
        headerMergeRanges: List<String> = emptyList(),
        verticalHeaderColumns: Set<Int> = emptySet(),
        columnFillArgb: Map<Int, String> = emptyMap(),
        headerFillArgb: Map<Int, String> = emptyMap(),
        totalFillArgb: String = "FFDDE8F4",
        columnWidths: List<Int> = emptyList(),
        pageOrientation: String = "landscape",
        colorTotalCellsByColumn: Boolean = false,
        rowMergeRangesByRow: Map<Int, List<String>> = emptyMap(),
        showPageNumbers: Boolean = true,
        integerInputColumns: Set<Int> = emptySet(),
        keepUncoloredTotalCellsWhite: Boolean = false
    ): File {
        require(headers.isNotEmpty()) { "اختر عموداً واحداً على الأقل للتقرير" }
        val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(reportsDir, "report_" + System.currentTimeMillis() + ".xlsx")
        val columnCount = headers.size
        val lastColumn = columnName(columnCount)
        val sequenceColumnIndex = headers.indexOfFirst { it.trim() == "م" }
        val normalizedRows = rows.map { row ->
            headers.indices.map { index -> row.getOrNull(index).orEmpty() }
        }
        val detectedTotalRows = normalizedRows.mapIndexedNotNull { index, row ->
            if (index in totalRowIndices || row.any { it.startsWith("الإجمالي") }) index else null
        }.toSet()
        val normalizedColumnColors = columnFillArgb.mapValues { it.value.removePrefix("#").uppercase(Locale.ROOT) }
        val normalizedHeaderColors = headerFillArgb.mapValues { it.value.removePrefix("#").uppercase(Locale.ROOT) }
        val statusColors = (normalizedColumnColors.values + normalizedHeaderColors.values).distinct()

        val widths = headers.indices.map { index ->
            val headerText = headerRows.lastOrNull()?.getOrNull(index).orEmpty().ifBlank { headers[index] }
            columnWidths.getOrNull(index)?.takeIf { it > 0 }?.coerceIn(8, 80)?.toDouble()
                ?: run {
                    val longest = (listOf(headerText) + normalizedRows.map { it[index] })
                        .maxOfOrNull { it.length } ?: 12
                    longest.coerceIn(10, 34).toDouble() + 2.0
                }
        }

        val worksheet = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
            append("<sheetPr><pageSetUpPr fitToPage=\"1\" autoPageBreaks=\"1\"/></sheetPr>")
            val effectiveHeaderRows = headerRows.ifEmpty { listOf(headers) }
            val lastRowNumber = normalizedRows.size + 1 + effectiveHeaderRows.size
            append("<dimension ref=\"A1:").append(lastColumn).append(lastRowNumber).append("\"/>")
            append("<sheetViews><sheetView workbookViewId=\"0\" rightToLeft=\"1\" showGridLines=\"0\"/></sheetViews>")
            append("<sheetFormatPr defaultRowHeight=\"20\"/>")
            append("<cols>")
            widths.forEachIndexed { index, width ->
                val col = index + 1
                append("<col min=\"").append(col).append("\" max=\"").append(col)
                    .append("\" width=\"").append(width).append("\" customWidth=\"1\"/>")
            }
            append("</cols><sheetData>")
            append("<row r=\"1\" ht=\"30\" customHeight=\"1\">")
            append(inlineCell("A1", title, 1))
            append("</row>")
            effectiveHeaderRows.forEachIndexed { headerIndex, headerRow ->
                val rowNumber = headerIndex + 2
                val rowHeight = if (headerIndex == effectiveHeaderRows.lastIndex && verticalHeaderColumns.isNotEmpty()) {
                    val longestVerticalHeader = headerRow.filterIndexed { index, _ -> index in verticalHeaderColumns }
                        .maxOfOrNull { it.length } ?: 0
                    maxOf(92, (longestVerticalHeader * 5.5 + 20).toInt()).coerceAtMost(180)
                } else 28
                append("<row r=\"").append(rowNumber).append("\" ht=\"").append(rowHeight).append("\" customHeight=\"1\">")
                headers.indices.forEach { index ->
                    val header = headerRow.getOrNull(index).orEmpty()
                    if (header.isNotEmpty()) {
                        val headerColorIndex = statusColors.indexOf(normalizedHeaderColors[index])
                        val style = when {
                            verticalHeaderColumns.contains(index) && headerIndex == effectiveHeaderRows.lastIndex && headerColorIndex >= 0 ->
                                7 + statusColors.size * 2 + headerColorIndex
                            verticalHeaderColumns.contains(index) && headerIndex == effectiveHeaderRows.lastIndex -> 6
                            headerColorIndex >= 0 -> 7 + statusColors.size + headerColorIndex
                            index < 2 -> 3
                            else -> 2
                        }
                        append(inlineCell(cellReference(index, rowNumber), header, style))
                    }
                }
                append("</row>")
            }
            normalizedRows.forEachIndexed { index, row ->
                val rowNumber = index + effectiveHeaderRows.size + 2
                val isTotal = index in detectedTotalRows
                append("<row r=\"").append(rowNumber).append("\" ht=\"23\" customHeight=\"1\">")
                row.forEachIndexed { columnIndex, value ->
                    if (isTotal && mergeTotalLabelAcrossFirstTwoColumns && columnCount > 1 && columnIndex == 1) {
                        return@forEachIndexed
                    }
                    val dataColorIndex = statusColors.indexOf(normalizedColumnColors[columnIndex])
                    val style = when {
                        isTotal && colorTotalCellsByColumn && dataColorIndex >= 0 ->
                            7 + statusColors.size + dataColorIndex
                        isTotal && colorTotalCellsByColumn && keepUncoloredTotalCellsWhite && columnIndex >= 2 -> 4
                        isTotal -> 5
                        columnIndex < 2 -> 3
                        dataColorIndex >= 0 -> 7 + dataColorIndex
                        else -> 4
                    }
                    append(cellXml(cellReference(columnIndex, rowNumber), value, style))
                }
                append("</row>")
            }
            append("</sheetData>")
            val mergeRanges = mutableListOf<String>()
            if (columnCount > 1) mergeRanges.add("A1:" + lastColumn + "1")
            mergeRanges.addAll(headerMergeRanges)
            if (mergeTotalLabelAcrossFirstTwoColumns && columnCount > 1) {
                detectedTotalRows.forEach { index ->
                    val rowNumber = index + effectiveHeaderRows.size + 2
                    mergeRanges.add("A" + rowNumber + ":B" + rowNumber)
                }
            }
            rowMergeRangesByRow.forEach { (rowIndex, ranges) ->
                if (rowIndex in normalizedRows.indices) mergeRanges.addAll(ranges)
            }
            if (mergeRanges.isNotEmpty()) {
                append("<mergeCells count=\"").append(mergeRanges.size).append("\">")
                mergeRanges.forEach { range -> append("<mergeCell ref=\"").append(range).append("\"/>") }
                append("</mergeCells>")
            }
            if (integerInputColumns.isNotEmpty()) {
                val editableRowNumbers = normalizedRows.indices
                    .filterNot { it in detectedTotalRows }
                    .map { it + effectiveHeaderRows.size + 2 }
                if (editableRowNumbers.isNotEmpty()) {
                    val rowRanges = mutableListOf<Pair<Int, Int>>()
                    editableRowNumbers.forEach { rowNumber ->
                        val previous = rowRanges.lastOrNull()
                        if (previous != null && rowNumber == previous.second + 1) {
                            rowRanges[rowRanges.lastIndex] = previous.first to rowNumber
                        } else {
                            rowRanges += rowNumber to rowNumber
                        }
                    }
                    val sqref = integerInputColumns.filter { it in headers.indices }.sorted()
                        .flatMap { columnIndex ->
                            val column = columnName(columnIndex + 1)
                            rowRanges.map { (first, last) ->
                                if (first == last) "$column$first" else "$column$first:$column$last"
                            }
                        }.joinToString(" ")
                    if (sqref.isNotBlank()) {
                        append("<dataValidations count=\"1\">")
                        append("<dataValidation type=\"whole\" operator=\"greaterThanOrEqual\" allowBlank=\"1\" ")
                        append("showErrorMessage=\"1\" showInputMessage=\"1\" ")
                        append("errorTitle=\"قيمة غير صحيحة\" error=\"أدخل عدداً صحيحاً غير سالب.\" ")
                        append("promptTitle=\"أعداد صحيحة\" prompt=\"أدخل أعداداً صحيحة فقط.\" sqref=\"")
                            .append(xmlEscape(sqref))
                            .append("\"><formula1>0</formula1></dataValidation>")
                        append("</dataValidations>")
                    }
                }
            }
            append("<pageMargins left=\"0.25\" right=\"0.25\" top=\"0.5\" bottom=\"0.5\" header=\"0.2\" footer=\"0.2\"/>")
            val orientation = if (pageOrientation.equals("portrait", ignoreCase = true)) "portrait" else "landscape"
            append("<pageSetup orientation=\"").append(orientation).append("\" fitToWidth=\"1\" fitToHeight=\"0\"/>")
            if (showPageNumbers) {
                append("<headerFooter><oddFooter>&amp;Cصفحة &amp;P من &amp;N</oddFooter></headerFooter>")
            }
            append("</worksheet>")
        }

        ZipOutputStream(FileOutputStream(file)).use { zip ->
            writeEntry(zip, "[Content_Types].xml", contentTypesXml())
            writeEntry(zip, "_rels/.rels", rootRelationshipsXml())
            writeEntry(zip, "xl/workbook.xml", workbookXml())
            writeEntry(zip, "xl/_rels/workbook.xml.rels", workbookRelationshipsXml())
            writeEntry(zip, "xl/styles.xml", stylesXml(statusColors, totalFillArgb))
            writeEntry(zip, "xl/worksheets/sheet1.xml", worksheet)
        }
        return file
    }

    private fun inlineCell(reference: String, value: String, style: Int): String {
        return "<c r=\"" + reference + "\" s=\"" + style + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" +
            xmlEscape(value) + "</t></is></c>"
    }

    private fun cellXml(reference: String, value: String, style: Int): String {
        val normalized = normalizeDigits(value.trim())
        val number = normalized.toDoubleOrNull()
        if (number != null && normalized.matches(Regex("[-+]?[0-9]+(\\.[0-9]+)?"))) {
            return "<c r=\"" + reference + "\" s=\"" + style + "\"><v>" + normalized + "</v></c>"
        }
        return inlineCell(reference, value, style)
    }

    private fun normalizeDigits(value: String): String {
        val arabic = "٠١٢٣٤٥٦٧٨٩"
        val persian = "۰۱۲۳۴۵۶۷۸۹"
        return buildString(value.length) {
            value.forEach { ch ->
                when {
                    ch in arabic -> append(('0'.code + arabic.indexOf(ch)).toChar())
                    ch in persian -> append(('0'.code + persian.indexOf(ch)).toChar())
                    ch == '٫' -> append('.')
                    else -> append(ch)
                }
            }
        }
    }

    private fun cellReference(columnIndex: Int, rowNumber: Int): String =
        columnName(columnIndex + 1) + rowNumber

    private fun columnName(columnNumber: Int): String {
        var number = columnNumber
        val result = StringBuilder()
        while (number > 0) {
            val remainder = (number - 1) % 26
            result.append(('A'.code + remainder).toChar())
            number = (number - 1) / 26
        }
        return result.reverse().toString()
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun writeEntry(zip: ZipOutputStream, name: String, value: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(value.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun contentTypesXml(): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
            "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
            "</Types>"

    private fun rootRelationshipsXml(): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
            "</Relationships>"

    private fun workbookXml(): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<bookViews><workbookView/></bookViews><sheets><sheet name=\"التقرير\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"

    private fun workbookRelationshipsXml(): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
            "</Relationships>"

    private fun stylesXml(statusColors: List<String>, totalFillArgb: String): String {
        val fills = buildString {
            append("<fills count=\"").append(3 + statusColors.size).append("\">")
            append("<fill><patternFill patternType=\"none\"/></fill>")
            append("<fill><patternFill patternType=\"gray125\"/></fill>")
            append("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"")
                .append(if (totalFillArgb.length == 6) "FF" + totalFillArgb else totalFillArgb)
                .append("\"/><bgColor indexed=\"64\"/></patternFill></fill>")
            statusColors.forEach { color ->
                append("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"")
                    .append(if (color.length == 6) "FF" + color else color)
                    .append("\"/><bgColor indexed=\"64\"/></patternFill></fill>")
            }
            append("</fills>")
        }
        val baseXfs = listOf(
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>",
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>",
            "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>",
            "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>",
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>",
            "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>",
            "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\" textRotation=\"90\"/></xf>"
        )
        fun colorXf(fontId: Int, fillId: Int, rotated: Boolean): String {
            val rotation = if (rotated) " textRotation=\"90\"" else ""
            return "<xf numFmtId=\"0\" fontId=\"$fontId\" fillId=\"$fillId\" borderId=\"1\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"$rotation/></xf>"
        }
        val dataColorXfs = statusColors.indices.map { index -> colorXf(0, 3 + index, false) }
        val totalColorXfs = statusColors.indices.map { index -> colorXf(2, 3 + index, false) }
        val verticalColorXfs = statusColors.indices.map { index -> colorXf(2, 3 + index, true) }
        val xfs = baseXfs + dataColorXfs + totalColorXfs + verticalColorXfs
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<fonts count=\"3\">" +
            "<font><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font>" +
            "<font><b/><sz val=\"16\"/><name val=\"Calibri\"/><family val=\"2\"/></font>" +
            "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font>" +
            "</fonts>" +
            fills +
            "<borders count=\"2\">" +
            "<border><left/><right/><top/><bottom/><diagonal/></border>" +
            "<border><left style=\"thin\"><color rgb=\"FF9FBAD0\"/></left><right style=\"thin\"><color rgb=\"FF9FBAD0\"/></right><top style=\"thin\"><color rgb=\"FF9FBAD0\"/></top><bottom style=\"thin\"><color rgb=\"FF9FBAD0\"/></bottom><diagonal/></border>" +
            "</borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"" + xfs.size + "\">" + xfs.joinToString("") + "</cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
            "</styleSheet>"
    }
}
