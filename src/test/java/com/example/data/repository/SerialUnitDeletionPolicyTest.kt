package com.example.data.repository

import com.example.data.model.ItemUnitSerialRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SerialUnitDeletionPolicyTest {

    private fun rows(count: Int): List<ItemUnitSerialRecord> =
        (1..count).map { index ->
            ItemUnitSerialRecord(
                id = index.toLong(),
                warehouseId = 7L,
                itemId = 11L,
                unitIndex = index,
                serialNumber = if (index == 1) "SERIAL-1" else "",
                status = "موجود"
            )
        }

    @Test
    fun selectingAll24RowsWithBalance2DeletesOnly22SurplusRows() {
        val result = planSerialUnitDeletion(
            activeRows = rows(24),
            selectedRecordIds = (1L..24L).toSet(),
            currentQuantity = 2.0
        )

        assertEquals(22, result.recordsToDelete.size)
        assertEquals(22, result.excessRecordsToDelete)
        assertEquals(0.0, result.balanceReduction, 0.0001)
        assertEquals(setOf(1L, 2L), result.retainedSelectedRecordIds)
        assertEquals((3L..24L).toSet(), result.recordsToDelete.map { it.id }.toSet())
    }

    @Test
    fun selectingOneSurplusRowDoesNotReduceStock() {
        val result = planSerialUnitDeletion(
            activeRows = rows(24),
            selectedRecordIds = setOf(24L),
            currentQuantity = 2.0
        )

        assertEquals(listOf(24L), result.recordsToDelete.map { it.id })
        assertEquals(1, result.excessRecordsToDelete)
        assertEquals(0.0, result.balanceReduction, 0.0001)
    }

    @Test
    fun deletingMatchingActiveRowsReducesRealBalance() {
        val result = planSerialUnitDeletion(
            activeRows = rows(2),
            selectedRecordIds = setOf(1L, 2L),
            currentQuantity = 2.0
        )

        assertEquals(2, result.recordsToDelete.size)
        assertEquals(0, result.excessRecordsToDelete)
        assertEquals(2.0, result.balanceReduction, 0.0001)
        assertTrue(result.retainedSelectedRecordIds.isEmpty())
    }

    @Test
    fun staleRowsAtZeroBalanceCanBeRemovedWithoutNegativeStock() {
        val result = planSerialUnitDeletion(
            activeRows = rows(3),
            selectedRecordIds = setOf(1L, 2L, 3L),
            currentQuantity = 0.0
        )

        assertEquals(3, result.recordsToDelete.size)
        assertEquals(3, result.excessRecordsToDelete)
        assertEquals(0.0, result.balanceReduction, 0.0001)
    }
}
