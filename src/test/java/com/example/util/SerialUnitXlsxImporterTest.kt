package com.example.util

import org.junit.Assert.assertEquals
import org.junit.Test

class SerialUnitXlsxImporterTest {
    private fun excelRow(serial: String): Map<String, String> = mapOf(
        "الصنف" to "صنف تجريبي",
        "الرقم المميز" to serial,
        "الوحدة الفرعية" to "فرعي",
        "الحالة" to "موجود",
        "الوحدة الرئيسية" to "مخزن تجريبي",
        "التاريخ" to "",
        "الملاحظة" to ""
    )

    @Test
    fun blankSerialNumbersAreAcceptedForMultipleRows() {
        val rows = SerialUnitXlsxImporter.parse(
            PersonnelExcelSheet(
                headers = SerialUnitXlsxImporter.requiredHeaders,
                rows = listOf(excelRow(""), excelRow("   "))
            )
        )
        assertEquals(2, rows.size)
        assertEquals("", rows[0].serialNumber)
        assertEquals("", rows[1].serialNumber)
        assertEquals("موجود", rows[0].status.ifBlank { "موجود" })
        assertEquals(2, rows[0].rowNumber)
        assertEquals(3, rows[1].rowNumber)
    }

    @Test
    fun wholeNumberSerialsImportAsIntegersEvenWhenExcelStoresDecimalText() {
        assertEquals("817", SerialUnitXlsxImporter.normalizeWholeNumberSerial("817.0", 2))
        assertEquals("817", SerialUnitXlsxImporter.normalizeWholeNumberSerial("٨١٧٫٠".replace('٫', '.'), 3))
        assertEquals("00123", SerialUnitXlsxImporter.normalizeWholeNumberSerial("00123", 4))
        assertEquals("00123", SerialUnitXlsxImporter.normalizeWholeNumberSerial("00123.0", 5))
    }

    @Test(expected = IllegalArgumentException::class)
    fun fractionalSerialNumbersAreRejectedDuringImport() {
        SerialUnitXlsxImporter.parse(
            PersonnelExcelSheet(
                headers = SerialUnitXlsxImporter.requiredHeaders,
                rows = listOf(excelRow("817.5"))
            )
        )
    }

    @Test
    fun explicitStatusColumnIsParsedForEachUnit() {
        val rows = SerialUnitXlsxImporter.parse(
            PersonnelExcelSheet(
                headers = SerialUnitXlsxImporter.requiredHeaders,
                rows = listOf(excelRow("817").toMutableMap().apply { this["الحالة"] = "مفقود" })
            )
        )
        assertEquals("مفقود", rows.single().status)
    }
    @Test
    fun missingItemOrWarehouseIsRetainedForRowLevelErrorReporting() {
        val row = excelRow("123").toMutableMap().apply {
            this["الصنف"] = ""
            this["الوحدة الرئيسية"] = ""
        }
        val rows = SerialUnitXlsxImporter.parse(
            PersonnelExcelSheet(SerialUnitXlsxImporter.requiredHeaders, listOf(row))
        )
        assertEquals(1, rows.size)
        assertEquals("", rows.single().itemName)
        assertEquals("", rows.single().mainUnit)
    }

    @Test
    fun blankRowsRemainIgnoredWhenStatusColumnIsPresent() {
        val rows = SerialUnitXlsxImporter.parse(
            PersonnelExcelSheet(SerialUnitXlsxImporter.requiredHeaders, listOf(excelRow("44"), emptyMap()))
        )
        assertEquals(1, rows.size)
    }

    @Test
    fun arabicMatchingIgnoresDiacriticsAlefVariantsAndExtraSpacing() {
        assertEquals(
            SerialUnitXlsxImporter.normalizeNameForMatching("مخزن ا"),
            SerialUnitXlsxImporter.normalizeNameForMatching("  مَخْزَن أ  ")
        )
    }
}
