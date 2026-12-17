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
    fun blankSurplusPlaceholderCanBeAutomaticallyRemoved() {
        val placeholder = ItemUnitSerialRecord(
            id = 90L,
            warehouseId = 7L,
            itemId = 11L,
            unitIndex = 3,
            serialNumber = "",
            subUnit = "",
            status = "موجود"
        )
        assertTrue(isSafeToAutoRemoveSurplusSerial(placeholder))
    }

    @Test
    fun surplusUnitWithUserDataMustBeKeptForManualReview() {
        val withSerial = ItemUnitSerialRecord(
            id = 91L, warehouseId = 7L, itemId = 11L, unitIndex = 3,
            serialNumber = "SERIAL-3"
        )
        val withNotes = ItemUnitSerialRecord(
            id = 92L, warehouseId = 7L, itemId = 11L, unitIndex = 4,
            notes = "بيانات الوحدة"
        )
        val withChangedStatus = ItemUnitSerialRecord(
            id = 93L, warehouseId = 7L, itemId = 11L, unitIndex = 5,
            status = "مفقود"
        )
        assertTrue(!isSafeToAutoRemoveSurplusSerial(withSerial))
        assertTrue(!isSafeToAutoRemoveSurplusSerial(withNotes))
        assertTrue(!isSafeToAutoRemoveSurplusSerial(withChangedStatus))
    }

    @Test
    fun removesBlankSurplusEvenWhenItAppearsBeforePopulatedRows() {
        val blankBeforeData = ItemUnitSerialRecord(
            id = 1L, warehouseId = 7L, itemId = 11L, unitIndex = 1,
            serialNumber = "", status = "موجود"
        )
        val populated = ItemUnitSerialRecord(
            id = 2L, warehouseId = 7L, itemId = 11L, unitIndex = 2,
            serialNumber = "SERIAL-2"
        )
        val blankAfterData = ItemUnitSerialRecord(
            id = 3L, warehouseId = 7L, itemId = 11L, unitIndex = 3,
            serialNumber = "", status = "موجود"
        )

        val surplus = selectSafeSurplusSerialRows(
            currentRows = listOf(blankBeforeData, populated, blankAfterData),
            expectedCount = 1
        )

        assertEquals(setOf(1L, 3L), surplus.map { it.id }.toSet())
    }

    @Test
    fun compactionFindsMovedPopulatedRecordAfterRemovingEarlierBlankSurplus() {
        val original = listOf(
            ItemUnitSerialRecord(id = 1L, warehouseId = 7L, itemId = 11L, unitIndex = 1, serialNumber = "SERIAL-1"),
            ItemUnitSerialRecord(id = 2L, warehouseId = 7L, itemId = 11L, unitIndex = 2),
            ItemUnitSerialRecord(id = 3L, warehouseId = 7L, itemId = 11L, unitIndex = 3, serialNumber = ""),
            ItemUnitSerialRecord(id = 4L, warehouseId = 7L, itemId = 11L, unitIndex = 4, serialNumber = "SERIAL-4")
        )
        val retained = original.filterNot { it.id == 3L }
        val reindexed = retained.mapIndexed { index, record -> record.copy(unitIndex = index + 1) }

        val updates = serialRowsNeedingIndexUpdate(original, reindexed)

        assertEquals(listOf(4L), updates.map { it.id })
        assertEquals(listOf(3), updates.map { it.unitIndex })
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
