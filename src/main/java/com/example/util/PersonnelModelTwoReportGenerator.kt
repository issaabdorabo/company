package com.example.util

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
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

internal fun buildPersonnelModelTwoTable(
    records: List<PersonnelRecord>,
    mainUnits: List<String>,
    statuses: List<String>
): PersonnelModelTwoTable {
    val outsideStatuses = statuses.filterNot {
        it.equals("موجود", true) || it.equals("منزل", true)
    }.distinct()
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
    return PersonnelModelTwoTable(
        headers, subHeaders, groups, rows, totals, officerTotal, individualTotal
    )
}

object PersonnelModelTwoReportGenerator {
    private val monthNames = listOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
    )

    fun generatePdf(
        context: Context,
        organizationName: String,
        reportTitle: String,
        userName: String,
        records: List<PersonnelRecord>,
        mainUnits: List<String>,
        statuses: List<String>,
        headerSettings: ReportHeaderSettings = ReportHeaderSettings()
    ): File {
        val table = buildPersonnelModelTwoTable(records, mainUnits, statuses)
        val now = Calendar.getInstance()
        val monthYear = (monthNames.getOrNull(now.get(Calendar.MONTH)) ?: "") + " " + now.get(Calendar.YEAR)
        val baseTitle = if (headerSettings.customizationEnabled) headerSettings.reportTitle.ifBlank { reportTitle } else reportTitle
        val title = baseTitle.trimEnd() + " — " + monthYear
        val effectiveOrganization = if (headerSettings.customizationEnabled) headerSettings.organizationName.ifBlank { organizationName } else organizationName
        val timestamp = headerSettings.reportDateTime.takeIf { headerSettings.customizationEnabled && it.isNotBlank() }
            ?: SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())
        val widths = buildList {
            add(34f); add(132f)
            repeat((table.headers.size - 2).coerceAtLeast(0)) { add(48f) }
        }
        val margin = 20f
        val pageWidth = maxOf(1190f, widths.sum() + margin * 2).toInt()
        val pageHeight = 842
        val top = 112f
        val groupHeight = 36f
        val subHeight = 68f
        val rowHeight = 24f
        val signatureHeight = 92f
        val rowsPerPage = ((pageHeight - top - groupHeight - subHeight - signatureHeight - rowHeight - 34f) / rowHeight)
            .toInt().coerceAtLeast(1)
        val pages = table.rows.chunked(rowsPerPage).ifEmpty { listOf(emptyList()) }
        val document = PdfDocument()
        val headerColors = listOf(
            android.graphics.Color.rgb(219, 230, 245),
            android.graphics.Color.rgb(255, 242, 199),
            android.graphics.Color.rgb(219, 230, 245),
            android.graphics.Color.rgb(250, 226, 215)
        )
        val border = android.graphics.Color.rgb(38, 48, 60)
        val white = android.graphics.Color.WHITE
        fun left(index: Int) = pageWidth - margin - widths.take(index + 1).sum()
        fun right(index: Int) = pageWidth - margin - widths.take(index).sum()
        fun paint(color: Int, size: Float, bold: Boolean = false, align: Paint.Align = Paint.Align.CENTER) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                textSize = size
                textAlign = align
                if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
        fun drawCell(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, fill: Int, p: Paint) {
            p.style = Paint.Style.FILL
            p.color = fill
            canvas.drawRect(l, t, r, b, p)
            p.style = Paint.Style.STROKE
            p.color = border
            p.strokeWidth = 0.7f
            canvas.drawRect(l, t, r, b, p)
            p.style = Paint.Style.FILL
        }
        fun drawText(canvas: Canvas, value: String, l: Float, r: Float, y: Float, p: Paint) {
            canvas.drawText(value.take(32), (l + r) / 2f, y, p)
        }

        pages.forEachIndexed { pageIndex, pageRows ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            val page = document.startPage(info)
            val canvas = page.canvas
            val titlePaint = paint(android.graphics.Color.BLACK, 19f, true)
            val orgPaint = paint(android.graphics.Color.DKGRAY, 12f, true)
            val headerPaint = paint(android.graphics.Color.BLACK, 10f, true)
            val bodyPaint = paint(android.graphics.Color.BLACK, 9f)
            val boldPaint = paint(android.graphics.Color.BLACK, 9f, true)
            drawText(canvas, effectiveOrganization, margin, pageWidth - margin, 25f, orgPaint)
            drawText(canvas, title, margin, pageWidth - margin, 51f, titlePaint)
            drawText(canvas, timestamp, margin, pageWidth - margin, 72f, orgPaint)
            drawText(canvas, "مخزن البشرية — إجمالي الأفراد: ${records.size}", margin, pageWidth - margin, 91f, orgPaint)

            val groupTop = top
            val subTop = groupTop + groupHeight
            val bodyTop = subTop + subHeight
            // Identity columns span both header rows.
            for (column in 0..1) {
                drawCell(canvas, left(column), groupTop, right(column), bodyTop, headerColors[0], headerPaint)
                drawText(canvas, table.headers[column], left(column), right(column),
                    groupTop + (groupHeight + subHeight) / 2f + 4f, headerPaint)
            }
            table.groups.forEachIndexed { groupIndex, group ->
                val fill = headerColors[groupIndex % headerColors.size]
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
                val y = bodyTop + rowIndex * rowHeight
                row.forEachIndexed { column, value ->
                    drawCell(canvas, left(column), y, right(column), y + rowHeight, white, bodyPaint)
                    drawText(canvas, value, left(column) + 1f, right(column) - 1f, y + 16f,
                        if (column == 1) boldPaint else bodyPaint)
                }
            }
            if (pageIndex == pages.lastIndex) {
                val y = bodyTop + pageRows.size * rowHeight
                drawCell(canvas, left(1), y, right(0), y + rowHeight, headerColors[0], boldPaint)
                drawText(canvas, "الإجمالي", left(1), right(0), y + 16f, boldPaint)
                for (column in 2 until table.totals.size) {
                    drawCell(canvas, left(column), y, right(column), y + rowHeight, headerColors[0], boldPaint)
                    drawText(canvas, table.totals[column], left(column), right(column), y + 16f, boldPaint)
                }
            }
            val summaryY = pageHeight - signatureHeight + 4f
            drawText(canvas,
                "إجمالي تصنيف الفرد: ${table.individualStrength}     إجمالي تصنيف الضابط: ${table.officerStrength}     الإجمالي الكلي: ${table.individualStrength + table.officerStrength}",
                margin, pageWidth - margin, summaryY, boldPaint
            )
            val signatureTop = summaryY + 22f
            val sigWidth = (pageWidth - margin * 2) / 5f
            repeat(5) { index ->
                val l = pageWidth - margin - (index + 1) * sigWidth
                val r = pageWidth - margin - index * sigWidth
                drawText(canvas, "الرتبة/  الاسم/  الصفة", l, r, signatureTop + 16f, orgPaint)
            }
            drawText(canvas, "صفحة ${pageIndex + 1} من ${pages.size}", margin, pageWidth - margin, pageHeight - 12f, bodyPaint)
            document.finishPage(page)
        }
        val file = File(context.cacheDir, "personnel_model_two_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }
}
