package com.example.util

import com.example.data.dao.VoucherWithItems
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType

/**
 * Historical sub-unit quantities for an ammunition inward/disbursement voucher.
 *
 * Serial rows keep the voucher that created or disbursed each unit. Reversing
 * later movements from the current rows reconstructs the balance immediately
 * before this voucher without adding mutable stock snapshots to voucher items.
 */
data class AmmunitionVoucherLineSummary(
    val itemId: Long,
    val itemName: String,
    val itemUnit: String,
    val subUnit: String,
    val previousQuantity: Double,
    val transactionQuantity: Double,
    val resultingQuantity: Double,
    val notes: String
)

internal fun buildAmmunitionVoucherLineSummaries(
    voucher: Voucher,
    lineItems: List<VoucherItem>,
    serialRecords: List<ItemUnitSerialRecord>,
    allVouchers: List<VoucherWithItems>
): List<AmmunitionVoucherLineSummary> {
    val warehouseId = when (voucher.voucherType) {
        VoucherType.INWARD -> voucher.destinationWarehouseId
        VoucherType.DISBURSEMENT -> voucher.sourceWarehouseId
        VoucherType.TRANSFER -> null
    } ?: return emptyList()

    if (voucher.voucherType == VoucherType.TRANSFER || lineItems.isEmpty()) return emptyList()

    fun normalizeSubUnit(value: String): String = value.trim().ifBlank { "بدون وحدة" }

    return lineItems
        .groupBy { it.itemId to normalizeSubUnit(it.serialSubUnit) }
        .map { (key, groupedLines) ->
            val (itemId, subUnit) = key
            val transactionQuantity = groupedLines.sumOf { it.quantity }
            val matchingRecords = serialRecords.filter { record ->
                record.warehouseId == warehouseId &&
                    record.itemId == itemId &&
                    normalizeSubUnit(record.subUnit).equals(subUnit, ignoreCase = true) &&
                    !record.isExcluded
            }

            // Ammunition is stored in quantity batches; one row can represent many rounds.
            val activeNow = matchingRecords
                .asSequence()
                .filter { it.disbursedVoucherId == null }
                .sumOf { it.quantity.coerceAtLeast(0) }
                .toDouble()
            fun laterQuantity(
                type: VoucherType,
                sourceId: Long?,
                destinationId: Long?
            ): Double = allVouchers.asSequence()
                .filter { it.voucher.id != voucher.id }
                .filter { !it.voucher.isStockAdjustment && it.voucher.voucherType == type }
                .filter {
                    val createdAt = it.voucher.createdAt.takeIf { value -> value > 0L } ?: it.voucher.date
                    val currentCreatedAt = voucher.createdAt.takeIf { value -> value > 0L } ?: voucher.date
                    createdAt > currentCreatedAt
                }
                .filter {
                    when (type) {
                        VoucherType.INWARD -> destinationId != null && it.voucher.destinationWarehouseId == destinationId
                        VoucherType.DISBURSEMENT -> sourceId != null && it.voucher.sourceWarehouseId == sourceId
                        VoucherType.TRANSFER ->
                            (sourceId != null && it.voucher.sourceWarehouseId == sourceId) ||
                                (destinationId != null && it.voucher.destinationWarehouseId == destinationId)
                    }
                }
                .sumOf { laterVoucher ->
                    laterVoucher.items.asSequence()
                        .filter { line ->
                            line.itemId == itemId &&
                                normalizeSubUnit(line.serialSubUnit).equals(subUnit, ignoreCase = true)
                        }
                        .sumOf { it.quantity }
                }

            val laterDisbursements = laterQuantity(
                type = VoucherType.DISBURSEMENT,
                sourceId = warehouseId,
                destinationId = null
            )
            val laterReceipts = laterQuantity(
                type = VoucherType.INWARD,
                sourceId = null,
                destinationId = warehouseId
            )
            val laterTransfersOut = laterQuantity(
                type = VoucherType.TRANSFER,
                sourceId = warehouseId,
                destinationId = null
            )
            val laterTransfersIn = allVouchers.asSequence()
                .filter { it.voucher.id != voucher.id }
                .filter { !it.voucher.isStockAdjustment && it.voucher.voucherType == VoucherType.TRANSFER }
                .filter { it.voucher.destinationWarehouseId == warehouseId }
                .filter {
                    val createdAt = it.voucher.createdAt.takeIf { value -> value > 0L } ?: it.voucher.date
                    val currentCreatedAt = voucher.createdAt.takeIf { value -> value > 0L } ?: voucher.date
                    createdAt > currentCreatedAt
                }
                .sumOf { laterVoucher ->
                    laterVoucher.items.asSequence()
                        .filter { line ->
                            line.itemId == itemId &&
                                normalizeSubUnit(line.serialSubUnit).equals(subUnit, ignoreCase = true)
                        }
                        .sumOf { it.quantity }
                }

            // Undo all movements after this voucher, then undo this voucher itself.
            val stockImmediatelyAfterVoucher = activeNow +
                laterDisbursements + laterTransfersOut -
                laterReceipts - laterTransfersIn
            val previousQuantity = when (voucher.voucherType) {
                VoucherType.INWARD -> stockImmediatelyAfterVoucher - transactionQuantity
                VoucherType.DISBURSEMENT -> stockImmediatelyAfterVoucher + transactionQuantity
                VoucherType.TRANSFER -> 0.0
            }.coerceAtLeast(0.0)

            val resultingQuantity = when (voucher.voucherType) {
                VoucherType.INWARD -> previousQuantity + transactionQuantity
                VoucherType.DISBURSEMENT -> (previousQuantity - transactionQuantity).coerceAtLeast(0.0)
                VoucherType.TRANSFER -> previousQuantity
            }

            AmmunitionVoucherLineSummary(
                itemId = itemId,
                itemName = groupedLines.first().itemName,
                itemUnit = groupedLines.first().itemUnit,
                subUnit = subUnit,
                previousQuantity = previousQuantity,
                transactionQuantity = transactionQuantity,
                resultingQuantity = resultingQuantity,
                notes = groupedLines.map { it.notes.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(" • ")
            )
        }
        .sortedWith(compareBy<AmmunitionVoucherLineSummary> { it.itemName.lowercase() }.thenBy { it.subUnit.lowercase() })
}
