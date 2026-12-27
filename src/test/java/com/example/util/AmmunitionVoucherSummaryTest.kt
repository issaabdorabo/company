package com.example.util

import com.example.data.dao.VoucherWithItems
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import org.junit.Assert.assertEquals
import org.junit.Test

class AmmunitionVoucherSummaryTest {
    @Test
    fun inwardSummaryReversesLaterIssuesReceiptsAndTransfers() {
        val voucher = Voucher(
            id = 10L,
            voucherNumber = "IN-10",
            voucherType = VoucherType.INWARD,
            date = 100L,
            destinationWarehouseId = 5L,
            createdAt = 100L
        )
        val laterDisbursement = Voucher(
            id = 30L, voucherNumber = "OUT-30", voucherType = VoucherType.DISBURSEMENT,
            sourceWarehouseId = 5L, createdAt = 300L
        )
        val laterTransfer = Voucher(
            id = 40L, voucherNumber = "TR-40", voucherType = VoucherType.TRANSFER,
            sourceWarehouseId = 5L, destinationWarehouseId = 9L, createdAt = 400L
        )
        val laterInward = Voucher(
            id = 20L, voucherNumber = "IN-20", voucherType = VoucherType.INWARD,
            destinationWarehouseId = 5L, createdAt = 200L
        )
        val records = buildList {
            repeat(4) { add(record(id = it + 1L)) } // four old active units remain here
            add(record(id = 6L, disbursedVoucherId = laterDisbursement.id))
            repeat(3) { add(record(id = it + 20L, inwardVoucherId = voucher.id)) }
            repeat(2) { add(record(id = it + 30L, inwardVoucherId = laterInward.id)) }
        }
        val allVouchers = listOf(
            voucherWithItems(voucher, line(quantity = 3.0, notes = "توريد دفعة")),
            voucherWithItems(laterInward, line(quantity = 2.0)),
            voucherWithItems(laterDisbursement, line(quantity = 1.0)),
            voucherWithItems(laterTransfer, line(quantity = 1.0))
        )

        val result = buildAmmunitionVoucherLineSummaries(
            voucher = voucher,
            lineItems = allVouchers.first().items,
            serialRecords = records,
            allVouchers = allVouchers
        ).single()

        assertEquals(6.0, result.previousQuantity, 0.0001)
        assertEquals(3.0, result.transactionQuantity, 0.0001)
        assertEquals(9.0, result.resultingQuantity, 0.0001)
        assertEquals("الفئة أ", result.subUnit)
        assertEquals("توريد دفعة", result.notes)
    }

    @Test
    fun disbursementSummaryReversesLaterMovementsAndRestoresThisDisbursement() {
        val voucher = Voucher(
            id = 10L,
            voucherNumber = "OUT-10",
            voucherType = VoucherType.DISBURSEMENT,
            date = 100L,
            sourceWarehouseId = 5L,
            createdAt = 100L
        )
        val laterDisbursement = Voucher(
            id = 20L, voucherNumber = "OUT-20", voucherType = VoucherType.DISBURSEMENT,
            sourceWarehouseId = 5L, createdAt = 200L
        )
        val laterInward = Voucher(
            id = 30L, voucherNumber = "IN-30", voucherType = VoucherType.INWARD,
            destinationWarehouseId = 5L, createdAt = 300L
        )
        val laterTransfer = Voucher(
            id = 40L, voucherNumber = "TR-40", voucherType = VoucherType.TRANSFER,
            sourceWarehouseId = 5L, destinationWarehouseId = 9L, createdAt = 400L
        )
        val records = buildList {
            repeat(3) { add(record(id = it + 1L)) } // three of six active units are older stock
            repeat(4) { add(record(id = it + 20L, disbursedVoucherId = voucher.id)) }
            repeat(2) { add(record(id = it + 30L, disbursedVoucherId = laterDisbursement.id)) }
            repeat(3) { add(record(id = it + 40L, inwardVoucherId = laterInward.id)) }
        }
        val allVouchers = listOf(
            voucherWithItems(voucher, line(quantity = 4.0)),
            voucherWithItems(laterDisbursement, line(quantity = 2.0)),
            voucherWithItems(laterInward, line(quantity = 3.0)),
            voucherWithItems(laterTransfer, line(quantity = 1.0))
        )

        val result = buildAmmunitionVoucherLineSummaries(
            voucher = voucher,
            lineItems = allVouchers.first().items,
            serialRecords = records,
            allVouchers = allVouchers
        ).single()

        assertEquals(10.0, result.previousQuantity, 0.0001)
        assertEquals(4.0, result.transactionQuantity, 0.0001)
        assertEquals(6.0, result.resultingQuantity, 0.0001)
    }

    @Test
    fun disbursementSummaryCountsBatchQuantitiesInsteadOfDatabaseRows() {
        val voucher = Voucher(
            id = 77L,
            voucherNumber = "OUT-77",
            voucherType = VoucherType.DISBURSEMENT,
            sourceWarehouseId = 5L,
            createdAt = 100L
        )
        val records = listOf(
            record(id = 1L, quantity = 7),
            record(id = 2L, disbursedVoucherId = voucher.id, quantity = 5)
        )
        val allVouchers = listOf(
            voucherWithItems(voucher, line(quantity = 5.0))
        )

        val result = buildAmmunitionVoucherLineSummaries(
            voucher = voucher,
            lineItems = allVouchers.single().items,
            serialRecords = records,
            allVouchers = allVouchers
        ).single()

        assertEquals(12.0, result.previousQuantity, 0.0001)
        assertEquals(5.0, result.transactionQuantity, 0.0001)
        assertEquals(7.0, result.resultingQuantity, 0.0001)
    }

    private fun line(quantity: Double, notes: String = "") = VoucherItem(
        voucherId = 10L,
        itemId = 7L,
        itemName = "ذخيرة تدريب",
        itemUnit = "حبة",
        quantity = quantity,
        serialSubUnit = "الفئة أ",
        notes = notes
    )

    private fun voucherWithItems(voucher: Voucher, line: VoucherItem) =
        VoucherWithItems(voucher, listOf(line.copy(voucherId = voucher.id)))

    private fun record(
        id: Long,
        inwardVoucherId: Long? = null,
        disbursedVoucherId: Long? = null,
        quantity: Int = 1
    ) = ItemUnitSerialRecord(
        id = id,
        warehouseId = 5L,
        itemId = 7L,
        unitIndex = id.toInt(),
        quantity = quantity,
        subUnit = "الفئة أ",
        inwardVoucherId = inwardVoucherId,
        disbursedVoucherId = disbursedVoucherId
    )
}
