package com.example.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.data.model.BackupRecord
import com.example.data.model.Beneficiary
import com.example.data.model.Item
import com.example.data.model.ItemCategory
import com.example.data.model.ItemStatus
import com.example.data.model.ItemUnit
import com.example.data.model.SmallerUnit
import com.example.data.model.StockAdjustmentLog
import com.example.data.model.Supplier
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemAssociation
import com.example.data.model.WarehouseParty
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.AmmunitionSubUnitCount
import com.example.data.model.WarehouseItemSerialPair
import com.example.data.model.WarehouseItemSerialSummary
import com.example.data.model.SerialSubUnit
import com.example.data.model.OperationAuditLog
import com.example.data.model.PersonnelRecord
import com.example.data.model.PersonnelLookupOption
import kotlinx.coroutines.flow.Flow

@Dao
interface WarehouseDao {
    @Query("SELECT * FROM warehouses ORDER BY name ASC")
    fun getAllWarehouses(): Flow<List<Warehouse>>

    @Query("SELECT * FROM warehouses ORDER BY name ASC")
    suspend fun getAllWarehousesList(): List<Warehouse>

    @Query("SELECT * FROM warehouses WHERE id = :id LIMIT 1")
    suspend fun getWarehouseById(id: Long): Warehouse?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWarehouse(warehouse: Warehouse): Long

    @Update
    suspend fun updateWarehouse(warehouse: Warehouse)

    @Delete
    suspend fun deleteWarehouse(warehouse: Warehouse)

    @Query("DELETE FROM warehouses WHERE id = :id")
    suspend fun deleteWarehouseById(id: Long)

    @Query("SELECT COUNT(*) FROM warehouses")
    suspend fun getCount(): Int

    @Query("DELETE FROM warehouses")
    suspend fun clearAll()
}

@Dao
interface ItemDao {
    @Query("SELECT * FROM items ORDER BY name COLLATE NOCASE ASC")
    fun getAllItems(): Flow<List<Item>>

    @Query("SELECT * FROM items ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllItemsList(): List<Item>

    @Query("SELECT * FROM items WHERE id = :id LIMIT 1")
    suspend fun getItemById(id: Long): Item?

    @Query("SELECT id FROM items WHERE LOWER(TRIM(category)) LIKE '%ذخائر%'")
    suspend fun getAmmunitionItemIds(): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItem(item: Item): Long

    @Update
    suspend fun updateItem(item: Item)

    @Delete
    suspend fun deleteItem(item: Item)

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun deleteItemById(id: Long)

    @Query("SELECT COUNT(*) FROM items")
    suspend fun getCount(): Int

    @Query("UPDATE items SET openingStock = 0.0")
    suspend fun clearOpeningStocks()

    @Query("DELETE FROM items")
    suspend fun clearAll()
}

@Dao
interface SupplierDao {
    @Query("SELECT * FROM suppliers ORDER BY name COLLATE NOCASE ASC")
    fun getAllSuppliers(): Flow<List<Supplier>>

    @Query("SELECT * FROM suppliers ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllSuppliersList(): List<Supplier>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSupplier(supplier: Supplier): Long

    @Update
    suspend fun updateSupplier(supplier: Supplier)

    @Delete
    suspend fun deleteSupplier(supplier: Supplier)

    @Query("SELECT COUNT(*) FROM vouchers WHERE supplierName = :supplierName")
    suspend fun getVouchersCountForSupplier(supplierName: String): Int

    @Query("DELETE FROM suppliers")
    suspend fun clearAll()
}

@Dao
interface WarehousePartyDao {
    @Query("SELECT * FROM warehouse_parties ORDER BY name COLLATE NOCASE ASC")
    fun getAllParties(): Flow<List<WarehouseParty>>

    @Query("SELECT * FROM warehouse_parties WHERE role = :role OR role = 'GENERAL' ORDER BY name COLLATE NOCASE ASC")
    fun getPartiesByRole(role: String): Flow<List<WarehouseParty>>

    @Query("SELECT * FROM warehouse_parties ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllPartiesList(): List<WarehouseParty>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertParty(party: WarehouseParty): Long

    @Update
    suspend fun updateParty(party: WarehouseParty)

    @Delete
    suspend fun deleteParty(party: WarehouseParty)

    @Query("SELECT COUNT(*) FROM vouchers WHERE receiverName = :name OR disburserName = :name")
    suspend fun getVouchersCountForParty(name: String): Int

    @Query("DELETE FROM warehouse_parties")
    suspend fun clearAll()
}

@Dao
interface ItemCategoryDao {
    @Query("SELECT * FROM item_categories ORDER BY name COLLATE NOCASE ASC")
    fun getAllCategories(): Flow<List<ItemCategory>>

