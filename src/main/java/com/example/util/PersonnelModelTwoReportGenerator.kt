package com.example.util

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import com.example.data.model.PersonnelRecord

internal data class PersonnelModelTwoTable(
    val headers: List<String>,
    val subHeaders: List<String>,
    val groups: List<Triple<String, Int, Int>>,
    val rows: List<List<String>>,
    val totals: List<String>,
    val officerStrength: Int,
    val individualStrength: Int
)

internal fun normalizePersonnelModelTwoStatusName(value: String): String {
    val compact = value.trim().lowercase(java.util.Locale.ROOT)
        .filterNot { it.isWhitespace() || it in '\u064B'..'\u065F' || it == '\u0670' }
        .replace("أ", "ا")
        .replace("إ", "ا")
        .replace("آ", "ا")
        .replace("ة", "ه")
    return compact.removePrefix("ال")
}

internal fun buildPersonnelModelTwoTable(
    records: List<PersonnelRecord>,
    mainUnits: List<String>,
    statuses: List<String>
): PersonnelModelTwoTable {
    val outsideStatuses = statuses.filterNot {
        it.equals("موجود", true) || it.equals("منزل", true)
    }.distinctBy(::normalizePersonnelModelTwoStatusName)
    val headers = buildList {
        add("م")
        add("الوحدة الرئيسية")
        add("القوة"); add("القوة")
        add("الموجود"); add("الموجود")
        outsideStatuses.forEach { add(it); add(it) }
        add("إجمالي الخارج"); add("إجمالي الخارج")
    }
    val subHeaders = buildList {
        add(""); add("")
        add("ضابط"); add("فرد")
        add("ضابط"); add("فرد")
        outsideStatuses.forEach { add("ضابط"); add("فرد") }
        add("ضابط"); add("فرد")
    }
    val groups = buildList {
        add(Triple("القوة", 2, 3))
        add(Triple("الموجود", 4, 5))
        outsideStatuses.forEachIndexed { index, status ->
            val start = 6 + index * 2
            add(Triple(status, start, start + 1))
        }
        val last = headers.lastIndex - 1
        add(Triple("إجمالي الخارج", last, last + 1))
    }
    fun isOfficer(person: PersonnelRecord) = person.classification.trim().equals("ضابط", true)
    fun count(unit: String, officer: Boolean, status: String? = null): Int =
        records.count { person ->
            person.mainUnit == unit &&
                isOfficer(person) == officer &&
                (status == null || person.personStatus.equals(status, true))
        }

    val rows = mainUnits.distinct().mapIndexed { index, unit ->
        val unitRecords = records.filter { it.mainUnit == unit }
        val officerStrength = unitRecords.count(::isOfficer)
        val individualStrength = unitRecords.size - officerStrength
        val presentOfficer = count(unit, true, "موجود")
        val presentIndividual = count(unit, false, "موجود")
        val outsideOfficer = outsideStatuses.sumOf { count(unit, true, it) }
        val outsideIndividual = outsideStatuses.sumOf { count(unit, false, it) }
        buildList {
            add((index + 1).toString())
            add(unit)
            add(officerStrength.takeIf { it > 0 }?.toString().orEmpty())
            add(individualStrength.takeIf { it > 0 }?.toString().orEmpty())
            add(presentOfficer.takeIf { it > 0 }?.toString().orEmpty())
            add(presentIndividual.takeIf { it > 0 }?.toString().orEmpty())
            outsideStatuses.forEach { status ->
                val officers = count(unit, true, status)
                val individuals = count(unit, false, status)
                add(officers.takeIf { it > 0 }?.toString().orEmpty())
                add(individuals.takeIf { it > 0 }?.toString().orEmpty())
            }
            add(outsideOfficer.takeIf { it > 0 }?.toString().orEmpty())
            add(outsideIndividual.takeIf { it > 0 }?.toString().orEmpty())
        }
    }
    val totals = headers.indices.map { column ->
        if (column == 0) "الإجمالي"
        else if (column == 1) ""
        else rows.sumOf { it.getOrNull(column)?.toIntOrNull() ?: 0 }.toString()
    }
    val officerTotal = records.count(::isOfficer)
    val individualTotal = records.size - officerTotal
    return PersonnelModelTwoTable(headers, subHeaders, groups, rows, totals, officerTotal, individualTotal)
}

