package com.example.util

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.util.ReportHeaderSettings
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Lightweight, local-only export for the personnel module.
 * The spreadsheet output is UTF-8 CSV with BOM and opens directly in Excel.
 */
object PersonnelReportGenerator {


    fun generateXlsx(
        context: Context,
        title: String,
        organizationName: String,
        userName: String,
        headers: List<String>,
        rows: List<List<String>>,
        totalPeopleCount: Int = rows.size,
        summaryMode: Boolean = false,
        totalsEnabled: Boolean = true,
        headerSettings: ReportHeaderSettings = ReportHeaderSettings()
    ): File {
        require(headers.isNotEmpty()) { "اختر عموداً واحداً على الأقل للتقرير" }
        val directory = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(directory, "personnel_${System.currentTimeMillis()}.xlsx")

        fun xmlEscape(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

        fun columnName(index: Int): String {
            var value = index + 1
            val result = StringBuilder()
            while (value > 0) {
                val remainder = (value - 1) % 26
                result.insert(0, ('A'.code + remainder).toChar())
                value = (value - 1) / 26
            }
            return result.toString()
        }

        val reportDate = headerSettings.reportDateTime.takeIf { headerSettings.customizationEnabled && it.isNotBlank() }
            ?: SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())
        val effectiveOrganization = if (headerSettings.customizationEnabled) headerSettings.organizationName.ifBlank { organizationName } else organizationName
        val effectiveTitle = if (headerSettings.customizationEnabled) headerSettings.reportTitle.ifBlank { title } else title
        val allRows = buildList {
            if (!headerSettings.customizationEnabled || headerSettings.showOrganizationName) add(listOf(effectiveOrganization))
            if (!headerSettings.customizationEnabled || headerSettings.showReportTitle) add(listOf(effectiveTitle))
            if (!headerSettings.customizationEnabled || headerSettings.showReportDateTime) add(listOf("تاريخ التقرير: $reportDate"))
            add(listOf("المستخدم: $userName"))
            add(emptyList())
            add(headers)
            rows.forEach { add(it) }
            if (totalsEnabled) {
                val totalRow = if (summaryMode && headers.size > 1) {
                    List(headers.size) { index ->
                        when {
                            index == 0 -> "الإجمالي"
                            index == headers.lastIndex -> totalPeopleCount.toString()
                            else -> ""
                        }
                    }
                } else if (headers.size > 1) {
                    List(headers.size) { index ->
                        when (index) {
                            0 -> "إجمالي الأفراد"
                            1 -> totalPeopleCount.toString()
                            else -> ""
                        }
                    }
                } else {
                    listOf("إجمالي الأفراد: $totalPeopleCount")
                }
                add(totalRow)
            }
        }

        val sheetXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            append("""<sheetViews><sheetView workbookViewId="0" rightToLeft="1" showGridLines="1"/></sheetViews>""")
            append("""<sheetFormatPr defaultRowHeight="20"/><sheetData>""")
            allRows.forEachIndexed { rowIndex, row ->
                val rowNumber = rowIndex + 1
                append("""<row r="${rowNumber}">""")
                row.forEachIndexed { columnIndex, value ->
                    if (value.isNotEmpty()) {
                        val cellReference = columnName(columnIndex) + rowNumber
                        append("""<c r="${cellReference}" t="inlineStr"><is><t xml:space="preserve">""")
                        append(xmlEscape(value))
                        append("""</t></is></c>""")
                    }
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }

        val entries = linkedMapOf(
            "[Content_Types].xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                </Types>
            """.trimIndent(),
            "_rels/.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/workbook.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <bookViews><workbookView/></bookViews>
                  <sheets><sheet name="تقرير البشرية" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to sheetXml
        )

        FileOutputStream(file).use { fileStream ->
            ZipOutputStream(fileStream).use { zip ->
                entries.forEach { (name, content) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
        }
        return file
    }

    fun generateExcelCompatibleCsv(
        context: Context,
        title: String,
        organizationName: String,
        userName: String,
        headers: List<String>,
        rows: List<List<String>>,
        headerSettings: ReportHeaderSettings = ReportHeaderSettings()
    ): File {
        require(headers.isNotEmpty()) { "اختر عموداً واحداً على الأقل للتقرير" }
        val directory = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(directory, "personnel_${System.currentTimeMillis()}.csv")
        fun escape(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
        file.writeText(
            buildString {
                append('\uFEFF')
                val effectiveOrganization = if (headerSettings.customizationEnabled) headerSettings.organizationName.ifBlank { organizationName } else organizationName
                val effectiveTitle = if (headerSettings.customizationEnabled) headerSettings.reportTitle.ifBlank { title } else title
                val effectiveDate = headerSettings.reportDateTime.takeIf { headerSettings.customizationEnabled && it.isNotBlank() }
                    ?: SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())
                if (!headerSettings.customizationEnabled || headerSettings.showOrganizationName) append(escape(effectiveOrganization)).append('\n')
                if (!headerSettings.customizationEnabled || headerSettings.showReportTitle) append(escape(effectiveTitle)).append('\n')
                if (!headerSettings.customizationEnabled || headerSettings.showReportDateTime) append(escape("تاريخ التقرير: $effectiveDate")).append('\n')
                append(escape("المستخدم: $userName")).append("\n\n")
                append(headers.joinToString(",") { escape(it) }).append('\n')
                rows.forEach { row ->
                    append(headers.indices.joinToString(",") { index ->
                        escape(row.getOrNull(index).orEmpty())
                    }).append('\n')
                }
            },
            Charsets.UTF_8
        )
        return file
    }

    fun generatePdf(
        context: Context,
        organizationName: String,
        title: String,
        userName: String,
        headers: List<String>,
        rows: List<List<String>>,
        landscape: Boolean,
        totalsEnabled: Boolean = true,
        totalPeopleCount: Int = rows.size,
        columnWidths: List<Float> = emptyList(),
        totalLabelSpan: Int = 1,
        headerSettings: ReportHeaderSettings = ReportHeaderSettings()
    ): File {
        require(headers.isNotEmpty()) { "اختر عموداً واحداً على الأقل للتقرير" }
        val pageWidth = if (landscape) 842f else 595f
        val pageHeight = if (landscape) 595f else 842f
        val margin = 22f
        val usableWidth = pageWidth - margin * 2
        val requestedWidths = headers.indices.map { index ->
            columnWidths.getOrNull(index)?.takeIf { it.isFinite() && it > 0f } ?: 100f
        }
        val requestedWidthSum = requestedWidths.sum().coerceAtLeast(1f)
        val pageColumnWidths = requestedWidths.map { it / requestedWidthSum * usableWidth }
        fun columnRight(index: Int): Float = pageWidth - margin - pageColumnWidths.take(index).sum()
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val timestamp = headerSettings.reportDateTime.takeIf { headerSettings.customizationEnabled && it.isNotBlank() }
            ?: SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())
        val effectiveOrganization = if (headerSettings.customizationEnabled) headerSettings.organizationName.ifBlank { organizationName } else organizationName
        val effectiveTitle = if (headerSettings.customizationEnabled) headerSettings.reportTitle.ifBlank { title } else title
        val headerHeight = 102f
        val footerHeight = 28f
        val tableBottom = pageHeight - footerHeight
        val bodyTextSize = if (headers.size > 8) 7.2f else 8.5f
        val rowPadding = 7f
        paint.textSize = bodyTextSize
        val bodyFontMetrics = paint.fontMetrics
        val lineSpacing = maxOf(bodyTextSize * 1.5f, bodyFontMetrics.descent - bodyFontMetrics.ascent + 2f)
        val firstLineBaselineOffset = rowPadding - bodyFontMetrics.ascent
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = headerHeight

        fun drawTableHeader(c: Canvas) {
            val top = y
            paint.color = Color.rgb(219, 234, 254)
            c.drawRect(margin, top - 11f, pageWidth - margin, top + 12f, paint)
            paint.color = Color.rgb(15, 23, 42)
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textSize = bodyTextSize
            paint.textAlign = Paint.Align.RIGHT
            headers.forEachIndexed { index, label ->
                val right = columnRight(index) - 3f
                c.drawText(label.take(26), right, top + 4f, paint)
            }
            paint.color = Color.rgb(203, 213, 225)
            c.drawLine(margin, top + 14f, pageWidth - margin, top + 14f, paint)
            y = top + 22f
        }

        fun startPage() {
            pageNumber++
            val info = PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageNumber).create()
            page = document.startPage(info)
            canvas = page!!.canvas
            val c = canvas!!
            paint.color = Color.rgb(15, 23, 42)
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textSize = 15f
            paint.textAlign = Paint.Align.RIGHT
            paint.textAlign = when (headerSettings.organizationAlignment) {
                "CENTER" -> Paint.Align.CENTER
                "LEFT" -> Paint.Align.LEFT
                else -> Paint.Align.RIGHT
            }
            val headerX = when (paint.textAlign) {
                Paint.Align.CENTER -> pageWidth / 2f
                Paint.Align.LEFT -> margin
                else -> pageWidth - margin
            }
            if (!headerSettings.customizationEnabled || headerSettings.showOrganizationName) {
                c.drawText(effectiveOrganization.ifBlank { "مخزن البشرية" }.take(75), headerX, 28f, paint)
            }
            paint.color = Color.rgb(37, 99, 235)
            paint.textSize = 13f
            paint.textAlign = when (headerSettings.reportTitleAlignment) {
                "CENTER" -> Paint.Align.CENTER
                "LEFT" -> Paint.Align.LEFT
                else -> Paint.Align.RIGHT
            }
            val titleX = when (paint.textAlign) {
                Paint.Align.CENTER -> pageWidth / 2f
                Paint.Align.LEFT -> margin
                else -> pageWidth - margin
            }
            if (!headerSettings.customizationEnabled || headerSettings.showReportTitle) {
                c.drawText(effectiveTitle.take(85), titleX, 50f, paint)
            }
            paint.color = Color.DKGRAY
            paint.typeface = Typeface.DEFAULT
            paint.textSize = 8f
            paint.textAlign = when (headerSettings.reportDateTimeAlignment) {
                "CENTER" -> Paint.Align.CENTER
                "LEFT" -> Paint.Align.LEFT
                else -> Paint.Align.RIGHT
            }
            val dateX = when (paint.textAlign) {
                Paint.Align.CENTER -> pageWidth / 2f
                Paint.Align.LEFT -> margin
                else -> pageWidth - margin
            }
            if (!headerSettings.customizationEnabled || headerSettings.showReportDateTime) {
                c.drawText("تاريخ التقرير: $timestamp", dateX, 67f, paint)
            }
            paint.textAlign = Paint.Align.RIGHT
            c.drawText("المستخدم: $userName", pageWidth - margin, 81f, paint)
            paint.color = Color.rgb(226, 232, 240)
            c.drawLine(margin, 89f, pageWidth - margin, 89f, paint)
            y = headerHeight
            drawTableHeader(c)
        }

        fun finishPage() {
            val c = canvas ?: return
            paint.color = Color.rgb(226, 232, 240)
            c.drawLine(margin, pageHeight - footerHeight, pageWidth - margin, pageHeight - footerHeight, paint)
            paint.color = Color.GRAY
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 8f
            paint.typeface = Typeface.DEFAULT
            c.drawText("ورقة $pageNumber", pageWidth / 2f, pageHeight - 11f, paint)
            paint.textAlign = Paint.Align.RIGHT
            paint.textSize = 7.5f
            paint.color = Color.GRAY
            c.drawText("تطوير البرنامج: عيسى عبدربه", pageWidth - margin, pageHeight - 11f, paint)
            document.finishPage(page!!)
            page = null
            canvas = null
        }

        fun wrapText(value: String, maxWidth: Float): List<String> {
            val safeWidth = maxWidth.coerceAtLeast(12f)
            val output = mutableListOf<String>()
            value.replace("\r", "").split('\n').forEach { paragraph ->
                var line = ""
                fun flushLine() {
                    if (line.isNotBlank()) output += line
                    line = ""
                }
                paragraph.split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { word ->
                    val candidate = if (line.isBlank()) word else "$line $word"
                    if (paint.measureText(candidate) <= safeWidth) {
                        line = candidate
                    } else {
                        flushLine()
                        var remaining = word
                        while (remaining.isNotEmpty() && paint.measureText(remaining) > safeWidth) {
                            val count = paint.breakText(remaining, true, safeWidth, null)
                                .coerceIn(1, remaining.length)
                            output += remaining.substring(0, count)
                            remaining = remaining.substring(count)
                        }
                        line = remaining
                    }
                }
                flushLine()
            }
            return output.ifEmpty { listOf("") }
        }

        startPage()
        rows.forEachIndexed { rowIndex, row ->
            val totalLabelIndex = if (row.any { it.startsWith("الإجمالي") }) row.indexOfFirst { it.startsWith("الإجمالي") }.takeIf { it >= 0 } else null
            val mergedTotalSpan = if (totalLabelIndex != null) totalLabelSpan.coerceIn(1, headers.size - totalLabelIndex) else 1
            val cells = headers.indices.map { index ->
                paint.textSize = bodyTextSize
                when {
                    totalLabelIndex != null && index > totalLabelIndex && index < totalLabelIndex + mergedTotalSpan -> emptyList()
                    else -> {
                        val width = if (index == totalLabelIndex) pageColumnWidths.drop(index).take(mergedTotalSpan).sum() else pageColumnWidths[index]
                        wrapText(row.getOrNull(index).orEmpty(), (width - 8f).coerceAtLeast(18f))
                    }
                }
            }
            val maxLines = cells.maxOfOrNull { it.size } ?: 1
            val rowHeight = maxLines * lineSpacing + rowPadding * 2f + 8f
            if (y + rowHeight > tableBottom) {
                finishPage()
                startPage()
            }
            val c = canvas!!
            val isTotalRow = row.any { it.startsWith("الإجمالي") }
            if (isTotalRow) {
                paint.color = Color.rgb(219, 234, 254)
                c.drawRect(margin, y, pageWidth - margin, y + rowHeight, paint)
            } else if (rowIndex % 2 == 1) {
                paint.color = Color.rgb(248, 250, 252)
                c.drawRect(margin, y, pageWidth - margin, y + rowHeight, paint)
            }
            paint.color = Color.rgb(30, 41, 59)
            paint.typeface = if (isTotalRow) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
            paint.textSize = bodyTextSize
            paint.textAlign = Paint.Align.RIGHT
            cells.forEachIndexed { columnIndex, lines ->
                if (totalLabelIndex == null || columnIndex <= totalLabelIndex || columnIndex >= totalLabelIndex + mergedTotalSpan) {
                    val columnRight = columnRight(columnIndex)
                    val width = if (columnIndex == totalLabelIndex) pageColumnWidths.drop(columnIndex).take(mergedTotalSpan).sum() else pageColumnWidths[columnIndex]
                    val textRight = columnRight - 4f
                    val columnLeft = columnRight - width + 4f
                    c.save()
                    c.clipRect(columnLeft, y, columnRight - 1f, y + rowHeight)
                    lines.forEachIndexed { lineIndex, line ->
                        c.drawText(line, textRight, y + firstLineBaselineOffset + lineIndex * lineSpacing, paint)
                    }
                    c.restore()
                }
            }
            paint.color = Color.rgb(226, 232, 240)
            c.drawLine(margin, y + rowHeight, pageWidth - margin, y + rowHeight, paint)
            y += rowHeight
        }
        if (totalsEnabled && rows.isNotEmpty()) {
            if (y + 26f > tableBottom) {
                finishPage()
                startPage()
            }
            paint.color = Color.rgb(226, 232, 240)
            canvas!!.drawRect(margin, y, pageWidth - margin, y + 26f, paint)
            paint.color = Color.rgb(15, 23, 42)
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textSize = bodyTextSize
            paint.textAlign = Paint.Align.RIGHT
            canvas!!.drawText("إجمالي الأفراد: $totalPeopleCount", pageWidth - margin - 4f, y + 11f, paint)
            y += 26f
        }
        finishPage()
        val directory = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(directory, "personnel_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }
}