    @Query("SELECT * FROM item_categories ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllCategoriesList(): List<ItemCategory>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategory(category: ItemCategory): Long

    @Update
    suspend fun updateCategory(category: ItemCategory)

    @Delete
    suspend fun deleteCategory(category: ItemCategory)

    @Query("SELECT COUNT(*) FROM items WHERE category = :name")
    suspend fun getItemsCountForCategory(name: String): Int

    @Query("SELECT COUNT(*) FROM voucher_items vi INNER JOIN items i ON vi.itemId = i.id WHERE i.category = :name")
    suspend fun getVoucherItemsCountForCategory(name: String): Int

    @Query("UPDATE items SET category = :newName WHERE category = :oldName")
    suspend fun cascadeRenameCategoryInItems(oldName: String, newName: String)

    @Query("DELETE FROM item_categories")
    suspend fun clearAll()
}

@Dao
interface ItemUnitDao {
    @Query("SELECT * FROM item_units ORDER BY name COLLATE NOCASE ASC")
    fun getAllUnits(): Flow<List<ItemUnit>>

    @Query("SELECT * FROM item_units ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllUnitsList(): List<ItemUnit>

    @Query("SELECT * FROM item_units WHERE id = :id LIMIT 1")
    suspend fun getUnitById(id: Long): ItemUnit?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUnit(unit: ItemUnit): Long

    @Update
    suspend fun updateUnit(unit: ItemUnit)

    @Delete
    suspend fun deleteUnit(unit: ItemUnit)

    @Query("SELECT COUNT(*) FROM items WHERE unit = :name OR packageUnit = :name OR mediumUnit = :name")
    suspend fun getItemsCountForUnit(name: String): Int

    @Query("SELECT COUNT(*) FROM voucher_items WHERE itemUnit = :name OR packageUnit = :name OR mediumUnit = :name")
    suspend fun getVoucherItemsCountForUnit(name: String): Int

    @Query("SELECT COUNT(*) FROM items WHERE packageUnit = :largeName")
    suspend fun getItemsCountForLargeUnit(largeName: String): Int

    @Query("SELECT COUNT(*) FROM voucher_items WHERE packageUnit = :largeName")
    suspend fun getVoucherItemsCountForLargeUnit(largeName: String): Int

    @Query("DELETE FROM item_units")
    suspend fun clearAll()
}

@Dao
interface SmallerUnitDao {
    @Query("SELECT * FROM smaller_units ORDER BY unitLevel ASC, name COLLATE NOCASE ASC")
    fun getAllSmallerUnits(): Flow<List<SmallerUnit>>

    @Query("SELECT * FROM smaller_units ORDER BY unitLevel ASC, name COLLATE NOCASE ASC")
    suspend fun getAllSmallerUnitsList(): List<SmallerUnit>

    @Query("SELECT * FROM smaller_units WHERE parentUnitId = :parentUnitId ORDER BY unitLevel ASC, name COLLATE NOCASE ASC")
    suspend fun getChildrenForParent(parentUnitId: Long): List<SmallerUnit>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSmallerUnit(unit: SmallerUnit): Long

    @Update
    suspend fun updateSmallerUnit(unit: SmallerUnit)

    @Delete
    suspend fun deleteSmallerUnit(unit: SmallerUnit)

    @Query("DELETE FROM smaller_units WHERE parentUnitId = :parentUnitId")
    suspend fun deleteChildrenForParent(parentUnitId: Long)

    @Query("SELECT COUNT(*) FROM items WHERE unit = :name OR mediumUnit = :name")
    suspend fun getItemsCountForSmallerUnit(name: String): Int

    @Query("SELECT COUNT(*) FROM voucher_items WHERE itemUnit = :name OR mediumUnit = :name")
    suspend fun getVoucherItemsCountForSmallerUnit(name: String): Int

    @Query("SELECT COUNT(*) FROM item_units WHERE smallerUnit = :name OR mediumUnit = :name")
    suspend fun getPackageUnitsCountForSmallerUnit(name: String): Int

    @Query("SELECT COUNT(*) FROM items WHERE packageUnit = :parentLargeName AND (unit = :childName OR mediumUnit = :childName)")
    suspend fun getItemsCountForScopedChildUnit(parentLargeName: String, childName: String): Int

    @Query("SELECT COUNT(*) FROM voucher_items WHERE packageUnit = :parentLargeName AND (itemUnit = :childName OR mediumUnit = :childName)")
    suspend fun getVoucherItemsCountForScopedChildUnit(parentLargeName: String, childName: String): Int

    @Query("UPDATE smaller_units SET parentUnitName = :newParentName WHERE parentUnitId = :parentUnitId OR parentUnitName = :oldParentName")
    suspend fun cascadeRenameParentInChildren(parentUnitId: Long, oldParentName: String, newParentName: String)

    @Query("UPDATE item_units SET smallerUnit = :newName, smallerUnitCapacity = :newCapacity WHERE smallerUnit = :oldName")
    suspend fun cascadeRenameSmallerUnitInPackageUnits(oldName: String, newName: String, newCapacity: Double)