object PersonnelModelTwoReportGenerator {
    private val monthNames = listOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
    )
    // Keep these as literal ARGB values so pure JVM tests can initialize this
    // report generator without invoking Android's unmocked Color.rgb() methods.
    private val reportColors = listOf(
        0xFFD9E6F5.toInt(),
        0xFFFFF2C7.toInt(),
        0xFFFAE2D7.toInt()
    )
    private val reportColorHex = listOf("FFD9E6F5", "FFFFF2C7", "FFFAE2D7")

    internal fun reportTitle(monthIndex: Int, year: Int): String {
        val month = monthNames.getOrElse(monthIndex.coerceIn(0, 11)) { monthNames.first() }
        return "الجاهزية العددية البشرية لشهر $month $year"
    }

    fun generatePdf(
        context: Context,
        records: List<PersonnelRecord>,
        mainUnits: List<String>,
        statuses: List<String>,
        monthIndex: Int,
        year: Int,
        showSignatures: Boolean,
        signatureRanks: List<String> = emptyList(),
        signatureNames: List<String> = emptyList(),
        signatureRoles: List<String> = emptyList(),
        signatureFontSize: Float = 12f,
        signatureLineSpacing: Float = 5f,
        signatureTopSpacing: Float = 20f,
        signatureBold: Boolean = true,
        signaturePlacement: String = "LAST",
        titleFontSize: Float = 19f,
        headerFontSize: Float = 10f,
        bodyFontSize: Float = 9f,
        totalFontSize: Float = 9f,
        rowHeight: Float = 24f,
        fontFamily: String = "sans-serif",
        titleBold: Boolean = true,
        headerBold: Boolean = true,
        itemNameBold: Boolean = true,
        dataBold: Boolean = false,
        totalBold: Boolean = true,
        titleColor: Int = android.graphics.Color.BLACK,
        headerColor: Int = android.graphics.Color.BLACK,
        bodyColor: Int = android.graphics.Color.BLACK,
        totalColor: Int = android.graphics.Color.BLACK,
        signatureTextColor: Int = android.graphics.Color.BLACK,
        repeatTitlePlacement: String = "ALL"
    ): File {
        val table = buildPersonnelModelTwoTable(records, mainUnits, statuses)
        val widths = buildList {
            add(34f); add(132f)
            repeat((table.headers.size - 2).coerceAtLeast(0)) { add(48f) }
        }
        val margin = 20f
        val pageWidth = maxOf(1190f, widths.sum() + margin * 2).toInt()
        val pageHeight = 842
        val titleTop = 18f
        val groupHeight = 36f
        val subHeight = 68f
        val effectiveRowHeight = rowHeight.coerceIn(18f, 44f)
        val activeSignatures = if (showSignatures) (0 until 4).mapNotNull { index ->
            val rank = signatureRanks.getOrNull(index).orEmpty().trim()
            val name = signatureNames.getOrNull(index).orEmpty().trim()
            val role = signatureRoles.getOrNull(index).orEmpty().trim()
            if (rank.isBlank() && name.isBlank() && role.isBlank()) null else Triple(rank, name, role)
        } else emptyList()
        val effectiveSignatureFontSize = signatureFontSize.coerceIn(10f, 20f)
        val effectiveSignatureLineSpacing = signatureLineSpacing.coerceIn(0f, 16f)
        val effectiveSignatureTopSpacing = signatureTopSpacing.coerceIn(8f, 40f)
        val signatureHeight = if (activeSignatures.isNotEmpty()) {
            maxOf(
                92f,
                effectiveSignatureTopSpacing + effectiveSignatureFontSize * 3f +
                    effectiveSignatureLineSpacing * 2f + 24f
            )
        } else 0f
        val tableTop = 56f
        val signatureRowsPerPage = (
            (pageHeight - tableTop - groupHeight - subHeight - signatureHeight -
                (effectiveRowHeight * 2f) - 24f) / effectiveRowHeight
            ).toInt().coerceAtLeast(1)
        val fullRowsPerPage = (
            (pageHeight - tableTop - groupHeight - subHeight -
                (effectiveRowHeight * 2f) - 24f) / effectiveRowHeight
            ).toInt().coerceAtLeast(1)
        val pages = mutableListOf<List<List<String>>>()
        var rowOffset = 0
        var pageCursor = 0
        while (rowOffset < table.rows.size) {
            val remaining = table.rows.size - rowOffset
            val reserveSignatureSpace = activeSignatures.isNotEmpty() && when (signaturePlacement.uppercase()) {
                "FIRST" -> pageCursor == 0
                "ALL" -> true
                "LAST" -> remaining <= signatureRowsPerPage
                else -> false
            }
            val capacity = if (reserveSignatureSpace) signatureRowsPerPage else fullRowsPerPage
            val take = if (
                signaturePlacement.equals("LAST", ignoreCase = true) &&
                activeSignatures.isNotEmpty() &&
                !reserveSignatureSpace &&
                remaining <= fullRowsPerPage
            ) {
                (remaining - signatureRowsPerPage).coerceAtLeast(1)
            } else {
                minOf(capacity, remaining)
            }
            pages.add(table.rows.subList(rowOffset, rowOffset + take))
            rowOffset += take
            pageCursor++
        }
        if (pages.isEmpty()) pages.add(emptyList())
        val document = PdfDocument()
        val border = android.graphics.Color.rgb(38, 48, 60)
        val white = android.graphics.Color.WHITE

        fun left(index: Int) = pageWidth - margin - widths.take(index + 1).sum()
        fun right(index: Int) = pageWidth - margin - widths.take(index).sum()
        val outsideTotalGroup = table.groups.lastOrNull { it.first == "إجمالي الخارج" }
        fun columnColor(column: Int): Int = when {
            column == 0 || column == 1 -> reportColors[0]
            outsideTotalGroup != null && column in outsideTotalGroup.second..outsideTotalGroup.third -> reportColors[1]
            else -> white
        }
        fun paint(color: Int, size: Float, bold: Boolean = false) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                textSize = size
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(fontFamily.ifBlank { "sans-serif" },
                    if (bold) Typeface.BOLD else Typeface.NORMAL)
            }
        fun drawCell(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, fill: Int, p: Paint) {
            val cellPaint = Paint(p).apply { style = Paint.Style.FILL; color = fill }
            canvas.drawRect(l, t, r, b, cellPaint)
            cellPaint.style = Paint.Style.STROKE
            cellPaint.color = border
            cellPaint.strokeWidth = 0.7f
            canvas.drawRect(l, t, r, b, cellPaint)
        }
        fun drawText(
            canvas: Canvas,
            value: String,
            l: Float,
            r: Float,
            y: Float,
            p: Paint,
            maxCharacters: Int = 32
        ) {
            canvas.drawText(value.take(maxCharacters), (l + r) / 2f, y, p)
        }

        pages.forEachIndexed { pageIndex, pageRows ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            val page = document.startPage(info)
            val canvas = page.canvas
            val titlePaint = paint(titleColor, titleFontSize.coerceIn(10f, 30f), titleBold)
            val headerPaint = paint(headerColor, headerFontSize.coerceIn(7f, 18f), headerBold)
            val bodyPaint = paint(bodyColor, bodyFontSize.coerceIn(6f, 16f), dataBold)
            val itemNamePaint = paint(bodyColor, bodyFontSize.coerceIn(6f, 16f), itemNameBold)
            val boldPaint = paint(totalColor, totalFontSize.coerceIn(6f, 18f), totalBold)
            if (repeatTitlePlacement.equals("ALL", ignoreCase = true) || pageIndex == 0) {
                drawText(canvas, reportTitle(monthIndex, year), margin, pageWidth - margin, titleTop + 18f, titlePaint, maxCharacters = 120)
            }

            val groupTop = tableTop
            val subTop = groupTop + groupHeight
            val bodyTop = subTop + subHeight
            for (column in 0..1) {
                drawCell(canvas, left(column), groupTop, right(column), bodyTop, reportColors[0], headerPaint)
                drawText(canvas, table.headers[column], left(column), right(column),
                    groupTop + (groupHeight + subHeight) / 2f + 4f, headerPaint)
            }
            table.groups.forEach { group ->
                val fill = when (group.first) {
                    "القوة", "إجمالي الخارج" -> reportColors[1]
                    "الموجود" -> android.graphics.Color.rgb(220, 245, 224)
                    else -> reportColors[0]
                }
                val l = left(group.third)
                val r = right(group.second)
                drawCell(canvas, l, groupTop, r, subTop, fill, headerPaint)
                drawText(canvas, group.first, l, r, groupTop + 23f, headerPaint)
                for (column in group.second..group.third) {
                    drawCell(canvas, left(column), subTop, right(column), bodyTop, fill, headerPaint)
                    val cx = (left(column) + right(column)) / 2f
                    val cy = subTop + subHeight / 2f
                    canvas.save()
                    canvas.rotate(90f, cx, cy)
                    drawText(canvas, table.subHeaders[column], cx - 25f, cx + 25f, cy + 3f, headerPaint)
                    canvas.restore()
                }
            }
            pageRows.forEachIndexed { rowIndex, row ->
                val y = bodyTop + rowIndex * effectiveRowHeight
                row.forEachIndexed { column, value ->
                    drawCell(canvas, left(column), y, right(column), y + effectiveRowHeight, columnColor(column), bodyPaint)
                    drawText(canvas, value, left(column) + 1f, right(column) - 1f, y + effectiveRowHeight / 2f + bodyPaint.textSize * 0.38f,
                        if (column == 1) itemNamePaint else bodyPaint)
                }
            }
            if (pageIndex == pages.lastIndex) {
                val columnTotalsTop = bodyTop + pageRows.size * effectiveRowHeight
                val groupedTotalsTop = columnTotalsTop + effectiveRowHeight
                drawCell(canvas, left(1), columnTotalsTop, right(0), groupedTotalsTop + effectiveRowHeight, reportColors[0], boldPaint)
                drawText(canvas, "الإجمالي", left(1), right(0), columnTotalsTop + effectiveRowHeight / 2f + boldPaint.textSize * 0.38f, boldPaint)
                for (column in 2 until table.headers.size) {
                    drawCell(
                        canvas, left(column), columnTotalsTop, right(column), columnTotalsTop + effectiveRowHeight,
                        reportColors[0], boldPaint
                    )
                    drawText(canvas, table.totals[column], left(column), right(column), columnTotalsTop + effectiveRowHeight / 2f + boldPaint.textSize * 0.38f, boldPaint)
                }
                table.groups.forEach { group ->
                    val l = left(group.third)
                    val r = right(group.second)
                    val combined = (table.totals[group.second].toIntOrNull() ?: 0) +
                        (table.totals[group.third].toIntOrNull() ?: 0)
                    drawCell(canvas, l, groupedTotalsTop, r, groupedTotalsTop + effectiveRowHeight, reportColors[0], boldPaint)
                    drawText(canvas, combined.toString(), l, r, groupedTotalsTop + effectiveRowHeight / 2f + boldPaint.textSize * 0.38f, boldPaint)
                }
            }
            val shouldDrawSignatures = showSignatures && when (signaturePlacement.uppercase()) {
                "FIRST" -> pageIndex == 0
                "ALL" -> true
                else -> pageIndex == pages.lastIndex
            }
            if (shouldDrawSignatures) {
                val pageRowsBottom = bodyTop + pageRows.size * effectiveRowHeight
                val totalsHeight = if (pageIndex == pages.lastIndex) effectiveRowHeight * 2f else 0f
                val signatureTop = pageRowsBottom + totalsHeight + effectiveSignatureTopSpacing
                val signatureWidth = (pageWidth - margin * 2) / 4f
                val signaturePaint = paint(signatureTextColor, effectiveSignatureFontSize, signatureBold)
                val activeSignatureWidth = (pageWidth - margin * 2) / activeSignatures.size.coerceAtLeast(1)
                activeSignatures.forEachIndexed { index, (rank, name, role) ->
                    val centerX = margin + activeSignatureWidth * (index + 0.5f)
                    listOf(rank, name, role).filter { it.isNotBlank() }.forEachIndexed { lineIndex, label ->
                        drawText(
                            canvas,
                            label,
                            centerX - activeSignatureWidth / 2f,
                            centerX + activeSignatureWidth / 2f,
                            signatureTop + 16f + lineIndex * (effectiveSignatureFontSize + effectiveSignatureLineSpacing),
                            signaturePaint,
                            maxCharacters = 28
                        )
                    }
                }
            }
            document.finishPage(page)
        }
        val file = File(context.cacheDir, "personnel_detailed_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }

    fun generateXlsx(
        context: Context,
        records: List<PersonnelRecord>,
        mainUnits: List<String>,
        statuses: List<String>,
        monthIndex: Int,
        year: Int,
        showSignatures: Boolean,
        signatureRanks: List<String> = emptyList(),
        signatureNames: List<String> = emptyList(),
        signatureRoles: List<String> = emptyList()
    ): File {
        val table = buildPersonnelModelTwoTable(records, mainUnits, statuses)
        val groupedHeader = MutableList(table.headers.size) { "" }
        groupedHeader[0] = "م"
        groupedHeader[1] = "الوحدة الرئيسية"
        table.groups.forEach { (name, start, _) -> groupedHeader[start] = name }
        val rows = table.rows.toMutableList()
        val columnTotalsRow = table.headers.indices.map { column ->
            when (column) {
                0 -> "الإجمالي"
                1 -> ""
                else -> table.totals[column]
            }
        }
        val columnTotalsRowIndex = rows.size
        rows += columnTotalsRow

        val groupedTotalsRow = MutableList(table.headers.size) { "" }
        groupedTotalsRow[0] = ""
        table.groups.forEach { (_, start, end) ->
            groupedTotalsRow[start] = ((table.totals[start].toIntOrNull() ?: 0) +
                (table.totals[end].toIntOrNull() ?: 0)).toString()
        }
        val groupedTotalsRowIndex = rows.size
        rows += groupedTotalsRow

        val rowMerges = linkedMapOf<Int, List<String>>()
        fun columnName(column: Int): String {
            var n = column
            val out = StringBuilder()
            while (n > 0) {
                val rem = (n - 1) % 26
                out.append(('A'.code + rem).toChar())
                n = (n - 1) / 26
            }
            return out.reverse().toString()
        }
        val groupedTotalsExcelRow = groupedTotalsRowIndex + 4
        rowMerges[columnTotalsRowIndex] = listOf(
            "A${columnTotalsRowIndex + 4}:B$groupedTotalsExcelRow"
        ) + table.groups.map { (_, start, end) ->
            "${columnName(start + 1)}$groupedTotalsExcelRow:${columnName(end + 1)}$groupedTotalsExcelRow"
        }
        if (showSignatures) {
            rows += List(table.headers.size) { "" }
            val signatureRowIndex = rows.size
            val signatureRow = MutableList(table.headers.size) { "" }
            val signatureMerges = mutableListOf<String>()
            val signatureExcelRow = signatureRowIndex + 4
            for (signature in 0 until 4) {
                val start = signature * table.headers.size / 4
                val end = ((signature + 1) * table.headers.size / 4 - 1).coerceAtLeast(start)
                val rank = signatureRanks.getOrNull(signature).orEmpty()
                val name = signatureNames.getOrNull(signature).orEmpty()
                val role = signatureRoles.getOrNull(signature).orEmpty()
                if (rank.isNotBlank() || name.isNotBlank() || role.isNotBlank()) {
                    signatureRow[start] = listOf(rank, name, role).filter { it.isNotBlank() }.joinToString("\n")
                    signatureMerges += "${columnName(start + 1)}$signatureExcelRow:${columnName(end + 1)}$signatureExcelRow"
                }
            }
            rows += signatureRow
            rowMerges[signatureRowIndex] = signatureMerges
        }

        val columnFills = mutableMapOf<Int, String>()
        val headerFills = mutableMapOf<Int, String>()
        val mainUnitFill = reportColorHex[0]
        val outsideTotalFill = reportColorHex[1]
        val presentFill = "FFDCF5E0"
        for (column in table.headers.indices) {
            headerFills[column] = mainUnitFill
        }
        columnFills[0] = mainUnitFill
        columnFills[1] = mainUnitFill
        table.groups.firstOrNull { it.first == "القوة" }?.let { group ->
            for (column in group.second..group.third) headerFills[column] = outsideTotalFill
        }
        table.groups.firstOrNull { it.first == "الموجود" }?.let { group ->
            for (column in group.second..group.third) headerFills[column] = presentFill
        }
        table.groups.lastOrNull { it.first == "إجمالي الخارج" }?.let { outside ->
            for (column in outside.second..outside.third) {
                columnFills[column] = outsideTotalFill
                headerFills[column] = outsideTotalFill
            }
        }
        val headerMerges = mutableListOf("A2:A3", "B2:B3")
        table.groups.forEach { (_, start, end) ->
            headerMerges += "${columnName(start + 1)}2:${columnName(end + 1)}2"
        }
        return ExcelWorkbookWriter.create(
            context = context,
            title = reportTitle(monthIndex, year),
            headers = table.headers,
            rows = rows,
            totalRowIndices = setOf(columnTotalsRowIndex, groupedTotalsRowIndex),
            mergeTotalLabelAcrossFirstTwoColumns = false,
            headerRows = listOf(groupedHeader, table.subHeaders),
            headerMergeRanges = headerMerges,
            rowMergeRangesByRow = rowMerges,
            verticalHeaderColumns = (2 until table.headers.size).toSet(),
            columnFillArgb = columnFills,
            headerFillArgb = headerFills,
            totalFillArgb = mainUnitFill,
            columnWidths = table.headers.indices.map { if (it == 0) 7 else if (it == 1) 24 else 10 },
            pageOrientation = "landscape",
            colorTotalCellsByColumn = false,
            keepUncoloredTotalCellsWhite = false,
            showPageNumbers = false
        )
    }
}
