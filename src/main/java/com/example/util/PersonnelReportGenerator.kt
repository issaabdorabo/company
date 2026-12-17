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
        val effectiveTitle = if (headerSettings.customizationEnabled) {
            headerSettings.reportTitle.trim().ifBlank { title }
        } else title
        val totalRows = rows.mapIndexedNotNull { index, row ->
            index.takeIf { row.any { it.startsWith("الإجمالي") } }
        }.toSet()
        return ExcelWorkbookWriter.create(
            context = context,
            title = effectiveTitle,
            headers = headers,
            rows = rows,
            totalRowIndices = totalRows,
            mergeTotalLabelAcrossFirstTwoColumns = true
        )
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
        val effectiveTitle = if (headerSettings.customizationEnabled) {
            headerSettings.reportTitle.trim().ifBlank { title }
        } else title
        val totalRows = rows.mapIndexedNotNull { index, row ->
            index.takeIf { row.any { it.startsWith("الإجمالي") } }
        }.toSet()
        return ExcelWorkbookWriter.create(
            context = context,
            title = effectiveTitle,
            headers = headers,
            rows = rows,
            totalRowIndices = totalRows,
            mergeTotalLabelAcrossFirstTwoColumns = true
        )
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
        headerSettings: ReportHeaderSettings = ReportHeaderSettings(),
        totalCountLabel: String = "إجمالي الأفراد"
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
            canvas!!.drawText("$totalCountLabel: $totalPeopleCount", pageWidth - margin - 4f, y + 11f, paint)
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