    @Query("DELETE FROM smaller_units")
    suspend fun clearAll()
}

@Dao
interface ItemStatusDao {
    @Query("SELECT * FROM item_statuses ORDER BY id ASC")
    fun getAllStatuses(): Flow<List<ItemStatus>>

    @Query("SELECT * FROM item_statuses ORDER BY id ASC")
    suspend fun getAllStatusesList(): List<ItemStatus>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStatus(status: ItemStatus): Long

    @Update
    suspend fun updateStatus(status: ItemStatus)

    @Delete
    suspend fun deleteStatus(status: ItemStatus)

    @Query("SELECT COUNT(*) FROM item_unit_serials WHERE status = :statusName")
    suspend fun getSerialsCountForStatus(statusName: String): Int

    @Query("SELECT COUNT(*) FROM voucher_items WHERE itemStatus = :statusName")
    suspend fun getVoucherItemsCountForStatus(statusName: String): Int

    @Query("DELETE FROM item_statuses")
    suspend fun clearAll()
}

@Dao
interface BeneficiaryDao {
    @Query("SELECT * FROM beneficiaries ORDER BY name COLLATE NOCASE ASC")
    fun getAllBeneficiaries(): Flow<List<Beneficiary>>

    @Query("SELECT * FROM beneficiaries ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllBeneficiariesList(): List<Beneficiary>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBeneficiary(beneficiary: Beneficiary): Long

    @Update
    suspend fun updateBeneficiary(beneficiary: Beneficiary)

    @Delete
    suspend fun deleteBeneficiary(beneficiary: Beneficiary)

    @Query("SELECT COUNT(*) FROM vouchers WHERE beneficiaryName = :name OR beneficiaryId = :id")
    suspend fun getVouchersCountForBeneficiary(name: String, id: Long): Int

    @Query("DELETE FROM beneficiaries")
    suspend fun clearAll()
}

@Dao
interface WarehouseItemAssociationDao {
    @Query("SELECT * FROM warehouse_items WHERE warehouseId = :warehouseId AND isRemoved = 0")
    fun getActiveAssociationsForWarehouse(warehouseId: Long): Flow<List<WarehouseItemAssociation>>

    @Query("SELECT * FROM warehouse_items")
    fun getAllAssociations(): Flow<List<WarehouseItemAssociation>>

    @Query("SELECT * FROM warehouse_items")
    suspend fun getAllAssociationsList(): List<WarehouseItemAssociation>

    @Query("SELECT * FROM warehouse_items WHERE warehouseId IN (:warehouseIds) AND itemId IN (:itemIds)")
    suspend fun getAssociationsForWarehouseItems(warehouseIds: List<Long>, itemIds: List<Long>): List<WarehouseItemAssociation>

    @Query("SELECT * FROM warehouse_items WHERE warehouseId = :warehouseId AND itemId = :itemId LIMIT 1")
    suspend fun getAssociation(warehouseId: Long, itemId: Long): WarehouseItemAssociation?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAssociation(association: WarehouseItemAssociation)

    @Query("UPDATE warehouse_items SET isRemoved = 1 WHERE warehouseId = :warehouseId AND itemId = :itemId")
    suspend fun markItemRemoved(warehouseId: Long, itemId: Long)

    @Query("UPDATE warehouse_items SET isRemoved = 1 WHERE itemId = :itemId")
    suspend fun markItemRemovedFromAllWarehouses(itemId: Long)

    @Query("DELETE FROM warehouse_items WHERE warehouseId = :warehouseId AND itemId = :itemId")
    suspend fun deleteAssociation(warehouseId: Long, itemId: Long)

    @Query("DELETE FROM warehouse_items WHERE warehouseId = :warehouseId")
    suspend fun deleteAssociationsForWarehouse(warehouseId: Long)

    @Query("DELETE FROM warehouse_items")
    suspend fun clearAll()
}

@Dao
interface StockAdjustmentDao {
    @Query("SELECT * FROM stock_adjustments WHERE warehouseId = :wId AND itemId = :iId ORDER BY adjustedAt DESC")
    fun getLogsForItemInWarehouse(wId: Long, iId: Long): Flow<List<StockAdjustmentLog>>

    @Query("SELECT * FROM stock_adjustments WHERE warehouseId = :wId ORDER BY adjustedAt DESC")
    fun getLogsForWarehouse(wId: Long): Flow<List<StockAdjustmentLog>>

    @Query("SELECT * FROM stock_adjustments ORDER BY adjustedAt DESC")
    fun getAllLogsFlow(): Flow<List<StockAdjustmentLog>>

    @Query("SELECT * FROM stock_adjustments ORDER BY adjustedAt DESC")
    suspend fun getAllLogs(): List<StockAdjustmentLog>

    @Query("SELECT * FROM stock_adjustments WHERE id = :id LIMIT 1")
    suspend fun getLogById(id: Long): StockAdjustmentLog?

    @Query("SELECT * FROM stock_adjustments WHERE warehouseId = :warehouseId AND itemId = :itemId ORDER BY adjustedAt DESC LIMIT 1")
    suspend fun getLatestLogForWarehouseItem(warehouseId: Long, itemId: Long): StockAdjustmentLog?

