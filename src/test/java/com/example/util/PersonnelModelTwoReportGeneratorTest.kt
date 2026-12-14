package com.example.util

import com.example.data.model.PersonnelRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class PersonnelModelTwoReportGeneratorTest {

    @Test
    fun buildsOfficerAndIndividualCountsByUnitAndStatus() {
        val records = listOf(
            PersonnelRecord(warehouseId = 1, personNumber = "1", personName = "A", classification = "ضابط", mainUnit = "الوحدة أ", personStatus = "موجود"),
            PersonnelRecord(warehouseId = 1, personNumber = "2", personName = "B", classification = "ضابط", mainUnit = "الوحدة أ", personStatus = "إجازة"),
            PersonnelRecord(warehouseId = 1, personNumber = "3", personName = "C", classification = "فرد", mainUnit = "الوحدة أ", personStatus = "موجود"),
            PersonnelRecord(warehouseId = 1, personNumber = "4", personName = "D", classification = "فرد", mainUnit = "الوحدة ب", personStatus = "فرار بسلاح")
        )

        val table = buildPersonnelModelTwoTable(
            records = records,
            mainUnits = listOf("الوحدة أ", "الوحدة ب"),
            statuses = listOf("موجود", "إجازة", "فرار بسلاح")
        )

        val first = table.rows[0]
        assertEquals("2", first[2])
        assertEquals("1", first[3])
        assertEquals("1", first[4])
        assertEquals("1", first[5])
        assertEquals("1", first[6])
        assertEquals("", first[7])
        assertEquals("", first[8])
        assertEquals("", first[9])
        assertEquals("1", first[10])
        assertEquals("", first[11])

        assertEquals(2, table.officerStrength)
        assertEquals(2, table.individualStrength)
        assertEquals("2", table.totals[2])
        assertEquals("2", table.totals[3])
        assertEquals("1", table.totals[10])
        assertEquals("1", table.totals[11])
    }

    @Test
    fun zeroBodyCellsStayBlankButTotalsShowZero() {
        val table = buildPersonnelModelTwoTable(
            records = listOf(
                PersonnelRecord(warehouseId = 1, personNumber = "1", personName = "A", classification = "فرد", mainUnit = "الوحدة أ", personStatus = "موجود")
            ),
            mainUnits = listOf("الوحدة أ", "الوحدة ب"),
            statuses = listOf("موجود", "إجازة")
        )

        assertEquals(table.headers.size, table.totals.size)
        assertEquals(table.headers.size, table.rows[1].size)
        assertEquals("", table.rows[1][2])
        assertEquals("", table.rows[1][6])
        assertEquals("0", table.totals[6])

        val outsideTotals = table.groups.single { it.first == "إجمالي الخارج" }
        assertEquals("0", table.totals[outsideTotals.second])
        assertEquals("0", table.totals[outsideTotals.third])
    }
}
