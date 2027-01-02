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
        totalCountLabel: String = "إجمالي الأفراد",
        repeatColumnHeaders: Boolean = true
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
        val footerHeight = 28f
        val tableBottom = pageHeight - footerHeight
        val bodyTextSize = if (headers.size > 8) 7.2f else 8.5f
        val rowPadding = 4f
        paint.textSize = bodyTextSize
        val bodyFontMetrics = paint.fontMetrics
        val lineSpacing = maxOf(bodyTextSize * 1.5f, bodyFontMetrics.descent - bodyFontMetrics.ascent + 2f)
        val firstLineBaselineOffset = rowPadding - bodyFontMetrics.ascent
        val showOrganization = !headerSettings.customizationEnabled || headerSettings.showOrganizationName
        val showTitle = !headerSettings.customizationEnabled || headerSettings.showReportTitle
        val showDateTime = !headerSettings.customizationEnabled || headerSettings.showReportDateTime
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = 16f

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

        fun startPage(isFirstPage: Boolean) {
            pageNumber++
            val info = PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageNumber).create()
            page = document.startPage(info)
            canvas = page!!.canvas
            val c = canvas!!
            var headerLine = 0
            fun drawHeaderLine(
                visible: Boolean,
                value: String,
                color: Int,
                size: Float,
                alignment: String
            ) {
                if (!visible) return
                paint.color = color
                paint.typeface = if (headerLine == 0 || value == effectiveTitle) {
                    Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                } else Typeface.DEFAULT
                paint.textSize = size
                paint.textAlign = when (alignment) {
                    "CENTER" -> Paint.Align.CENTER
                    "LEFT" -> Paint.Align.LEFT
                    else -> Paint.Align.RIGHT
                }
                val x = when (paint.textAlign) {
                    Paint.Align.CENTER -> pageWidth / 2f
                    Paint.Align.LEFT -> margin
                    else -> pageWidth - margin
                }
                val baseline = 24f + headerLine * 18f
                c.drawText(value, x, baseline, paint)
                headerLine++
            }

            // The institution name is printed only on the first page.
            // The repeat option controls the report title above the table, not the table's column headers.
            drawHeaderLine(
                showOrganization && isFirstPage,
                effectiveOrganization.ifBlank { "مخزن البشرية" }.take(75),
                Color.rgb(15, 23, 42),
                15f,
                headerSettings.organizationAlignment
            )
            drawHeaderLine(
                showTitle && (isFirstPage || repeatColumnHeaders),
                effectiveTitle.take(85),
                Color.rgb(37, 99, 235),
                13f,
                headerSettings.reportTitleAlignment
            )
            drawHeaderLine(
                showDateTime && isFirstPage,
                "تاريخ التقرير: $timestamp",
                Color.DKGRAY,
                8f,
                headerSettings.reportDateTimeAlignment
            )

            // Hidden header lines consume no vertical space. The table column headers
            // remain visible at the top of every page regardless of the repeat-title option.
            y = if (headerLine == 0) 22f else 14f + headerLine * 18f + 7f
            if (headerLine > 0) {
                paint.color = Color.rgb(226, 232, 240)
                c.drawLine(margin, y - 4f, pageWidth - margin, y - 4f, paint)
            }
            drawTableHeader(c)
        }

        fun finishPage(totalPages: Int) {
            val c = canvas ?: return
            paint.color = Color.rgb(226, 232, 240)
            c.drawLine(margin, pageHeight - footerHeight, pageWidth - margin, pageHeight - footerHeight, paint)
            paint.color = Color.GRAY
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 8f
            paint.typeface = Typeface.DEFAULT
            c.drawText("ورقة $pageNumber من $totalPages", pageWidth / 2f, pageHeight - 11f, paint)
            paint.textAlign = Paint.Align.RIGHT
            paint.textSize = 7.5f
            paint.color = Color.GRAY
            c.drawText("المستخدم: $userName", pageWidth - margin, pageHeight - 11f, paint)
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

        val pages = rows.chunked(20).ifEmpty { listOf(emptyList()) }
        pages.forEachIndexed { pageIndex, pageRows ->
            startPage(isFirstPage = pageIndex == 0)
            val c = canvas ?: error("تعذر بدء صفحة التقرير")
            val reserveSummary = totalsEnabled && pageIndex == pages.lastIndex && rows.isNotEmpty()
            val availableBodyHeight = (tableBottom - y - 8f - if (reserveSummary) 26f else 0f)
                .coerceAtLeast(20f)
            val rowHeight = (availableBodyHeight / 20f).coerceAtLeast(12f)
            val maxLinesPerCell = ((rowHeight - rowPadding * 2f - 3f) / lineSpacing)
                .toInt().coerceAtLeast(1)

            pageRows.forEachIndexed { rowIndex, row ->
                val totalLabelIndex = if (row.any { it.startsWith("الإجمالي") }) {
                    row.indexOfFirst { it.startsWith("الإجمالي") }.takeIf { it >= 0 }
                } else null
                val mergedTotalSpan = if (totalLabelIndex != null) {
                    totalLabelSpan.coerceIn(1, headers.size - totalLabelIndex)
                } else 1
                val cells = headers.indices.map { index ->
                    paint.textSize = bodyTextSize
                    when {
                        totalLabelIndex != null && index > totalLabelIndex &&
                            index < totalLabelIndex + mergedTotalSpan -> emptyList()
                        else -> {
                            val width = if (index == totalLabelIndex) {
                                pageColumnWidths.drop(index).take(mergedTotalSpan).sum()
                            } else pageColumnWidths[index]
                            val cellValue = row.getOrNull(index).orEmpty()
                            if (headers.getOrNull(index)?.trim() == "رقم السلاح") listOf(cellValue)
                            else wrapText(cellValue, (width - 8f).coerceAtLeast(18f)).take(maxLinesPerCell)
                        }
                    }
                }
                val isTotalRow = totalLabelIndex != null
                if (isTotalRow) {
                    paint.color = Color.rgb(219, 234, 254)
                    c.drawRect(margin, y, pageWidth - margin, y + rowHeight, paint)
                } else if ((pageIndex * 20 + rowIndex) % 2 == 1) {
                    paint.color = Color.rgb(248, 250, 252)
                    c.drawRect(margin, y, pageWidth - margin, y + rowHeight, paint)
                }
                paint.color = Color.rgb(30, 41, 59)
                paint.typeface = if (isTotalRow) {
                    Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                } else Typeface.DEFAULT
                paint.textSize = bodyTextSize
                paint.textAlign = Paint.Align.RIGHT
                cells.forEachIndexed { columnIndex, lines ->
                    if (totalLabelIndex == null || columnIndex <= totalLabelIndex ||
                        columnIndex >= totalLabelIndex + mergedTotalSpan
                    ) {
                        val columnRight = columnRight(columnIndex)
                        val width = if (columnIndex == totalLabelIndex) {
                            pageColumnWidths.drop(columnIndex).take(mergedTotalSpan).sum()
                        } else pageColumnWidths[columnIndex]
                        val textRight = columnRight - 4f
                        val columnLeft = columnRight - width + 4f
                        c.save()
                        c.clipRect(columnLeft, y, columnRight - 1f, y + rowHeight)
                        val isWeaponNumberColumn = headers.getOrNull(columnIndex)?.trim() == "رقم السلاح"
                        if (isWeaponNumberColumn && lines.isNotEmpty()) {
                            val availableTextWidth = (width - 8f).coerceAtLeast(18f)
                            paint.textSize = bodyTextSize
                            while (paint.textSize > 5f && paint.measureText(lines.first()) > availableTextWidth) {
                                paint.textSize = (paint.textSize - 0.5f).coerceAtLeast(5f)
                            }
                        }
                        lines.forEachIndexed { lineIndex, line ->
                            c.drawText(line, textRight, y + firstLineBaselineOffset + lineIndex * lineSpacing, paint)
                        }
                        paint.textSize = bodyTextSize
                        c.restore()
                    }
                }
                paint.color = Color.rgb(226, 232, 240)
                c.drawLine(margin, y + rowHeight, pageWidth - margin, y + rowHeight, paint)
                y += rowHeight
            }

            if (reserveSummary) {
                paint.color = Color.rgb(226, 232, 240)
                c.drawRect(margin, y, pageWidth - margin, y + 26f, paint)
                paint.color = Color.rgb(15, 23, 42)
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                paint.textSize = bodyTextSize
                paint.textAlign = Paint.Align.RIGHT
                c.drawText("$totalCountLabel: $totalPeopleCount", pageWidth - margin - 4f, y + 11f, paint)
            }
            finishPage(pages.size)
        }
        val directory = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(directory, "personnel_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }
}