    @Query("SELECT * FROM stock_adjustments WHERE id IN (:ids)")
    suspend fun getLogsByIds(ids: List<Long>): List<StockAdjustmentLog>

    @Query("SELECT * FROM stock_adjustments WHERE warehouseId IN (:warehouseIds) AND itemId IN (:itemIds) ORDER BY adjustedAt DESC")
    suspend fun getLogsForWarehouseItems(warehouseIds: List<Long>, itemIds: List<Long>): List<StockAdjustmentLog>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: StockAdjustmentLog): Long

    @Update
    suspend fun updateLog(log: StockAdjustmentLog)

    @Query("DELETE FROM stock_adjustments WHERE id = :id")
    suspend fun deleteLogById(id: Long)

    @Query("DELETE FROM stock_adjustments WHERE warehouseId = :warehouseId")
    suspend fun deleteLogsForWarehouse(warehouseId: Long)

    @Query("DELETE FROM stock_adjustments")
    suspend fun clearAll()
}

data class VoucherWithItems(
    @androidx.room.Embedded val voucher: Voucher,
    @androidx.room.Relation(
        parentColumn = "id",
        entityColumn = "voucherId"
    )
    val items: List<VoucherItem>
)

@Dao
interface VoucherDao {
    @Transaction
    @Query("SELECT * FROM vouchers ORDER BY date DESC, id DESC")
    fun getAllVouchersWithItems(): Flow<List<VoucherWithItems>>

    @Transaction
    @Query("SELECT * FROM vouchers WHERE voucherType = :type ORDER BY date DESC, id DESC")
    fun getVouchersByTypeWithItems(type: String): Flow<List<VoucherWithItems>>

    @Transaction
    @Query("SELECT * FROM vouchers ORDER BY date DESC, id DESC")
    suspend fun getAllVouchersWithItemsList(): List<VoucherWithItems>

    @Transaction
    @Query("SELECT * FROM vouchers WHERE id = :id LIMIT 1")
    suspend fun getVoucherById(id: Long): VoucherWithItems?

    @Query("""
        SELECT COALESCE(SUM(
            CASE
                WHEN v.voucherType = 'INWARD' AND v.destinationWarehouseId = :warehouseId THEN vi.quantity
                WHEN v.voucherType = 'TRANSFER' AND v.destinationWarehouseId = :warehouseId THEN vi.quantity
                WHEN v.voucherType = 'TRANSFER' AND v.sourceWarehouseId = :warehouseId THEN -vi.quantity
                WHEN v.voucherType = 'DISBURSEMENT' AND v.sourceWarehouseId = :warehouseId THEN -vi.quantity
                ELSE 0.0
            END
        ), 0.0)
        FROM voucher_items AS vi
        INNER JOIN vouchers AS v ON v.id = vi.voucherId
        WHERE vi.itemId = :itemId
          AND NOT (
              v.voucherNumber LIKE 'ADJ-%'
              OR v.notes LIKE 'تعديل رصيد:%'
              OR v.supplierName = 'تسوية جردية للمخزون'
          )
          AND (CASE WHEN v.createdAt > 0 THEN v.createdAt ELSE v.date END) > :afterTimestamp
          AND (v.sourceWarehouseId = :warehouseId OR v.destinationWarehouseId = :warehouseId)
    """)
    suspend fun getNetMovementForWarehouseItemAfter(
        warehouseId: Long,
        itemId: Long,
        afterTimestamp: Long
    ): Double

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVoucher(voucher: Voucher): Long

    @Update
    suspend fun updateVoucher(voucher: Voucher)

    @Delete
    suspend fun deleteVoucher(voucher: Voucher)

    @Query("DELETE FROM vouchers WHERE id = :id")
    suspend fun deleteVoucherById(id: Long)

