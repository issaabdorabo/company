package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.data.model.WarehouseItemStock
import com.example.util.ReportHeaderSettings
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ReportGenerator {

    enum class PageOrientation { PORTRAIT, LANDSCAPE }

    enum class ReportColumn(val id: String, val titleAr: String) {
        SERIAL("serial", "م"),
        VOUCHER_NUMBER("voucher_num", "رقم الحركة"),
        ITEM_NAME("name", "اسم الصنف"),
        SERIAL_NUMBER("serial_number", "رقم الصنف"),
        SUB_UNIT("sub_unit", "الوحدة الفرعية"),
        ITEM_STATUS("item_status", "الحالة"),
        STATUS_DATE("status_date", "تاريخ الحالة"),
        NOTES("notes", "ملاحظة"),
        FUEL_TYPE("fuel_type", "نوع الوقود"),
        FUEL_TANK_CAPACITY("fuel_tank_capacity", "سعة خزان الوقود"),
        ITEM_UNIT("unit", "الوحدة"),
        WAREHOUSE("warehouse", "المخزن"),
        BENEFICIARY("beneficiary", "الجهة المستفيدة"),
        RECEIVER("receiver", "مستلم العهدة"),
        DISBURSER("disburser", "القائم بالصرف"),
        VOUCHER_DATE("date", "تاريخ الحركة"),
        CURRENT_STOCK("stock", "الكمية"),
        TOTAL_QUANTITY("total_quantity", "إجمالي الكمية"),
        MIN_STOCK("min_stock", "حد الطلب"),
        PURCHASE_PRICE("price", "السعر"),
        TOTAL_VALUE("total_value", "الإجمالي"),
        EXCLUSION_DATE("exclusion_date", "تاريخ الاستبعاد"),
        EXCLUSION_REASON("exclusion_reason", "سبب الاستبعاد")
    }

    data class ReportRowData(
        val voucherNumber: String = "",
        val warehouseName: String = "",
        val itemName: String = "",
        val itemUnit: String = "حبة",
        val beneficiaryName: String = "",
        val supplierName: String = "",
        val receiverName: String = "",
        val disburserName: String = "",
        val voucherDate: String = "",
        val exclusionDate: String = "",
        val exclusionReason: String = "",
        val serialNumber: String = "",
        val itemStatus: String = "",
        val statusDate: String = "",
        val notes: String = "",
        val fuelType: String = "",
        val fuelTankCapacity: Double = 0.0,
        val subUnit: String = "",
        val quantity: Double = 0.0,
        val totalQuantity: Double = 0.0,
        val minStockLevel: Double = 0.0,
        val unitPrice: Double = 0.0,
        val totalValue: Double = 0.0,
        val entityQuantities: Map<String, Double> = emptyMap(),
        val warehouseQuantities: Map<String, Double> = emptyMap(),
        val receiverQuantities: Map<String, Double> = emptyMap(),
        val disburserQuantities: Map<String, Double> = emptyMap(),
        val subUnitQuantities: Map<String, Double> = emptyMap(),
        val isTotalRow: Boolean = false,
        val totalLabelColumnId: String? = null,
        val totalLabelEntityName: String? = null,
        val totalColumnIds: Set<String> = setOf("stock", "total_quantity", "min_stock", "price", "total_value", "warehouse", "beneficiary", "receiver", "disburser", "sub_unit"),
        val totalLabelSpan: Int = 1,
        val totalAggregationModes: Map<String, String> = emptyMap(),
        val totalAggregateValues: Map<String, Map<String, Double>> = emptyMap(),
        // Stable source identity used by historical report comparisons; unlike a serial number,
        // this value does not change when the user edits the visible fields of a physical unit.
        val comparisonKey: String = ""
    )

    fun appendTotalsRow(
        rows: List<ReportRowData>,
        labelColumn: ReportColumn?,
        labelEntityName: String? = null,
        includedTotalColumns: Set<ReportColumn> = setOf(
            ReportColumn.CURRENT_STOCK, ReportColumn.TOTAL_QUANTITY, ReportColumn.MIN_STOCK,
            ReportColumn.PURCHASE_PRICE, ReportColumn.TOTAL_VALUE, ReportColumn.WAREHOUSE,
            ReportColumn.BENEFICIARY, ReportColumn.RECEIVER, ReportColumn.DISBURSER, ReportColumn.SUB_UNIT
        ),
        totalLabelSpan: Int = 1,
        aggregationModes: Map<String, String> = emptyMap()
    ): List<ReportRowData> {
        val sourceRows = rows.filterNot { it.isTotalRow }
        if (sourceRows.isEmpty()) return sourceRows

        val modes = if (aggregationModes.isEmpty()) {
            includedTotalColumns.associate { it.id to "SUM" }
        } else aggregationModes

        fun scalarValues(column: ReportColumn): List<Double> = sourceRows.map { row ->
            when (column) {
                ReportColumn.CURRENT_STOCK -> row.quantity
                ReportColumn.TOTAL_QUANTITY -> row.totalQuantity
                ReportColumn.MIN_STOCK -> row.minStockLevel
                ReportColumn.PURCHASE_PRICE -> row.unitPrice
                ReportColumn.TOTAL_VALUE -> row.totalValue
                else -> 0.0
            }
        }

        fun textValue(row: ReportRowData, column: ReportColumn): String = when (column) {
            ReportColumn.SERIAL -> "1"
            ReportColumn.VOUCHER_NUMBER -> row.voucherNumber
            ReportColumn.ITEM_NAME -> row.itemName
            ReportColumn.SERIAL_NUMBER -> row.serialNumber
            ReportColumn.SUB_UNIT -> row.subUnit
            ReportColumn.ITEM_STATUS -> row.itemStatus
            ReportColumn.STATUS_DATE -> row.statusDate
            ReportColumn.NOTES -> row.notes
            ReportColumn.FUEL_TYPE -> row.fuelType
            ReportColumn.FUEL_TANK_CAPACITY -> if (row.fuelTankCapacity > 0.0) "%.1f".format(row.fuelTankCapacity) else ""
            ReportColumn.ITEM_UNIT -> row.itemUnit
            ReportColumn.WAREHOUSE -> row.warehouseName
            ReportColumn.BENEFICIARY -> row.beneficiaryName
            ReportColumn.RECEIVER -> row.receiverName
            ReportColumn.DISBURSER -> row.disburserName
            ReportColumn.VOUCHER_DATE -> row.voucherDate
            ReportColumn.EXCLUSION_DATE -> row.exclusionDate
            ReportColumn.EXCLUSION_REASON -> row.exclusionReason
            else -> ""
        }

        fun dimensionValues(row: ReportRowData, column: ReportColumn): Map<String, Double> = when (column) {
            ReportColumn.WAREHOUSE -> row.warehouseQuantities
            ReportColumn.BENEFICIARY -> if (row.entityQuantities.isNotEmpty()) row.entityQuantities
                else if (row.beneficiaryName.isNotBlank()) mapOf(row.beneficiaryName to row.quantity) else emptyMap()
            ReportColumn.RECEIVER -> row.receiverQuantities
            ReportColumn.DISBURSER -> row.disburserQuantities
            ReportColumn.SUB_UNIT -> row.subUnitQuantities
            else -> emptyMap()
        }

        fun combine(values: List<Double>, mode: String): Double? = when (mode) {
            "SUM" -> values.sum()
            "COUNT" -> values.size.toDouble()
            "AVERAGE" -> values.takeIf { it.isNotEmpty() }?.average()
            else -> null
        }

        val dimensionColumns = setOf(
            ReportColumn.WAREHOUSE, ReportColumn.BENEFICIARY, ReportColumn.RECEIVER,
            ReportColumn.DISBURSER, ReportColumn.SUB_UNIT
        )
        val numericColumns = setOf(
            ReportColumn.CURRENT_STOCK, ReportColumn.TOTAL_QUANTITY, ReportColumn.MIN_STOCK,
            ReportColumn.PURCHASE_PRICE, ReportColumn.TOTAL_VALUE
        )
        val aggregateValues = linkedMapOf<String, MutableMap<String, Double>>()
        val configuredColumnIds = modes.keys.map { it.substringBefore("::") }.distinct()

        configuredColumnIds.forEach { columnId ->
            val column = ReportColumn.values().firstOrNull { it.id == columnId } ?: return@forEach
            val baseMode = modes[column.id]
            if (column in dimensionColumns) {
                val names = sourceRows.flatMap { dimensionValues(it, column).keys }.distinct()
                val valuesByName = aggregateValues.getOrPut(column.id) { linkedMapOf() }
                names.forEach { name ->
                    val mode = modes["${column.id}::${name}"] ?: baseMode ?: "HIDDEN"
                    if (mode != "HIDDEN") {
                        val values = sourceRows.mapNotNull { dimensionValues(it, column)[name] }
                        combine(values, mode)?.let { valuesByName[name] = it }
                    }
                }
                if (baseMode != null && baseMode != "HIDDEN") {
                    // One horizontal dimension column represents the per-row combined quantity;
                    // vertical layouts use the per-entity values stored above.
                    val rowValues = sourceRows.mapNotNull { row ->
                        dimensionValues(row, column).values.takeIf { it.isNotEmpty() }?.sum()
                    }
                    combine(rowValues, baseMode)?.let { valuesByName[""] = it }
                }
            } else {
                val mode = baseMode ?: return@forEach
                if (mode == "HIDDEN") return@forEach
                val value = when {
                    column in numericColumns -> combine(scalarValues(column), mode)
                    mode == "COUNT" -> sourceRows.count { textValue(it, column).isNotBlank() }.toDouble()
                    else -> null
                }
                if (value != null) aggregateValues.getOrPut(column.id) { linkedMapOf() }[""] = value
            }
        }

        val totalQuantity = sourceRows.sumOf { it.quantity }
        val totalValue = sourceRows.sumOf { it.totalValue }
        val label = labelColumn ?: ReportColumn.SERIAL
        val visibleColumnIds = modes.filterValues { it != "HIDDEN" }
            .keys.map { it.substringBefore("::") }.toSet()
        val totalRow = ReportRowData(
            quantity = totalQuantity,
            totalQuantity = sourceRows.sumOf { it.totalQuantity },
            minStockLevel = sourceRows.sumOf { it.minStockLevel },
            unitPrice = if (totalQuantity != 0.0) totalValue / totalQuantity else 0.0,
            totalValue = totalValue,
            isTotalRow = true,
            totalLabelColumnId = label.id,
            totalLabelEntityName = labelEntityName,
            totalColumnIds = visibleColumnIds,
            totalLabelSpan = totalLabelSpan.coerceAtLeast(1),
            totalAggregationModes = modes,
            totalAggregateValues = aggregateValues.mapValues { it.value.toMap() }
        )
        return sourceRows + totalRow
    }

    private fun formatAggregateValue(value: Double, mode: String): String = when (mode) {
        "COUNT" -> "%.0f".format(value)
        "AVERAGE" -> "%.2f".format(value)
        else -> if (value % 1.0 == 0.0) value.toLong().toString() else "%.2f".format(value)
    }

    fun reportCellText(row: ReportRowData, column: ReportColumn, rowIndex: Int): String {
        if (row.isTotalRow) {
            if (row.totalLabelColumnId == column.id && row.totalLabelEntityName == null) {
                return "الإجمالي"
            }
            if (column.id !in row.totalColumnIds) return ""
            val mode = row.totalAggregationModes[column.id] ?: return ""
            if (mode == "HIDDEN") return ""
            val value = row.totalAggregateValues[column.id]?.get("") ?: return ""
            return formatAggregateValue(value, mode)
            return when (column) {
                ReportColumn.CURRENT_STOCK -> "%.0f".format(row.quantity)
                ReportColumn.TOTAL_QUANTITY -> "%.0f".format(row.totalQuantity)
                ReportColumn.MIN_STOCK -> "%.0f".format(row.minStockLevel)
                ReportColumn.PURCHASE_PRICE -> "%.2f".format(row.unitPrice)
                ReportColumn.TOTAL_VALUE -> "%.2f".format(row.totalValue)
                else -> ""
            }
        }
        return when (column) {
            ReportColumn.SERIAL -> "${rowIndex + 1}"
            ReportColumn.VOUCHER_NUMBER -> row.voucherNumber
            ReportColumn.SERIAL_NUMBER -> row.serialNumber
            ReportColumn.ITEM_STATUS -> row.itemStatus
            ReportColumn.STATUS_DATE -> row.statusDate
            ReportColumn.NOTES -> row.notes
            ReportColumn.FUEL_TYPE -> row.fuelType
            ReportColumn.FUEL_TANK_CAPACITY -> if (row.fuelTankCapacity > 0.0) "%.1f".format(row.fuelTankCapacity) else ""
            ReportColumn.SUB_UNIT -> row.subUnit
            ReportColumn.ITEM_NAME -> row.itemName
            ReportColumn.ITEM_UNIT -> row.itemUnit
            ReportColumn.WAREHOUSE -> row.warehouseName
            ReportColumn.BENEFICIARY -> row.beneficiaryName
            ReportColumn.RECEIVER -> row.receiverName
            ReportColumn.DISBURSER -> row.disburserName
            ReportColumn.VOUCHER_DATE -> row.voucherDate
            ReportColumn.EXCLUSION_DATE -> row.exclusionDate
            ReportColumn.EXCLUSION_REASON -> row.exclusionReason
            ReportColumn.CURRENT_STOCK -> "%.0f".format(row.quantity)
            ReportColumn.TOTAL_QUANTITY -> "%.0f".format(row.totalQuantity)
            ReportColumn.MIN_STOCK -> "%.0f".format(row.minStockLevel)
            ReportColumn.PURCHASE_PRICE -> "%.2f".format(row.unitPrice)
            ReportColumn.TOTAL_VALUE -> "%.2f".format(row.totalValue)
        }
    }

    fun reportDimensionCellText(
        row: ReportRowData,
        column: ReportColumn,
        entityName: String
    ): String {
        if (row.isTotalRow &&
            row.totalLabelColumnId == column.id &&
            row.totalLabelEntityName == entityName
        ) {
            return "الإجمالي"
        }
        if (row.isTotalRow && column.id !in row.totalColumnIds) return ""
        if (row.isTotalRow) {
            val mode = row.totalAggregationModes["${column.id}::${entityName}"]
                ?: row.totalAggregationModes[column.id]
                ?: return "-"
            if (mode == "HIDDEN") return "-"
            val value = row.totalAggregateValues[column.id]?.get(entityName) ?: return "-"
            return formatAggregateValue(value, mode)
        }
        val values = when (column) {
            ReportColumn.WAREHOUSE -> row.warehouseQuantities
            ReportColumn.RECEIVER -> row.receiverQuantities
            ReportColumn.DISBURSER -> row.disburserQuantities
            ReportColumn.SUB_UNIT -> row.subUnitQuantities
            else -> row.entityQuantities
        }
        val quantity = values[entityName]
            ?: if (column == ReportColumn.BENEFICIARY && row.beneficiaryName == entityName) row.quantity else null
        return if (quantity != null && quantity != 0.0) "%.0f".format(quantity) else "-"
    }

    private data class PdfColDef(
        val column: ReportColumn?,
        val title: String,
        val weight: Float,
        val getValue: (ReportRowData, Int) -> String
    )

    fun generatePdf(
        context: Context,
        title: String,
        warehouseName: String,
        appUserName: String,
        orgName: String,
        rows: List<ReportRowData>,
        selectedColumns: Set<ReportColumn>,
        entityColumns: List<String> = emptyList(),
        customColumnTitles: Map<ReportColumn, String> = emptyMap(),
        columnOrder: List<ReportColumn>? = null,
        columnDisplayModes: Map<ReportColumn, String> = emptyMap(),
        columnEntityValues: Map<ReportColumn, List<String>> = emptyMap(),
        pageOrientation: PageOrientation = PageOrientation.PORTRAIT,
        columnWidths: Map<ReportColumn, Int> = emptyMap(),
        totalLabelSpan: Int = 1,
        headerSettings: ReportHeaderSettings = ReportHeaderSettings()
    ): File {
        val pdfDocument = PdfDocument()
        val pageWidth = if (pageOrientation == PageOrientation.LANDSCAPE) 842f else 595f
        val pageHeight = if (pageOrientation == PageOrientation.LANDSCAPE) 595f else 842f
        val margin = 24f
        val contentWidth = pageWidth - margin * 2
        val tableTop = 112f
        val tableBottom = pageHeight - 52f
        val footerLineY = pageHeight - 32f
        val footerTextY = pageHeight - 16f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val currentDate = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())

        fun headerX(alignment: String): Float = when (alignment) {
            "LEFT" -> margin
            "CENTER" -> pageWidth / 2f
            else -> pageWidth - margin
        }
        fun headerAlign(alignment: String): Paint.Align = when (alignment) {
            "LEFT" -> Paint.Align.LEFT
            "CENTER" -> Paint.Align.CENTER
            else -> Paint.Align.RIGHT
        }

        val useCustomHeaders = headerSettings.customizationEnabled
        val organizationHeader = if (useCustomHeaders) {
            headerSettings.organizationName.trim().ifBlank { orgName.ifBlank { "المؤسسة العامة للتوريد والمخازن" } }
        } else orgName.ifBlank { "المؤسسة العامة للتوريد والمخازن" }
        val showOrganization = !useCustomHeaders || headerSettings.showOrganizationName
        val organizationAlignment = if (useCustomHeaders) headerSettings.organizationAlignment else "RIGHT"
        val reportHeader = if (useCustomHeaders) headerSettings.reportTitle.trim().ifBlank { title } else title
        val showReportTitle = !useCustomHeaders || headerSettings.showReportTitle
        val reportAlignment = if (useCustomHeaders) headerSettings.reportTitleAlignment else "RIGHT"
        val reportDateTime = if (useCustomHeaders) {
            headerSettings.reportDateTime.trim().ifBlank { currentDate }
        } else currentDate
        val showReportDateTime = !useCustomHeaders || headerSettings.showReportDateTime
        val dateAlignment = if (useCustomHeaders) headerSettings.reportDateTimeAlignment else "RIGHT"
        val dateHeader = "تاريخ التقرير والوقت: $reportDateTime"

        val orderedBase = columnOrder ?: ReportColumn.values().toList()
        val baseColumns = orderedBase.filter { selectedColumns.contains(it) }
        val pdfCols = mutableListOf<PdfColDef>()
        for (col in baseColumns) {
            val colTitle = customColumnTitles[col] ?: col.titleAr
            val weight = columnWidths[col]?.takeIf { it > 0 }?.toFloat() ?: when (col) {
                ReportColumn.SERIAL -> 0.5f
                ReportColumn.ITEM_NAME -> 2.4f
                ReportColumn.ITEM_UNIT -> 0.8f
                ReportColumn.VOUCHER_NUMBER -> 1.4f
                ReportColumn.SERIAL_NUMBER -> 1.5f
                ReportColumn.ITEM_STATUS -> 1.0f
                ReportColumn.SUB_UNIT -> 1.0f
                ReportColumn.BENEFICIARY -> 1.3f
                ReportColumn.RECEIVER -> 1.3f
                ReportColumn.WAREHOUSE -> 1.3f
                else -> 1.0f
            }
            val dedicatedValues = if (col == ReportColumn.BENEFICIARY) entityColumns else columnEntityValues[col].orEmpty()
            if (dedicatedValues.isNotEmpty()) {
                dedicatedValues.forEach { entityName ->
                    pdfCols.add(PdfColDef(column = col, title = entityName, weight = weight) { row, _ ->
                        reportDimensionCellText(row, col, entityName)
                    })
                }
            } else {
                pdfCols.add(PdfColDef(column = col, title = colTitle, weight = weight) { row, index ->
                    reportCellText(row, col, index)
                        .let { formatColumnValue(col, it, columnDisplayModes) }
                })
            }
        }
        if (entityColumns.isNotEmpty() && baseColumns.none { it == ReportColumn.BENEFICIARY }) {
            entityColumns.forEach { entityName ->
                pdfCols.add(PdfColDef(column = ReportColumn.BENEFICIARY, title = entityName, weight = columnWidths[ReportColumn.BENEFICIARY]?.toFloat() ?: 1.0f) { row, _ ->
                    reportDimensionCellText(row, ReportColumn.BENEFICIARY, entityName)
                })
            }
        }

        // Auto-fit each PDF column to its header and longest value, while respecting
        // configured widths and limiting very long cells so the full table still fits.
        val autoFitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val fittedWeights = pdfCols.mapIndexed { index, column ->
            val longestContentWidth = rows.mapIndexed { rowIndex, row ->
                autoFitPaint.measureText(column.getValue(row, rowIndex))
            }.maxOrNull() ?: 0f
            val headerWidth = autoFitPaint.measureText(column.title)
            val automaticWidth = maxOf(headerWidth, longestContentWidth)
                .plus(14f)
                .coerceIn(44f, 210f)
            val configuredWidth = if (column.weight > 20f) {
                column.weight.coerceIn(44f, 210f)
            } else {
                (column.weight * 70f).coerceIn(44f, 210f)
            }
            maxOf(automaticWidth, configuredWidth)
        }
        val totalWeight = fittedWeights.sum().takeIf { it > 0f } ?: 1f
        val colWidths = fittedWeights.map { (it / totalWeight) * contentWidth }

        fun wrapToColumn(text: String, maxWidth: Float): List<String> {
            val result = mutableListOf<String>()
            text.split("\n").forEach { rawPart ->
                var remaining = rawPart.trim()
                if (remaining.isEmpty()) result.add("")
                else while (remaining.isNotEmpty()) {
                    val measured = paint.breakText(remaining, true, maxWidth.coerceAtLeast(8f), null)
                        .coerceIn(1, remaining.length)
                    var takeCount = measured
                    if (measured < remaining.length) {
                        val lastSpace = remaining.lastIndexOf(' ', measured)
                        if (lastSpace > 0) takeCount = lastSpace
                    }
                    result.add(remaining.substring(0, takeCount).trim())
                    remaining = remaining.substring(takeCount).trimStart()
                }
            }
            return result.ifEmpty { listOf("") }
        }

        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val headerLines = pdfCols.mapIndexed { index, colDef ->
            wrapToColumn(colDef.title, colWidths[index] - 8f)
        }
        val headerLineCount = (headerLines.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
        val headerHeight = maxOf(22f, headerLineCount * 10f + 8f)
        val bodyStartY = tableTop + headerHeight
        val bodyHeight = tableBottom - bodyStartY

        data class PdfRowLayout(val rowIndex: Int, val cellLines: List<List<String>>, val lineCount: Int, val totalLabelIndex: Int?, val totalLabelSpan: Int)
        data class PdfRowSlice(val layout: PdfRowLayout, val startLine: Int, val lineCount: Int, val height: Float)

        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        val rowLayouts = rows.mapIndexed { rowIndex, row ->
            val labelIndex = if (row.isTotalRow) pdfCols.indices.firstOrNull { index ->
                val column = pdfCols[index]
                column.column?.id == row.totalLabelColumnId &&
                    (row.totalLabelEntityName == null || column.title == row.totalLabelEntityName)
            } else null
            val labelSpan = if (labelIndex != null) row.totalLabelSpan.coerceIn(1, pdfCols.size - labelIndex) else 1
            val cellLines = pdfCols.mapIndexed { colIndex, col ->
                if (labelIndex != null && colIndex > labelIndex && colIndex < labelIndex + labelSpan) {
                    emptyList()
                } else {
                    val width = if (labelIndex == colIndex) colWidths.drop(colIndex).take(labelSpan).sum() else colWidths[colIndex]
                    wrapToColumn(col.getValue(row, rowIndex), width - 8f)
                }
            }
            PdfRowLayout(rowIndex, cellLines, (cellLines.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1), labelIndex, labelSpan)
        }

        // Split very tall rows too, so their content is never discarded at a page boundary.
        val maxLinesPerSlice = (((bodyHeight - 7f) / 10f).toInt()).coerceAtLeast(1)
        val rowSlices = mutableListOf<PdfRowSlice>()
        rowLayouts.forEach { layout ->
            var startLine = 0
            while (startLine < layout.lineCount) {
                val linesInSlice = minOf(maxLinesPerSlice, layout.lineCount - startLine)
                rowSlices.add(PdfRowSlice(layout, startLine, linesInSlice, maxOf(19f, linesInSlice * 10f + 7f)))
                startLine += linesInSlice
            }
        }

        val pageSlices = mutableListOf<List<PdfRowSlice>>()
        var currentPageSlices = mutableListOf<PdfRowSlice>()
        var occupiedHeight = 0f
        rowSlices.forEach { slice ->
            if (currentPageSlices.isNotEmpty() && occupiedHeight + slice.height > bodyHeight) {
                pageSlices.add(currentPageSlices)
                currentPageSlices = mutableListOf()
                occupiedHeight = 0f
            }
            currentPageSlices.add(slice)
            occupiedHeight += slice.height
        }
        if (currentPageSlices.isNotEmpty() || pageSlices.isEmpty()) pageSlices.add(currentPageSlices)

        fun arabicDigits(value: Int): String {
            val digits = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')
            return value.toString().map { digit ->
                if (digit in '0'..'9') digits[digit - '0'] else digit
            }.joinToString("")
        }

        fun drawPageHeader(canvas: Canvas) {
            paint.color = Color.rgb(30, 41, 59)
            canvas.drawRect(0f, 0f, pageWidth, 5f, paint)
            if (showOrganization && organizationHeader.isNotBlank()) {
                paint.color = Color.rgb(15, 23, 42)
                paint.textSize = 15f
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                paint.textAlign = headerAlign(organizationAlignment)
                canvas.drawText(organizationHeader, headerX(organizationAlignment), 38f, paint)
            }
            if (showReportTitle && reportHeader.isNotBlank() && showReportDateTime) {
                paint.textSize = 13f
                paint.color = Color.rgb(37, 99, 235)
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(reportHeader, pageWidth - margin, 58f, paint)
                paint.textSize = 9.5f
                paint.color = Color.rgb(100, 116, 139)
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(dateHeader, margin, 58f, paint)
            } else if (showReportTitle && reportHeader.isNotBlank()) {
                paint.textSize = 13f
                paint.color = Color.rgb(37, 99, 235)
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                paint.textAlign = headerAlign(reportAlignment)
                canvas.drawText(reportHeader, headerX(reportAlignment), 58f, paint)
            } else if (showReportDateTime) {
                paint.textSize = 9.5f
                paint.color = Color.rgb(100, 116, 139)
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                paint.textAlign = headerAlign(dateAlignment)
                canvas.drawText(dateHeader, headerX(dateAlignment), 58f, paint)
            }
            paint.color = Color.rgb(226, 232, 240)
            canvas.drawLine(margin, 70f, pageWidth - margin, 70f, paint)
            paint.color = Color.rgb(241, 245, 249)
            canvas.drawRect(margin, tableTop - 16f, pageWidth - margin, tableTop + headerLineCount * 10f, paint)
            paint.color = Color.rgb(15, 23, 42)
            paint.textSize = 9.5f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textAlign = Paint.Align.RIGHT
            pdfCols.forEachIndexed { index, _ ->
                val rightX = pageWidth - margin - colWidths.take(index).sum() - 4f
                headerLines[index].forEachIndexed { lineIndex, line ->
                    canvas.drawText(line, rightX, tableTop + lineIndex * 10f, paint)
                }
            }
        }

        pageSlices.forEachIndexed { pageIndex, slices ->
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageIndex + 1).create()
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas
            drawPageHeader(canvas)
            var currentY = bodyStartY
            paint.textSize = 9f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

            slices.forEach { slice ->
                // currentY is the text baseline; each slice occupies one exact,
                // non-overlapping rectangle from baseline - 9pt through its height.
                val rowTop = currentY - 9f
                val rowBottom = rowTop + slice.height
                val isTotalRow = rows.getOrNull(slice.layout.rowIndex)?.isTotalRow == true
                if (isTotalRow) {
                    paint.color = Color.rgb(219, 234, 254)
                    canvas.drawRect(margin, rowTop, pageWidth - margin, rowBottom, paint)
                } else if (slice.layout.rowIndex % 2 == 1) {
                    paint.color = Color.rgb(248, 250, 252)
                    canvas.drawRect(margin, rowTop, pageWidth - margin, rowBottom, paint)
                }
                paint.color = Color.rgb(30, 41, 59)
                paint.typeface = if (isTotalRow) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
                paint.textAlign = Paint.Align.RIGHT
                pdfCols.forEachIndexed { index, _ ->
                    val labelIndex = slice.layout.totalLabelIndex
                    val labelSpan = slice.layout.totalLabelSpan
                    if (labelIndex == null || index <= labelIndex || index >= labelIndex + labelSpan) {
                        val rightEdge = pageWidth - margin - colWidths.take(index).sum()
                        val width = if (labelIndex == index) colWidths.drop(index).take(labelSpan).sum() else colWidths[index]
                        val rightX = rightEdge - 4f
                        val leftX = rightEdge - width + 4f
                        canvas.save()
                        canvas.clipRect(leftX, rowTop, rightEdge - 1f, rowBottom)
                        slice.layout.cellLines.getOrNull(index).orEmpty()
                            .drop(slice.startLine)
                            .take(slice.lineCount)
                            .forEachIndexed { lineIndex, line ->
                                canvas.drawText(line, rightX, currentY + lineIndex * 10f, paint)
                            }
                        canvas.restore()
                    }
                }
                paint.color = Color.rgb(203, 213, 225)
                canvas.drawLine(margin, rowBottom, pageWidth - margin, rowBottom, paint)
                currentY += slice.height
            }

            paint.color = Color.rgb(226, 232, 240)
            canvas.drawLine(margin, footerLineY, pageWidth - margin, footerLineY, paint)
            paint.color = Color.rgb(100, 116, 139)
            paint.textSize = 9f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("المستخدم: $appUserName", pageWidth - margin, footerTextY, paint)
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("طور بواسطة عيسى عبدربه 771438740", margin, footerTextY, paint)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("ورقة ${arabicDigits(pageIndex + 1)} من ${arabicDigits(pageSlices.size)}", pageWidth / 2f, footerTextY, paint)
            pdfDocument.finishPage(page)
        }

        val reportsDir = File(context.cacheDir, "reports")
        if (!reportsDir.exists()) reportsDir.mkdirs()
        val file = File(reportsDir, "report_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { pdfDocument.writeTo(it) }
        pdfDocument.close()
        return file
    }



    data class ChartEntry(val label: String, val value: Double)

    fun generateChartPdf(
        context: Context,
        title: String,
        warehouseName: String,
        appUserName: String,
        orgName: String,
        metricTitle: String,
        entries: List<ChartEntry>
    ): File {
        val document = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(842, 595, 1).create()
        val page = document.startPage(pageInfo)
        val canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(15, 23, 42)
        paint.textSize = 20f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(orgName.ifBlank { "تقرير المخزون" }, 810f, 38f, paint)
        paint.color = Color.rgb(37, 99, 235)
        paint.textSize = 16f
        canvas.drawText(title, 810f, 65f, paint)
        paint.color = Color.DKGRAY
        paint.textSize = 10f
        paint.typeface = Typeface.DEFAULT
        canvas.drawText("المخازن: $warehouseName   |   المؤشر: $metricTitle   |   المستخدم: $appUserName", 810f, 85f, paint)

        val chart = entries.sortedByDescending { it.value }.take(10)
        val maxValue = chart.maxOfOrNull { it.value }?.coerceAtLeast(1.0) ?: 1.0
        val top = 125f
        val rowHeight = 39f
        val labelRight = 810f
        val barRight = 590f
        val maxBarWidth = 500f
        chart.forEachIndexed { index, entry ->
            val y = top + index * rowHeight
            paint.color = Color.rgb(51, 65, 85)
            paint.textSize = 11f
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(entry.label.take(38), labelRight, y + 15f, paint)
            val width = (entry.value / maxValue * maxBarWidth).toFloat().coerceAtLeast(2f)
            paint.color = Color.rgb(37, 99, 235)
            canvas.drawRoundRect(barRight - width, y, barRight, y + 21f, 5f, 5f, paint)
            paint.color = Color.rgb(15, 23, 42)
            paint.textAlign = Paint.Align.LEFT
            paint.textSize = 10f
            canvas.drawText("%.2f".format(entry.value), barRight - width - 48f, y + 15f, paint)
        }
        paint.color = Color.GRAY
        paint.textSize = 9f
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("تم إنشاء التقرير: ${SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date())}", 810f, 570f, paint)
        document.finishPage(page)

        val dir = File(context.cacheDir, "reports")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "chart_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }

    private fun formatColumnValue(column: ReportColumn, value: String, modes: Map<ReportColumn, String>): String {
        if (modes[column] != "VERTICAL") return value
        return value.split("،", ",", " | ", "\n").map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n")
    }

    fun generateExcel(
        context: Context,
        title: String,
        warehouseName: String,
        appUserName: String,
        rows: List<ReportRowData>,
        selectedColumns: Set<ReportColumn>,
        entityColumns: List<String> = emptyList(),
        customColumnTitles: Map<ReportColumn, String> = emptyMap(),
        columnOrder: List<ReportColumn>? = null,
        columnDisplayModes: Map<ReportColumn, String> = emptyMap(),
        columnEntityValues: Map<ReportColumn, List<String>> = emptyMap(),
        orgName: String = "",
        headerSettings: ReportHeaderSettings = ReportHeaderSettings(),
        columnWidths: Map<ReportColumn, Int> = emptyMap()
    ): File {
        require(selectedColumns.isNotEmpty()) { "اختر عموداً واحداً على الأقل للتقرير" }
        val orderedBase = columnOrder ?: ReportColumn.values().toList()
        val baseColumns = orderedBase.filter { selectedColumns.contains(it) }
        val excelHeaders = mutableListOf<String>()
        baseColumns.forEach { column ->
            val customTitle = customColumnTitles[column] ?: column.titleAr
            val dimensionValues = if (column == ReportColumn.BENEFICIARY) entityColumns else columnEntityValues[column].orEmpty()
            if (dimensionValues.isNotEmpty()) excelHeaders.addAll(dimensionValues)
            else excelHeaders.add(customTitle)
        }
        if (entityColumns.isNotEmpty() && ReportColumn.BENEFICIARY !in baseColumns) {
            excelHeaders.addAll(entityColumns)
        }

        val excelRows = rows.mapIndexed { rowIndex, row ->
            buildList {
                baseColumns.forEach { column ->
                    val dimensionValues = if (column == ReportColumn.BENEFICIARY) entityColumns else columnEntityValues[column].orEmpty()
                    if (dimensionValues.isNotEmpty()) {
                        dimensionValues.forEach { entity ->
                            add(reportDimensionCellText(row, column, entity))
                        }
                    } else {
                        add(reportCellText(row, column, rowIndex).let { formatColumnValue(column, it, columnDisplayModes) })
                    }
                }
                if (entityColumns.isNotEmpty() && ReportColumn.BENEFICIARY !in baseColumns) {
                    entityColumns.forEach { entity ->
                        add(reportDimensionCellText(row, ReportColumn.BENEFICIARY, entity))
                    }
                }
            }
        }
        val totalRows = rows.mapIndexedNotNull { index, row -> index.takeIf { row.isTotalRow } }.toSet()
        val effectiveTitle = if (headerSettings.customizationEnabled) {
            headerSettings.reportTitle.trim().ifBlank { title }
        } else title
        val excelColumnWidths = buildList {
            baseColumns.forEach { column ->
                val dimensionValues = if (column == ReportColumn.BENEFICIARY) {
                    entityColumns
                } else {
                    columnEntityValues[column].orEmpty()
                }
                repeat(dimensionValues.size.takeIf { it > 0 } ?: 1) {
                    add(((columnWidths[column] ?: 100) / 7).coerceIn(8, 80))
                }
            }
            if (entityColumns.isNotEmpty() && ReportColumn.BENEFICIARY !in baseColumns) {
                repeat(entityColumns.size) {
                    add(((columnWidths[ReportColumn.BENEFICIARY] ?: 100) / 7).coerceIn(8, 80))
                }
            }
        }
        return ExcelWorkbookWriter.create(
            context = context,
            title = effectiveTitle,
            headers = excelHeaders,
            rows = excelRows,
            totalRowIndices = totalRows,
            mergeTotalLabelAcrossFirstTwoColumns = true,
            columnWidths = excelColumnWidths
        )
    }

    fun generateSnapshotPdf(
        context: Context,
        title: String,
        headers: List<String>,
        rows: List<List<String>>,
        pageOrientation: PageOrientation = PageOrientation.LANDSCAPE
    ): File {
        require(headers.isNotEmpty()) { "لا توجد أعمدة لتصدير التقرير" }
        val pageWidth = if (pageOrientation == PageOrientation.LANDSCAPE) 842 else 595
        val pageHeight = if (pageOrientation == PageOrientation.LANDSCAPE) 595 else 842
        val margin = 22f
        val contentWidth = pageWidth - margin * 2
        val headerTop = 92f
        val footerTop = pageHeight - 34f
        val cellWidth = contentWidth / headers.size.toFloat()
        val lineHeight = 10f
        val cellPadding = 7f

        val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = (9f - (headers.size.coerceAtLeast(1) - 6).coerceAtLeast(0) * 0.35f).coerceAtLeast(6f)
            typeface = Typeface.DEFAULT
        }

        fun wrapCellText(rawValue: String, maxWidth: Float): List<String> {
            val output = mutableListOf<String>()
            val paragraphs = rawValue.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            paragraphs.forEach { paragraph ->
                if (paragraph.isBlank()) {
                    output += ""
                } else {
                    var currentLine = ""
                    val words = paragraph.trim().split(Regex("\\s+"))
                    words.forEach { word ->
                        var remaining = word
                        while (remaining.isNotEmpty()) {
                            val candidate = if (currentLine.isEmpty()) remaining else "$currentLine $remaining"
                            if (measurePaint.measureText(candidate) <= maxWidth) {
                                currentLine = candidate
                                remaining = ""
                            } else if (currentLine.isNotEmpty()) {
                                output += currentLine
                                currentLine = ""
                            } else {
                                val count = measurePaint.breakText(
                                    remaining,
                                    true,
                                    maxWidth.coerceAtLeast(8f),
                                    null
                                ).coerceIn(1, remaining.length)
                                output += remaining.substring(0, count)
                                remaining = remaining.substring(count)
                            }
                        }
                    }
                    if (currentLine.isNotEmpty()) output += currentLine
                }
            }
            return output.ifEmpty { listOf("") }
        }

        val wrappedHeaders = headers.map { wrapCellText(it, cellWidth - cellPadding * 2) }
        val headerLineCount = wrappedHeaders.maxOfOrNull { it.size } ?: 1
        val headerHeight = (headerLineCount * lineHeight + 10f).coerceAtLeast(34f)

        val wrappedRows = rows.map { row ->
            val cells = headers.indices.map { index ->
                wrapCellText(row.getOrNull(index).orEmpty(), cellWidth - cellPadding * 2)
            }
            val maxLines = cells.maxOfOrNull { it.size } ?: 1
            val rowHeight = (maxLines * lineHeight + cellPadding * 2).coerceAtLeast(30f)
            cells to rowHeight
        }

        val pageRows = mutableListOf<List<Int>>()
        var currentPageRows = mutableListOf<Int>()
        var currentY = headerTop + headerHeight
        wrappedRows.forEachIndexed { rowIndex, wrappedRow ->
            val rowHeight = wrappedRow.second
            if (currentPageRows.isNotEmpty() && currentY + rowHeight > footerTop - 10f) {
                pageRows += currentPageRows.toList()
                currentPageRows = mutableListOf()
                currentY = headerTop + headerHeight
            }
            currentPageRows += rowIndex
            currentY += rowHeight
        }
        if (currentPageRows.isNotEmpty() || pageRows.isEmpty()) {
            pageRows += currentPageRows.toList()
        }

        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        pageRows.forEachIndexed { pageIndex, rowIndices ->
            val page = document.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            )
            val canvas = page.canvas

            paint.color = Color.rgb(15, 23, 42)
            paint.textSize = 18f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(title.take(90), pageWidth - margin, 34f, paint)

            paint.color = Color.rgb(100, 116, 139)
            paint.textSize = 9f
            paint.typeface = Typeface.DEFAULT
            canvas.drawText(
                "عدد السجلات: ${rows.size}    •    الصفحة ${pageIndex + 1} من ${pageRows.size}",
                pageWidth - margin,
                54f,
                paint
            )

            paint.color = Color.rgb(30, 64, 104)
            canvas.drawRect(margin, headerTop, pageWidth - margin, headerTop + headerHeight, paint)
            paint.color = Color.WHITE
            paint.textSize = measurePaint.textSize
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textAlign = Paint.Align.RIGHT
            wrappedHeaders.forEachIndexed { columnIndex, lines ->
                val right = pageWidth - margin - columnIndex * cellWidth - cellPadding
                lines.forEachIndexed { lineIndex, line ->
                    canvas.drawText(line, right, headerTop + 11f + lineIndex * lineHeight, paint)
                }
            }

            var rowY = headerTop + headerHeight
            rowIndices.forEachIndexed { localIndex, rowIndex ->
                val wrappedRow = wrappedRows[rowIndex]
                val rowCells = wrappedRow.first
                val rowHeight = wrappedRow.second
                paint.color = if (localIndex % 2 == 0) Color.rgb(248, 250, 252) else Color.rgb(226, 232, 240)
                canvas.drawRect(margin, rowY, pageWidth - margin, rowY + rowHeight, paint)
                paint.color = Color.rgb(15, 23, 42)
                paint.textSize = measurePaint.textSize
                paint.typeface = Typeface.DEFAULT
                paint.textAlign = Paint.Align.RIGHT
                rowCells.forEachIndexed { columnIndex, lines ->
                    val right = pageWidth - margin - columnIndex * cellWidth - cellPadding
                    lines.forEachIndexed { lineIndex, line ->
                        canvas.drawText(line, right, rowY + cellPadding + measurePaint.textSize + lineIndex * lineHeight, paint)
                    }
                }
                rowY += rowHeight
            }

            paint.color = Color.rgb(148, 163, 184)
            canvas.drawLine(margin, footerTop, pageWidth - margin, footerTop, paint)
            paint.color = Color.rgb(100, 116, 139)
            paint.textSize = 8f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(
                "ورقة ${pageIndex + 1} من ${pageRows.size}",
                pageWidth / 2f,
                pageHeight - 18f,
                paint
            )
            document.finishPage(page)
        }

        val reportsDir = File(context.cacheDir, "reports")
        if (!reportsDir.exists()) reportsDir.mkdirs()
        val file = File(reportsDir, "archive_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    fun viewFile(context: Context, file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "عرض التقرير"))
    }
}
