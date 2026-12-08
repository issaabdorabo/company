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
        totalsEnabled: Boolean = true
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

        val reportDate = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())
        val allRows = buildList {
            add(listOf(organizationName))
            add(listOf(title))
            add(listOf("تاريخ التقرير: $reportDate"))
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
        rows: List<List<String>>
    ): File {
        require(headers.isNotEmpty()) { "اختر عموداً واحداً على الأقل للتقرير" }
        val directory = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(directory, "personnel_${System.currentTimeMillis()}.csv")
        fun escape(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
        file.writeText(
            buildString {
                append('\uFEFF')
                append(escape(organizationName)).append('\n')
                append(escape(title)).append('\n')
                append(escape("تاريخ التقرير: ${SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())}")).append('\n')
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
        totalPeopleCount: Int = rows.size
    ): File {
        require(headers.isNotEmpty()) { "اختر عموداً واحداً على الأقل للتقرير" }
        val pageWidth = if (landscape) 842f else 595f
        val pageHeight = if (landscape) 595f else 842f
        val margin = 22f
        val usableWidth = pageWidth - margin * 2
        val columnWidth = usableWidth / headers.size.coerceAtLeast(1)
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val timestamp = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())
        val headerHeight = 102f
        val footerHeight = 28f
        val tableBottom = pageHeight - footerHeight
        val bodyTextSize = if (headers.size > 8) 7.2f else 8.5f
        val rowPadding = 5f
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
                val right = pageWidth - margin - index * columnWidth - 3f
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
            c.drawText(organizationName.ifBlank { "مخزن البشرية" }.take(75), pageWidth - margin, 28f, paint)
            paint.color = Color.rgb(37, 99, 235)
            paint.textSize = 13f
            c.drawText(title.take(85), pageWidth - margin, 50f, paint)
            paint.color = Color.DKGRAY
            paint.typeface = Typeface.DEFAULT
            paint.textSize = 8f
            c.drawText("تاريخ التقرير: $timestamp", pageWidth - margin, 67f, paint)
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
            document.finishPage(page!!)
            page = null
            canvas = null
        }

        fun wrapText(value: String, maxWidth: Float): List<String> {
            if (value.isBlank()) return listOf("")
            val words = value.replace('\n', ' ').split(Regex("\\s+"))
            val output = mutableListOf<String>()
            var line = ""
            for (word in words) {
                val candidate = if (line.isBlank()) word else "$line $word"
                if (paint.measureText(candidate) <= maxWidth || line.isBlank()) {
                    line = candidate
                } else {
                    output += line
                    line = word
                }
            }
            if (line.isNotBlank()) output += line
            return output.ifEmpty { listOf("") }
        }

        startPage()
        rows.forEachIndexed { rowIndex, row ->
            val cells = headers.indices.map { index ->
                paint.textSize = bodyTextSize
                wrapText(row.getOrNull(index).orEmpty(), (columnWidth - 8f).coerceAtLeast(18f))
            }
            val maxLines = cells.maxOfOrNull { it.size } ?: 1
            val rowHeight = maxLines * (bodyTextSize + 2.5f) + rowPadding * 2f
            if (y + rowHeight > tableBottom) {
                finishPage()
                startPage()
            }
            val c = canvas!!
            if (rowIndex % 2 == 1) {
                paint.color = Color.rgb(248, 250, 252)
                c.drawRect(margin, y - 8f, pageWidth - margin, y + rowHeight - 4f, paint)
            }
            paint.color = Color.rgb(30, 41, 59)
            paint.typeface = Typeface.DEFAULT
            paint.textSize = bodyTextSize
            paint.textAlign = Paint.Align.RIGHT
            cells.forEachIndexed { columnIndex, lines ->
                val right = pageWidth - margin - columnIndex * columnWidth - 4f
                lines.forEachIndexed { lineIndex, line ->
                    c.drawText(line, right, y + rowPadding + bodyTextSize + lineIndex * (bodyTextSize + 2.5f), paint)
                }
            }
            paint.color = Color.rgb(226, 232, 240)
            c.drawLine(margin, y + rowHeight - 4f, pageWidth - margin, y + rowHeight - 4f, paint)
            y += rowHeight
        }
        if (totalsEnabled && rows.isNotEmpty()) {
            if (y + 26f > tableBottom) {
                finishPage()
                startPage()
            }
            paint.color = Color.rgb(226, 232, 240)
            canvas!!.drawRect(margin, y - 6f, pageWidth - margin, y + 21f, paint)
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