    @Query("SELECT id FROM vouchers WHERE sourceWarehouseId = :warehouseId OR destinationWarehouseId = :warehouseId OR numberingWarehouseId = :warehouseId")
    suspend fun getVoucherIdsForWarehouse(warehouseId: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVoucherItems(items: List<VoucherItem>)

    @Query("DELETE FROM voucher_items WHERE voucherId = :voucherId")
    suspend fun deleteVoucherItemsByVoucherId(voucherId: Long)

    @Query("SELECT COUNT(*) FROM voucher_items WHERE itemId = :itemId")
    suspend fun getVoucherItemsCountByItemId(itemId: Long): Int

    @Query("SELECT * FROM voucher_items")
    suspend fun getAllVoucherItems(): List<VoucherItem>

    @Query("SELECT * FROM vouchers")
    suspend fun getAllVouchers(): List<Voucher>

    @Query("SELECT MAX(id) FROM vouchers WHERE voucherType = :type")
    suspend fun getMaxVoucherIdForType(type: String): Long?

    @Query("SELECT COUNT(*) FROM vouchers WHERE voucherType = :type")
    suspend fun getVoucherCountForType(type: String): Int

    @Query("SELECT COUNT(*) FROM vouchers WHERE voucherType = :type AND numberingWarehouseId = :warehouseId")
    suspend fun getVoucherCountForTypeAndWarehouse(type: String, warehouseId: Long): Int

    @Query("SELECT voucherNumber FROM vouchers WHERE voucherType = :type AND numberingWarehouseId = :warehouseId")
    suspend fun getVoucherNumbersForTypeAndWarehouse(type: String, warehouseId: Long): List<String>

    @Query("SELECT voucherNumber FROM vouchers WHERE voucherType = :type")
    suspend fun getVoucherNumbersForType(type: String): List<String>

    @Query("UPDATE vouchers SET attachmentUri = NULL, attachmentType = NULL WHERE id = :voucherId")
    suspend fun removeAttachment(voucherId: Long)

    @Query("DELETE FROM voucher_items")
    suspend fun clearAllVoucherItems()

    @Query("DELETE FROM vouchers")
    suspend fun clearAllVouchers()
}

@Dao
interface BackupDao {
    @Query("SELECT * FROM backups ORDER BY timestamp DESC")
    fun getAllBackups(): Flow<List<BackupRecord>>

    @Query("SELECT * FROM backups WHERE isCloud = 1 ORDER BY timestamp DESC")
    fun getCloudBackups(): Flow<List<BackupRecord>>

    @Query("SELECT * FROM backups WHERE isCloud = 0 ORDER BY timestamp DESC")
    fun getLocalBackups(): Flow<List<BackupRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackup(backup: BackupRecord): Long

    @Delete
    suspend fun deleteBackup(backup: BackupRecord)

    @Query("UPDATE backups SET name = :newName WHERE id = :id")
    suspend fun renameBackup(id: Long, newName: String)

    @Query("DELETE FROM backups WHERE id = :id")
    suspend fun deleteBackupById(id: Long)

    @Query("DELETE FROM backups")
    suspend fun clearAll()
}

@Dao
interface ItemUnitSerialDao {
    @Query("SELECT * FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId AND disbursedVoucherId IS NULL AND isExcluded = 0 ORDER BY unitIndex ASC")
    fun getSerialsForWarehouseItem(warehouseId: Long, itemId: Long): Flow<List<ItemUnitSerialRecord>>

    @Query("SELECT * FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId AND disbursedVoucherId IS NULL AND isExcluded = 0 ORDER BY unitIndex ASC")
    suspend fun getSerialsList(warehouseId: Long, itemId: Long): List<ItemUnitSerialRecord>

    @Query("SELECT COUNT(*) FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId AND disbursedVoucherId IS NULL AND isExcluded = 0")
    suspend fun getActiveSerialCount(warehouseId: Long, itemId: Long): Int

    @Query("""
        SELECT COUNT(*) FROM item_unit_serials
        WHERE warehouseId = :warehouseId AND itemId = :itemId
          AND disbursedVoucherId IS NULL AND isExcluded = 0
          AND (
            (:subUnit = '' AND TRIM(subUnit) = '')
            OR LOWER(TRIM(subUnit)) = LOWER(TRIM(:subUnit))
          )
    """)
    suspend fun getActiveSerialCountForSubUnit(
        warehouseId: Long,
        itemId: Long,
        subUnit: String
    ): Int

    @Query("""
        SELECT * FROM item_unit_serials
        WHERE warehouseId = :warehouseId AND itemId = :itemId
          AND disbursedVoucherId IS NULL AND isExcluded = 0
          AND (
            (:subUnit = '' AND TRIM(subUnit) = '')
            OR LOWER(TRIM(subUnit)) = LOWER(TRIM(:subUnit))
          )
        ORDER BY unitIndex DESC, id DESC
        LIMIT :limit
    """)
    suspend fun getLatestActiveSerialsForSubUnit(
        warehouseId: Long,
        itemId: Long,
        subUnit: String,
        limit: Int
    ): List<ItemUnitSerialRecord>

    @Query("DELETE FROM item_unit_serials WHERE id IN (:ids)")
    suspend fun deleteSerialsByIds(ids: List<Long>): Int

    @Query("SELECT * FROM item_unit_serials WHERE warehouseId = :warehouseId AND disbursedVoucherId IS NULL AND isExcluded = 0 ORDER BY unitIndex ASC")
    suspend fun getAllSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord>

    @Query("""
        SELECT s.* FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        WHERE s.warehouseId = :warehouseId
          AND LOWER(TRIM(i.category)) NOT LIKE '%ذخائر%'
        ORDER BY s.itemId ASC, s.unitIndex ASC, s.id ASC
    """)
    suspend fun getNonAmmunitionSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord>

