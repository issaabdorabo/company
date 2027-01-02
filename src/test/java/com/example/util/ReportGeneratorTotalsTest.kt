package com.example.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ReportGeneratorTotalsTest {

    @Test
    fun aggregateRow_supportsSumCountAverageAndPerEntityHideModes() {
        val rows = listOf(
            ReportGenerator.ReportRowData(
                itemName = "صنف أ",
                quantity = 5.0,
                warehouseQuantities = mapOf("المخزن أ" to 5.0, "المخزن ب" to 2.0)
            ),
            ReportGenerator.ReportRowData(
                itemName = "صنف ب",
                quantity = 3.0,
                warehouseQuantities = mapOf("المخزن أ" to 3.0, "المخزن ب" to 4.0)
            )
        )

        val withTotals = ReportGenerator.appendTotalsRow(
            rows = rows,
            labelColumn = ReportGenerator.ReportColumn.SERIAL,
            totalLabelSpan = 2,
            aggregationModes = mapOf(
                "stock" to "SUM",
                "name" to "COUNT",
                "warehouse::المخزن أ" to "AVERAGE",
                "warehouse::المخزن ب" to "HIDDEN"
            )
        )
        val total = withTotals.last()

        assertEquals("الإجمالي", ReportGenerator.reportCellText(total, ReportGenerator.ReportColumn.SERIAL, 2))
        assertEquals("8", ReportGenerator.reportCellText(total, ReportGenerator.ReportColumn.CURRENT_STOCK, 2))
        assertEquals("2", ReportGenerator.reportCellText(total, ReportGenerator.ReportColumn.ITEM_NAME, 2))
        assertEquals(
            "4.00",
            ReportGenerator.reportDimensionCellText(total, ReportGenerator.ReportColumn.WAREHOUSE, "المخزن أ")
        )
        assertEquals(
            "-",
            ReportGenerator.reportDimensionCellText(total, ReportGenerator.ReportColumn.WAREHOUSE, "المخزن ب")
        )
    }
    @Test
    fun totalQuantityColumnAlwaysUsesEnglishDigitsInArabicLocale() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar"))
            val source = ReportGenerator.ReportRowData(
                itemName = "صنف",
                totalQuantity = 1234.0
            )

            assertEquals(
                "1234",
                ReportGenerator.reportCellText(
                    source,
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY,
                    0
                )
            )

            val totalRow = ReportGenerator.appendTotalsRow(
                rows = listOf(source),
                labelColumn = ReportGenerator.ReportColumn.SERIAL,
                totalLabelSpan = 1,
                aggregationModes = mapOf("total_quantity" to "SUM")
            ).last()

            assertEquals(
                "1234",
                ReportGenerator.reportCellText(
                    totalRow,
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY,
                    1
                )
            )
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

}