    @Query("""
        SELECT * FROM item_unit_serials
        WHERE warehouseId = :warehouseId
          AND itemId IN (:itemIds)
          AND disbursedVoucherId IS NULL
          AND isExcluded = 0
        ORDER BY itemId ASC, unitIndex ASC, id ASC
    """)
    suspend fun getSerialsForWarehouseItems(
        warehouseId: Long,
        itemIds: List<Long>
    ): List<ItemUnitSerialRecord>

    @Query("SELECT MAX(unitIndex) FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId")
    suspend fun getMaxUnitIndex(warehouseId: Long, itemId: Long): Int?

    @Query("SELECT * FROM item_unit_serials WHERE id = :id LIMIT 1")
    suspend fun getSerialById(id: Long): ItemUnitSerialRecord?

    @Query("SELECT * FROM item_unit_serials WHERE id IN (:ids)")
    suspend fun getSerialsByIds(ids: List<Long>): List<ItemUnitSerialRecord>

    @Query("""
        SELECT s.* FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        INNER JOIN warehouses AS w ON w.id = s.warehouseId
        LEFT JOIN warehouse_items AS wi
            ON wi.warehouseId = s.warehouseId AND wi.itemId = s.itemId
        WHERE s.itemId IN (:itemIds)
          AND UPPER(TRIM(s.serialNumber)) IN (:normalizedSerialNumbers)
          AND TRIM(s.serialNumber) != ''
          AND s.disbursedVoucherId IS NULL
          AND s.isExcluded = 0
          AND COALESCE(wi.isRemoved, 0) = 0
    """)
    suspend fun getLiveUndisbursedSerialsForNumbers(
        itemIds: List<Long>,
        normalizedSerialNumbers: List<String>
    ): List<ItemUnitSerialRecord>

    @Query("SELECT * FROM item_unit_serials WHERE inwardVoucherId = :voucherId ORDER BY warehouseId, itemId, unitIndex ASC")
    suspend fun getSerialsCreatedByInwardVoucher(voucherId: Long): List<ItemUnitSerialRecord>

    @Query("DELETE FROM item_unit_serials WHERE inwardVoucherId = :voucherId")
    suspend fun deleteSerialsCreatedByInwardVoucher(voucherId: Long): Int

    @Query("SELECT * FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId AND isExcluded = 1 ORDER BY unitIndex ASC")
    suspend fun getExcludedSerialsList(warehouseId: Long, itemId: Long): List<ItemUnitSerialRecord>

    @Query("SELECT * FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId ORDER BY unitIndex ASC, id ASC")
    suspend fun getAllSerialsForWarehouseItem(warehouseId: Long, itemId: Long): List<ItemUnitSerialRecord>

    @Query("""
        SELECT COALESCE(SUM(s.quantity), 0)
        FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        WHERE s.warehouseId = :warehouseId
          AND s.itemId = :itemId
          AND s.disbursedVoucherId IS NULL
          AND s.isExcluded = 0
          AND LOWER(TRIM(i.category)) LIKE '%ذخائر%'
          AND (
            (:subUnit = '' AND TRIM(s.subUnit) = '')
            OR LOWER(TRIM(s.subUnit)) = LOWER(TRIM(:subUnit))
          )
    """)
    suspend fun getAmmunitionQuantityForSubUnit(
        warehouseId: Long,
        itemId: Long,
        subUnit: String
    ): Int

    @Query("DELETE FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId")
    suspend fun deleteAllSerialsForWarehouseItem(warehouseId: Long, itemId: Long)

    @Query("SELECT * FROM item_unit_serials WHERE warehouseId = :warehouseId AND isExcluded = 1 ORDER BY itemId, unitIndex ASC")
    suspend fun getAllExcludedSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord>

    @Query("DELETE FROM item_unit_serials WHERE id = :id")
    suspend fun deleteSerialById(id: Long): Int

    @Query("DELETE FROM item_unit_serials WHERE warehouseId = :warehouseId")
    suspend fun deleteSerialsForWarehouse(warehouseId: Long)

    @Query("UPDATE item_unit_serials SET disbursedVoucherId = :voucherId, updatedAt = :updatedAt WHERE id IN (:ids)")
    suspend fun markSerialsDisbursed(ids: List<Long>, voucherId: Long, updatedAt: Long)

    @Query("UPDATE item_unit_serials SET disbursedVoucherId = NULL, updatedAt = :updatedAt WHERE disbursedVoucherId = :voucherId")
    suspend fun restoreSerialsForVoucher(voucherId: Long, updatedAt: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateSerial(serialRecord: ItemUnitSerialRecord): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateSerials(serials: List<ItemUnitSerialRecord>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSerialsIfAbsent(serials: List<ItemUnitSerialRecord>): List<Long>

    @Query("SELECT * FROM item_unit_serials WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getSerialsBatchAfterId(afterId: Long, limit: Int): List<ItemUnitSerialRecord>

    @Query("SELECT * FROM item_unit_serials ORDER BY warehouseId, itemId, unitIndex ASC")
    suspend fun getAllSerialsList(): List<ItemUnitSerialRecord>

    @Query("UPDATE item_unit_serials SET serialNumber = :serialNumber, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateSerialNumberById(id: Long, serialNumber: String, updatedAt: Long): Int

    @Query("SELECT * FROM item_unit_serials ORDER BY warehouseId, itemId, unitIndex ASC")
    fun observeAllSerials(): Flow<List<ItemUnitSerialRecord>>

    @Query("""
        SELECT DISTINCT warehouseId AS warehouseId, itemId AS itemId
        FROM item_unit_serials
        WHERE disbursedVoucherId IS NULL AND isExcluded = 0
        ORDER BY warehouseId ASC, itemId ASC
    """)
    fun observeActiveSerialPairs(): Flow<List<WarehouseItemSerialPair>>

    @Query("""
        SELECT
            s.warehouseId AS warehouseId,
            s.itemId AS itemId,
            TRIM(s.subUnit) AS subUnit,
            COALESCE(NULLIF(TRIM(s.status), ''), 'موجود') AS status,
            s.isExcluded AS isExcluded,
            COALESCE(NULLIF(TRIM(s.fuelTypeOverride), ''), '') AS fuelTypeOverride,
            SUM(s.quantity) AS totalCount,
            COALESCE(SUM(s.quantity * COALESCE(s.fuelTankCapacityOverride, i.fuelTankCapacity, 0.0)), 0.0) AS fuelCapacityTotal
        FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        WHERE s.disbursedVoucherId IS NULL
        GROUP BY
            s.warehouseId,
            s.itemId,
            TRIM(s.subUnit),
            COALESCE(NULLIF(TRIM(s.status), ''), 'موجود'),
            s.isExcluded,
            COALESCE(NULLIF(TRIM(s.fuelTypeOverride), ''), '')
        ORDER BY s.warehouseId ASC, s.itemId ASC, TRIM(s.subUnit) ASC
    """)
    fun observeWarehouseItemSerialSummaries(): Flow<List<WarehouseItemSerialSummary>>


    @Query("""
        SELECT s.* FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        WHERE s.warehouseId = :warehouseId
          AND s.itemId IN (:itemIds)
          AND s.disbursedVoucherId IS NULL
          AND s.isExcluded = :isExcluded
          AND LOWER(TRIM(i.category)) NOT LIKE '%ذخائر%'
        ORDER BY s.itemId ASC, s.unitIndex ASC
    """)
    fun observeSerialsForWarehouseItems(
        warehouseId: Long,
        itemIds: List<Long>,
        isExcluded: Boolean
    ): Flow<List<ItemUnitSerialRecord>>

    @Query("""
        SELECT * FROM item_unit_serials
        WHERE warehouseId IN (:warehouseIds)
        ORDER BY warehouseId ASC, itemId ASC, unitIndex ASC
    """)
    fun observeSerialsForWarehouses(warehouseIds: List<Long>): Flow<List<ItemUnitSerialRecord>>

    @Query("""
        SELECT DISTINCT TRIM(s.subUnit)
        FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        WHERE s.warehouseId = :warehouseId
          AND LOWER(TRIM(i.category)) LIKE '%ذخائر%'
          AND TRIM(s.subUnit) != ''
        ORDER BY TRIM(s.subUnit) ASC
    """)
    suspend fun getAmmunitionSubUnitsForWarehouse(warehouseId: Long): List<String>

    @Query("""
        SELECT
            s.itemId AS itemId,
            TRIM(s.subUnit) AS subUnit,
            s.isExcluded AS isExcluded,
            SUM(s.quantity) AS totalCount
        FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        WHERE s.warehouseId = :warehouseId
          AND s.itemId IN (:itemIds)
          AND s.disbursedVoucherId IS NULL
          AND LOWER(TRIM(i.category)) LIKE '%ذخائر%'
        GROUP BY s.itemId, TRIM(s.subUnit), s.isExcluded
        ORDER BY s.itemId ASC, TRIM(s.subUnit) ASC
    """)
    fun observeAmmunitionSubUnitCounts(
        warehouseId: Long,
        itemIds: List<Long>
    ): Flow<List<AmmunitionSubUnitCount>>

    @Query("""
        SELECT s.* FROM item_unit_serials AS s
        INNER JOIN items AS i ON i.id = s.itemId
        WHERE s.warehouseId = :warehouseId
          AND s.itemId IN (:itemIds)
          AND s.disbursedVoucherId IS NULL
          AND s.isExcluded = :isExcluded
          AND LOWER(TRIM(i.category)) LIKE '%ذخائر%'
          AND (
            (:subUnit = '' AND TRIM(s.subUnit) = '')
            OR LOWER(TRIM(s.subUnit)) = LOWER(TRIM(:subUnit))
          )
        ORDER BY s.itemId ASC, s.unitIndex DESC, s.id DESC
    """)
    suspend fun getAmmunitionSerialsForSubUnit(
        warehouseId: Long,
        itemIds: List<Long>,
        subUnit: String,
        isExcluded: Boolean
    ): List<ItemUnitSerialRecord>

    @Query("""
        SELECT * FROM item_unit_serials
        WHERE warehouseId = :warehouseId
          AND itemId IN (:itemIds)
          AND isExcluded = 1
          AND disbursedVoucherId IS NULL
        ORDER BY itemId ASC, unitIndex ASC, id ASC
    """)
    suspend fun getExcludedSerialsForWarehouseItems(
        warehouseId: Long,
        itemIds: List<Long>
    ): List<ItemUnitSerialRecord>

    @Query("DELETE FROM item_unit_serials WHERE warehouseId = :warehouseId AND itemId = :itemId AND disbursedVoucherId IS NULL AND isExcluded = 0 AND unitIndex > :newCount")
    suspend fun deleteSerialsBeyondCount(warehouseId: Long, itemId: Long, newCount: Int)

    @Query("DELETE FROM item_unit_serials")
    suspend fun clearAll()
}



@Dao
interface SerialSubUnitDao {
    @Query("SELECT * FROM serial_sub_units ORDER BY name COLLATE NOCASE ASC")
    fun getAll(): Flow<List<SerialSubUnit>>

    @Query("SELECT * FROM serial_sub_units ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllList(): List<SerialSubUnit>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(unit: SerialSubUnit): Long

    @Update
    suspend fun update(unit: SerialSubUnit)

    @Delete
    suspend fun delete(unit: SerialSubUnit)

    @Query("DELETE FROM serial_sub_units WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM serial_sub_units")
    suspend fun clearAll()
}


@Dao
interface PersonnelRecordDao {
    @Query("SELECT * FROM personnel_records WHERE warehouseId = :warehouseId ORDER BY personNumber COLLATE NOCASE ASC")
    fun getForWarehouse(warehouseId: Long): Flow<List<PersonnelRecord>>

    @Query("SELECT * FROM personnel_records WHERE warehouseId = :warehouseId ORDER BY personNumber COLLATE NOCASE ASC")
    suspend fun getForWarehouseList(warehouseId: Long): List<PersonnelRecord>

    @Query("SELECT * FROM personnel_records ORDER BY warehouseId, personNumber COLLATE NOCASE ASC")
    fun getAll(): Flow<List<PersonnelRecord>>

    @Query("SELECT * FROM personnel_records ORDER BY warehouseId, personNumber COLLATE NOCASE ASC")
    suspend fun getAllList(): List<PersonnelRecord>

    @Query("SELECT * FROM personnel_records WHERE warehouseId = :warehouseId AND personNumber = :personNumber COLLATE NOCASE LIMIT 1")
    suspend fun getByPersonNumber(warehouseId: Long, personNumber: String): PersonnelRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: PersonnelRecord): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(records: List<PersonnelRecord>)

    @Update
    suspend fun update(record: PersonnelRecord)

    @Query("DELETE FROM personnel_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM personnel_records WHERE warehouseId = :warehouseId AND id IN (:ids)")
    suspend fun deleteByIds(warehouseId: Long, ids: List<Long>): Int

    @Query("DELETE FROM personnel_records WHERE warehouseId = :warehouseId")
    suspend fun deleteForWarehouse(warehouseId: Long)

    @Query("DELETE FROM personnel_records")
    suspend fun clearAll()
}

@Dao
interface PersonnelLookupOptionDao {
    @Query("SELECT * FROM personnel_lookup_options WHERE warehouseId = :warehouseId ORDER BY optionType, name COLLATE NOCASE")
    fun getForWarehouse(warehouseId: Long): Flow<List<PersonnelLookupOption>>

    @Query("SELECT * FROM personnel_lookup_options ORDER BY warehouseId, optionType, name COLLATE NOCASE")
    fun getAll(): Flow<List<PersonnelLookupOption>>

    @Query("SELECT * FROM personnel_lookup_options WHERE warehouseId = :warehouseId ORDER BY optionType, name COLLATE NOCASE")
    suspend fun getForWarehouseList(warehouseId: Long): List<PersonnelLookupOption>

    @Query("SELECT * FROM personnel_lookup_options")
    suspend fun getAllList(): List<PersonnelLookupOption>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(option: PersonnelLookupOption): Long

    @Update
    suspend fun update(option: PersonnelLookupOption)

    @Query("DELETE FROM personnel_lookup_options WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM personnel_lookup_options WHERE warehouseId = :warehouseId")
    suspend fun deleteForWarehouse(warehouseId: Long)

    @Query("DELETE FROM personnel_lookup_options")
    suspend fun clearAll()
}

@Dao
interface OperationAuditLogDao {
    @Query("SELECT * FROM operation_audit_logs ORDER BY timestamp DESC")
    fun getAll(): Flow<List<OperationAuditLog>>

    @Query("SELECT * FROM operation_audit_logs")
    suspend fun getAllList(): List<OperationAuditLog>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: OperationAuditLog): Long

    @Query("DELETE FROM operation_audit_logs WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM operation_audit_logs")
    suspend fun clearAll()
}
