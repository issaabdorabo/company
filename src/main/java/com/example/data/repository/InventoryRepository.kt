package com.example.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.data.cloud.CloudEntityRecord
import com.example.data.cloud.CloudEntityUpsert
import com.example.data.dao.VoucherWithItems
import com.example.data.database.AppDatabase
import com.example.data.model.BackupRecord
import com.example.data.model.Beneficiary
import com.example.data.model.Item
import com.example.data.model.ItemCategory
import com.example.data.model.ItemStatus
import com.example.data.model.ItemStockInfo
import com.example.data.model.ItemUnit
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.AmmunitionSubUnitCount
import com.example.data.model.WarehouseItemSerialPair
import com.example.data.model.WarehouseItemSerialSummary
import com.example.data.model.DuplicateSerialEntry
import com.example.data.model.DuplicateSerialGroup
import com.example.data.model.SerialSubUnit
import com.example.data.model.OperationAuditLog
import com.example.data.model.PersonnelRecord
import com.example.data.model.PersonnelLookupOption
import com.example.data.model.PERSONNEL_WAREHOUSE_NAME
import com.example.data.model.SmallerUnit
import com.example.data.model.StockAdjustmentLog
import com.example.data.model.Supplier
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemAssociation
import com.example.data.model.WarehouseItemStock
import com.example.data.model.WarehouseParty
import com.example.data.model.WarehouseStockSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.ceil

private const val BACKUP_STOCK_BASELINE_PREFIX = "__BACKUP_STOCK_BASELINE__"

data class SerialUnitReconciliationResult(
    val records: List<ItemUnitSerialRecord>,
    val deletedRecords: List<ItemUnitSerialRecord>,
    val changed: Boolean
)

data class WarehouseStockAdjustmentResult(
    val voucherId: Long?,
    val previousQuantity: Double
)

data class PermanentWarehouseItemDeletionResult(
    val deletedSerialRecords: List<ItemUnitSerialRecord>,
    val adjustmentVoucherId: Long?,
    val deletedQuantity: Double,
    val remainingQuantity: Double
)

internal data class SerialUnitDeletionPlan(
    val recordsToDelete: List<ItemUnitSerialRecord>,
    val excessRecordsToDelete: Int,
    val balanceReduction: Double,
    val retainedSelectedRecordIds: Set<Long>
)

internal fun isSafeToAutoRemoveSurplusSerial(record: ItemUnitSerialRecord): Boolean =
    !record.isExcluded &&
        record.disbursedVoucherId == null &&
        record.inwardVoucherId == null &&
        record.serialNumber.isBlank() &&
        record.subUnit.isBlank() &&
        record.status in setOf("", "موجود") &&
        record.statusDate.isBlank() &&
        record.fuelTypeOverride.isBlank() &&
        record.fuelTankCapacityOverride == null &&
        record.notes.isBlank() &&
        record.receiverNameOverride.isNullOrBlank() &&
        record.exclusionDate.isBlank() &&
        record.exclusionReason.isBlank() &&
        (record.exclusionAttachmentsJson.isBlank() || record.exclusionAttachmentsJson == "[]")

internal fun serialRowsNeedingIndexUpdate(
    originalRows: List<ItemUnitSerialRecord>,
    reindexedRows: List<ItemUnitSerialRecord>
): List<ItemUnitSerialRecord> {
    val originalIndexes = originalRows.associate { it.id to it.unitIndex }
    return reindexedRows.filter { record -> originalIndexes[record.id] != record.unitIndex }
}

internal fun selectSafeSurplusSerialRows(
    currentRows: List<ItemUnitSerialRecord>,
    expectedCount: Int
): List<ItemUnitSerialRecord> {
    val safeBlankRows = currentRows.filter(::isSafeToAutoRemoveSurplusSerial)
    val dataBearingRowsCount = currentRows.size - safeBlankRows.size
    val safeBlankRowsToKeep = (expectedCount - dataBearingRowsCount).coerceAtLeast(0)
    return safeBlankRows.drop(safeBlankRowsToKeep)
}

internal fun planSerialUnitDeletion(
    activeRows: List<ItemUnitSerialRecord>,
    selectedRecordIds: Set<Long>,
    currentQuantity: Double
): SerialUnitDeletionPlan {
    val selectedRows = activeRows.filter { it.id in selectedRecordIds }
    val availableQuantity = currentQuantity.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val expectedSerialCount = availableQuantity.toInt()
    val excessRowCount = (activeRows.size - expectedSerialCount).coerceAtLeast(0)

    if (excessRowCount > 0) {
        // Rows beyond the real stock count are stale/surplus rows. Delete only
        // the selected surplus rows, preserving the rows that still represent
        // the actual on-hand stock and leaving its balance unchanged.
        val rowsToDelete = selectedRows
            .sortedWith(compareByDescending<ItemUnitSerialRecord> { it.unitIndex }.thenByDescending { it.id })
            .take(minOf(excessRowCount, selectedRows.size))
        val deletedIds = rowsToDelete.mapTo(mutableSetOf()) { it.id }
        return SerialUnitDeletionPlan(
            recordsToDelete = rowsToDelete,
            excessRecordsToDelete = rowsToDelete.size,
            balanceReduction = 0.0,
            retainedSelectedRecordIds = selectedRecordIds - deletedIds
        )
    }

    val deletedIds = selectedRows.mapTo(mutableSetOf()) { it.id }
    return SerialUnitDeletionPlan(
        recordsToDelete = selectedRows,
        excessRecordsToDelete = 0,
        balanceReduction = minOf(availableQuantity, selectedRows.size.toDouble()),
        retainedSelectedRecordIds = selectedRecordIds - deletedIds
    )
}

data class SerialUnitDeletionResult(
    val deletedRecords: List<ItemUnitSerialRecord>,
    val adjustmentVoucherId: Long?,
    val excessRecordsDeleted: Int,
    val balanceReduced: Double,
    val retainedSelectedRecordIds: Set<Long>,
    val changedRecords: List<ItemUnitSerialRecord> = emptyList(),
    val archiveRecords: List<ItemUnitSerialRecord> = deletedRecords
)

data class PersonnelImportResult(
    val inserted: Int,
    val updated: Int,
    val notFound: Int
)

class InventoryRepository(
    private val database: AppDatabase,
    private val context: Context
) {
    private val warehouseDao = database.warehouseDao()
    private val itemDao = database.itemDao()
    private val beneficiaryDao = database.beneficiaryDao()
    private val voucherDao = database.voucherDao()
    private val backupDao = database.backupDao()
    private val supplierDao = database.supplierDao()
    private val warehousePartyDao = database.warehousePartyDao()
    private val categoryDao = database.itemCategoryDao()
    private val unitDao = database.itemUnitDao()
    private val smallerUnitDao = database.smallerUnitDao()
    private val itemStatusDao = database.itemStatusDao()
    private val adjustmentDao = database.stockAdjustmentDao()
    private val warehouseItemAssociationDao = database.warehouseItemAssociationDao()
    private val itemUnitSerialDao = database.itemUnitSerialDao()
    private val serialSubUnitDao = database.serialSubUnitDao()
    private val auditLogDao = database.operationAuditLogDao()
    private val personnelRecordDao = database.personnelRecordDao()
    private val personnelLookupOptionDao = database.personnelLookupOptionDao()

    val allWarehouses: Flow<List<Warehouse>> = warehouseDao.getAllWarehouses()
    val allItems: Flow<List<Item>> = itemDao.getAllItems()
    val allBeneficiaries: Flow<List<Beneficiary>> = beneficiaryDao.getAllBeneficiaries()
    val allVouchers: Flow<List<VoucherWithItems>> = voucherDao.getAllVouchersWithItems()
    val allBackups: Flow<List<BackupRecord>> = backupDao.getAllBackups()
    val operationAuditLogs: Flow<List<OperationAuditLog>> = auditLogDao.getAll()
    val allSuppliers: Flow<List<Supplier>> = supplierDao.getAllSuppliers()
    val allParties: Flow<List<WarehouseParty>> = warehousePartyDao.getAllParties()
    val allCategories: Flow<List<ItemCategory>> = categoryDao.getAllCategories()
    val allUnits: Flow<List<ItemUnit>> = unitDao.getAllUnits()
    val allSmallerUnits: Flow<List<SmallerUnit>> = smallerUnitDao.getAllSmallerUnits()
    val allItemStatuses: Flow<List<ItemStatus>> = itemStatusDao.getAllStatuses()
    val allSerialSubUnits: Flow<List<SerialSubUnit>> = serialSubUnitDao.getAll()
    val allSerialRecords: Flow<List<ItemUnitSerialRecord>> = itemUnitSerialDao.observeAllSerials()
    val allAssociations: Flow<List<WarehouseItemAssociation>> = warehouseItemAssociationDao.getAllAssociations()
    val allStockAdjustmentLogs: Flow<List<StockAdjustmentLog>> = adjustmentDao.getAllLogsFlow()
    val allPersonnelRecords: Flow<List<PersonnelRecord>> = personnelRecordDao.getAll()
    val allPersonnelLookupOptions: Flow<List<PersonnelLookupOption>> = personnelLookupOptionDao.getAll()

    suspend fun ensurePersonnelWarehouse(): Long = withContext(Dispatchers.IO) {
        // Older linked installations could create more than one local "البشرية"
        // warehouse when their local IDs differed. Always open the populated copy,
        // not the first alphabetically returned empty placeholder.
        val candidates = warehouseDao.getAllWarehousesList()
            .filter { it.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true) }
        val existing = candidates
            .map { warehouse ->
                Triple(
                    warehouse,
                    personnelRecordDao.getForWarehouseList(warehouse.id).size,
                    personnelLookupOptionDao.getForWarehouseList(warehouse.id).size
                )
            }
            .maxWithOrNull(
                compareBy<Triple<Warehouse, Int, Int>>(
                    { it.second },
                    { it.third },
                    { it.first.createdAt },
                    { it.first.id }
                )
            )
            ?.first
        val warehouseId = existing?.id ?: warehouseDao.insertWarehouse(
            Warehouse(
                name = PERSONNEL_WAREHOUSE_NAME,
                managerName = "إدارة البشرية",
                notes = "مخزن تلقائي مخصص لسجلات الأفراد"
            )
        )
        val existingStatusOptions = personnelLookupOptionDao.getForWarehouseList(warehouseId)
            .filter { it.optionType == "PERSON_STATUS" }
            .map { it.name.trim() }
            .toSet()
        listOf("موجود", "مفقود", "عاطل").filterNot { it in existingStatusOptions }.forEach { name ->
            personnelLookupOptionDao.insert(
                PersonnelLookupOption(warehouseId = warehouseId, optionType = "PERSON_STATUS", name = name)
            )
        }
        warehouseId
    }

    suspend fun getPersonnelForWarehouse(warehouseId: Long): List<PersonnelRecord> =
        withContext(Dispatchers.IO) { personnelRecordDao.getForWarehouseList(warehouseId) }

    suspend fun savePersonnelRecord(record: PersonnelRecord): PersonnelRecord = withContext(Dispatchers.IO) {
        val number = record.personNumber.trim()
        val name = record.personName.trim()
        require(number.isNotBlank()) { "رقم الفرد إلزامي" }
        require(record.classification.trim().isNotBlank()) { "التصنيف إلزامي" }
        require(record.rank.trim().isNotBlank()) { "الرتبة إلزامية" }
        require(name.isNotBlank()) { "اسم الفرد إلزامي" }
        val existing = personnelRecordDao.getByPersonNumber(record.warehouseId, number)
        require(existing == null || existing.id == record.id) {
            "رقم الفرد ($number) مسجل بالفعل لشخص آخر في مخزن البشرية"
        }
        val safeRecord = record.copy(
            personNumber = number,
            personName = name,
            classification = record.classification.trim(),
            rank = if (record.classification.trim().equals("فرد", true)) "جندي" else record.rank.trim(),
            armedStatus = record.armedStatus.ifBlank { "غير مسلح" },
            weaponNumber = if (record.armedStatus == "مسلح") record.weaponNumber.trim() else "",
            weaponNote = record.weaponNote.trim(),
            updatedAt = System.currentTimeMillis()
        )
        if (safeRecord.id > 0L) {
            personnelRecordDao.update(safeRecord)
            safeRecord
        } else {
            // IDs must be globally unique across independently working linked devices.
            val identified = safeRecord.copy(id = nextCloudSafeId())
            personnelRecordDao.insert(identified)
            identified
        }
    }

    suspend fun deletePersonnelRecord(recordId: Long) = withContext(Dispatchers.IO) {
        personnelRecordDao.deleteById(recordId)
    }

    suspend fun deletePersonnelRecords(warehouseId: Long, recordIds: Collection<Long>): Int =
        withContext(Dispatchers.IO) {
            val ids = recordIds.filter { it > 0L }.distinct()
            if (ids.isEmpty()) 0 else personnelRecordDao.deleteByIds(warehouseId, ids)
        }

    suspend fun importPersonnelRecords(
        warehouseId: Long,
        importedRows: List<PersonnelRecord>,
        fieldsToCorrect: Set<String>? = null,
        onProgress: (Int) -> Unit = {}
    ): PersonnelImportResult = withContext(Dispatchers.IO) {
        require(importedRows.isNotEmpty()) { "ملف Excel لا يحتوي على سجلات قابلة للاستيراد" }
        val normalizedNumbers = importedRows.map { it.personNumber.trim().uppercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
        val duplicateWorkbookNumber = normalizedNumbers.groupingBy { it }.eachCount()
            .entries.firstOrNull { it.value > 1 }?.key
        require(duplicateWorkbookNumber == null) {
            "ملف Excel يحتوي على رقم الفرد ($duplicateWorkbookNumber) أكثر من مرة. صحح الملف قبل الاستيراد."
        }
        if (fieldsToCorrect == null) {
            require(importedRows.all { it.personName.isNotBlank() }) {
                "اسم الفرد إلزامي لكل سجل جديد أو مستورد."
            }
            require(importedRows.all { it.armedStatus in setOf("مسلح", "غير مسلح") }) {
                "حالة التسليح يجب أن تكون «مسلح» أو «غير مسلح»."
            }
        } else if ("armedStatus" in fieldsToCorrect) {
            require(importedRows.all { it.armedStatus in setOf("مسلح", "غير مسلح") }) {
                "قيمة حالة التسليح في ملف التصحيح غير صحيحة."
            }
        }
        var inserted = 0
        var updated = 0
        var notFound = 0
        var processedRows = 0
        var lastReportedProgress = -1
        fun reportProgress() {
            processedRows++
            val percentage = (processedRows * 100 / importedRows.size).coerceIn(0, 100)
            if (percentage != lastReportedProgress) {
                lastReportedProgress = percentage
                onProgress(percentage)
            }
        }
        onProgress(0)
        database.withTransaction {
            importedRows.forEach { incoming ->
                try {
                    val personNumber = incoming.personNumber.trim()
                    if (personNumber.isBlank()) {
                        notFound++
                        return@forEach
                    }
                val existing = personnelRecordDao.getByPersonNumber(warehouseId, personNumber)
                if (fieldsToCorrect != null) {
                    if (existing == null) {
                        notFound++
                        return@forEach
                    }
                    val corrected = existing.copy(
                        personName = if ("personName" in fieldsToCorrect) incoming.personName else existing.personName,
                        rank = if ("rank" in fieldsToCorrect) incoming.rank else existing.rank,
                        armedStatus = if ("armedStatus" in fieldsToCorrect) incoming.armedStatus else existing.armedStatus,
                        weaponNumber = if ("weaponNumber" in fieldsToCorrect) incoming.weaponNumber else existing.weaponNumber,
                        weaponNote = if ("weaponNote" in fieldsToCorrect) incoming.weaponNote else existing.weaponNote,
                        mainUnit = if ("mainUnit" in fieldsToCorrect) incoming.mainUnit else existing.mainUnit,
                        subUnit = if ("subUnit" in fieldsToCorrect) incoming.subUnit else existing.subUnit,
                        personStatus = if ("personStatus" in fieldsToCorrect) incoming.personStatus else existing.personStatus,
                        statusDate = if ("statusDate" in fieldsToCorrect) incoming.statusDate else existing.statusDate,
                        notes = if ("notes" in fieldsToCorrect) incoming.notes else existing.notes,
                        updatedAt = System.currentTimeMillis()
                    ).let { row ->
                        if (row.armedStatus != "مسلح") row.copy(weaponNumber = "") else row
                    }
                    personnelRecordDao.update(corrected)
                    updated++
                } else {
                    val newRow = incoming.copy(
                        id = existing?.id ?: nextCloudSafeId(),
                        warehouseId = warehouseId,
                        personNumber = personNumber,
                        personName = incoming.personName.trim(),
                        rank = incoming.rank.trim(),
                        weaponNumber = if (incoming.armedStatus == "مسلح") incoming.weaponNumber.trim() else "",
                        weaponNote = incoming.weaponNote.trim(),
                        updatedAt = System.currentTimeMillis()
                    )
                    if (existing == null) inserted++ else updated++
                    personnelRecordDao.insert(newRow)
                    }
                } finally {
                    reportProgress()
                }
            }
        }
        if (lastReportedProgress != 100) onProgress(100)
        PersonnelImportResult(inserted = inserted, updated = updated, notFound = notFound)
    }

    suspend fun savePersonnelLookupOption(
        warehouseId: Long,
        optionType: String,
        name: String
    ): Long = withContext(Dispatchers.IO) {
        require(optionType in setOf("MAIN_UNIT", "SUB_UNIT", "PERSON_STATUS", "RANK", "CLASSIFICATION", "OUTSIDE_LIMIT")) { "نوع القائمة غير صالح" }
        val clean = name.trim()
        require(clean.isNotBlank()) { "أدخل اسم الخيار" }
        val existing = personnelLookupOptionDao.getForWarehouseList(warehouseId)
            .firstOrNull { it.optionType == optionType && it.name.equals(clean, ignoreCase = true) }
        if (existing != null) existing.id
        else personnelLookupOptionDao.insert(
            PersonnelLookupOption(
                id = nextCloudSafeId(),
                warehouseId = warehouseId,
                optionType = optionType,
                name = clean
            )
        )
    }

    suspend fun deletePersonnelLookupOption(option: PersonnelLookupOption) = withContext(Dispatchers.IO) {
        val normalized = option.name.trim()
        val linkedRecords = personnelRecordDao.getForWarehouseList(option.warehouseId)
        val usageCount = linkedRecords.count { record ->
            when (option.optionType) {
                "MAIN_UNIT" -> record.mainUnit.equals(normalized, ignoreCase = true)
                "SUB_UNIT" -> record.subUnit.equals(normalized, ignoreCase = true)
                "PERSON_STATUS" -> record.personStatus.equals(normalized, ignoreCase = true)
                "RANK" -> record.rank.equals(normalized, ignoreCase = true)
                "CLASSIFICATION" -> record.classification.equals(normalized, ignoreCase = true)
                else -> false
            }
        }
        require(usageCount == 0) {
            "لا يمكن حذف خيار «${option.name}» لأنه مستخدم في $usageCount سجل فرد. عدّل سجلات الأفراد أولاً."
        }
        personnelLookupOptionDao.deleteById(option.id)
    }

    // IDs are shared across independently working devices. A timestamp plus a
    // six-bit random suffix can collide when two devices create rows at the same
    // millisecond, so use the full positive 63-bit space instead.
    private val cloudIdRandom = SecureRandom()

    fun nextCloudSafeId(): Long {
        while (true) {
            val candidate = cloudIdRandom.nextLong() and Long.MAX_VALUE
            if (candidate > 0L) return candidate
        }
    }

    // 1. Warehouse Operations
    suspend fun insertWarehouse(warehouse: Warehouse): Long = withContext(Dispatchers.IO) {
        val target = if (warehouse.id == 0L) warehouse.copy(id = nextCloudSafeId()) else warehouse
        warehouseDao.insertWarehouse(target)
    }

    suspend fun updateWarehouse(warehouse: Warehouse) = withContext(Dispatchers.IO) {
        warehouseDao.updateWarehouse(warehouse)
    }

    suspend fun deleteWarehouse(warehouse: Warehouse) = withContext(Dispatchers.IO) {
        database.withTransaction {
            hardDeleteWarehouseScopedData(warehouse.id)
        }
    }

    /**
     * Physically remove only rows owned by this warehouse. Shared catalogue rows,
     * global lookup tables and other warehouses' vouchers/items remain untouched.
     * The caller runs this inside the Room transaction used by local or cloud deletion.
     */
    private suspend fun hardDeleteWarehouseScopedData(warehouseId: Long) {
        val relatedVoucherIds = voucherDao.getVoucherIdsForWarehouse(warehouseId)
        relatedVoucherIds.forEach { voucherId ->
            voucherDao.deleteVoucherItemsByVoucherId(voucherId)
            voucherDao.deleteVoucherById(voucherId)
        }
        warehouseItemAssociationDao.deleteAssociationsForWarehouse(warehouseId)
        adjustmentDao.deleteLogsForWarehouse(warehouseId)
        itemUnitSerialDao.deleteSerialsForWarehouse(warehouseId)
        personnelRecordDao.deleteForWarehouse(warehouseId)
        personnelLookupOptionDao.deleteForWarehouse(warehouseId)
        warehouseDao.deleteWarehouseById(warehouseId)
    }

    suspend fun warehouseHasStock(warehouseId: Long): Boolean = withContext(Dispatchers.IO) {
        val items = itemDao.getAllItemsList()
        items.any { item -> getWarehouseItemStockQty(warehouseId, item.id) > 0.0001 }
    }

    // 2. Item Operations
    suspend fun insertItem(item: Item): Long = withContext(Dispatchers.IO) {
        // A deleted catalogue item can still be referenced by historical voucher lines.
        // Never reuse an ID that exists in historical stock movements, associations or serials:
        // a re-created item with the same name must start with its own opening quantity only.
        val target = if (item.id == 0L) {
            var freshId: Long
            do {
                freshId = nextCloudSafeId()
            } while (
                voucherDao.getVoucherItemsCountByItemId(freshId) > 0 ||
                warehouseItemAssociationDao.getAllAssociationsList().any { it.itemId == freshId } ||
                itemUnitSerialDao.getAllSerialsList().any { it.itemId == freshId }
            )
            item.copy(id = freshId)
        } else item
        itemDao.insertItem(target)
    }

    suspend fun updateItem(item: Item) = withContext(Dispatchers.IO) {
        itemDao.updateItem(item)
    }

    /**
     * The item catalogue is the master source. Deleting an item here removes its
     * association from every warehouse in the same Room transaction, then removes
     * the catalogue row. Voucher lines and audit/history rows are deliberately kept.
     */
    suspend fun deleteItem(item: Item) = withContext(Dispatchers.IO) {
        database.withTransaction {
            warehouseItemAssociationDao.markItemRemovedFromAllWarehouses(item.id)
            itemDao.deleteItem(item)
        }
    }

    suspend fun itemHasTransactions(itemId: Long): Boolean = withContext(Dispatchers.IO) {
        voucherDao.getVoucherItemsCountByItemId(itemId) > 0
    }

    // 3. Beneficiary Operations
    suspend fun insertBeneficiary(beneficiary: Beneficiary): Long = withContext(Dispatchers.IO) {
        val target = if (beneficiary.id == 0L) beneficiary.copy(id = nextCloudSafeId()) else beneficiary
        beneficiaryDao.insertBeneficiary(target)
    }

    suspend fun updateBeneficiary(beneficiary: Beneficiary) = withContext(Dispatchers.IO) {
        beneficiaryDao.updateBeneficiary(beneficiary)
    }

    suspend fun deleteBeneficiary(beneficiary: Beneficiary) = withContext(Dispatchers.IO) {
        beneficiaryDao.deleteBeneficiary(beneficiary)
    }

    // 4. Supplier Operations
    suspend fun insertSupplier(supplier: Supplier): Long = withContext(Dispatchers.IO) {
        val target = if (supplier.id == 0L) supplier.copy(id = nextCloudSafeId()) else supplier
        supplierDao.insertSupplier(target)
    }

    suspend fun updateSupplier(supplier: Supplier) = withContext(Dispatchers.IO) {
        supplierDao.updateSupplier(supplier)
    }

    suspend fun canDeleteSupplier(name: String): Boolean = withContext(Dispatchers.IO) {
        supplierDao.getVouchersCountForSupplier(name) == 0
    }

    suspend fun deleteSupplier(supplier: Supplier): Boolean = withContext(Dispatchers.IO) {
        if (canDeleteSupplier(supplier.name)) {
            supplierDao.deleteSupplier(supplier)
            true
        } else false
    }

    // 5. WarehouseParty Operations (Receivers / Disbursers)
    suspend fun insertParty(party: WarehouseParty): Long = withContext(Dispatchers.IO) {
        val target = if (party.id == 0L) party.copy(id = nextCloudSafeId()) else party
        warehousePartyDao.insertParty(target)
    }

    suspend fun updateParty(party: WarehouseParty) = withContext(Dispatchers.IO) {
        warehousePartyDao.updateParty(party)
    }

    suspend fun canDeleteParty(name: String): Boolean = withContext(Dispatchers.IO) {
        warehousePartyDao.getVouchersCountForParty(name) == 0
    }

    suspend fun deleteParty(party: WarehouseParty): Boolean = withContext(Dispatchers.IO) {
        if (canDeleteParty(party.name)) {
            warehousePartyDao.deleteParty(party)
            true
        } else false
    }

    // 6. Category, Unit, SmallerUnit & ItemStatus Operations
    suspend fun insertCategory(cat: ItemCategory): Long = withContext(Dispatchers.IO) {
        val target = if (cat.id == 0L) cat.copy(id = nextCloudSafeId()) else cat
        categoryDao.insertCategory(target)
    }

    suspend fun updateCategory(cat: ItemCategory) = withContext(Dispatchers.IO) {
        categoryDao.updateCategory(cat)
    }

    suspend fun deleteCategory(cat: ItemCategory) = withContext(Dispatchers.IO) {
        categoryDao.deleteCategory(cat)
    }

    /**
     * IDs captured by the 11->12 database migration remain here until Supabase
     * confirms that their deletion tombstones have been uploaded.
     */
    suspend fun getPendingLookupDeletionTombstones(): List<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val db = database.openHelper.writableDatabase
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pending_lookup_deletions` " +
                "(`entityType` TEXT NOT NULL, `localId` INTEGER NOT NULL, " +
                "PRIMARY KEY(`entityType`, `localId`))"
        )
        val result = mutableListOf<Pair<String, Long>>()
        db.query("SELECT entityType, localId FROM pending_lookup_deletions ORDER BY entityType, localId").use { cursor ->
            val typeIndex = cursor.getColumnIndexOrThrow("entityType")
            val idIndex = cursor.getColumnIndexOrThrow("localId")
            while (cursor.moveToNext()) {
                result += cursor.getString(typeIndex) to cursor.getLong(idIndex)
            }
        }
        result
    }

    suspend fun acknowledgePendingLookupDeletionTombstones(tombstones: List<Pair<String, Long>>) = withContext(Dispatchers.IO) {
        if (tombstones.isEmpty()) return@withContext
        val db = database.openHelper.writableDatabase
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pending_lookup_deletions` " +
                "(`entityType` TEXT NOT NULL, `localId` INTEGER NOT NULL, " +
                "PRIMARY KEY(`entityType`, `localId`))"
        )
        database.withTransaction {
            tombstones.distinct().forEach { (type, id) ->
                db.execSQL(
                    "DELETE FROM pending_lookup_deletions WHERE entityType = ? AND localId = ?",
                    arrayOf<Any?>(type, id)
                )
            }
        }
    }

    suspend fun getItemNamesUsingCategory(categoryName: String): List<String> = withContext(Dispatchers.IO) {
        itemDao.getAllItems().first()
            .filter { it.category.equals(categoryName, ignoreCase = true) }
            .map { it.name }.distinct().sorted()
    }

    suspend fun checkCategoryHasOperations(categoryName: String): Boolean = withContext(Dispatchers.IO) {
        getItemNamesUsingCategory(categoryName).isNotEmpty() ||
            categoryDao.getVoucherItemsCountForCategory(categoryName) > 0
    }

    suspend fun updateCategorySafely(cat: ItemCategory, newName: String, newNotes: String = cat.notes): Boolean = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return@withContext false

        // Keep a category immutable while any catalogue item or historical voucher
        // still references it. Renaming in-use categories can desynchronize item,
        // voucher, report and cloud-sync records.
        val currentItems = itemDao.getAllItems().first()
            .filter { it.category.equals(cat.name, ignoreCase = true) }
        val hasVoucherHistory = categoryDao.getVoucherItemsCountForCategory(cat.name) > 0
        if (currentItems.isNotEmpty() || hasVoucherHistory) {
            return@withContext false
        }

        database.withTransaction {
            categoryDao.updateCategory(cat.copy(name = trimmed, notes = newNotes.trim()))
        }
        true
    }

    suspend fun deleteCategorySafely(cat: ItemCategory): Boolean = withContext(Dispatchers.IO) {
        val currentItems = itemDao.getAllItems().first()
            .filter { it.category.equals(cat.name, ignoreCase = true) }
        val hasVoucherHistory = categoryDao.getVoucherItemsCountForCategory(cat.name) > 0
        if (currentItems.isNotEmpty() || hasVoucherHistory) {
            false
        } else {
            database.withTransaction { categoryDao.deleteCategory(cat) }
            true
        }
    }

    suspend fun getSmallerUnitIdsForParent(unit: ItemUnit): Set<Long> = withContext(Dispatchers.IO) {
        smallerUnitDao.getAllSmallerUnitsList()
            .filter { it.parentUnitId == unit.id || it.parentUnitName.equals(unit.name, ignoreCase = true) }
            .map { it.id }
            .toSet()
    }

    suspend fun getItemNamesUsingUnit(unitName: String): List<String> = withContext(Dispatchers.IO) {
        itemDao.getAllItems().first()
            .filter {
                it.packageUnit.equals(unitName, ignoreCase = true) ||
                    it.mediumUnit.equals(unitName, ignoreCase = true) ||
                    it.unit.equals(unitName, ignoreCase = true)
            }
            .map { it.name }.distinct().sorted()
    }

    suspend fun getItemNamesUsingChildUnit(child: SmallerUnit): List<String> = withContext(Dispatchers.IO) {
        itemDao.getAllItems().first()
            .filter { item ->
                val parentMatches = child.parentUnitName.isBlank() ||
                    item.packageUnit.equals(child.parentUnitName, ignoreCase = true)
                parentMatches && when (child.unitLevel.uppercase()) {
                    "MEDIUM" -> item.mediumUnit.equals(child.name, ignoreCase = true)
                    else -> item.unit.equals(child.name, ignoreCase = true) &&
                        (child.mediumUnitName.isBlank() || item.mediumUnit.equals(child.mediumUnitName, ignoreCase = true))
                }
            }
            .map { it.name }.distinct().sorted()
    }

    suspend fun insertUnit(unit: ItemUnit): Long = withContext(Dispatchers.IO) {
        val id = if (unit.id == 0L) nextCloudSafeId() else unit.id
        val normalizedTotal = unit.totalSmallPerLarge()
        val target = unit.copy(id = id, smallerUnitsCount = normalizedTotal)
        unitDao.insertUnit(target)
        id
    }

    /**
     * Saves a 2-level (Large -> Small) or 3-level (Large -> Medium -> Small) unit hierarchy
     * and ensures parent-scoped SmallerUnit child rows are stored under that Large unit.
     */
    suspend fun saveHierarchicalUnit(
        existingUnit: ItemUnit?,
        largeName: String,
        hasMediumUnit: Boolean,
        mediumName: String,
        mediumPerLarge: Double,
        smallName: String,
        smallCountInParent: Double,
        smallCapacity: Double
    ): Result<Long> = withContext(Dispatchers.IO) {
        val cleanLarge = largeName.trim()
        val cleanMed = if (hasMediumUnit) mediumName.trim() else ""
        val cleanSmall = smallName.trim()
        if (cleanLarge.isBlank() || cleanSmall.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("يرجى إدخال اسم الوحدة الكبيرة والوحدة الصغرى"))
        }
        if (hasMediumUnit && cleanMed.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("يرجى إدخال اسم الوحدة المتوسطة"))
        }
        val medCount = if (hasMediumUnit) mediumPerLarge.coerceAtLeast(1.0) else 0.0
        val smallInParent = smallCountInParent.coerceAtLeast(1.0)
        val totalSmallInLarge = if (hasMediumUnit) medCount * smallInParent else smallInParent
        val cap = smallCapacity.coerceAtLeast(0.01)

        if (existingUnit != null && checkUnitHasTransactions(existingUnit.name)) {
            return@withContext Result.failure(IllegalStateException("لا يمكن تعديل وحدة (${existingUnit.name}) لوجود أصناف أو عمليات مرتبطة بها!"))
        }

        val savedId = database.withTransaction {
            val unitId = existingUnit?.id?.takeIf { it > 0L } ?: nextCloudSafeId()
            val toSave = ItemUnit(
                id = unitId,
                name = cleanLarge,
                smallerUnit = cleanSmall,
                smallerUnitsCount = totalSmallInLarge,
                smallerUnitCapacity = cap,
                hasMediumUnit = hasMediumUnit,
                mediumUnit = cleanMed,
                mediumUnitsCount = medCount,
                smallUnitsPerMedium = if (hasMediumUnit) smallInParent else 1.0
            )
            if (existingUnit == null) {
                unitDao.insertUnit(toSave)
            } else {
                unitDao.updateUnit(toSave)
                smallerUnitDao.cascadeRenameParentInChildren(unitId, existingUnit.name, cleanLarge)
            }

            // Ensure scoped child records exist for this Large unit
            val existingChildren = smallerUnitDao.getChildrenForParent(unitId)
            if (hasMediumUnit) {
                val medChild = existingChildren.firstOrNull {
                    it.unitLevel == "MEDIUM" && (existingUnit == null || it.name == existingUnit.mediumUnit || it.name == cleanMed)
                }
                if (medChild == null) {
                    smallerUnitDao.insertSmallerUnit(
                        SmallerUnit(
                            id = nextCloudSafeId(),
                            name = cleanMed,
                            capacity = 1.0,
                            parentUnitId = unitId,
                            parentUnitName = cleanLarge,
                            unitLevel = "MEDIUM",
                            countInParent = medCount,
                            mediumUnitName = ""
                        )
                    )
                } else {
                    smallerUnitDao.updateSmallerUnit(
                        medChild.copy(
                            name = cleanMed,
                            parentUnitId = unitId,
                            parentUnitName = cleanLarge,
                            countInParent = medCount
                        )
                    )
                }
            }

            val smallChild = existingChildren.firstOrNull {
                it.unitLevel == "SMALL" && (existingUnit == null || it.name == existingUnit.smallerUnit || it.name == cleanSmall)
            }
            if (smallChild == null) {
                smallerUnitDao.insertSmallerUnit(
                    SmallerUnit(
                        id = nextCloudSafeId(),
                        name = cleanSmall,
                        capacity = cap,
                        parentUnitId = unitId,
                        parentUnitName = cleanLarge,
                        unitLevel = "SMALL",
                        countInParent = smallInParent,
                        mediumUnitName = cleanMed
                    )
                )
            } else {
                smallerUnitDao.updateSmallerUnit(
                    smallChild.copy(
                        name = cleanSmall,
                        capacity = cap,
                        parentUnitId = unitId,
                        parentUnitName = cleanLarge,
                        countInParent = smallInParent,
                        mediumUnitName = cleanMed
                    )
                )
            }
            unitId
        }
        Result.success(savedId)
    }

    suspend fun addChildUnitToLargeUnit(
        parentUnit: ItemUnit,
        unitLevel: String,
        name: String,
        countInParent: Double,
        capacity: Double,
        mediumUnitName: String = ""
    ): Long = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        val id = nextCloudSafeId()
        val child = SmallerUnit(
            id = id,
            name = cleanName,
            capacity = capacity.coerceAtLeast(0.01),
            parentUnitId = parentUnit.id,
            parentUnitName = parentUnit.name,
            unitLevel = unitLevel,
            countInParent = countInParent.coerceAtLeast(1.0),
            mediumUnitName = mediumUnitName.trim()
        )
        smallerUnitDao.insertSmallerUnit(child)
        id
    }

    suspend fun updateUnit(unit: ItemUnit) = withContext(Dispatchers.IO) {
        unitDao.updateUnit(unit.copy(smallerUnitsCount = unit.totalSmallPerLarge()))
    }

    suspend fun updateUnitSafely(unit: ItemUnit): Boolean = withContext(Dispatchers.IO) {
        val existing = unitDao.getAllUnitsList().find { it.id == unit.id } ?: return@withContext false
        if (checkUnitHasTransactions(existing.name)) {
            false
        } else {
            database.withTransaction {
                val normalized = unit.copy(smallerUnitsCount = unit.totalSmallPerLarge())
                unitDao.updateUnit(normalized)
                if (existing.name != normalized.name) {
                    smallerUnitDao.cascadeRenameParentInChildren(normalized.id, existing.name, normalized.name)
                }
            }
            true
        }
    }

    suspend fun updateUnitName(unitId: Long, newName: String) = withContext(Dispatchers.IO) {
        val existing = unitDao.getAllUnitsList().find { it.id == unitId }
        if (existing != null && !checkUnitHasTransactions(existing.name)) {
            val trimmed = newName.trim()
            database.withTransaction {
                unitDao.updateUnit(existing.copy(name = trimmed))
                smallerUnitDao.cascadeRenameParentInChildren(existing.id, existing.name, trimmed)
            }
        }
    }

    suspend fun checkUnitHasTransactions(unitName: String): Boolean = withContext(Dispatchers.IO) {
        val inItems = unitDao.getItemsCountForLargeUnit(unitName)
        val inVouchers = unitDao.getVoucherItemsCountForLargeUnit(unitName)
        if ((inItems + inVouchers) > 0) return@withContext true
        // Also check if unitName was used directly as a standalone unit (when packageUnit == unit)
        val asSmallItems = unitDao.getItemsCountForUnit(unitName)
        val asSmallVouchers = unitDao.getVoucherItemsCountForUnit(unitName)
        (asSmallItems + asSmallVouchers) > 0
    }

    suspend fun deleteUnitSafely(unit: ItemUnit): Boolean = withContext(Dispatchers.IO) {
        if (checkUnitHasTransactions(unit.name)) {
            false
        } else {
            database.withTransaction {
                smallerUnitDao.deleteChildrenForParent(unit.id)
                unitDao.deleteUnit(unit)
            }
            true
        }
    }

    suspend fun deleteUnit(unit: ItemUnit) = withContext(Dispatchers.IO) {
        database.withTransaction {
            smallerUnitDao.deleteChildrenForParent(unit.id)
            unitDao.deleteUnit(unit)
        }
    }

    // SmallerUnit / Scoped Medium & Small Unit CRUD & Parent-Scoped Operation Guard
    suspend fun insertSmallerUnit(unit: SmallerUnit): Long = withContext(Dispatchers.IO) {
        val target = if (unit.id == 0L) unit.copy(id = nextCloudSafeId()) else unit
        smallerUnitDao.insertSmallerUnit(target)
    }

    private suspend fun resolveParentLargeName(child: SmallerUnit): String {
        if (child.parentUnitName.isNotBlank()) return child.parentUnitName
        if (child.parentUnitId > 0L) {
            return unitDao.getUnitById(child.parentUnitId)?.name.orEmpty()
        }
        return ""
    }

    /**
     * Checks whether THIS specific child unit (Medium or Small) under ITS parent Large unit has operations.
     * Another Large unit with an identically-named Medium/Small unit will NEVER block this child unit.
     */
    suspend fun checkChildUnitHasOperations(child: SmallerUnit): Boolean = withContext(Dispatchers.IO) {
        val parentName = resolveParentLargeName(child)
        if (parentName.isNotBlank()) {
            val inItems = smallerUnitDao.getItemsCountForScopedChildUnit(parentName, child.name)
            val inVouchers = smallerUnitDao.getVoucherItemsCountForScopedChildUnit(parentName, child.name)
            (inItems + inVouchers) > 0
        } else {
            checkSmallerUnitHasOperations(child.name)
        }
    }

    suspend fun checkSmallerUnitHasOperations(name: String): Boolean = withContext(Dispatchers.IO) {
        val inItems = smallerUnitDao.getItemsCountForSmallerUnit(name)
        val inVouchers = smallerUnitDao.getVoucherItemsCountForSmallerUnit(name)
        val inPkgUnits = smallerUnitDao.getPackageUnitsCountForSmallerUnit(name)
        if ((inItems + inVouchers) > 0) return@withContext true
        if (inPkgUnits > 0) {
            val linkedPkgs = unitDao.getAllUnitsList().filter { it.smallerUnit == name || it.mediumUnit == name }
            if (linkedPkgs.any { checkUnitHasTransactions(it.name) }) {
                return@withContext true
            }
        }
        false
    }

    suspend fun checkSmallerUnitUsedByPackageUnit(name: String): Boolean = withContext(Dispatchers.IO) {
        smallerUnitDao.getPackageUnitsCountForSmallerUnit(name) > 0
    }

    suspend fun updateChildUnitSafely(
        existing: SmallerUnit,
        newName: String,
        newCountInParent: Double,
        newCapacity: Double
    ): Boolean = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isBlank() || newCapacity <= 0.0 || newCountInParent <= 0.0) return@withContext false
        if (checkChildUnitHasOperations(existing)) {
            return@withContext false
        }
        database.withTransaction {
            smallerUnitDao.updateSmallerUnit(
                existing.copy(
                    name = trimmed,
                    countInParent = newCountInParent,
                    capacity = newCapacity
                )
            )
            val parent = if (existing.parentUnitId > 0L) unitDao.getUnitById(existing.parentUnitId)
            else unitDao.getAllUnitsList().firstOrNull { it.name == existing.parentUnitName }

            if (parent != null) {
                if (existing.unitLevel == "MEDIUM" && parent.mediumUnit == existing.name) {
                    val newMedCount = newCountInParent
                    val smallPerMed = parent.smallUnitsPerMedium.coerceAtLeast(1.0)
                    unitDao.updateUnit(
                        parent.copy(
                            mediumUnit = trimmed,
                            mediumUnitsCount = newMedCount,
                            smallerUnitsCount = newMedCount * smallPerMed
                        )
                    )
                } else if (existing.unitLevel == "SMALL" && parent.smallerUnit == existing.name) {
                    val updated = if (parent.hasMediumUnit) {
                        val medCount = parent.mediumUnitsCount.coerceAtLeast(1.0)
                        parent.copy(
                            smallerUnit = trimmed,
                            smallerUnitCapacity = newCapacity,
                            smallUnitsPerMedium = newCountInParent,
                            smallerUnitsCount = medCount * newCountInParent
                        )
                    } else {
                        parent.copy(
                            smallerUnit = trimmed,
                            smallerUnitCapacity = newCapacity,
                            smallerUnitsCount = newCountInParent
                        )
                    }
                    unitDao.updateUnit(updated)
                }
            } else if (existing.name != trimmed || existing.capacity != newCapacity) {
                smallerUnitDao.cascadeRenameSmallerUnitInPackageUnits(existing.name, trimmed, newCapacity)
            }
        }
        true
    }

    suspend fun updateSmallerUnitSafely(existing: SmallerUnit, newName: String, newCapacity: Double): Boolean {
        return updateChildUnitSafely(
            existing = existing,
            newName = newName,
            newCountInParent = existing.countInParent.coerceAtLeast(1.0),
            newCapacity = newCapacity
        )
    }

    suspend fun deleteSmallerUnitSafely(unit: SmallerUnit): Boolean = withContext(Dispatchers.IO) {
        val hasParentScope = unit.parentUnitId > 0L || unit.parentUnitName.isNotBlank()
        if (hasParentScope) {
            if (checkChildUnitHasOperations(unit)) {
                return@withContext false
            }
            database.withTransaction {
                smallerUnitDao.deleteSmallerUnit(unit)
                val parent = if (unit.parentUnitId > 0L) unitDao.getUnitById(unit.parentUnitId)
                else unitDao.getAllUnitsList().firstOrNull { it.name == unit.parentUnitName }

                if (parent != null) {
                    val remaining = smallerUnitDao.getChildrenForParent(parent.id)
                    if (unit.unitLevel == "MEDIUM" && parent.mediumUnit == unit.name) {
                        val nextMed = remaining.firstOrNull { it.unitLevel == "MEDIUM" }
                        if (nextMed != null) {
                            val smallPerMed = parent.smallUnitsPerMedium.coerceAtLeast(1.0)
                            unitDao.updateUnit(
                                parent.copy(
                                    mediumUnit = nextMed.name,
                                    mediumUnitsCount = nextMed.countInParent,
                                    smallerUnitsCount = nextMed.countInParent * smallPerMed
                                )
                            )
                        } else {
                            unitDao.updateUnit(
                                parent.copy(
                                    hasMediumUnit = false,
                                    mediumUnit = "",
                                    mediumUnitsCount = 0.0,
                                    smallerUnitsCount = parent.smallUnitsPerMedium.coerceAtLeast(1.0)
                                )
                            )
                        }
                    } else if (unit.unitLevel == "SMALL" && parent.smallerUnit == unit.name) {
                        val nextSmall = remaining.firstOrNull { it.unitLevel == "SMALL" }
                        if (nextSmall != null) {
                            val totalSmall = if (parent.hasMediumUnit) {
                                parent.mediumUnitsCount.coerceAtLeast(1.0) * nextSmall.countInParent
                            } else {
                                nextSmall.countInParent
                            }
                            unitDao.updateUnit(
                                parent.copy(
                                    smallerUnit = nextSmall.name,
                                    smallerUnitCapacity = nextSmall.capacity,
                                    smallUnitsPerMedium = if (parent.hasMediumUnit) nextSmall.countInParent else 1.0,
                                    smallerUnitsCount = totalSmall
                                )
                            )
                        }
                    }
                }
            }
            true
        } else {
            if (checkSmallerUnitHasOperations(unit.name) || checkSmallerUnitUsedByPackageUnit(unit.name)) {
                false
            } else {
                smallerUnitDao.deleteSmallerUnit(unit)
                true
            }
        }
    }

    // ItemStatus CRUD & Operation Guard
    suspend fun insertItemStatus(status: ItemStatus): Long = withContext(Dispatchers.IO) {
        val trimmed = status.name.trim()
        val existing = itemStatusDao.getAllStatusesList().find { it.name.equals(trimmed, ignoreCase = false) }
        if (existing != null) return@withContext existing.id
        val target = if (status.id == 0L) status.copy(id = nextCloudSafeId(), name = trimmed) else status.copy(name = trimmed)
        itemStatusDao.insertStatus(target)
    }

    suspend fun checkItemStatusHasOperations(statusName: String): Boolean = withContext(Dispatchers.IO) {
        val inSerials = itemStatusDao.getSerialsCountForStatus(statusName)
        val inVouchers = itemStatusDao.getVoucherItemsCountForStatus(statusName)
        (inSerials + inVouchers) > 0
    }

    suspend fun updateItemStatusSafely(existing: ItemStatus, newName: String): Boolean = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return@withContext false
        if (checkItemStatusHasOperations(existing.name)) {
            false
        } else {
            itemStatusDao.updateStatus(existing.copy(name = trimmed))
            true
        }
    }

    suspend fun deleteItemStatusSafely(status: ItemStatus): Boolean = withContext(Dispatchers.IO) {
        if (checkItemStatusHasOperations(status.name)) {
            false
        } else {
            // Keep a durable tombstone until Supabase acknowledges the deletion.
            // Without it, an older cloud snapshot can re-import the removed status.
            val db = database.openHelper.writableDatabase
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pending_lookup_deletions` " +
                    "(`entityType` TEXT NOT NULL, `localId` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`entityType`, `localId`))"
            )
            database.withTransaction {
                itemStatusDao.deleteStatus(status)
                db.execSQL(
                    "INSERT OR REPLACE INTO pending_lookup_deletions (entityType, localId) VALUES (?, ?)",
                    arrayOf<Any?>("item_status", status.id)
                )
            }
            true
        }
    }

    suspend fun checkSupplierHasTransactions(supplierName: String): Boolean = withContext(Dispatchers.IO) {
        supplierDao.getVouchersCountForSupplier(supplierName) > 0
    }

    suspend fun deleteSupplierSafely(supplier: Supplier): Boolean = withContext(Dispatchers.IO) {
        if (checkSupplierHasTransactions(supplier.name)) {
            false
        } else {
            supplierDao.deleteSupplier(supplier)
            true
        }
    }

    suspend fun checkPartyHasTransactions(name: String): Boolean = withContext(Dispatchers.IO) {
        warehousePartyDao.getVouchersCountForParty(name) > 0
    }

    suspend fun deletePartySafely(party: WarehouseParty): Boolean = withContext(Dispatchers.IO) {
        if (checkPartyHasTransactions(party.name)) {
            false
        } else {
            warehousePartyDao.deleteParty(party)
            true
        }
    }

    suspend fun checkBeneficiaryHasTransactions(name: String, id: Long): Boolean = withContext(Dispatchers.IO) {
        beneficiaryDao.getVouchersCountForBeneficiary(name, id) > 0
    }

    suspend fun deleteBeneficiarySafely(beneficiary: Beneficiary): Boolean = withContext(Dispatchers.IO) {
        if (checkBeneficiaryHasTransactions(beneficiary.name, beneficiary.id)) {
            false
        } else {
            beneficiaryDao.deleteBeneficiary(beneficiary)
            true
        }
    }

    // Warehouse item visibility is controlled by the association flag. Hiding an
    // item from a warehouse table must never erase its stock history or serial identities.
    suspend fun addItemDirectlyToWarehouse(
        warehouseId: Long,
        itemId: Long,
        quantity: Double,
        customMinStock: Double? = null,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي"
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val existingAssociation = warehouseItemAssociationDao.getAllAssociationsList()
                .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
            val currentStock = calculateWarehouseItemStock(warehouseId, itemId)
            val membershipAlreadyActive = existingAssociation?.isRemoved == false ||
                (existingAssociation == null && currentStock > 0.0001)

            if (membershipAlreadyActive) {
                // Selecting an item already shown in this warehouse adds more stock rows;
                // it does not create another catalogue item or duplicate the association.
                if (quantity <= 0.0001) null
                else adjustWarehouseStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    newQuantity = currentStock + quantity,
                    reasonNote = "",
                    actorName = actorName,
                    actorDeviceName = actorDeviceName,
                    voucherSupplierName = "توريد إلى المخزن"
                )
            } else {
                warehouseItemAssociationDao.insertAssociation(
                    (existingAssociation ?: WarehouseItemAssociation(
                        warehouseId = warehouseId,
                        itemId = itemId,
                        customMinStock = customMinStock,
                        isRemoved = false
                    )).copy(
                        customMinStock = customMinStock ?: existingAssociation?.customMinStock,
                        isRemoved = false
                    )
                )

                val preservedStock = calculateWarehouseItemStock(warehouseId, itemId)
                if (preservedStock > 0.0001 || quantity <= 0.0001) {
                    // Restore existing voucher/adjustment stock instead of overwriting it
                    // with the quantity field used for a brand-new item.
                    null
                } else {
                    adjustWarehouseStock(
                        warehouseId = warehouseId,
                        itemId = itemId,
                        newQuantity = quantity,
                        reasonNote = "",
                        actorName = actorName,
                        actorDeviceName = actorDeviceName,
                        voucherSupplierName = "توريد إلى المخزن"
                    )
                }
            }
        }
    }

    /** Re-activate a previously hidden item while preserving its exact stock and units. */
    suspend fun restoreRemovedWarehouseItem(warehouseId: Long, itemId: Long): Double? =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val existing = warehouseItemAssociationDao.getAllAssociationsList()
                    .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
                    ?: return@withTransaction null
                if (!existing.isRemoved) return@withTransaction null

                warehouseItemAssociationDao.insertAssociation(existing.copy(isRemoved = false))
                calculateWarehouseItemStock(warehouseId, itemId)
            }
        }

    /**
     * Hide an item from this warehouse's table only. Stock movements, balances,
     * serial records, and metadata remain intact so Add Item can restore the row.
     */
    suspend fun removeItemFromWarehouse(
        warehouseId: Long,
        itemId: Long,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي"
    ): Pair<Long?, List<ItemUnitSerialRecord>> = withContext(Dispatchers.IO) {
        database.withTransaction {
            val existingAssociation = warehouseItemAssociationDao.getAllAssociationsList()
                .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
            warehouseItemAssociationDao.insertAssociation(
                (existingAssociation ?: WarehouseItemAssociation(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    customMinStock = null,
                    isRemoved = true
                )).copy(isRemoved = true)
            )
            // No stock adjustment and no serial deletion: this is a table hide operation only.
            null to emptyList()
        }
    }

    /**
     * Permanently remove one warehouse item's row data. Historical voucher headers remain,
     * while the zero-balance adjustment establishes a clean stock baseline for a later re-add.
     */
    suspend fun permanentlyDeleteItemFromWarehouse(
        warehouseId: Long,
        itemId: Long,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي",
        relatedDeletedItemNames: List<String> = emptyList(),
        deletionBatchId: String = ""
    ): PermanentWarehouseItemDeletionResult = withContext(Dispatchers.IO) {
        database.withTransaction {
            val deletedSerialRecords = itemUnitSerialDao.getAllSerialsForWarehouseItem(warehouseId, itemId)
                .distinctBy { it.id }
            val item = itemDao.getItemById(itemId)
            val relatedNames = (relatedDeletedItemNames + item?.name.orEmpty())
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            val deletedQuantity = calculateWarehouseItemStock(warehouseId, itemId)
            val deletionMetadata = JSONObject()
                .put("kind", "WAREHOUSE_ITEM_DELETION")
                .put("deletedQuantity", deletedQuantity)
                .put("remainingQuantity", 0.0)
                .put("itemNames", JSONArray().apply { relatedNames.forEach { put(it) } })
                .put("deletionBatchId", deletionBatchId)
                .toString()
            val adjustment = adjustWarehouseStockAndReturnPreviousQuantity(
                warehouseId = warehouseId,
                itemId = itemId,
                newQuantity = 0.0,
                reasonNote = "حذف صنف نهائياً من المخزن",
                actorName = actorName,
                actorDeviceName = actorDeviceName,
                voucherSupplierName = "حذف صنف من المخزن",
                voucherItemQuantity = deletedQuantity,
                voucherItemNotes = deletionMetadata
            )
            itemUnitSerialDao.deleteAllSerialsForWarehouseItem(warehouseId, itemId)
            // Create or update the removed-membership tombstone. Some catalogue items
            // are visible by default without a warehouse_items row; UPDATE alone would
            // affect zero rows and the supposedly deleted final item would remain visible.
            val existingAssociation = warehouseItemAssociationDao.getAllAssociationsList()
                .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
            warehouseItemAssociationDao.insertAssociation(
                (existingAssociation ?: WarehouseItemAssociation(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    customMinStock = null,
                    isRemoved = true
                )).copy(isRemoved = true)
            )
            PermanentWarehouseItemDeletionResult(
                deletedSerialRecords = deletedSerialRecords,
                adjustmentVoucherId = adjustment.voucherId,
                deletedQuantity = adjustment.previousQuantity,
                remainingQuantity = 0.0
            )
        }
    }

    suspend fun updateWarehouseItemMinStock(
        warehouseId: Long,
        itemId: Long,
        customMinStock: Double
    ) = withContext(Dispatchers.IO) {
        warehouseItemAssociationDao.insertAssociation(
            WarehouseItemAssociation(
                warehouseId = warehouseId,
                itemId = itemId,
                customMinStock = customMinStock,
                isRemoved = false
            )
        )
    }

    suspend fun validateInwardVoucherUpdate(
        voucherId: Long,
        destWarehouseId: Long,
        newLineItems: List<VoucherItem>
    ): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        val existingVoucher = voucherDao.getVoucherById(voucherId)
        if (existingVoucher == null) return@withContext Pair(true, null)

        val oldItemsMap = existingVoucher.items.associate { it.itemId to it.quantity }

        for (newItem in newLineItems) {
            val oldQty = oldItemsMap[newItem.itemId] ?: 0.0
            val diff = newItem.quantity - oldQty
            if (diff < -0.0001) {
                val currentStock = getWarehouseItemStockQty(destWarehouseId, newItem.itemId)
                if (currentStock + diff < -0.0001) {
                    return@withContext Pair(
                        false,
                        "لا يمكن تقليل كمية الصنف \"${newItem.itemName}\" بمقدار ${kotlin.math.abs(diff).toInt()} لأن الرصيد المتوفر حالياً في المخزن (${currentStock.toInt()}) لا يكفي لتغطية الكميات المنصرفة سابقاً!"
                    )
                }
            }
        }
        Pair(true, null)
    }

    /** Ensure imported item rows are registered in their destination warehouse, preserving custom minimum stock. */
    suspend fun ensureWarehouseItemAssociation(warehouseId: Long, itemId: Long) = withContext(Dispatchers.IO) {
        require(warehouseDao.getWarehouseById(warehouseId) != null) { "المخزن المحدد غير موجود" }
        require(itemDao.getItemById(itemId) != null) { "الصنف المحدد غير موجود" }
        val existing = warehouseItemAssociationDao.getAllAssociationsList()
            .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
        if (existing == null || existing.isRemoved) {
            warehouseItemAssociationDao.insertAssociation(
                (existing ?: WarehouseItemAssociation(warehouseId = warehouseId, itemId = itemId))
                    .copy(isRemoved = false)
            )
        }
    }
    // 7. Stock Adjustment (with mandatory reason note)
    suspend fun adjustWarehouseStock(
        warehouseId: Long,
        itemId: Long,
        newQuantity: Double,
        reasonNote: String,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي",
        voucherSupplierName: String = "تسوية جردية للمخزون",
        voucherItemQuantity: Double? = null,
        voucherItemNotes: String? = null
    ): Long? = adjustWarehouseStockAndReturnPreviousQuantity(
        warehouseId = warehouseId,
        itemId = itemId,
        newQuantity = newQuantity,
        reasonNote = reasonNote,
        actorName = actorName,
        actorDeviceName = actorDeviceName,
        voucherSupplierName = voucherSupplierName,
        voucherItemQuantity = voucherItemQuantity,
        voucherItemNotes = voucherItemNotes
    ).voucherId

    /**
     * Validate and commit a stock adjustment using one authoritative balance read
     * inside the same Room transaction. The previous ViewModel path read the same
     * balance once for validation and again inside the transaction.
     */
    suspend fun adjustWarehouseStockAndReturnPreviousQuantity(
        warehouseId: Long,
        itemId: Long,
        newQuantity: Double,
        reasonNote: String,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي",
        voucherSupplierName: String = "تسوية جردية للمخزون",
        preventSerialStockDecrease: Boolean = false,
        voucherItemQuantity: Double? = null,
        voucherItemNotes: String? = null
    ): WarehouseStockAdjustmentResult = withContext(Dispatchers.IO) {
        database.withTransaction {
            require(newQuantity.isFinite() && newQuantity >= 0.0) { "كمية الرصيد لا يمكن أن تكون سالبة" }
            val currentStock = calculateWarehouseItemStock(warehouseId, itemId)
            if (preventSerialStockDecrease) {
                require(newQuantity + 0.0001 >= currentStock) {
                    "لا يمكن تقليل رصيد الصنف الذي يحتوي على أرقام تسلسلية. احذف الوحدات المحددة من شاشة الترقيم أولاً."
                }
            }
            val item = itemDao.getItemById(itemId)
            val now = System.currentTimeMillis()
            // Use the same stable ID for the adjustment baseline and its display voucher.
            // The voucher is excluded from stock arithmetic; the log supplies the absolute balance.
            val adjustmentId = nextCloudSafeId()
            val log = StockAdjustmentLog(
                id = adjustmentId,
                warehouseId = warehouseId,
                itemId = itemId,
                oldQuantity = currentStock,
                newQuantity = newQuantity,
                reasonNote = reasonNote,
                adjustedAt = now
            )
            adjustmentDao.insertLog(log)

            val voucher = Voucher(
                id = adjustmentId,
                voucherNumber = "ADJ-$adjustmentId",
                voucherType = VoucherType.INWARD,
                date = now,
                destinationWarehouseId = warehouseId,
                supplierName = voucherSupplierName,
                receiverName = "أمين المخزن",
                disburserName = "أمين المخزن",
                beneficiaryName = "تسوية رصيد",
                notes = "تعديل رصيد: $reasonNote",
                createdAt = now,
                createdBy = actorName,
                deviceName = actorDeviceName
            )
            voucherDao.insertVoucher(voucher)
            voucherDao.insertVoucherItems(
                listOf(
                    VoucherItem(
                        id = nextCloudSafeId(),
                        voucherId = adjustmentId,
                        itemId = itemId,
                        itemName = item?.name ?: "صنف",
                        itemUnit = item?.unit ?: "حبة",
                        packageQuantity = 0.0,
                        singleQuantity = voucherItemQuantity ?: newQuantity,
                        quantity = voucherItemQuantity ?: newQuantity,
                        unitPrice = item?.purchasePrice ?: 0.0,
                        notes = voucherItemNotes ?: reasonNote
                    )
                )
            )
            WarehouseStockAdjustmentResult(
                voucherId = adjustmentId,
                previousQuantity = currentStock
            )
        }
    }

    /**
     * Increase an ammunition sub-unit column with one quantity batch row.
     * Never allocate one Room row per physical round.
     */
    suspend fun increaseAmmunitionSubUnitCount(
        warehouseId: Long,
        itemId: Long,
        subUnit: String,
        additionalUnits: Int,
        reasonNote: String,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي"
    ): Pair<Long, List<ItemUnitSerialRecord>> = withContext(Dispatchers.IO) {
        require(additionalUnits > 0) { "يجب أن تكون الزيادة وحدة واحدة على الأقل" }
        database.withTransaction {
            val item = itemDao.getItemById(itemId)
                ?: throw IllegalStateException("الصنف المحدد غير موجود")
            require(item.category.contains("ذخائر", ignoreCase = true)) {
                "هذه العملية مخصصة لأصناف الذخائر فقط"
            }
            val currentStock = calculateWarehouseItemStock(warehouseId, itemId)
            require(currentStock >= 0.0 && kotlin.math.abs(currentStock - currentStock.toInt()) < 0.0001) {
                "رصيد الذخائر الحالي ليس عدداً صحيحاً؛ راجع الرصيد قبل التعديل"
            }
            val newQuantity = currentStock + additionalUnits
            val now = System.currentTimeMillis()
            val adjustmentId = nextCloudSafeId()
            adjustmentDao.insertLog(
                StockAdjustmentLog(
                    id = adjustmentId,
                    warehouseId = warehouseId,
                    itemId = itemId,
                    oldQuantity = currentStock,
                    newQuantity = newQuantity,
                    reasonNote = reasonNote,
                    adjustedAt = now
                )
            )
            voucherDao.insertVoucher(
                Voucher(
                    id = adjustmentId,
                    voucherNumber = "ADJ-$adjustmentId",
                    voucherType = VoucherType.INWARD,
                    date = now,
                    destinationWarehouseId = warehouseId,
                    supplierName = "تسوية جردية للمخزون",
                    receiverName = "أمين المخزن",
                    disburserName = "أمين المخزن",
                    beneficiaryName = "تسوية رصيد",
                    notes = "تعديل رصيد: $reasonNote",
                    createdAt = now,
                    createdBy = actorName,
                    deviceName = actorDeviceName
                )
            )
            voucherDao.insertVoucherItems(
                listOf(
                    VoucherItem(
                        id = nextCloudSafeId(),
                        voucherId = adjustmentId,
                        itemId = itemId,
                        itemName = item.name,
                        itemUnit = item.unit,
                        packageQuantity = 0.0,
                        singleQuantity = newQuantity,
                        quantity = newQuantity,
                        unitPrice = item.purchasePrice,
                        notes = reasonNote
                    )
                )
            )

            val storedSubUnit = subUnit.trim().takeUnless { it == "بدون وحدة" }.orEmpty()
            // Reuse the single adjustment-owned quantity row for this item/sub-unit.
            // Receipt batches remain linked to their inward voucher and are never merged
            // into this row, so editing a count cannot corrupt receipt deletion/restore.
            val existingAdjustmentRow = itemUnitSerialDao.getAmmunitionSerialsForSubUnit(
                warehouseId = warehouseId,
                itemIds = listOf(itemId),
                subUnit = storedSubUnit,
                isExcluded = false
            ).firstOrNull { it.disbursedVoucherId == null && it.inwardVoucherId == null }
            val changedRow = if (existingAdjustmentRow != null) {
                val mergedQuantity = existingAdjustmentRow.quantity.toLong() + additionalUnits.toLong()
                require(mergedQuantity <= Int.MAX_VALUE) {
                    "إجمالي كمية الذخائر أكبر من الحد المسموح"
                }
                existingAdjustmentRow.copy(
                    quantity = mergedQuantity.toInt(),
                    updatedAt = now
                ).also { itemUnitSerialDao.insertOrUpdateSerial(it) }
            } else {
                val row = ItemUnitSerialRecord(
                    id = nextCloudSafeId(),
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = (itemUnitSerialDao.getMaxUnitIndex(warehouseId, itemId) ?: 0) + 1,
                    subUnit = storedSubUnit,
                    quantity = additionalUnits,
                    status = "موجود",
                    updatedAt = now
                )
                var pending = row
                while (true) {
                    val inserted = itemUnitSerialDao.insertSerialsIfAbsent(listOf(pending)).singleOrNull()
                        ?: throw IllegalStateException("تعذر تأكيد حفظ كمية الذخائر؛ أُلغيت العملية")
                    if (inserted > 0L) break
                    pending = pending.copy(id = nextCloudSafeId())
                }
                pending
            }
            adjustmentId to listOf(changedRow)
        }
    }

    private suspend fun findStockAdjustmentLogForVoucher(
        voucher: Voucher,
        items: List<VoucherItem>
    ): StockAdjustmentLog? {
        adjustmentDao.getLogById(voucher.id)?.let { return it }
        val warehouseId = voucher.destinationWarehouseId ?: voucher.sourceWarehouseId ?: return null
        val itemId = items.firstOrNull()?.itemId ?: return null
        val reason = voucher.notes.removePrefix("تعديل رصيد:").trim()
        val candidates = adjustmentDao.getAllLogs().filter {
            it.warehouseId == warehouseId && it.itemId == itemId &&
                kotlin.math.abs(it.adjustedAt - voucher.createdAt) <= 120_000L
        }
        return candidates.firstOrNull { it.reasonNote == reason }
            ?: candidates.minByOrNull { kotlin.math.abs(it.adjustedAt - voucher.createdAt) }
    }

    suspend fun prepareStockAdjustmentVoucherForEdit(voucherId: Long): VoucherWithItems? =
        withContext(Dispatchers.IO) {
            val snapshot = voucherDao.getVoucherById(voucherId) ?: return@withContext null
            if (!snapshot.voucher.isStockAdjustment) return@withContext snapshot
            val log = findStockAdjustmentLogForVoucher(snapshot.voucher, snapshot.items)
                ?: return@withContext snapshot
            snapshot.copy(
                items = snapshot.items.map { line ->
                    if (line.itemId != log.itemId) line else line.copy(
                        packageQuantity = 0.0,
                        mediumQuantity = 0.0,
                        singleQuantity = log.newQuantity,
                        quantity = log.newQuantity
                    )
                }
            )
        }

    suspend fun updateStockAdjustmentVoucher(
        voucher: Voucher,
        items: List<VoucherItem>
    ): Long = withContext(Dispatchers.IO) {
        database.withTransaction {
            val existing = voucherDao.getVoucherById(voucher.id)
                ?: throw IllegalStateException("عملية التسوية غير موجودة")
            val log = findStockAdjustmentLogForVoucher(existing.voucher, existing.items)
                ?: throw IllegalStateException("تعذر العثور على سجل التسوية المرتبط بهذه العملية")
            require(items.size == 1) { "يجب أن تحتوي عملية تعديل الرصيد على صنف واحد فقط" }
            val adjustedItem = items.single()
            require(adjustedItem.itemId == log.itemId) { "لا يمكن تغيير الصنف داخل عملية التسوية؛ عدّل الكمية فقط" }
            require(adjustedItem.quantity >= 0.0) { "كمية الرصيد لا يمكن أن تكون سالبة" }
            val now = System.currentTimeMillis()
            val reason = voucher.notes.removePrefix("تعديل رصيد:").trim()
            adjustmentDao.updateLog(
                log.copy(
                    newQuantity = adjustedItem.quantity,
                    reasonNote = reason,
                    adjustedAt = now
                )
            )
            voucherDao.updateVoucher(voucher.copy(createdAt = now))
            voucherDao.deleteVoucherItemsByVoucherId(voucher.id)
            voucherDao.insertVoucherItems(
                items.map { line ->
                    line.copy(
                        id = if (line.id == 0L) nextCloudSafeId() else line.id,
                        voucherId = voucher.id
                    )
                }
            )
            voucher.id
        }
    }

    suspend fun deleteStockAdjustmentVoucher(voucherId: Long): Long =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val snapshot = voucherDao.getVoucherById(voucherId)
                    ?: throw IllegalStateException("عملية التسوية غير موجودة")
                val log = findStockAdjustmentLogForVoucher(snapshot.voucher, snapshot.items)
                    ?: throw IllegalStateException("تعذر العثور على سجل التسوية المرتبط بهذه العملية")
                adjustmentDao.deleteLogById(log.id)
                voucherDao.deleteVoucherItemsByVoucherId(voucherId)
                voucherDao.deleteVoucherById(voucherId)
                log.id
            }
        }

    /**
     * Delete the visible voucher card while keeping the currently calculated stock unchanged.
     * Absolute baselines are replicated to the linked device with their original IDs.
     */
    suspend fun deleteVoucherPreservingStock(
        voucherId: Long,
        replicatedBaselines: List<StockAdjustmentLog> = emptyList()
    ): List<StockAdjustmentLog> = withContext(Dispatchers.IO) {
        database.withTransaction {
            val snapshot = voucherDao.getVoucherById(voucherId)
                ?: throw IllegalStateException("العملية التي تريد حذفها غير موجودة")
            val voucher = snapshot.voucher
            val lines = snapshot.items
            val latestMovementAt = voucherDao.getAllVouchersWithItemsList()
                .maxOfOrNull { row ->
                    if (row.voucher.createdAt > 0L) row.voucher.createdAt else row.voucher.date
                } ?: 0L
            val preserveBaselineAt = maxOf(
                System.currentTimeMillis(),
                latestMovementAt,
                voucher.createdAt
            ) + 1L

            if (voucher.isStockAdjustment) {
                val existingLog = findStockAdjustmentLogForVoucher(voucher, lines)
                val fallbackLog = if (existingLog == null) {
                    val warehouseId = voucher.destinationWarehouseId ?: voucher.sourceWarehouseId
                        ?: throw IllegalStateException("لا يمكن تحديد مخزن تسوية الرصيد")
                    val itemId = lines.firstOrNull()?.itemId
                        ?: throw IllegalStateException("لا يمكن تحديد صنف تسوية الرصيد")
                    val current = calculateWarehouseItemStock(warehouseId, itemId)
                    StockAdjustmentLog(
                        id = nextCloudSafeId(),
                        warehouseId = warehouseId,
                        itemId = itemId,
                        oldQuantity = current,
                        newQuantity = current,
                        reasonNote = "إبقاء الرصيد عند حذف بطاقة التسوية " + voucher.voucherNumber,
                        adjustedAt = preserveBaselineAt
                    )
                } else null
                if (fallbackLog != null) adjustmentDao.insertLog(fallbackLog)
                // Keep the existing authoritative log; remove only its display voucher.
                voucherDao.deleteVoucherItemsByVoucherId(voucherId)
                voucherDao.deleteVoucherById(voucherId)
                return@withTransaction listOfNotNull(fallbackLog)
            }

            val affectedWarehouseIds = setOfNotNull(
                voucher.sourceWarehouseId,
                voucher.destinationWarehouseId
            )
            val expectedPairs = lines.flatMap { line ->
                affectedWarehouseIds.map { warehouseId -> warehouseId to line.itemId }
            }.toSet()
            val baselines = if (replicatedBaselines.isNotEmpty()) {
                val suppliedPairs = replicatedBaselines.map { it.warehouseId to it.itemId }.toSet()
                require(expectedPairs.all { it in suppliedPairs }) {
                    "بيانات الحفاظ على رصيد المخزون الواردة من الجهاز المرتبط غير مكتملة"
                }
                require(replicatedBaselines.all { row ->
                    row.oldQuantity.isFinite() && row.newQuantity.isFinite() && row.newQuantity >= 0.0 &&
                        row.warehouseId in affectedWarehouseIds && lines.any { it.itemId == row.itemId }
                }) { "بيانات الرصيد المرجعي غير صالحة" }
                replicatedBaselines
            } else {
                val timestamp = preserveBaselineAt
                expectedPairs.map { (warehouseId, itemId) ->
                    val current = calculateWarehouseItemStock(warehouseId, itemId)
                    StockAdjustmentLog(
                        id = nextCloudSafeId(),
                        warehouseId = warehouseId,
                        itemId = itemId,
                        oldQuantity = current,
                        newQuantity = current,
                        reasonNote = "إبقاء الرصيد دون تغيير عند حذف السند " + voucher.voucherNumber,
                        adjustedAt = timestamp
                    )
                }
            }

            // The movement remains in history only as an audit record elsewhere; these
            // snapshots become the exact stock starting point after the card is removed.
            baselines.forEach { adjustmentDao.insertLog(it) }
            // Do not restore serials for a preserve-stock deletion.
            voucherDao.deleteVoucherItemsByVoucherId(voucherId)
            voucherDao.deleteVoucherById(voucherId)
            baselines
        }
    }

    /**
     * Returns only live, in-stock serial rows. Old Room rows may remain after a
     * catalogue item or warehouse association is removed, so they must never be
     * treated as current duplicates or block a replacement item.
     */
    private suspend fun getLiveUndisbursedSerials(): List<ItemUnitSerialRecord> {
        val liveItemIds = itemDao.getAllItemsList().map { it.id }.toSet()
        val liveWarehouseIds = warehouseDao.getAllWarehousesList().map { it.id }.toSet()
        val removedWarehouseItems = warehouseItemAssociationDao.getAllAssociationsList()
            .filter { it.isRemoved }
            .map { it.warehouseId to it.itemId }
            .toSet()

        return itemUnitSerialDao.getAllSerialsList().filter { row ->
            row.serialNumber.isNotBlank() &&
                row.disbursedVoucherId == null &&
                !row.isExcluded &&
                row.itemId in liveItemIds &&
                row.warehouseId in liveWarehouseIds &&
                (row.warehouseId to row.itemId) !in removedWarehouseItems
        }
    }

    suspend fun findDuplicateSerialNumberGroups(
        allowedWarehouseIds: Set<Long>? = null
    ): List<DuplicateSerialGroup> = withContext(Dispatchers.IO) {
        val itemNames = itemDao.getAllItemsList().associateBy { it.id }
        val warehouseNames = warehouseDao.getAllWarehousesList().associateBy { it.id }
        val serials = getLiveUndisbursedSerials()
            .filter { it.serialNumber.isNotBlank() }
            .filter { allowedWarehouseIds == null || it.warehouseId in allowedWarehouseIds }
        if (serials.isEmpty()) return@withContext emptyList()

        // A serial is a duplicate only within the same catalogue item. The same
        // printed number on two different products is valid and must not be reported.
        serials.groupBy { it.itemId to it.serialNumber.trim().uppercase(Locale.ROOT) }
            // Every persisted row is a distinct unit claim. Do not collapse two
            // separate records merely because legacy data reused the same unit index.
            .filterValues { it.size > 1 }
            .map { (_, rows) ->
                DuplicateSerialGroup(
                    serialNumber = rows.first().serialNumber.trim(),
                    entries = rows.sortedWith(compareBy({ it.warehouseId }, { it.unitIndex }))
                        .map { row ->
                            DuplicateSerialEntry(
                                recordId = row.id,
                                itemId = row.itemId,
                                itemName = itemNames[row.itemId]?.name ?: "صنف محذوف (" + row.itemId + ")",
                                warehouseId = row.warehouseId,
                                warehouseName = warehouseNames[row.warehouseId]?.name ?: "مخزن محذوف (" + row.warehouseId + ")",
                                unitIndex = row.unitIndex,
                                status = row.status.ifBlank { "موجود" },
                                notes = row.notes,
                                isDisbursed = false
                            )
                        }
                )
            }
            .sortedWith(compareBy({ it.entries.firstOrNull()?.itemName.orEmpty() }, { it.serialNumber.lowercase(Locale.ROOT) }))
    }

    suspend fun validateUniqueSerialNumbers(changedSerials: List<ItemUnitSerialRecord>) =
        withContext(Dispatchers.IO) {
            val candidates = changedSerials.filter {
                it.serialNumber.isNotBlank() && it.disbursedVoucherId == null && !it.isExcluded
            }
            if (candidates.isEmpty()) return@withContext

            val localDuplicates = candidates
                .groupBy { it.itemId to it.serialNumber.trim().uppercase(Locale.ROOT) }
                .entries.firstOrNull { (_, rows) -> rows.size > 1 }
            if (localDuplicates != null) {
                throw IllegalArgumentException(
                    "الرقم المميز (" + localDuplicates.value.first().serialNumber +
                        ") مكرر في أكثر من وحدة للصنف نفسه ضمن البيانات الجاري حفظها."
                )
            }

            val itemIds = candidates.map { it.itemId }.distinct()
            val normalizedNumbers = candidates
                .map { it.serialNumber.trim().uppercase(Locale.ROOT) }
                .distinct()
            val stored = itemIds.chunked(400).flatMap { itemBatch ->
                normalizedNumbers.chunked(400).flatMap { numberBatch ->
                    itemUnitSerialDao.getLiveUndisbursedSerialsForNumbers(
                        itemIds = itemBatch,
                        normalizedSerialNumbers = numberBatch
                    )
                }
            }
            val storedByIdentity = stored.groupBy {
                it.itemId to it.serialNumber.trim().uppercase(Locale.ROOT)
            }
            for (candidate in candidates) {
                val normalized = candidate.serialNumber.trim().uppercase(Locale.ROOT)
                val duplicate = storedByIdentity[candidate.itemId to normalized].orEmpty().firstOrNull { row ->
                    !(candidate.id > 0L && row.id == candidate.id) &&
                        !(candidate.id == 0L && row.warehouseId == candidate.warehouseId &&
                            row.itemId == candidate.itemId && row.unitIndex == candidate.unitIndex)
                }
                if (duplicate != null) {
                    val itemName = itemDao.getItemById(duplicate.itemId)?.name ?: "هذا الصنف"
                    val warehouseName = warehouseDao.getWarehouseById(duplicate.warehouseId)?.name ?: "مخزن آخر"
                    throw IllegalArgumentException(
                        "الرقم المميز (" + candidate.serialNumber.trim() + ") مستخدم مسبقاً لصنف (" +
                            itemName + ") في مخزن (" + warehouseName + ") — الوحدة رقم " + duplicate.unitIndex + "."
                    )
                }
            }
        }

    suspend fun getWarehouseItemStockQty(warehouseId: Long, itemId: Long): Double =
        withContext(Dispatchers.IO) { calculateWarehouseItemStock(warehouseId, itemId) }

    private suspend fun calculateWarehouseItemStock(warehouseId: Long, itemId: Long): Double {
        val item = itemDao.getItemById(itemId)
        val firstWarehouseId = warehouseDao.getAllWarehousesList().firstOrNull()?.id
        val latestAdjustment = adjustmentDao.getLatestLogForWarehouseItem(warehouseId, itemId)
        val startingBalance = latestAdjustment?.newQuantity
            ?: if (firstWarehouseId == warehouseId) item?.openingStock ?: 0.0 else 0.0
        val movementsAfterBaseline = voucherDao.getNetMovementForWarehouseItemAfter(
            warehouseId = warehouseId,
            itemId = itemId,
            afterTimestamp = latestAdjustment?.adjustedAt ?: 0L
        )
        return startingBalance + movementsAfterBaseline
    }

    // Item Unit Serial Tracking (الرقم المميز والحالة والملاحظات)
    fun getSerialsForWarehouseItem(warehouseId: Long, itemId: Long): Flow<List<ItemUnitSerialRecord>> {
        return itemUnitSerialDao.getSerialsForWarehouseItem(warehouseId, itemId)
    }

    /**
     * Observe only the active section and selected category. A warehouse can contain
     * a long history of disbursed/excluded unit rows; materializing that entire history
     * every time the screen opens caused unnecessary memory pressure on the owner device.
     */
    fun observeSerialRecordsForWarehouse(
        warehouseId: Long,
        itemIds: Collection<Long>,
        isExcluded: Boolean
    ): Flow<List<ItemUnitSerialRecord>> {
        val batches = itemIds.asSequence().filter { it > 0L }.distinct().toList().chunked(300)
        if (batches.isEmpty()) return emptyFlow()
        return combine(batches.map { batch ->
            itemUnitSerialDao.observeSerialsForWarehouseItems(
                warehouseId = warehouseId,
                itemIds = batch,
                isExcluded = isExcluded
            )
        }) { batchResults ->
            batchResults.flatMap { it }
        }
    }

    fun observeSerialRecordsForWarehouses(warehouseIds: Collection<Long>): Flow<List<ItemUnitSerialRecord>> {
        val batches = warehouseIds.distinct().chunked(500)
        if (batches.isEmpty()) return emptyFlow()
        return combine(batches.map { batch ->
            itemUnitSerialDao.observeSerialsForWarehouses(batch)
        }) { batchResults ->
            batchResults.flatMap { it }
        }
    }

    suspend fun getAllSerialsForWarehouseItem(
        warehouseId: Long,
        itemId: Long
    ): List<ItemUnitSerialRecord> = withContext(Dispatchers.IO) {
        itemUnitSerialDao.getAllSerialsForWarehouseItem(warehouseId, itemId)
    }

    /** Load only edited serial rows; table-wide reads made one-cell saves scale with inventory size. */
    suspend fun getSerialRecordsByIds(ids: Collection<Long>): List<ItemUnitSerialRecord> =
        withContext(Dispatchers.IO) {
            ids.asSequence().filter { it > 0L }.distinct().toList()
                .chunked(400)
                .flatMap { batch -> itemUnitSerialDao.getSerialsByIds(batch) }
        }

    fun observeAmmunitionSubUnitCounts(
        warehouseId: Long,
        itemIds: Collection<Long>
    ): Flow<List<AmmunitionSubUnitCount>> {
        val batches = itemIds.distinct().chunked(500)
        if (batches.isEmpty()) return emptyFlow()
        return combine(batches.map { batch ->
            itemUnitSerialDao.observeAmmunitionSubUnitCounts(warehouseId, batch)
        }) { batchResults ->
            batchResults.flatMap { it }
        }
    }

    fun observeWarehouseItemSerialSummaries(): Flow<List<WarehouseItemSerialSummary>> =
        itemUnitSerialDao.observeWarehouseItemSerialSummaries()

    suspend fun getAmmunitionSerialsForSubUnit(
        warehouseId: Long,
        itemIds: Collection<Long>,
        subUnit: String,
        isExcluded: Boolean
    ): List<ItemUnitSerialRecord> = withContext(Dispatchers.IO) {
        val allowedItemIds = itemIds.distinct()
        if (allowedItemIds.isEmpty()) return@withContext emptyList()
        val normalizedSubUnit = subUnit.trim().takeUnless {
            it.isBlank() || it.equals("بدون وحدة", ignoreCase = true)
        }.orEmpty()
        allowedItemIds.chunked(500).flatMap { batch ->
            itemUnitSerialDao.getAmmunitionSerialsForSubUnit(
                warehouseId = warehouseId,
                itemIds = batch,
                subUnit = normalizedSubUnit,
                isExcluded = isExcluded
            )
        }
    }

    suspend fun getExcludedAmmunitionSerialsForItems(
        warehouseId: Long,
        itemIds: Collection<Long>
    ): List<ItemUnitSerialRecord> = withContext(Dispatchers.IO) {
        itemIds.distinct().chunked(500).flatMap { idBatch ->
            itemUnitSerialDao.getExcludedSerialsForWarehouseItems(
                warehouseId = warehouseId,
                itemIds = idBatch
            )
        }
    }

    suspend fun getSerialsList(warehouseId: Long, itemId: Long): List<ItemUnitSerialRecord> = withContext(Dispatchers.IO) {
        itemUnitSerialDao.getSerialsList(warehouseId, itemId)
    }

    suspend fun getAmmunitionSubUnitCount(
        warehouseId: Long,
        itemId: Long,
        subUnit: String
    ): Int = withContext(Dispatchers.IO) {
        val normalized = subUnit.trim().takeUnless { it.isBlank() || it == "بدون وحدة" }.orEmpty()
        itemUnitSerialDao.getAmmunitionQuantityForSubUnit(warehouseId, itemId, normalized)
    }

    /**
     * Reduce an ammunition sub-unit by quantity, consuming the newest batch rows first.
     * A partial reduction updates one row's quantity; it never creates/deletes one row
     * per physical round.
     */
    suspend fun deleteAmmunitionSubUnitUnitsAndReduceStock(
        warehouseId: Long,
        itemId: Long,
        subUnit: String,
        unitsToRemove: Int,
        reasonNote: String,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي"
    ): SerialUnitDeletionResult = withContext(Dispatchers.IO) {
        require(unitsToRemove > 0) { "يجب تحديد وحدة واحدة على الأقل للحذف" }
        database.withTransaction {
            val normalized = subUnit.trim().takeUnless { it.isBlank() || it == "بدون وحدة" }.orEmpty()
            val rows = itemUnitSerialDao.getAmmunitionSerialsForSubUnit(
                warehouseId = warehouseId,
                itemIds = listOf(itemId),
                subUnit = normalized,
                isExcluded = false
            ).filter { it.disbursedVoucherId == null }
            val availableCount = rows.sumOf { it.quantity.coerceAtLeast(0) }
            require(availableCount >= unitsToRemove) {
                "تغير عدد وحدات الذخائر؛ حدّث الجدول ثم أعد المحاولة"
            }

            var remaining = unitsToRemove
            val deletedRows = mutableListOf<ItemUnitSerialRecord>()
            val changedRows = mutableListOf<ItemUnitSerialRecord>()
            val archiveRows = mutableListOf<ItemUnitSerialRecord>()
            val now = System.currentTimeMillis()
            rows.forEach { record ->
                if (remaining <= 0) return@forEach
                val currentBatchCount = record.quantity.coerceAtLeast(0)
                if (currentBatchCount <= 0) return@forEach
                val taken = minOf(currentBatchCount, remaining)
                if (taken == currentBatchCount) {
                    val deleted = itemUnitSerialDao.deleteSerialsByIds(listOf(record.id))
                    check(deleted == 1) {
                        "تغيرت سجلات الذخائر أثناء الحفظ؛ لم يكتمل تعديل العدد"
                    }
                    deletedRows += record
                    archiveRows += record
                } else {
                    val updated = record.copy(
                        quantity = currentBatchCount - taken,
                        updatedAt = now
                    )
                    itemUnitSerialDao.insertOrUpdateSerial(updated)
                    changedRows += updated
                    // Keep the removed portion independently recoverable without
                    // overwriting the smaller remaining batch on restore.
                    archiveRows += record.copy(
                        id = nextCloudSafeId(),
                        quantity = taken,
                        updatedAt = now
                    )
                }
                remaining -= taken
            }
            check(remaining == 0) {
                "تغير عدد وحدات الذخائر؛ حدّث الجدول ثم أعد المحاولة"
            }

            val currentQuantity = calculateWarehouseItemStock(warehouseId, itemId)
            val balanceReduction = minOf(currentQuantity.coerceAtLeast(0.0), unitsToRemove.toDouble())
            val excessRecordsDeleted = (unitsToRemove - balanceReduction.toInt()).coerceAtLeast(0)
            val adjustmentId = if (balanceReduction > 0.0001) {
                adjustWarehouseStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    newQuantity = (currentQuantity - balanceReduction).coerceAtLeast(0.0),
                    reasonNote = reasonNote,
                    actorName = actorName,
                    actorDeviceName = actorDeviceName
                )
            } else null

            SerialUnitDeletionResult(
                deletedRecords = deletedRows,
                adjustmentVoucherId = adjustmentId,
                excessRecordsDeleted = excessRecordsDeleted,
                balanceReduced = balanceReduction,
                retainedSelectedRecordIds = emptySet(),
                changedRecords = changedRows,
                archiveRecords = archiveRows
            )
        }
    }

    suspend fun getSerialSubUnits(): List<SerialSubUnit> = withContext(Dispatchers.IO) {
        serialSubUnitDao.getAllList()
    }

    suspend fun insertSerialSubUnit(name: String): Long = withContext(Dispatchers.IO) {
        val clean = name.trim()
        require(clean.isNotBlank()) { "اسم الوحدة الفرعية مطلوب" }
        require(serialSubUnitDao.getAllList().none { it.name.equals(clean, ignoreCase = true) }) {
            "اسم الوحدة الفرعية موجود بالفعل"
        }
        serialSubUnitDao.insert(SerialSubUnit(id = nextCloudSafeId(), name = clean))
    }

    suspend fun updateSerialSubUnit(unit: SerialSubUnit, newName: String) = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        require(clean.isNotBlank()) { "اسم الوحدة الفرعية مطلوب" }
        require(serialSubUnitDao.getAllList().none { it.id != unit.id && it.name.equals(clean, ignoreCase = true) }) {
            "اسم الوحدة الفرعية مستخدم بالفعل"
        }
        serialSubUnitDao.update(unit.copy(name = clean))
    }

    suspend fun deleteSerialSubUnit(unit: SerialSubUnit) = withContext(Dispatchers.IO) {
        serialSubUnitDao.delete(unit)
    }

    suspend fun getNextStartUnitIndex(warehouseId: Long, itemId: Long): Int = withContext(Dispatchers.IO) {
        (itemUnitSerialDao.getMaxUnitIndex(warehouseId, itemId) ?: 0) + 1
    }

    /**
     * Repairs legacy numeric Excel identifiers stored as decimal text (for example "123.0").
     * Only exact non-negative integers are rewritten; fractional identifiers are left intact
     * because rounding them could change the identity of a unit.
     * Returns Pair(repairedRows, fractionalRowsNeedingManualReview).
     */
    suspend fun normalizeLegacySerialIdentifiers(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        // Keyset paging keeps startup memory bounded even when the serial table has
        // grown very large. Updating serialNumber does not change the primary key,
        // so continuing from the last ID cannot skip or repeat a row.
        val batchSize = 300
        var afterId = Long.MIN_VALUE
        var repaired = 0
        var fractional = 0
        val now = System.currentTimeMillis()
        fun normalizeDigits(value: String): String = buildString(value.length) {
            value.forEach { ch ->
                append(
                    when (ch) {
                        in '٠'..'٩' -> '0' + (ch - '٠')
                        in '۰'..'۹' -> '0' + (ch - '۰')
                        in '０'..'９' -> '0' + (ch - '０')
                        else -> ch
                    }
                )
            }
        }
        while (true) {
            val batch = itemUnitSerialDao.getSerialsBatchAfterId(afterId, batchSize)
            if (batch.isEmpty()) break
            batch.forEach { record ->
                val raw = record.serialNumber.trim()
                val normalized = normalizeDigits(raw)
                if (normalized.isBlank() || normalized.matches(Regex("[0-9]+"))) {
                    if (normalized != record.serialNumber) {
                        itemUnitSerialDao.updateSerialNumberById(record.id, normalized, now)
                        repaired++
                    }
                    return@forEach
                }
                val decimalIntegerPart = Regex("^([0-9]+)\\.0+$").matchEntire(normalized)?.groupValues?.get(1)
                val numeric = runCatching { java.math.BigDecimal(normalized) }.getOrNull() ?: return@forEach
                if (numeric.signum() < 0) return@forEach
                val exact = numeric.stripTrailingZeros()
                if (decimalIntegerPart != null || exact.scale() <= 0) {
                    // Preserve leading zeros when an Excel text cell carries them (e.g. 00123.0).
                    val canonical = decimalIntegerPart
                        ?: runCatching { exact.toBigIntegerExact().toString() }.getOrNull()
                        ?: return@forEach
                    if (canonical != record.serialNumber) {
                        itemUnitSerialDao.updateSerialNumberById(record.id, canonical, now)
                        repaired++
                    }
                } else {
                    fractional++
                }
            }
            afterId = batch.last().id
            if (batch.size < batchSize) break
        }
        repaired to fractional
    }

    suspend fun saveSerialsAndReturn(serials: List<ItemUnitSerialRecord>): List<ItemUnitSerialRecord> = withContext(Dispatchers.IO) {
        if (serials.isEmpty()) return@withContext emptyList()
        database.withTransaction {
            val identities = serials.map { Triple(it.warehouseId, it.itemId, it.unitIndex) }
            val explicitIds = serials.mapNotNull { it.id.takeIf { id -> id > 0L } }
            require(identities.distinct().size == identities.size) {
                "توجد وحدات مكررة بنفس رقم التسلسل داخل قائمة الحفظ"
            }
            require(explicitIds.distinct().size == explicitIds.size) {
                "معرّف الوحدة الداخلية مكرر داخل قائمة الحفظ"
            }

            // Load only rows explicitly being edited. A full-table serial read on every
            // save made a one-cell edit slower as the database grew.
            val existingRows = explicitIds.chunked(400).flatMap { itemUnitSerialDao.getSerialsByIds(it) }
            val existingById = existingRows.associateBy { it.id }
            val assignedIds = explicitIds.toMutableSet()
            val now = System.currentTimeMillis()

            fun allocateId(): Long {
                while (true) {
                    val candidate = nextCloudSafeId()
                    if (candidate > 0L && assignedIds.add(candidate)) return candidate
                }
            }

            val prepared = serials.mapTo(mutableListOf()) { rec ->
                val resolvedId = if (rec.id > 0L) {
                    val existing = existingById[rec.id]
                        ?: throw IllegalStateException("الوحدة ذات المعرّف ${rec.id} لم تعد موجودة؛ حدّث القائمة قبل الحفظ")
                    require(
                        existing.warehouseId == rec.warehouseId &&
                            existing.itemId == rec.itemId
                    ) {
                        "معرّف الوحدة ${rec.id} مرتبط حالياً بمخزن أو صنف آخر؛ حدّث القائمة قبل الحفظ"
                    }
                    rec.id
                } else {
                    allocateId()
                }
                rec.copy(id = resolvedId, updatedAt = now)
            }

            // Existing IDs are verified before REPLACE is used. New IDs use INSERT IGNORE,
            // so a rare random collision can never overwrite an unrelated unit.
            val existingPrepared = prepared.filter { it.id in existingById }
            existingPrepared.chunked(400).forEach { itemUnitSerialDao.insertOrUpdateSerials(it) }

            var pendingNew = serials.indices
                .filter { serials[it].id <= 0L }
                .map { index -> index to prepared[index] }
            while (pendingNew.isNotEmpty()) {
                val retry = mutableListOf<Pair<Int, ItemUnitSerialRecord>>()
                pendingNew.chunked(400).forEach { batch ->
                    val insertedIds = itemUnitSerialDao.insertSerialsIfAbsent(batch.map { it.second })
                    check(insertedIds.size == batch.size) {
                        "تعذر تأكيد حفظ صفوف الوحدات؛ أُلغيت العملية"
                    }
                    batch.forEachIndexed { index, (inputIndex, row) ->
                        if (insertedIds[index] <= 0L) {
                            val replacement = row.copy(id = allocateId())
                            prepared[inputIndex] = replacement
                            retry += inputIndex to replacement
                        }
                    }
                }
                pendingNew = retry
            }

            val persistedRows = prepared.map { it.id }.distinct().chunked(400)
                .flatMap { itemUnitSerialDao.getSerialsByIds(it) }
            val persistedById = persistedRows.associateBy { it.id }
            check(persistedById.size == prepared.size) {
                "لم يتم حفظ جميع الأرقام المميزة في قاعدة البيانات"
            }
            prepared.map { expected ->
                val actual = persistedById[expected.id]
                    ?: throw IllegalStateException("تعذر التحقق من حفظ بيانات الوحدة رقم ${expected.unitIndex}")
                check(actual.warehouseId == expected.warehouseId &&
                    actual.itemId == expected.itemId &&
                    actual.unitIndex == expected.unitIndex &&
                    actual.quantity == expected.quantity &&
                    actual.serialNumber == expected.serialNumber &&
                    actual.subUnit == expected.subUnit &&
                    actual.status == expected.status &&
                    actual.statusDate == expected.statusDate &&
                    actual.fuelTypeOverride == expected.fuelTypeOverride &&
                    actual.fuelTankCapacityOverride == expected.fuelTankCapacityOverride &&
                    actual.notes == expected.notes &&
                    actual.receiverNameOverride == expected.receiverNameOverride &&
                    actual.inwardVoucherId == expected.inwardVoucherId &&
                    actual.isExcluded == expected.isExcluded &&
                    actual.exclusionDate == expected.exclusionDate &&
                    actual.exclusionReason == expected.exclusionReason &&
                    actual.exclusionAttachmentsJson == expected.exclusionAttachmentsJson
                ) {
                    "تعذر التحقق من حفظ بيانات الوحدة رقم " + expected.unitIndex
                }
                actual
            }
        }
    }

    suspend fun saveSerials(serials: List<ItemUnitSerialRecord>) {
        saveSerialsAndReturn(serials)
    }

    /**
     * Make active serial rows match the current warehouse quantity. The database
     * ID remains the permanent hidden identity; unitIndex is only the visible order.
     */
    /**
     * Reconcile the number of serial rows with stock without ever guessing which
     * physical unit should be removed. A stock mismatch is not permission to delete
     * rows by their visible unitIndex; only an explicit delete-by-ID action may do that.
     *
     * If more populated rows exist than the current balance, keep those rows for review.
     * Surplus blank placeholders are safely removed; missing rows are created with new IDs.
     */
    suspend fun ensureSerialUnitsForStock(
        warehouseId: Long,
        itemId: Long,
        expectedCount: Int
    ): SerialUnitReconciliationResult =
        ensureSerialUnitsForWarehouseStock(warehouseId, listOf(itemId to expectedCount))[itemId]
            ?: SerialUnitReconciliationResult(
                records = emptyList(),
                deletedRecords = emptyList(),
                changed = false
            )

    /**
     * Reconcile every row-managed item in one warehouse in a single transaction.
     * The old screen path opened one transaction per item and re-read the whole
     * serial table to reserve IDs for every new placeholder.
     */
    suspend fun ensureSerialUnitsForWarehouseStock(
        warehouseId: Long,
        expectedCounts: Collection<Pair<Long, Int>>
    ): Map<Long, SerialUnitReconciliationResult> = withContext(Dispatchers.IO) {
        val expectedByItem = expectedCounts.toMap()
        require(expectedByItem.values.all { it >= 0 }) { "عدد الوحدات لا يمكن أن يكون سالباً" }
        if (expectedByItem.isEmpty()) return@withContext emptyMap()

        database.withTransaction {
            // Reconcile only item IDs whose stock changed. Reading every unit in the
            // warehouse on each one-row edit made save cost grow with unrelated stock.
            val requestedItemIds = expectedByItem.keys.toList()
            val currentRowsByItem = requestedItemIds.chunked(400)
                .flatMap { itemBatch ->
                    itemUnitSerialDao.getSerialsForWarehouseItems(warehouseId, itemBatch)
                }
                .groupBy { it.itemId }
            val orderedRowsByItem = mutableMapOf<Long, List<ItemUnitSerialRecord>>()
            val deletedRowsByItem = mutableMapOf<Long, List<ItemUnitSerialRecord>>()
            val changedByItem = mutableMapOf<Long, Boolean>()
            val rowsToDelete = mutableListOf<Long>()
            val rowsToUpdate = mutableListOf<ItemUnitSerialRecord>()
            val newRowsByItem = mutableMapOf<Long, MutableList<ItemUnitSerialRecord>>()
            val pendingNewRows = mutableListOf<Pair<Long, ItemUnitSerialRecord>>()
            val allocatedIds = mutableSetOf<Long>()
            val now = System.currentTimeMillis()

            fun allocateId(): Long {
                while (true) {
                    val candidate = nextCloudSafeId()
                    if (candidate > 0L && allocatedIds.add(candidate)) return candidate
                }
            }

            expectedByItem.forEach { (itemId, expectedCount) ->
                val currentRows = currentRowsByItem[itemId].orEmpty()
                    .distinctBy { it.id }
                    .sortedWith(compareBy<ItemUnitSerialRecord> { it.unitIndex }.thenBy { it.id })

                // Preserve populated units. Only safe blank placeholders may be removed
                // when the actual stock balance is smaller than the current row count.
                val safeSurplusRows = selectSafeSurplusSerialRows(currentRows, expectedCount)
                val safeSurplusIds = safeSurplusRows.mapTo(mutableSetOf()) { it.id }
                val retainedRows = currentRows.filterNot { it.id in safeSurplusIds }
                val orderedRows = retainedRows.mapIndexed { index, record ->
                    val visibleIndex = index + 1
                    if (record.unitIndex == visibleIndex) record
                    else record.copy(unitIndex = visibleIndex, updatedAt = now)
                }
                val changedRows = serialRowsNeedingIndexUpdate(currentRows, orderedRows)
                rowsToDelete += safeSurplusRows.map { it.id }
                rowsToUpdate += changedRows
                orderedRowsByItem[itemId] = orderedRows
                deletedRowsByItem[itemId] = safeSurplusRows
                changedByItem[itemId] =
                    safeSurplusRows.isNotEmpty() || changedRows.isNotEmpty()

                var nextUnitIndex = orderedRows.size + 1
                while (nextUnitIndex <= expectedCount) {
                    val newRecord = ItemUnitSerialRecord(
                        id = allocateId(),
                        warehouseId = warehouseId,
                        itemId = itemId,
                        unitIndex = nextUnitIndex,
                        serialNumber = "",
                        subUnit = "",
                        status = "موجود",
                        statusDate = "",
                        fuelTypeOverride = "",
                        fuelTankCapacityOverride = null,
                        notes = "",
                        disbursedVoucherId = null,
                        updatedAt = now
                    )
                    pendingNewRows += itemId to newRecord
                    nextUnitIndex++
                    changedByItem[itemId] = true
                }
            }

            rowsToDelete.chunked(400).forEach { itemUnitSerialDao.deleteSerialsByIds(it) }
            rowsToUpdate.chunked(400).forEach { itemUnitSerialDao.insertOrUpdateSerials(it) }

            // Use INSERT IGNORE for newly generated IDs. A collision is retried with a
            // fresh ID instead of allowing REPLACE to overwrite an unrelated unit.
            var pending = pendingNewRows
            while (pending.isNotEmpty()) {
                val retry = mutableListOf<Pair<Long, ItemUnitSerialRecord>>()
                pending.chunked(400).forEach { batch ->
                    val insertedIds = itemUnitSerialDao.insertSerialsIfAbsent(batch.map { it.second })
                    check(insertedIds.size == batch.size) {
                        "تعذر تأكيد إنشاء صفوف الوحدات؛ أُلغيت المراجعة"
                    }
                    batch.forEachIndexed { index, (itemId, record) ->
                        if (insertedIds[index] > 0L) {
                            newRowsByItem.getOrPut(itemId) { mutableListOf() }.add(record)
                        } else {
                            retry += itemId to record.copy(id = allocateId())
                        }
                    }
                }
                pending = retry
            }

            expectedByItem.keys.associateWith { itemId ->
                SerialUnitReconciliationResult(
                    records = orderedRowsByItem[itemId].orEmpty() +
                        newRowsByItem[itemId].orEmpty(),
                    deletedRecords = deletedRowsByItem[itemId].orEmpty(),
                    changed = changedByItem[itemId] == true
                )
            }
        }
    }

    /**
     * Compact the visible sequence when a unit leaves or returns to a warehouse.
     * The hidden record IDs never change.
     */
    private suspend fun reindexActiveSerialUnits(
        warehouseId: Long,
        itemId: Long,
        updatedAt: Long
    ) {
        val rows = itemUnitSerialDao.getSerialsList(warehouseId, itemId)
            .sortedWith(compareBy<ItemUnitSerialRecord> { it.unitIndex }.thenBy { it.id })
        val changedRows = rows.mapIndexedNotNull { index, record ->
            val visibleIndex = index + 1
            if (record.unitIndex == visibleIndex) null
            else record.copy(unitIndex = visibleIndex, updatedAt = updatedAt)
        }
        if (changedRows.isNotEmpty()) itemUnitSerialDao.insertOrUpdateSerials(changedRows)
    }

    private suspend fun hideWarehouseItemAfterLastActiveRowDeletion(
        warehouseId: Long,
        itemId: Long,
        remainingQuantity: Double
    ) {
        if (remainingQuantity > 0.0001) return
        if (itemUnitSerialDao.getActiveSerialCount(warehouseId, itemId) > 0) return
        if (itemUnitSerialDao.getExcludedSerialsList(warehouseId, itemId).isNotEmpty()) return
        val existing = warehouseItemAssociationDao.getAllAssociationsList()
            .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
        warehouseItemAssociationDao.insertAssociation(
            (existing ?: WarehouseItemAssociation(
                warehouseId = warehouseId,
                itemId = itemId,
                customMinStock = null,
                isRemoved = true
            )).copy(isRemoved = true)
        )
    }

    /**
     * Remove selected units by their permanent hidden IDs and reduce the absolute
     * warehouse balance in the same transaction.
     */
    suspend fun deleteSerialUnitsAndReduceStock(
        warehouseId: Long,
        itemId: Long,
        serialRecordIds: Set<Long>,
        reasonNote: String,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي",
        relatedDeletedItemNames: List<String> = emptyList(),
        deletionBatchId: String = ""
    ): SerialUnitDeletionResult = withContext(Dispatchers.IO) {
        require(serialRecordIds.isNotEmpty()) { "حدد وحدة واحدة على الأقل للحذف" }
        database.withTransaction {
            val activeRows = itemUnitSerialDao.getSerialsList(warehouseId, itemId)
                .distinctBy { it.id }
            val selectedRows = activeRows.filter { it.id in serialRecordIds }
            require(selectedRows.isNotEmpty()) { "الوحدات المحددة لم تعد موجودة في هذا المخزن" }
            require(selectedRows.size == serialRecordIds.size) {
                "تغيرت بعض الوحدات المحددة؛ حدّث القائمة ثم أعد المحاولة"
            }

            val currentQuantity = getWarehouseItemStockQty(warehouseId, itemId)
            val catalogueItem = itemDao.getItemById(itemId)
            val namesForDeletion = (relatedDeletedItemNames + catalogueItem?.name.orEmpty())
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            fun deletionVoucherNotes(deletedQuantity: Double, remainingQuantity: Double): String =
                JSONObject()
                    .put("kind", "WAREHOUSE_ITEM_DELETION")
                    .put("deletedQuantity", deletedQuantity)
                    .put("remainingQuantity", remainingQuantity)
                    .put("itemNames", JSONArray().apply { namesForDeletion.forEach { put(it) } })
                    .put("deletionBatchId", deletionBatchId)
                    .toString()

            if (catalogueItem?.category?.contains("ذخائر", ignoreCase = true) == true) {
                // A selected ammunition row is a quantity batch, not one physical round.
                val removedQuantity = selectedRows.sumOf { it.quantity.coerceAtLeast(0) }.toDouble()
                val balanceReduction = minOf(currentQuantity.coerceAtLeast(0.0), removedQuantity)
                selectedRows.forEach { row ->
                    check(itemUnitSerialDao.deleteSerialById(row.id) == 1) {
                        "تغيرت دفعة الذخائر أثناء الحذف؛ حدّث الجدول ثم أعد المحاولة"
                    }
                }
                val remainingQuantity = (currentQuantity - balanceReduction).coerceAtLeast(0.0)
                // Always create an operation voucher for an explicit deletion, including
                // stale rows whose removal does not change the real stock balance.
                val adjustmentId = adjustWarehouseStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    newQuantity = remainingQuantity,
                    reasonNote = reasonNote,
                    actorName = actorName,
                    actorDeviceName = actorDeviceName,
                    voucherSupplierName = "حذف صنف من المخزن",
                    voucherItemQuantity = removedQuantity,
                    voucherItemNotes = deletionVoucherNotes(removedQuantity, remainingQuantity)
                )
                hideWarehouseItemAfterLastActiveRowDeletion(warehouseId, itemId, remainingQuantity)
                return@withTransaction SerialUnitDeletionResult(
                    deletedRecords = selectedRows,
                    adjustmentVoucherId = adjustmentId,
                    excessRecordsDeleted = (removedQuantity - balanceReduction).toInt().coerceAtLeast(0),
                    balanceReduced = balanceReduction,
                    retainedSelectedRecordIds = emptySet(),
                    archiveRecords = emptyList()
                )
            }
            val deletionPlan = planSerialUnitDeletion(activeRows, serialRecordIds, currentQuantity)
            require(deletionPlan.recordsToDelete.isNotEmpty()) {
                "لم يتم العثور على سجلات زائدة أو وحدات صالحة للحذف ضمن التحديد الحالي"
            }

            deletionPlan.recordsToDelete.forEach { itemUnitSerialDao.deleteSerialById(it.id) }
            reindexActiveSerialUnits(warehouseId, itemId, System.currentTimeMillis())

            val remainingQuantity = (currentQuantity - deletionPlan.balanceReduction).coerceAtLeast(0.0)
            val deletedQuantity = deletionPlan.recordsToDelete
                .sumOf { it.quantity.coerceAtLeast(0) }
                .toDouble()
            // Keep a separate voucher for the deletion, even if the rows were surplus
            // and the stock balance therefore remains unchanged.
            val adjustmentId = adjustWarehouseStock(
                warehouseId = warehouseId,
                itemId = itemId,
                newQuantity = remainingQuantity,
                reasonNote = reasonNote,
                actorName = actorName,
                actorDeviceName = actorDeviceName,
                voucherSupplierName = "حذف صنف من المخزن",
                voucherItemQuantity = deletedQuantity,
                voucherItemNotes = deletionVoucherNotes(deletedQuantity, remainingQuantity)
            )

            hideWarehouseItemAfterLastActiveRowDeletion(warehouseId, itemId, remainingQuantity)
            SerialUnitDeletionResult(
                deletedRecords = deletionPlan.recordsToDelete,
                adjustmentVoucherId = adjustmentId,
                excessRecordsDeleted = deletionPlan.excessRecordsToDelete,
                balanceReduced = deletionPlan.balanceReduction,
                retainedSelectedRecordIds = deletionPlan.retainedSelectedRecordIds,
                archiveRecords = emptyList()
            )
        }
    }

    suspend fun getAllSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord> = withContext(Dispatchers.IO) {
        itemUnitSerialDao.getAllSerialsForWarehouse(warehouseId)
    }

    suspend fun getNonAmmunitionSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord> =
        withContext(Dispatchers.IO) {
            itemUnitSerialDao.getNonAmmunitionSerialsForWarehouse(warehouseId)
        }

    suspend fun getExcludedSerialsList(warehouseId: Long, itemId: Long): List<ItemUnitSerialRecord> =
        withContext(Dispatchers.IO) { itemUnitSerialDao.getExcludedSerialsList(warehouseId, itemId) }

    suspend fun getAllExcludedSerialsForWarehouse(warehouseId: Long): List<ItemUnitSerialRecord> =
        withContext(Dispatchers.IO) { itemUnitSerialDao.getAllExcludedSerialsForWarehouse(warehouseId) }

    /**
     * Remove a serialized item only from the excluded stock list.
     * Active stock and the warehouse-item association are intentionally untouched.
     */
    suspend fun deleteExcludedSerialUnitsForItem(
        warehouseId: Long,
        itemId: Long,
        serialRecordIds: Set<Long>? = null
    ): List<ItemUnitSerialRecord> = withContext(Dispatchers.IO) {
        database.withTransaction {
            val allExcludedRows = itemUnitSerialDao.getExcludedSerialsList(warehouseId, itemId)
                .distinctBy { it.id }
            val excludedRows = if (serialRecordIds == null) allExcludedRows
            else allExcludedRows.filter { it.id in serialRecordIds }
            if (serialRecordIds != null) {
                require(excludedRows.size == serialRecordIds.size) {
                    "تغيرت بعض الوحدات المستبعدة؛ حدّث القائمة ثم أعد المحاولة"
                }
            }
            excludedRows.forEach { itemUnitSerialDao.deleteSerialById(it.id) }
            excludedRows
        }
    }

    /**
     * Restore a previously deleted warehouse-table row from its audit snapshot.
     * Serial identity and distinguished number are checked before any row or balance
     * is written. Restoring an active row increases stock only by the amount that
     * was actually removed when the row was deleted; excluded rows never change stock.
     */
    suspend fun restoreDeletedSerialRows(
        warehouseId: Long,
        itemId: Long,
        deletedRecords: List<ItemUnitSerialRecord>,
        targetSection: String,
        restoreQuantity: Double,
        requireRemovedMembership: Boolean = false,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي"
    ): Pair<List<ItemUnitSerialRecord>, Long?> = withContext(Dispatchers.IO) {
        require(targetSection == "ACTIVE" || targetSection == "EXCLUDED") { "قسم الاستعادة غير معروف" }
        require(restoreQuantity >= 0.0 && restoreQuantity.isFinite()) { "كمية الاستعادة غير صحيحة" }
        require(deletedRecords.all { it.warehouseId == warehouseId && it.itemId == itemId }) {
            "يجب أن تخص الصفوف المحذوفة مخزناً وصنفاً واحداً"
        }
        require(deletedRecords.all { it.disbursedVoucherId == null }) {
            "لا يمكن استعادة صف مرتبط بسند صرف"
        }
        database.withTransaction {
            val existingRows = itemUnitSerialDao.getAllSerialsForWarehouseItem(warehouseId, itemId)
                .distinctBy { it.id }
            val currentAssociation = warehouseItemAssociationDao.getAllAssociationsList()
                .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
            val allExistingRecords = itemUnitSerialDao.getAllSerialsList()
            if (requireRemovedMembership && currentAssociation?.isRemoved == false) {
                val onlyExcludedRowsRemain = existingRows.all { it.isExcluded }
                val currentQuantity = getWarehouseItemStockQty(warehouseId, itemId)
                require(onlyExcludedRowsRemain && currentQuantity <= 0.0001) {
                    "لا يمكن استعادة الصف لأن الصنف نفسه أُضيف بالفعل إلى هذا المخزن"
                }
            }
            val allExistingIds = allExistingRecords.mapTo(mutableSetOf()) { it.id }
            require(deletedRecords.map { it.id }.distinct().size == deletedRecords.size) {
                "نسخة الصفوف المحذوفة تحتوي على معرفات مكررة"
            }
            require(deletedRecords.none { it.id in allExistingIds }) {
                "تعذر الاستعادة لأن أحد الصفوف المحذوفة موجود بالفعل؛ حدّث القائمة أولاً"
            }
            val selectedNumbers = deletedRecords.map { it.serialNumber.trim() }
                .filter { it.isNotBlank() }
                .map { it.lowercase(Locale.ROOT) }
            require(selectedNumbers.distinct().size == selectedNumbers.size) {
                "لا يمكن الاستعادة لأن الصفوف المحددة تحتوي على أرقام مميزة مكررة للصنف نفسه"
            }
            val existingNumbers = allExistingRecords.asSequence()
                .filter { it.itemId == itemId }
                .map { it.serialNumber.trim() }
                .filter { it.isNotBlank() }
                .map { it.lowercase(Locale.ROOT) }
                .toSet()
            val conflicting = deletedRecords.firstOrNull { row ->
                row.serialNumber.trim().isNotBlank() &&
                    row.serialNumber.trim().lowercase(Locale.ROOT) in existingNumbers
            }?.serialNumber?.trim()
            require(conflicting == null) {
                "لا يمكن إعادة الرقم المميز ($conflicting) لأن الصنف نفسه يحمل هذا الرقم بالفعل في المخزن"
            }

            val now = System.currentTimeMillis()
            val targetExcluded = targetSection == "EXCLUDED"
            val targetRows = if (targetExcluded) existingRows.filter { it.isExcluded }
                else existingRows.filter { !it.isExcluded && it.disbursedVoucherId == null }
            val nextIndex = (targetRows.maxOfOrNull { it.unitIndex } ?: 0) + 1
            val restored = deletedRecords
                .sortedWith(compareBy<ItemUnitSerialRecord> { it.unitIndex }.thenBy { it.id })
                .mapIndexed { offset, row ->
                    row.copy(
                        unitIndex = nextIndex + offset,
                        disbursedVoucherId = null,
                        isExcluded = targetExcluded,
                        exclusionDate = if (targetExcluded) row.exclusionDate else "",
                        exclusionReason = if (targetExcluded) row.exclusionReason else "",
                        exclusionAttachmentsJson = if (targetExcluded) row.exclusionAttachmentsJson else "[]",
                        updatedAt = now
                    )
                }
            if (restored.isNotEmpty()) itemUnitSerialDao.insertOrUpdateSerials(restored)

            val existingAssociation = warehouseItemAssociationDao.getAllAssociationsList()
                .firstOrNull { it.warehouseId == warehouseId && it.itemId == itemId }
            warehouseItemAssociationDao.insertAssociation(
                (existingAssociation ?: WarehouseItemAssociation(
                    warehouseId = warehouseId,
                    itemId = itemId
                )).copy(isRemoved = false)
            )
            val adjustmentId = if (!targetExcluded && restoreQuantity > 0.0001) {
                val currentQuantity = getWarehouseItemStockQty(warehouseId, itemId)
                adjustWarehouseStock(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    newQuantity = currentQuantity + restoreQuantity,
                    reasonNote = "إعادة صفوف محذوفة من سجل العمليات إلى المخزون الفعلي",
                    actorName = actorName,
                    actorDeviceName = actorDeviceName
                )
            } else null
            if (!targetExcluded) reindexActiveSerialUnits(warehouseId, itemId, now)
            val finalRows = (if (targetExcluded) {
                itemUnitSerialDao.getExcludedSerialsList(warehouseId, itemId)
            } else {
                itemUnitSerialDao.getSerialsList(warehouseId, itemId)
            }).filter { row -> restored.any { it.id == row.id } }
            finalRows to adjustmentId
        }
    }

    /**
     * Move selected serial identities into the excluded section without changing
     * their IDs or unit metadata. The active stock balance is reduced atomically.
     */
    suspend fun excludeSerialUnits(
        warehouseId: Long,
        itemId: Long,
        serialRecordIds: Set<Long>,
        exclusionDate: String,
        exclusionReason: String,
        attachmentsJson: String,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي"
    ): Pair<List<ItemUnitSerialRecord>, Long?> = withContext(Dispatchers.IO) {
        require(serialRecordIds.isNotEmpty()) { "حدد وحدة واحدة على الأقل للاستبعاد" }
        require(exclusionDate.isNotBlank()) { "تاريخ الاستبعاد مطلوب" }
        require(exclusionReason.isNotBlank()) { "سبب الاستبعاد مطلوب" }
        database.withTransaction {
            val activeRows = itemUnitSerialDao.getSerialsList(warehouseId, itemId).distinctBy { it.id }
            val selected = activeRows.filter { it.id in serialRecordIds }
            require(selected.isNotEmpty() && selected.size == serialRecordIds.size) {
                "تغيرت الوحدات المحددة؛ حدّث القائمة ثم أعد المحاولة"
            }
            val selectedQuantity = selected.sumOf { it.quantity.coerceAtLeast(0) }.toDouble()
            val currentQuantity = getWarehouseItemStockQty(warehouseId, itemId)
            require(currentQuantity + 0.0001 >= selectedQuantity) {
                "الرصيد الفعلي لا يكفي لاستبعاد الكمية المحددة"
            }
            val now = System.currentTimeMillis()
            val excluded = selected.map { row ->
                row.copy(
                    isExcluded = true,
                    exclusionDate = exclusionDate.trim(),
                    exclusionReason = exclusionReason.trim(),
                    exclusionAttachmentsJson = attachmentsJson.ifBlank { "[]" },
                    updatedAt = now
                )
            }
            itemUnitSerialDao.insertOrUpdateSerials(excluded)
            reindexActiveSerialUnits(warehouseId, itemId, now)
            val adjustmentId = adjustWarehouseStock(
                warehouseId = warehouseId,
                itemId = itemId,
                newQuantity = (currentQuantity - selectedQuantity).coerceAtLeast(0.0),
                reasonNote = "استبعاد ${selectedQuantity.toInt()} وحدة إلى المستبعدات: ${exclusionReason.trim()}",
                actorName = actorName,
                actorDeviceName = actorDeviceName,
                voucherSupplierName = "استبعاد إلى المستبعدات"
            )
            excluded to adjustmentId
        }
    }

    /** Restore excluded units into active stock while retaining their immutable IDs. */
    suspend fun restoreExcludedSerialUnits(
        warehouseId: Long,
        itemId: Long,
        serialRecordIds: Set<Long>,
        actorName: String = "",
        actorDeviceName: String = "الجهاز الرئيسي"
    ): Pair<List<ItemUnitSerialRecord>, Long?> = withContext(Dispatchers.IO) {
        require(serialRecordIds.isNotEmpty()) { "حدد وحدة واحدة على الأقل لإعادتها إلى الفعلي" }
        database.withTransaction {
            val excludedRows = itemUnitSerialDao.getExcludedSerialsList(warehouseId, itemId)
            val selected = excludedRows.filter { it.id in serialRecordIds }
            require(selected.isNotEmpty() && selected.size == serialRecordIds.size) {
                "بعض الوحدات المحددة لم تعد ضمن المستبعدات"
            }
            // Never restore a distinguished number that is already assigned to an
            // active unit of the same item in this warehouse.
            val activeSerialNumbers = itemUnitSerialDao.getSerialsList(warehouseId, itemId)
                .map { it.serialNumber.trim() }
                .filter { it.isNotBlank() }
                .map { it.lowercase(Locale.ROOT) }
                .toSet()
            val selectedSerialNumbers = selected.map { it.serialNumber.trim() }
                .filter { it.isNotBlank() }
                .map { it.lowercase(Locale.ROOT) }
            require(selectedSerialNumbers.size == selectedSerialNumbers.distinct().size) {
                "لا يمكن استعادة الوحدات لأن بينها أرقاماً مميزة مكررة للصنف نفسه"
            }
            val conflictingNumber = selected.firstOrNull { row ->
                row.serialNumber.trim().isNotBlank() &&
                    row.serialNumber.trim().lowercase(Locale.ROOT) in activeSerialNumbers
            }?.serialNumber?.trim()
            require(conflictingNumber == null) {
                "لا يمكن استعادة الرقم المميز ($conflictingNumber) لأنه مستخدم بالفعل للصنف نفسه في المخزن الفعلي. غيّر الرقم أو عالج التعارض أولاً."
            }
            val restoreCount = selected.sumOf { it.quantity.coerceAtLeast(0) }
            val currentQuantity = getWarehouseItemStockQty(warehouseId, itemId)
            val nextIndex = (itemUnitSerialDao.getMaxUnitIndex(warehouseId, itemId) ?: 0) + 1
            val now = System.currentTimeMillis()
            val restored = selected.sortedWith(compareBy<ItemUnitSerialRecord> { it.unitIndex }.thenBy { it.id })
                .mapIndexed { offset, row ->
                    row.copy(
                        unitIndex = nextIndex + offset,
                        isExcluded = false,
                        updatedAt = now
                    )
                }
            itemUnitSerialDao.insertOrUpdateSerials(restored)
            val adjustmentId = adjustWarehouseStock(
                warehouseId = warehouseId,
                itemId = itemId,
                newQuantity = currentQuantity + restoreCount,
                reasonNote = "توريد $restoreCount وحدة من المستبعدات إلى المخزون الفعلي",
                actorName = actorName,
                actorDeviceName = actorDeviceName,
                voucherSupplierName = "توريد من المستبعدات"
            )
            restored to adjustmentId
        }
    }

    // 8. Sequential Voucher Number Generator (Non-editable, Unique)
    suspend fun generateNextVoucherNumber(type: VoucherType, warehouseId: Long? = null): String = withContext(Dispatchers.IO) {
        val numbers = if (warehouseId != null) {
            voucherDao.getVoucherNumbersForTypeAndWarehouse(type.name, warehouseId)
        } else {
            voucherDao.getVoucherNumbersForType(type.name)
        }
        // Use the largest stored suffix, not COUNT(*), so deleting an old voucher never
        // causes a previously issued number to be reused.
        val lastNumber = numbers.mapNotNull { it.substringAfterLast('-').toIntOrNull() }.maxOrNull() ?: 1000
        val prefix = when (type) {
            VoucherType.INWARD -> "IN"
            VoucherType.TRANSFER -> "TR"
            VoucherType.DISBURSEMENT -> "OUT"
        }
        if (warehouseId != null) "$prefix-W$warehouseId-${lastNumber + 1}" else "$prefix-${lastNumber + 1}"
    }

    private suspend fun prepareTransferVoucherItems(
        sourceWarehouseId: Long,
        destinationWarehouseId: Long,
        items: List<VoucherItem>,
        updatedAt: Long,
        allowAlreadyAtDestination: Boolean = false
    ): List<VoucherItem> {
        require(sourceWarehouseId > 0L && destinationWarehouseId > 0L && sourceWarehouseId != destinationWarehouseId) {
            "يجب اختيار مخزنين مختلفين لإتمام التحويل"
        }

        val itemById = itemDao.getAllItemsList().associateBy { it.id }
        val associations = warehouseItemAssociationDao.getAllAssociationsList()
            .associateBy { it.warehouseId to it.itemId }
        val reservedSerialIds = mutableMapOf<Long, MutableSet<Long>>()
        val destinationNextIndex = mutableMapOf<Long, Int>()

        suspend fun nextIndex(warehouseId: Long, itemId: Long, cache: MutableMap<Long, Int>): Int {
            val next = cache[itemId] ?: ((itemUnitSerialDao.getMaxUnitIndex(warehouseId, itemId) ?: 0) + 1)
            cache[itemId] = next + 1
            return next
        }

        val normalized = mutableListOf<VoucherItem>()
        for (line in items) {
            val association = associations[destinationWarehouseId to line.itemId]
            if (association == null) {
                warehouseItemAssociationDao.insertAssociation(
                    WarehouseItemAssociation(
                        warehouseId = destinationWarehouseId,
                        itemId = line.itemId,
                        customMinStock = null,
                        isRemoved = false
                    )
                )
            } else if (association.isRemoved) {
                warehouseItemAssociationDao.insertAssociation(association.copy(isRemoved = false))
            }

            val isAmmunition = itemById[line.itemId]?.category?.trim()
                ?.contains("ذخائر", ignoreCase = true) == true
            if (isAmmunition) {
                val subUnitLabel = line.serialSubUnit.trim()
                require(subUnitLabel.isNotBlank()) {
                    "اختر الوحدة الفرعية التي سيتم التحويل منها للصنف (${line.itemName})"
                }
                val normalizedSubUnit = subUnitLabel
                    .takeUnless { it.equals("بدون وحدة", ignoreCase = true) }
                    .orEmpty()
                val roundedQuantity = kotlin.math.round(line.quantity)
                require(
                    line.quantity.isFinite() &&
                        roundedQuantity >= 1.0 &&
                        roundedQuantity <= Int.MAX_VALUE.toDouble() &&
                        kotlin.math.abs(line.quantity - roundedQuantity) <= 0.0001
                ) {
                    "كمية الذخائر المحولة للصنف (${line.itemName}) يجب أن تكون عدداً صحيحاً"
                }
                val requestedCount = roundedQuantity.toInt()
                val explicitBatchId = line.sourceSerialRecordId?.takeIf { it > 0L }

                if (allowAlreadyAtDestination && explicitBatchId != null) {
                    val alreadyMoved = itemUnitSerialDao.getSerialById(explicitBatchId)
                    if (alreadyMoved?.warehouseId == destinationWarehouseId) {
                        require(
                            alreadyMoved.itemId == line.itemId &&
                                alreadyMoved.subUnit.trim().equals(normalizedSubUnit, ignoreCase = true) &&
                                alreadyMoved.quantity == requestedCount
                        ) {
                            "دفعة الذخائر المستلمة لا تطابق كمية أو وحدة سند التحويل"
                        }
                        normalized.add(
                            line.copy(
                                sourceUnitIndex = line.sourceUnitIndex ?: alreadyMoved.unitIndex,
                                quantity = alreadyMoved.quantity.toDouble(),
                                singleQuantity = alreadyMoved.quantity.toDouble()
                            )
                        )
                        continue
                    }
                }

                val activeBatches = itemUnitSerialDao.getAmmunitionSerialsForSubUnit(
                    warehouseId = sourceWarehouseId,
                    itemIds = listOf(line.itemId),
                    subUnit = normalizedSubUnit,
                    isExcluded = false
                ).filter { it.disbursedVoucherId == null && it.quantity > 0 }
                val sourceBatches = if (explicitBatchId != null) {
                    activeBatches.filter { it.id == explicitBatchId }
                } else {
                    activeBatches
                }
                if (explicitBatchId != null && sourceBatches.isEmpty()) {
                    throw IllegalStateException("دفعة الذخائر المحددة لم تعد موجودة في مخزن المصدر")
                }

                var remaining = requestedCount
                val reservedForItem = reservedSerialIds.getOrPut(line.itemId) { mutableSetOf() }
                var segmentIndex = 0
                for (batch in sourceBatches) {
                    if (remaining <= 0) break
                    if (batch.id in reservedForItem) continue
                    val available = batch.quantity.coerceAtLeast(0)
                    if (available <= 0) continue
                    val taken = minOf(available, remaining)
                    val originalSourceIndex = batch.unitIndex
                    val destinationIndex = nextIndex(destinationWarehouseId, line.itemId, destinationNextIndex)
                    val destinationBatch = if (taken == available) {
                        batch.copy(
                            warehouseId = destinationWarehouseId,
                            unitIndex = destinationIndex,
                            disbursedVoucherId = null,
                            updatedAt = updatedAt
                        ).also { itemUnitSerialDao.insertOrUpdateSerial(it) }
                    } else {
                        itemUnitSerialDao.insertOrUpdateSerial(
                            batch.copy(quantity = available - taken, updatedAt = updatedAt)
                        )
                        var pending = batch.copy(
                            id = nextCloudSafeId(),
                            warehouseId = destinationWarehouseId,
                            unitIndex = destinationIndex,
                            quantity = taken,
                            disbursedVoucherId = null,
                            updatedAt = updatedAt
                        )
                        while (true) {
                            val inserted = itemUnitSerialDao.insertSerialsIfAbsent(listOf(pending)).singleOrNull()
                                ?: throw IllegalStateException("تعذر حفظ دفعة الذخائر في المخزن المستلم")
                            if (inserted > 0L) break
                            pending = pending.copy(id = nextCloudSafeId())
                        }
                        pending
                    }
                    val persisted = itemUnitSerialDao.getSerialById(destinationBatch.id)
                        ?: throw IllegalStateException("تعذر العثور على دفعة الذخائر في المخزن المستلم")
                    check(
                        persisted.warehouseId == destinationWarehouseId &&
                            persisted.itemId == line.itemId &&
                            persisted.quantity == taken &&
                            persisted.subUnit.trim().equals(normalizedSubUnit, ignoreCase = true)
                    ) {
                        "لم يتم حفظ كمية الذخائر المحولة بالكامل"
                    }
                    reservedForItem.add(destinationBatch.id)
                    normalized.add(
                        line.copy(
                            id = if (segmentIndex == 0) line.id else 0L,
                            packageQuantity = 0.0,
                            mediumQuantity = 0.0,
                            singleQuantity = taken.toDouble(),
                            quantity = taken.toDouble(),
                            sourceSerialRecordId = destinationBatch.id,
                            sourceUnitIndex = originalSourceIndex,
                            serialNumber = persisted.serialNumber,
                            itemStatus = persisted.status,
                            serialSubUnit = subUnitLabel,
                            serialStatusDate = persisted.statusDate,
                            serialFuelTypeOverride = persisted.fuelTypeOverride,
                            serialFuelTankCapacityOverride = persisted.fuelTankCapacityOverride,
                            notes = persisted.notes
                        )
                    )
                    segmentIndex++
                    remaining -= taken
                }
                require(remaining == 0) {
                    val availableCount = sourceBatches.sumOf { it.quantity.coerceAtLeast(0) }
                    "الرصيد غير كافٍ في الفرعية ($normalizedSubUnit) للصنف (${line.itemName}). المتاح: $availableCount"
                }
                continue
            }

            val isSerialized = itemById[line.itemId]?.hasSerialNumbers == true ||
                (line.sourceSerialRecordId ?: 0L) > 0L
            if (!isSerialized) {
                normalized.add(line)
                continue
            }

            val unitsNeeded = ceil(line.quantity.coerceAtLeast(1.0)).toInt().coerceAtLeast(1)
            val selectedRecords = mutableListOf<ItemUnitSerialRecord>()
            val reservedForItem = reservedSerialIds.getOrPut(line.itemId) { mutableSetOf() }

            // A serialized voucher line must identify exactly one concrete row. Never
            // substitute a neighbouring row (or manufacture a new one) when its ID is
            // missing, stale, duplicated, or its quantity asks for multiple units.
            val explicitId = line.sourceSerialRecordId?.takeIf { it > 0L }
                ?: throw IllegalStateException("يجب اختيار الوحدة التسلسلية المطلوبة صراحةً قبل التحويل")
            check(unitsNeeded == 1) {
                "كل وحدة تسلسلية يجب أن تكون في سطر مستقل حتى تنتقل بياناتها مع معرّفها الصحيح"
            }
            val record = itemUnitSerialDao.getSerialById(explicitId)
                ?: throw IllegalStateException(
                    "الوحدة المحددة ذات المعرّف $explicitId لم تعد موجودة؛ ربما حُذفت نهائياً. حدّث القائمة قبل التحويل."
                )
            if (record.itemId != line.itemId) {
                throw IllegalStateException("معرّف الوحدة المحددة لا يطابق الصنف الموجود في سطر التحويل")
            }
            check(reservedForItem.add(record.id)) {
                "تم تحديد الوحدة التسلسلية نفسها أكثر من مرة في سند التحويل"
            }
            if (record.warehouseId == destinationWarehouseId && allowAlreadyAtDestination) {
                // A replayed voucher carries the selected unit's exact metadata. Apply
                // that snapshot to the same immutable ID so a stale remote Room copy
                // cannot replace the sender's current unit details.
                val replayedRecord = record.copy(
                    serialNumber = line.serialNumber,
                    subUnit = line.serialSubUnit,
                    status = line.itemStatus.ifBlank { "موجود" },
                    statusDate = line.serialStatusDate,
                    fuelTypeOverride = line.serialFuelTypeOverride,
                    fuelTankCapacityOverride = line.serialFuelTankCapacityOverride,
                    notes = line.notes,
                    updatedAt = updatedAt
                )
                itemUnitSerialDao.insertOrUpdateSerial(replayedRecord)
                val persistedReplay = itemUnitSerialDao.getSerialById(record.id)
                    ?: throw IllegalStateException("تعذر التحقق من الوحدة المستلمة بعد إعادة تطبيق التحويل")
                check(
                    persistedReplay.warehouseId == destinationWarehouseId &&
                        persistedReplay.serialNumber == line.serialNumber &&
                        persistedReplay.subUnit == line.serialSubUnit &&
                        persistedReplay.status == line.itemStatus.ifBlank { "موجود" } &&
                        persistedReplay.statusDate == line.serialStatusDate &&
                        persistedReplay.fuelTypeOverride == line.serialFuelTypeOverride &&
                        persistedReplay.fuelTankCapacityOverride == line.serialFuelTankCapacityOverride &&
                        persistedReplay.notes == line.notes
                ) { "تعذر استعادة كل تفاصيل الوحدة من سند التحويل" }
                normalized.add(line.copy(sourceUnitIndex = line.sourceUnitIndex ?: record.unitIndex))
                continue
            }
            if (record.warehouseId != sourceWarehouseId) {
                throw IllegalStateException("الوحدة ذات الرقم " + record.serialNumber + " لم تعد موجودة في مخزن المصدر")
            }
            if (record.disbursedVoucherId != null) {
                throw IllegalStateException("لا يمكن تحويل وحدة مصروفة أو غير متاحة")
            }
            selectedRecords.add(record)

            selectedRecords.forEachIndexed { index, record ->
                val originalSourceIndex = record.unitIndex
                val destinationIndex = nextIndex(destinationWarehouseId, line.itemId, destinationNextIndex)
                // Keep the source device's selected Room record authoritative during
                // a local move. During a remote replay, however, this Room row may be stale;
                // apply the sender's full metadata snapshot to the SAME stable ID.
                val destinationRecord = if (allowAlreadyAtDestination) {
                    record.copy(
                        warehouseId = destinationWarehouseId,
                        unitIndex = destinationIndex,
                        serialNumber = line.serialNumber,
                        subUnit = line.serialSubUnit,
                        status = line.itemStatus.ifBlank { "موجود" },
                        statusDate = line.serialStatusDate,
                        fuelTypeOverride = line.serialFuelTypeOverride,
                        fuelTankCapacityOverride = line.serialFuelTankCapacityOverride,
                        notes = line.notes,
                        disbursedVoucherId = null,
                        updatedAt = updatedAt
                    )
                } else {
                    record.copy(
                        warehouseId = destinationWarehouseId,
                        unitIndex = destinationIndex,
                        disbursedVoucherId = null,
                        updatedAt = updatedAt
                    )
                }
                itemUnitSerialDao.insertOrUpdateSerial(destinationRecord)
                val persistedDestination = itemUnitSerialDao.getSerialById(record.id)
                    ?: throw IllegalStateException("تعذر العثور على الوحدة بعد نقلها إلى المخزن المستلم")
                check(
                    persistedDestination.warehouseId == destinationWarehouseId &&
                        persistedDestination.itemId == record.itemId &&
                        persistedDestination.unitIndex == destinationIndex &&
                        persistedDestination.serialNumber == destinationRecord.serialNumber &&
                        persistedDestination.subUnit == destinationRecord.subUnit &&
                        persistedDestination.status == destinationRecord.status &&
                        persistedDestination.statusDate == destinationRecord.statusDate &&
                        persistedDestination.fuelTypeOverride == destinationRecord.fuelTypeOverride &&
                        persistedDestination.fuelTankCapacityOverride == destinationRecord.fuelTankCapacityOverride &&
                        persistedDestination.notes == destinationRecord.notes
                ) {
                    "لم يتم حفظ جميع تفاصيل الوحدة رقم ${record.unitIndex} في المخزن المستلم"
                }
                normalized.add(
                    line.copy(
                        id = if (index == 0) line.id else 0L,
                        packageQuantity = 0.0,
                        mediumQuantity = 0.0,
                        singleQuantity = 1.0,
                        quantity = 1.0,
                        sourceSerialRecordId = record.id,
                        sourceUnitIndex = originalSourceIndex,
                        serialNumber = destinationRecord.serialNumber,
                        itemStatus = destinationRecord.status,
                        serialSubUnit = destinationRecord.subUnit,
                        serialStatusDate = destinationRecord.statusDate,
                        serialFuelTypeOverride = destinationRecord.fuelTypeOverride,
                        serialFuelTankCapacityOverride = destinationRecord.fuelTankCapacityOverride,
                        notes = destinationRecord.notes
                    )
                )
            }
        }

        // unitIndex is an ordinal within each warehouse, not the permanent unit identity.
        // Re-sequence both warehouses after moving selected records, preserving each ID.
        normalized.asSequence()
            .filter { itemById[it.itemId]?.hasSerialNumbers == true || (it.sourceSerialRecordId ?: 0L) > 0L }
            .map { it.itemId }
            .distinct()
            .forEach { itemId ->
                reindexActiveSerialUnits(sourceWarehouseId, itemId, updatedAt)
                reindexActiveSerialUnits(destinationWarehouseId, itemId, updatedAt)
            }
        return normalized
    }

    private suspend fun restoreTransferredSerialRecords(
        voucher: Voucher,
        items: List<VoucherItem>,
        updatedAt: Long
    ) {
        val sourceWarehouseId = voucher.sourceWarehouseId ?: return
        val destinationWarehouseId = voucher.destinationWarehouseId
        val itemById = itemDao.getAllItemsList().associateBy { it.id }

        items.forEach { line ->
            val recordId = line.sourceSerialRecordId?.takeIf { it > 0L }
            if (recordId != null) {
                val current = itemUnitSerialDao.getSerialById(recordId)
                // A missing explicit ID means the tracked unit was permanently removed.
                // Historical transfer vouchers must not recreate it from their old payload.
                if (current != null && (
                    current.warehouseId == sourceWarehouseId ||
                    current.warehouseId == destinationWarehouseId ||
                    current.disbursedVoucherId == voucher.id
                )) {
                    itemUnitSerialDao.insertOrUpdateSerial(
                        current.copy(
                            warehouseId = sourceWarehouseId,
                            unitIndex = line.sourceUnitIndex ?: current.unitIndex,
                            disbursedVoucherId = null,
                            updatedAt = updatedAt
                        )
                    )
                }
            } else if (itemById[line.itemId]?.hasSerialNumbers == true) {
                // Legacy transfer lines without sourceSerialRecordId have no reliable
                // physical-unit identity. Never resurrect a deleted unit from voucher
                // text or sourceUnitIndex; preserving history is safer than guessing.
            }
        }

        // Restore the same IDs, then re-sequence their visible numbers in both
        // warehouses. sourceUnitIndex stays historical voucher metadata only.
        items.asSequence()
            .filter { itemById[it.itemId]?.hasSerialNumbers == true || (it.sourceSerialRecordId ?: 0L) > 0L }
            .map { it.itemId }
            .distinct()
            .forEach { itemId ->
                reindexActiveSerialUnits(sourceWarehouseId, itemId, updatedAt)
                if (destinationWarehouseId != null) {
                    reindexActiveSerialUnits(destinationWarehouseId, itemId, updatedAt)
                }
            }
    }

    /**
     * Ammunition balances are represented by individual serial rows grouped by sub-unit.
     * Convert a requested quantity into exact row identities before saving the voucher,
     * so the selected sub-unit is actually decremented and the same IDs can be restored
     * if the voucher is later edited or deleted.
     */
    private suspend fun prepareAmmunitionDisbursementItems(
        sourceWarehouseId: Long,
        voucherId: Long,
        requestedItems: List<VoucherItem>
    ): List<VoucherItem> {
        val catalogueById = itemDao.getAllItemsList().associateBy { it.id }
        val reservedRecordIds = mutableSetOf<Long>()
        val nextBatchUnitIndex = mutableMapOf<Long, Int>()
        val prepared = mutableListOf<VoucherItem>()
        val now = System.currentTimeMillis()

        requestedItems.forEach { line ->
            val catalogueItem = catalogueById[line.itemId]
            val isAmmunition = catalogueItem?.category?.trim()?.equals("ذخائر", ignoreCase = true) == true
            if (!isAmmunition) {
                prepared += line
                return@forEach
            }

            val subUnitLabel = line.serialSubUnit.trim()
            require(subUnitLabel.isNotBlank()) {
                "اختر الوحدة الفرعية التي سيتم الصرف منها للصنف (${line.itemName})"
            }
            val requestedCount = kotlin.math.round(line.quantity).toInt()
            require(line.quantity > 0.0 && kotlin.math.abs(line.quantity - requestedCount.toDouble()) <= 0.0001) {
                "كمية الذخائر للصنف (${line.itemName}) يجب أن تكون عدداً صحيحاً"
            }
            val expectedSubUnit = if (subUnitLabel.equals("بدون وحدة", ignoreCase = true)) "" else subUnitLabel
            val activeRecords = itemUnitSerialDao.getAmmunitionSerialsForSubUnit(
                warehouseId = sourceWarehouseId,
                itemIds = listOf(line.itemId),
                subUnit = expectedSubUnit,
                isExcluded = false
            ).filter { it.disbursedVoucherId == null && it.quantity > 0 }

            if ((line.sourceSerialRecordId ?: 0L) > 0L) {
                require(requestedCount == 1) {
                    "عند اختيار وحدة تسلسلية محددة يجب أن تكون كمية السطر وحدة واحدة فقط"
                }
                val selected = activeRecords.firstOrNull {
                    it.id == line.sourceSerialRecordId && it.quantity == 1
                } ?: throw IllegalStateException(
                    "الوحدة المختارة للصنف (${line.itemName}) لم تعد متاحة في الفرعية (${subUnitLabel})"
                )
                require(reservedRecordIds.add(selected.id)) {
                    "تم اختيار الوحدة نفسها أكثر من مرة للصنف (${line.itemName})"
                }
                prepared += line.copy(
                    id = 0L,
                    packageQuantity = 0.0,
                    mediumQuantity = 0.0,
                    singleQuantity = 1.0,
                    quantity = 1.0,
                    serialNumber = selected.serialNumber,
                    itemStatus = selected.status,
                    serialStatusDate = selected.statusDate,
                    serialFuelTypeOverride = selected.fuelTypeOverride,
                    serialFuelTankCapacityOverride = selected.fuelTankCapacityOverride,
                    sourceSerialRecordId = selected.id,
                    sourceUnitIndex = selected.unitIndex,
                    serialSubUnit = subUnitLabel
                )
                return@forEach
            }

            require(catalogueItem?.hasSerialNumbers != true) {
                "اختر الوحدة التسلسلية للصنف (${line.itemName}) قبل الصرف"
            }
            var remaining = requestedCount
            for (record in activeRecords) {
                if (remaining <= 0) break
                if (record.id in reservedRecordIds) continue
                val available = record.quantity.coerceAtLeast(0)
                if (available <= 0) continue
                val taken = minOf(available, remaining)
                val selectedBatch = if (taken == available) {
                    record
                } else {
                    // Keep the unsent remainder in its original receipt batch and create
                    // one new batch row for the amount assigned to this voucher.
                    itemUnitSerialDao.insertOrUpdateSerial(
                        record.copy(quantity = available - taken, updatedAt = now)
                    )
                    var nextIndex = nextBatchUnitIndex.getOrPut(line.itemId) {
                        (itemUnitSerialDao.getMaxUnitIndex(sourceWarehouseId, line.itemId) ?: 0) + 1
                    }
                    val newBatch = record.copy(
                        id = nextCloudSafeId(),
                        unitIndex = nextIndex,
                        quantity = taken,
                        disbursedVoucherId = voucherId,
                        updatedAt = now
                    )
                    nextBatchUnitIndex[line.itemId] = nextIndex + 1
                    var pending = newBatch
                    while (true) {
                        val inserted = itemUnitSerialDao.insertSerialsIfAbsent(listOf(pending)).singleOrNull()
                            ?: throw IllegalStateException("تعذر تجهيز كمية الذخائر لسند الصرف")
                        if (inserted > 0L) break
                        pending = pending.copy(id = nextCloudSafeId())
                    }
                    pending
                }
                require(reservedRecordIds.add(selectedBatch.id)) {
                    "تم استخدام دفعة الذخائر نفسها أكثر من مرة في سند الصرف"
                }
                prepared += line.copy(
                    id = 0L,
                    packageQuantity = 0.0,
                    mediumQuantity = 0.0,
                    singleQuantity = taken.toDouble(),
                    quantity = taken.toDouble(),
                    serialNumber = selectedBatch.serialNumber,
                    itemStatus = selectedBatch.status,
                    serialStatusDate = selectedBatch.statusDate,
                    serialFuelTypeOverride = selectedBatch.fuelTypeOverride,
                    serialFuelTankCapacityOverride = selectedBatch.fuelTankCapacityOverride,
                    sourceSerialRecordId = selectedBatch.id,
                    sourceUnitIndex = selectedBatch.unitIndex,
                    serialSubUnit = subUnitLabel
                )
                remaining -= taken
            }
            require(remaining == 0) {
                val availableCount = activeRecords.sumOf { it.quantity.coerceAtLeast(0) }
                "الرصيد غير كافٍ في الفرعية (${subUnitLabel}) للصنف (${line.itemName}). المتاح: $availableCount"
            }
        }
        return prepared
    }

    /**
     * Remove only rows created by this inward voucher. A receipt cannot be edited or
     * deleted after one of its units has been moved, disbursed, or excluded.
     */
    private suspend fun removeInwardVoucherSerialRows(voucherId: Long, expectedWarehouseId: Long?) {
        val linkedRows = itemUnitSerialDao.getSerialsCreatedByInwardVoucher(voucherId)
        if (linkedRows.isEmpty()) return
        val warehouseId = expectedWarehouseId
            ?: throw IllegalStateException("لا يمكن تعديل سند التوريد لأن المخزن المستلم غير محدد")
        val moved = linkedRows.firstOrNull { it.warehouseId != warehouseId }
        if (moved != null) {
            throw IllegalStateException("لا يمكن تعديل أو حذف سند التوريد بعد نقل إحدى وحداته إلى مخزن آخر")
        }
        val unavailable = linkedRows.firstOrNull { it.disbursedVoucherId != null || it.isExcluded }
        if (unavailable != null) {
            throw IllegalStateException("لا يمكن تعديل أو حذف سند التوريد بعد صرف إحدى وحداته أو نقلها إلى المستبعدات")
        }
        val customized = linkedRows.firstOrNull { record ->
            record.serialNumber.isNotBlank() ||
                record.status != "موجود" ||
                record.statusDate.isNotBlank() ||
                record.fuelTypeOverride.isNotBlank() ||
                record.fuelTankCapacityOverride != null ||
                record.notes.isNotBlank() ||
                !record.receiverNameOverride.isNullOrBlank()
        }
        if (customized != null) {
            throw IllegalStateException("لا يمكن تعديل أو حذف سند التوريد بعد إدخال بيانات خاصة في إحدى وحداته؛ احفظ بيانات الوحدات أولاً دون تغيير السند")
        }
        val affectedItems = linkedRows.map { it.itemId }.distinct()
        itemUnitSerialDao.deleteSerialsCreatedByInwardVoucher(voucherId)
        affectedItems.forEach { itemId ->
            reindexActiveSerialUnits(warehouseId, itemId, System.currentTimeMillis())
        }
    }

    /**
     * Ammunition is stored as one quantity batch per item/sub-unit/inward voucher.
     * A quantity of 50 therefore creates one database row, not fifty serial rows.
     */
    private suspend fun createInwardAmmunitionSerialRows(
        voucherId: Long,
        warehouseId: Long,
        voucherItems: List<VoucherItem>,
        allowedAdditionalSubUnits: List<String> = emptyList()
    ) {
        val ammunitionItemIds = itemDao.getAmmunitionItemIds().toHashSet()
        val inwardLines = voucherItems.filter { it.itemId in ammunitionItemIds }
        if (inwardLines.isEmpty()) return

        val configuredSubUnits = serialSubUnitDao.getAllList().map { it.name.trim() }
        val currentTableSubUnits = itemUnitSerialDao.getAmmunitionSubUnitsForWarehouse(warehouseId)
        val allowedSubUnits = (configuredSubUnits + currentTableSubUnits + allowedAdditionalSubUnits.map { it.trim() })
            .filter { it.isNotBlank() }
            .toSet()

        inwardLines.forEach { line ->
            val roundedQuantity = kotlin.math.round(line.quantity)
            require(
                line.quantity.isFinite() &&
                    roundedQuantity >= 1.0 &&
                    roundedQuantity <= Int.MAX_VALUE.toDouble() &&
                    kotlin.math.abs(line.quantity - roundedQuantity) <= 0.0001
            ) {
                "كمية الذخائر للصنف (${line.itemName}) يجب أن تكون عدداً صحيحاً من الوحدات"
            }
            val subUnit = line.serialSubUnit.trim()
            require(subUnit.isNotBlank() && allowedSubUnits.any { it.equals(subUnit, ignoreCase = true) }) {
                "اختر وحدة فرعية موجودة في جدول الذخائر للصنف (${line.itemName})"
            }
        }

        val now = System.currentTimeMillis()
        val nextIndexByItem = mutableMapOf<Long, Int>()
        val newRows = inwardLines
            .groupBy { it.itemId to it.serialSubUnit.trim() }
            .map { (key, groupedLines) ->
                val count = groupedLines.sumOf { kotlin.math.round(it.quantity).toLong() }
                require(count in 1..Int.MAX_VALUE.toLong()) {
                    "إجمالي كمية الذخائر للصنف (${groupedLines.first().itemName}) أكبر من الحد المسموح"
                }
                val index = nextIndexByItem.getOrPut(key.first) {
                    (itemUnitSerialDao.getMaxUnitIndex(warehouseId, key.first) ?: 0) + 1
                }
                nextIndexByItem[key.first] = index + 1
                ItemUnitSerialRecord(
                    id = nextCloudSafeId(),
                    warehouseId = warehouseId,
                    itemId = key.first,
                    unitIndex = index,
                    subUnit = key.second,
                    quantity = count.toInt(),
                    status = "موجود",
                    inwardVoucherId = voucherId,
                    updatedAt = now
                )
            }

        // Batch insert one row per item/sub-unit. Retry only ID collisions.
        var pendingRows = newRows
        while (pendingRows.isNotEmpty()) {
            val insertResults = itemUnitSerialDao.insertSerialsIfAbsent(pendingRows)
            check(insertResults.size == pendingRows.size) {
                "تعذر تأكيد حفظ دفعات الذخائر؛ أُلغيت عملية التوريد"
            }
            pendingRows = pendingRows.mapIndexedNotNull { index, row ->
                if (insertResults[index] > 0L) null else row.copy(id = nextCloudSafeId())
            }
        }
    }

    // 9. Voucher Operations
    suspend fun saveVoucherWithItems(
        voucher: Voucher,
        items: List<VoucherItem>
    ): Long = withContext(Dispatchers.IO) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            val previous = if (voucher.id > 0L) voucherDao.getVoucherById(voucher.id) else null
            if (previous != null) {
                when (previous.voucher.voucherType) {
                    VoucherType.TRANSFER -> restoreTransferredSerialRecords(previous.voucher, previous.items, now)
                    VoucherType.INWARD -> removeInwardVoucherSerialRows(
                        voucherId = voucher.id,
                        expectedWarehouseId = previous.voucher.destinationWarehouseId
                    )
                    VoucherType.DISBURSEMENT -> itemUnitSerialDao.restoreSerialsForVoucher(voucher.id, now)
                }
            }

            val voucherId = if (voucher.id == 0L) {
                val safeVoucher = voucher.copy(id = nextCloudSafeId())
                voucherDao.insertVoucher(safeVoucher)
            } else {
                voucherDao.updateVoucher(voucher)
                voucherDao.deleteVoucherItemsByVoucherId(voucher.id)
                voucher.id
            }

            val preparedItems = when (voucher.voucherType) {
                VoucherType.TRANSFER -> {
                    val sourceId = voucher.sourceWarehouseId
                        ?: throw IllegalArgumentException("يرجى اختيار مخزن المصدر")
                    val destinationId = voucher.destinationWarehouseId
                        ?: throw IllegalArgumentException("يرجى اختيار مخزن الاستلام")
                    prepareTransferVoucherItems(sourceId, destinationId, items, now)
                }
                VoucherType.DISBURSEMENT -> {
                    val sourceId = voucher.sourceWarehouseId
                        ?: throw IllegalArgumentException("يرجى اختيار مخزن الصرف")
                    prepareAmmunitionDisbursementItems(sourceId, voucherId, items)
                }
                VoucherType.INWARD -> items
            }

            val itemsWithVoucherId = preparedItems.map { item ->
                val itemIdSafe = if (item.id == 0L) nextCloudSafeId() else item.id
                item.copy(id = itemIdSafe, voucherId = voucherId)
            }
            voucherDao.insertVoucherItems(itemsWithVoucherId)

            if (voucher.voucherType == VoucherType.INWARD) {
                val destinationId = voucher.destinationWarehouseId
                    ?: throw IllegalArgumentException("يرجى اختيار مخزن الاستلام")
                val ammunitionItemIds = itemDao.getAmmunitionItemIds().toHashSet()
                itemsWithVoucherId.asSequence().map { it.itemId }
                    .filter { it in ammunitionItemIds }.distinct().forEach { itemId ->
                    val association = warehouseItemAssociationDao.getAssociation(destinationId, itemId)
                    warehouseItemAssociationDao.insertAssociation(
                        (association ?: WarehouseItemAssociation(warehouseId = destinationId, itemId = itemId))
                            .copy(isRemoved = false)
                    )
                }
                createInwardAmmunitionSerialRows(
                    voucherId = voucherId,
                    warehouseId = destinationId,
                    voucherItems = itemsWithVoucherId,
                    allowedAdditionalSubUnits = previous?.items.orEmpty().map { it.serialSubUnit }
                )
            }

            if (voucher.voucherType == VoucherType.DISBURSEMENT) {
                val idsToMark = itemsWithVoucherId
                    .mapNotNull { it.sourceSerialRecordId }
                    .filter { it > 0L }
                    .distinct()
                if (idsToMark.isNotEmpty()) {
                    itemUnitSerialDao.markSerialsDisbursed(idsToMark, voucherId, now)
                }
            }
            voucherId
        }
    }

    suspend fun getVoucherWithItemsById(voucherId: Long): VoucherWithItems? =
        withContext(Dispatchers.IO) { voucherDao.getVoucherById(voucherId) }

    suspend fun getSerialsCreatedByInwardVoucher(voucherId: Long): List<ItemUnitSerialRecord> =
        withContext(Dispatchers.IO) { itemUnitSerialDao.getSerialsCreatedByInwardVoucher(voucherId) }

    /** Apply an already-authorized remote voucher event without creating another cloud event. */
    suspend fun applyRemoteVoucherSnapshot(
        voucher: Voucher,
        items: List<VoucherItem>
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            val existing = voucherDao.getVoucherById(voucher.id)
            when (existing?.voucher?.voucherType) {
                VoucherType.TRANSFER -> restoreTransferredSerialRecords(existing.voucher, existing.items, now)
                // The ordered entity snapshot already contains the new receipt units and
                // tombstones for replaced rows. Do not delete that snapshot while replaying
                // the voucher event on linked devices.
                VoucherType.INWARD -> Unit
                VoucherType.DISBURSEMENT -> itemUnitSerialDao.restoreSerialsForVoucher(voucher.id, now)
                null -> Unit
            }
            if (existing == null) voucherDao.insertVoucher(voucher) else voucherDao.updateVoucher(voucher)
            voucherDao.deleteVoucherItemsByVoucherId(voucher.id)

            val prepared = if (voucher.voucherType == VoucherType.TRANSFER) {
                val sourceId = voucher.sourceWarehouseId ?: throw IllegalArgumentException("التحويل لا يحتوي على مخزن مصدر")
                val destinationId = voucher.destinationWarehouseId ?: throw IllegalArgumentException("التحويل لا يحتوي على مخزن مستلم")
                prepareTransferVoucherItems(
                    sourceId,
                    destinationId,
                    items,
                    now,
                    allowAlreadyAtDestination = true
                )
            } else items
            val normalized = prepared.map { item -> item.copy(voucherId = voucher.id) }
            if (normalized.isNotEmpty()) voucherDao.insertVoucherItems(normalized)

            if (voucher.voucherType == VoucherType.DISBURSEMENT) {
                val serialIds = normalized.mapNotNull { it.sourceSerialRecordId }.filter { it > 0L }.distinct()
                if (serialIds.isNotEmpty()) itemUnitSerialDao.markSerialsDisbursed(serialIds, voucher.id, now)
            }
        }
    }

    suspend fun deleteVoucher(voucherId: Long) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            val existing = voucherDao.getVoucherById(voucherId)
            when (existing?.voucher?.voucherType) {
                VoucherType.TRANSFER -> restoreTransferredSerialRecords(existing.voucher, existing.items, now)
                VoucherType.INWARD -> removeInwardVoucherSerialRows(
                    voucherId = voucherId,
                    expectedWarehouseId = existing.voucher.destinationWarehouseId
                )
                VoucherType.DISBURSEMENT -> itemUnitSerialDao.restoreSerialsForVoucher(voucherId, now)
                null -> Unit
            }

            if (existing != null && existing.voucher.voucherType == VoucherType.DISBURSEMENT) {
                for (vi in existing.items) {
                    val recId = vi.sourceSerialRecordId
                    if (recId != null && recId > 0L) {
                        val existingRec = itemUnitSerialDao.getSerialById(recId)
                        // Only un-disburse an existing unit. Never recreate a missing ID:
                        // it may have been permanently deleted from its warehouse.
                        if (existingRec != null && existingRec.disbursedVoucherId != null) {
                            itemUnitSerialDao.insertOrUpdateSerial(
                                existingRec.copy(disbursedVoucherId = null, updatedAt = now)
                            )
                        }
                    }
                }
            }

            voucherDao.deleteVoucherItemsByVoucherId(voucherId)
            voucherDao.deleteVoucherById(voucherId)
        }
    }

    suspend fun removeVoucherAttachment(voucherId: Long) = withContext(Dispatchers.IO) {
        voucherDao.removeAttachment(voucherId)
    }

    // 10. Reactive Stock Calculations & Stream
    fun getCombinedStockStream(): Flow<StockSnapshot> {
        val inventoryInputs = combine(
            allWarehouses,
            allItems,
            allVouchers,
            allAssociations,
            allStockAdjustmentLogs
        ) { warehouses, items, vouchers, associations, adjustments ->
            Triple(
                Triple(warehouses, items, vouchers),
                associations,
                adjustments
            )
        }
        // The stock snapshot only needs to know which warehouse/item pairs have active
        // serial units. Never attach every unit row to the home/dashboard snapshot.
        val activeSerialPairsFlow = itemUnitSerialDao.observeActiveSerialPairs()
            // Unit edits to serial/status/notes do not change the stock snapshot's
            // membership data; skip recalculation unless warehouse/item pairs change.
            .distinctUntilChanged()
        return combine(inventoryInputs, activeSerialPairsFlow) { input, serialPairs ->
            calculateStockSnapshot(
                warehouses = input.first.first,
                items = input.first.second,
                vouchers = input.first.third,
                associations = input.second,
                adjustments = input.third,
                activeSerialPairs = serialPairs.mapTo(mutableSetOf()) { it.warehouseId to it.itemId }
            )
        }
    }

    private fun calculateStockSnapshot(
        warehouses: List<Warehouse>,
        items: List<Item>,
        vouchers: List<VoucherWithItems>,
        associations: List<WarehouseItemAssociation>,
        adjustments: List<StockAdjustmentLog>,
        activeSerialPairs: Set<Pair<Long, Long>> = emptySet()
    ): StockSnapshot {
        // Keep one latest adjustment per pair without groupBy()'s temporary lists.
        val latestAdjustmentByPair = HashMap<Pair<Long, Long>, StockAdjustmentLog>()
        adjustments.forEach { adjustment ->
            val key = adjustment.warehouseId to adjustment.itemId
            val current = latestAdjustmentByPair[key]
            if (current == null || adjustment.adjustedAt > current.adjustedAt) {
                latestAdjustmentByPair[key] = adjustment
            }
        }

        val warehouseItemStockMap = HashMap<Pair<Long, Long>, Double>()
        val firstWarehouseId = warehouses.firstOrNull()?.id
        if (firstWarehouseId != null) {
            items.forEach { item ->
                val key = firstWarehouseId to item.id
                warehouseItemStockMap[key] =
                    latestAdjustmentByPair[key]?.newQuantity ?: item.openingStock
            }
        }
        latestAdjustmentByPair.forEach { (key, adjustment) ->
            warehouseItemStockMap[key] = adjustment.newQuantity
        }

        // Movements are additive around a fixed latest-adjustment baseline. Their
        // order does not change the final balance, so do not allocate a sorted copy
        // of the full voucher history on every Room emission.
        vouchers.forEach { vWithItems ->
            val voucher = vWithItems.voucher
            if (voucher.isStockAdjustment) return@forEach
            val movementTime = if (voucher.createdAt > 0L) voucher.createdAt else voucher.date

            vWithItems.items.forEach { line ->
                val itemId = line.itemId
                val quantity = line.quantity
                fun addMovement(warehouseId: Long, delta: Double) {
                    val key = warehouseId to itemId
                    val baseline = latestAdjustmentByPair[key]
                    if (baseline == null || movementTime > baseline.adjustedAt) {
                        warehouseItemStockMap[key] = (warehouseItemStockMap[key] ?: 0.0) + delta
                    }
                }
                when (voucher.voucherType) {
                    VoucherType.INWARD -> voucher.destinationWarehouseId?.let {
                        addMovement(it, quantity)
                    }
                    VoucherType.TRANSFER -> {
                        voucher.sourceWarehouseId?.let { addMovement(it, -quantity) }
                        voucher.destinationWarehouseId?.let { addMovement(it, quantity) }
                    }
                    VoucherType.DISBURSEMENT -> voucher.sourceWarehouseId?.let {
                        addMovement(it, -quantity)
                    }
                }
            }
        }

        // Build only real warehouse/item pairs. The former warehouses × catalogue
        // scan created a large number of temporary Pair objects on the owner's
        // complete catalogue even though almost all pairs were discarded.
        val removedPairs = HashSet<Pair<Long, Long>>()
        val activeMembershipPairs = HashSet<Pair<Long, Long>>()
        val customMinStockMap = HashMap<Pair<Long, Long>, Double?>()
        associations.forEach { association ->
            val key = association.warehouseId to association.itemId
            if (association.isRemoved) removedPairs += key else activeMembershipPairs += key
            customMinStockMap[key] = association.customMinStock
        }

        val candidatePairs = LinkedHashSet<Pair<Long, Long>>()
        candidatePairs.addAll(activeMembershipPairs)
        candidatePairs.addAll(activeSerialPairs)
        warehouseItemStockMap.forEach { (key, quantity) ->
            if (quantity > 0.0001) candidatePairs += key
        }
        candidatePairs.removeAll(removedPairs)

        val warehouseById = warehouses.associateBy { it.id }
        val itemById = items.associateBy { it.id }
        val warehouseOrder = warehouses.mapIndexed { index, warehouse -> warehouse.id to index }.toMap()
        val itemOrder = items.mapIndexed { index, item -> item.id to index }.toMap()
        val orderedPairs = candidatePairs
            .asSequence()
            .filter { it.first in warehouseById && it.second in itemById }
            .sortedWith(
                compareBy<Pair<Long, Long>>(
                    { warehouseOrder[it.first] ?: Int.MAX_VALUE },
                    { itemOrder[it.second] ?: Int.MAX_VALUE }
                )
            )
            .toList()

        val warehouseItemStocks = ArrayList<WarehouseItemStock>(orderedPairs.size)
        orderedPairs.forEach { pair ->
            val warehouse = warehouseById[pair.first] ?: return@forEach
            val item = itemById[pair.second] ?: return@forEach
            val stock = warehouseItemStockMap[pair] ?: 0.0
            val minLevel = customMinStockMap[pair] ?: item.minStockLevel
            warehouseItemStocks += WarehouseItemStock(
                warehouseId = warehouse.id,
                warehouseName = warehouse.name,
                itemId = item.id,
                itemName = item.name,
                itemUnit = item.unit,
                packageUnit = item.packageUnit,
                unitsPerPackage = item.unitsPerPackage,
                currentStock = stock,
                minStockLevel = minLevel,
                purchasePrice = item.purchasePrice,
                attachmentUri = item.attachmentUri,
                attachmentType = item.attachmentType,
                isLowStock = stock <= minLevel && stock > 0.0001,
                isOutOfStock = stock <= 0.0001,
                hasSerialNumbers = item.hasSerialNumbers,
                hasMediumUnit = item.hasMediumUnit,
                mediumUnit = item.mediumUnit,
                mediumUnitsPerLarge = item.mediumUnitsPerLarge,
                smallUnitsPerMedium = item.smallUnitsPerMedium,
                category = item.category,
                fuelType = item.fuelType,
                fuelTankCapacity = item.fuelTankCapacity
            )
        }

        data class WarehouseTotals(
            var totalItemsCount: Int = 0,
            var totalQuantity: Double = 0.0,
            var totalValue: Double = 0.0,
            var lowStockCount: Int = 0,
            var outOfStockCount: Int = 0
        )
        val warehouseTotals = warehouses.associate { it.id to WarehouseTotals() }
        val minimumByItem = HashMap<Long, Double>()
        warehouseItemStocks.forEach { row ->
            val totals = warehouseTotals[row.warehouseId]
            if (totals != null) {
                if (row.currentStock > 0.0001) totals.totalItemsCount++
                totals.totalQuantity += row.currentStock
                totals.totalValue += row.currentStock * row.purchasePrice
                if (row.isLowStock) totals.lowStockCount++
                if (row.isOutOfStock) totals.outOfStockCount++
            }
            minimumByItem[row.itemId] =
                (minimumByItem[row.itemId] ?: 0.0) + row.minStockLevel
        }

        val warehouseSummaries = warehouses.map { warehouse ->
            val totals = warehouseTotals[warehouse.id] ?: WarehouseTotals()
            WarehouseStockSummary(
                warehouseId = warehouse.id,
                warehouseName = warehouse.name,
                totalItemsCount = totals.totalItemsCount,
                totalQuantity = totals.totalQuantity,
                totalValue = totals.totalValue,
                lowStockCount = totals.lowStockCount,
                outOfStockCount = totals.outOfStockCount
            )
        }

        // Aggregate balances directly instead of creating three more groupBy maps
        // that each retained a list of references to the same stock rows.
        val balanceByItem = HashMap<Long, Double>()
        warehouseItemStockMap.forEach { (key, quantity) ->
            balanceByItem[key.second] = (balanceByItem[key.second] ?: 0.0) + quantity
        }
        val itemStockInfos = items.map { item ->
            val stock = balanceByItem[item.id] ?: 0.0
            val minimum = minimumByItem[item.id]?.takeIf { it > 0.0 } ?: item.minStockLevel
            val outOfStock = stock <= 0.0001
            ItemStockInfo(
                item = item,
                currentStock = stock,
                totalValue = stock * item.purchasePrice,
                isLowStock = !outOfStock && stock <= minimum,
                isOutOfStock = outOfStock
            )
        }.sortedBy { it.item.name }

        val lowStockItems = itemStockInfos.filter { it.isLowStock || it.isOutOfStock }
        return StockSnapshot(
            warehouses = warehouses,
            items = items,
            vouchers = vouchers,
            warehouseSummaries = warehouseSummaries,
            itemStockInfos = itemStockInfos,
            warehouseItemStocks = warehouseItemStocks,
            lowStockItems = lowStockItems,
            totalInventoryValue = itemStockInfos.sumOf { it.totalValue },
            totalInventoryQuantity = itemStockInfos.sumOf { it.currentStock },
            stockMap = warehouseItemStockMap
        )
    }

    // 11. Multi-Backup (Local and Cloud Ready)
    suspend fun createBackup(name: String, isCloud: Boolean = false, accountEmail: String = ""): BackupRecord = withContext(Dispatchers.IO) {
        val record = buildBackupRecord(name = name, isCloud = isCloud, accountEmail = accountEmail, compactJson = false)
        val id = backupDao.insertBackup(record)
        record.copy(id = id)
    }

    suspend fun createBackupSet(
        name: String,
        isCloud: Boolean = false,
        accountEmail: String = ""
    ): List<BackupRecord> = withContext(Dispatchers.IO) {
        val parts = buildBackupParts(name, isCloud, accountEmail, compactJson = false)
        database.withTransaction {
            parts.map { part ->
                val id = backupDao.insertBackup(part)
                part.copy(id = id)
            }
        }
    }

    suspend fun buildCloudBackupParts(name: String, accountEmail: String): List<BackupRecord> =
        withContext(Dispatchers.IO) {
            buildBackupParts(name, isCloud = true, accountEmail = accountEmail, compactJson = true)
        }

    private suspend fun buildBackupParts(
        name: String,
        isCloud: Boolean,
        accountEmail: String,
        compactJson: Boolean
    ): List<BackupRecord> {
        val full = buildBackupRecord(name, isCloud, accountEmail, compactJson)
        val source = JSONObject(full.backupJson)
        val warehouses = source.optJSONArray("warehouses") ?: JSONArray()
        val sourceItems = source.optJSONArray("items") ?: JSONArray()
        val setId = full.timestamp.toString() + "-" + nextCloudSafeId()
        val partCount = warehouses.length() + 1
        val parts = mutableListOf<BackupRecord>()

        fun filteredArray(key: String, predicate: (JSONObject) -> Boolean): JSONArray {
            val original = source.optJSONArray(key) ?: JSONArray()
            val filtered = JSONArray()
            for (index in 0 until original.length()) {
                val row = original.optJSONObject(index) ?: continue
                if (predicate(row)) filtered.put(row)
            }
            return filtered
        }

        for (warehouseIndex in 0 until warehouses.length()) {
            val warehouseRow = warehouses.optJSONObject(warehouseIndex) ?: continue
            val warehouseId = warehouseRow.optLong("id", 0L)
            if (warehouseId <= 0L) continue
            val warehouseName = warehouseRow.optString("name", "مخزن $warehouseId")
            val partIndex = parts.size + 1
            val partTitle = "$name — مخزن $warehouseName"
            val part = JSONObject().apply {
                put("appName", source.optString("appName", "مخزني الذكي"))
                put("version", source.optInt("version", 9))
                put("warehouseInventorySnapshotVersion", source.optInt("warehouseInventorySnapshotVersion", 2))
                put("backupName", name)
                put("isCloud", isCloud)
                put("cloudAccount", accountEmail)
                put("timestamp", full.timestamp)
                put("warehouseStockBaselineAt", source.optLong("warehouseStockBaselineAt", full.timestamp + 1L))
                put("backupPartType", "WAREHOUSE")
                put("backupSetId", setId)
                put("backupSetTimestamp", full.timestamp)
                put("backupPartIndex", partIndex)
                put("backupPartCount", partCount)
                put("backupPartTitle", partTitle)
                put("backupWarehouseId", warehouseId)
                put("backupWarehouseName", warehouseName)
                put("items", sourceItems)
                put("warehouses", JSONArray().put(warehouseRow))
                put("warehouseInventorySnapshots", filteredArray("warehouseInventorySnapshots") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
                put("warehouseStockBalances", filteredArray("warehouseStockBalances") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
                put("associations", filteredArray("associations") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
                put("warehouseItemMemberships", filteredArray("warehouseItemMemberships") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
                put("adjustments", filteredArray("adjustments") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
                put("itemUnitSerials", filteredArray("itemUnitSerials") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
                put("personnelRecords", filteredArray("personnelRecords") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
                put("personnelLookupOptions", filteredArray("personnelLookupOptions") {
                    it.optLong("warehouseId", 0L) == warehouseId
                })
            }
            val jsonString = if (compactJson) part.toString() else part.toString(2)
            val bytes = jsonString.toByteArray(Charsets.UTF_8)
            val snapshot = part.optJSONArray("warehouseInventorySnapshots")?.optJSONObject(0)
            parts += BackupRecord(
                name = partTitle,
                timestamp = full.timestamp,
                isCloud = isCloud,
                cloudAccount = accountEmail,
                warehouseCount = 1,
                itemCount = snapshot?.optInt("itemCount", 0) ?: 0,
                voucherCount = 0,
                sizeBytes = bytes.size.toLong(),
                backupJson = jsonString
            )
        }

        val catalogPart = JSONObject().apply {
            put("appName", source.optString("appName", "مخزني الذكي"))
            put("version", source.optInt("version", 9))
            put("warehouseInventorySnapshotVersion", source.optInt("warehouseInventorySnapshotVersion", 2))
            put("backupName", name)
            put("isCloud", isCloud)
            put("cloudAccount", accountEmail)
            put("timestamp", full.timestamp)
            put("warehouseStockBaselineAt", source.optLong("warehouseStockBaselineAt", full.timestamp + 1L))
            put("backupPartType", "CATALOG_OPERATIONS")
            put("backupSetId", setId)
            put("backupSetTimestamp", full.timestamp)
            put("backupPartIndex", parts.size + 1)
            put("backupPartCount", partCount)
            put("backupPartTitle", "$name — الأصناف والعمليات وسجل العمليات")
            listOf(
                "items", "beneficiaries", "suppliers", "parties", "categories",
                "units", "smallerUnits", "itemStatuses", "serialSubUnits",
                "personnelRecords", "personnelLookupOptions",
                "vouchers", "voucherItems", "operationAuditLogs"
            ).forEach { key ->
                if (source.has(key)) put(key, source.get(key))
            }
        }
        val catalogTitle = "$name — الأصناف والعمليات وسجل العمليات"
        val catalogJson = if (compactJson) catalogPart.toString() else catalogPart.toString(2)
        parts += BackupRecord(
            name = catalogTitle,
            timestamp = full.timestamp,
            isCloud = isCloud,
            cloudAccount = accountEmail,
            warehouseCount = full.warehouseCount,
            itemCount = full.itemCount,
            voucherCount = full.voucherCount,
            sizeBytes = catalogJson.toByteArray(Charsets.UTF_8).size.toLong(),
            backupJson = catalogJson
        )
        return parts
    }

    suspend fun buildCloudBackupSnapshot(name: String, accountEmail: String): BackupRecord = withContext(Dispatchers.IO) {
        buildBackupRecord(name = name, isCloud = true, accountEmail = accountEmail, compactJson = true)
    }

    suspend fun renameBackup(id: Long, newName: String) = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        if (clean.isNotEmpty()) {
            backupDao.renameBackup(id, clean)
        }
    }

    private suspend fun buildBackupRecord(
        name: String,
        isCloud: Boolean,
        accountEmail: String,
        compactJson: Boolean
    ): BackupRecord {
        val warehouses = warehouseDao.getAllWarehousesList()
        val items = itemDao.getAllItemsList()
        val beneficiaries = beneficiaryDao.getAllBeneficiariesList()
        val vouchers = voucherDao.getAllVouchers()
        val voucherItems = voucherDao.getAllVoucherItems()
        val suppliers = supplierDao.getAllSuppliersList()
        val parties = warehousePartyDao.getAllPartiesList()
        val categories = categoryDao.getAllCategoriesList()
        val units = unitDao.getAllUnitsList()
        val associations = warehouseItemAssociationDao.getAllAssociationsList()
        val adjustments = adjustmentDao.getAllLogs()
        val serials = itemUnitSerialDao.getAllSerialsList()
        val activeSerialPairs = serials
            .filter { it.disbursedVoucherId == null && !it.isExcluded }
            .mapTo(mutableSetOf()) { it.warehouseId to it.itemId }
        val serialSubUnits = serialSubUnitDao.getAllList()
        val personnelRecords = personnelRecordDao.getAllList()
        val personnelLookupOptions = personnelLookupOptionDao.getAllList()
        val vouchersWithItems = voucherDao.getAllVouchersWithItemsList()
        val stockSnapshot = calculateStockSnapshot(
            warehouses = warehouses,
            items = items,
            vouchers = vouchersWithItems,
            associations = associations,
            adjustments = adjustments,
            activeSerialPairs = activeSerialPairs
        )
        val baselineAt = maxOf(
            System.currentTimeMillis(),
            vouchers.maxOfOrNull { if (it.createdAt > 0L) it.createdAt else it.date } ?: 0L,
            adjustments.maxOfOrNull { it.adjustedAt } ?: 0L
        ) + 1L
        // Capture each warehouse as an independent inventory snapshot. Every
        // master item receives an explicit row so a restore can set both its exact
        // quantity and whether it belonged to that warehouse at backup time.
        val associationByPair = associations.associateBy { it.warehouseId to it.itemId }
        val firstWarehouseId = warehouses.firstOrNull()?.id
        val warehouseInventorySnapshots = JSONArray()
        val stockBalances = linkedMapOf<Pair<Long, Long>, Double>()

        warehouses.forEach { warehouse ->
            val warehouseItems = JSONArray()
            var visibleCount = 0
            var visibleQuantityTotal = 0.0
            items.forEach { item ->
                val key = warehouse.id to item.id
                val association = associationByPair[key]
                val quantity = stockSnapshot.stockMap[key] ?: 0.0
                val hasActiveSerials = key in activeSerialPairs
                val isVisible = association?.isRemoved != true && (
                    association != null ||
                        quantity > 0.0001 || quantity < -0.0001 ||
                        hasActiveSerials ||
                        (warehouse.id == firstWarehouseId && item.openingStock > 0.0001)
                    )
                val savedQuantity = if (isVisible) quantity else 0.0
                stockBalances[key] = savedQuantity
                warehouseItems.put(JSONObject().apply {
                    put("itemId", item.id)
                    put("itemName", item.name)
                    put("barcode", item.barcode)
                    put("unit", item.unit)
                    put("packageUnit", item.packageUnit)
                    put("unitsPerPackage", item.unitsPerPackage)
                    put("hasMediumUnit", item.hasMediumUnit)
                    put("mediumUnit", item.mediumUnit)
                    put("mediumUnitsPerLarge", item.mediumUnitsPerLarge)
                    put("smallUnitsPerMedium", item.smallUnitsPerMedium)
                    put("openingStock", item.openingStock)
                    put("category", item.category)
                    put("quantity", savedQuantity)
                    put("isVisible", isVisible)
                    put("customMinStock", association?.customMinStock ?: JSONObject.NULL)
                    put("minStockLevel", association?.customMinStock ?: item.minStockLevel)
                    put("purchasePrice", item.purchasePrice)
                    put("salePrice", item.salePrice)
                    put("notes", item.notes)
                    put("hasSerialNumbers", item.hasSerialNumbers)
                    put("fuelType", item.fuelType)
                    put("fuelTankCapacity", item.fuelTankCapacity)
                    put("serialCount", if (hasActiveSerials) {
                        serials.count { it.warehouseId == warehouse.id && it.itemId == item.id && it.disbursedVoucherId == null && !it.isExcluded }
                    } else 0)
                })
                if (isVisible) {
                    visibleCount++
                    visibleQuantityTotal += savedQuantity
                }
            }
            warehouseInventorySnapshots.put(JSONObject().apply {
                put("warehouseId", warehouse.id)
                put("warehouseName", warehouse.name)
                put("itemCount", visibleCount)
                put("totalQuantity", visibleQuantityTotal)
                put("items", warehouseItems)
            })
        }

        val json = JSONObject()
        json.put("appName", "مخزني الذكي")
        json.put("version", 9)
        json.put("warehouseInventorySnapshotVersion", 2)
        json.put("warehouseInventorySnapshots", warehouseInventorySnapshots)
        val backupTimestamp = System.currentTimeMillis()
        json.put("timestamp", backupTimestamp)
        json.put("warehouseStockBaselineAt", baselineAt)
        val stockBalancesArray = JSONArray()
        stockBalances.forEach { (pair, quantity) ->
            stockBalancesArray.put(JSONObject().apply {
                put("warehouseId", pair.first)
                put("itemId", pair.second)
                put("quantity", quantity)
            })
        }
        json.put("warehouseStockBalances", stockBalancesArray)
        json.put("backupName", name)
        json.put("isCloud", isCloud)
        json.put("cloudAccount", accountEmail)

        val wArr = JSONArray()
        warehouses.forEach { w ->
            wArr.put(JSONObject().apply {
                put("id", w.id)
                put("name", w.name)
                put("location", w.location)
                put("managerName", w.managerName)
                put("phone", w.phone)
                put("notes", w.notes)
                put("createdAt", w.createdAt)
            })
        }
        json.put("warehouses", wArr)

        val iArr = JSONArray()
        items.forEach { i ->
            iArr.put(JSONObject().apply {
                put("id", i.id)
                put("name", i.name)
                put("barcode", i.barcode)
                put("unit", i.unit)
                put("packageUnit", i.packageUnit)
                put("unitsPerPackage", i.unitsPerPackage)
                put("hasMediumUnit", i.hasMediumUnit)
                put("mediumUnit", i.mediumUnit)
                put("mediumUnitsPerLarge", i.mediumUnitsPerLarge)
                put("smallUnitsPerMedium", i.smallUnitsPerMedium)
                put("openingStock", i.openingStock)
                put("category", i.category)
                put("minStockLevel", i.minStockLevel)
                put("purchasePrice", i.purchasePrice)
                put("salePrice", i.salePrice)
                put("notes", i.notes)
                put("attachmentUri", i.attachmentUri ?: JSONObject.NULL)
                put("attachmentType", i.attachmentType ?: JSONObject.NULL)
                put("createdAt", i.createdAt)
                put("smallerUnitCapacity", i.smallerUnitCapacity)
                put("hasSerialNumbers", i.hasSerialNumbers)
                put("fuelType", i.fuelType)
                put("fuelTankCapacity", i.fuelTankCapacity)
            })
        }
        json.put("items", iArr)

        val bArr = JSONArray()
        beneficiaries.forEach { b ->
            bArr.put(JSONObject().apply {
                put("id", b.id)
                put("name", b.name)
                put("phone", b.phone)
                put("department", b.department)
                put("notes", b.notes)
                put("createdAt", b.createdAt)
            })
        }
        json.put("beneficiaries", bArr)

        val sArr = JSONArray()
        suppliers.forEach { s ->
            sArr.put(JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("phone", s.phone)
                put("address", s.address)
                put("notes", s.notes)
                put("createdAt", s.createdAt)
            })
        }
        json.put("suppliers", sArr)

        val pArr = JSONArray()
        parties.forEach { p ->
            pArr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("role", p.role)
                put("phone", p.phone)
                put("notes", p.notes)
                put("createdAt", p.createdAt)
            })
        }
        json.put("parties", pArr)

        val cArr = JSONArray()
        categories.forEach { c ->
            cArr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("notes", c.notes)
            })
        }
        json.put("categories", cArr)

        val uArr = JSONArray()
        units.forEach { u ->
            uArr.put(JSONObject().apply {
                put("id", u.id)
                put("name", u.name)
                put("smallerUnit", u.smallerUnit)
                put("smallerUnitsCount", u.smallerUnitsCount)
                put("smallerUnitCapacity", u.smallerUnitCapacity)
                put("hasMediumUnit", u.hasMediumUnit)
                put("mediumUnit", u.mediumUnit)
                put("mediumUnitsCount", u.mediumUnitsCount)
                put("smallUnitsPerMedium", u.smallUnitsPerMedium)
            })
        }
        json.put("units", uArr)

        val suArr = JSONArray()
        smallerUnitDao.getAllSmallerUnitsList().forEach { su ->
            suArr.put(JSONObject().apply {
                put("id", su.id)
                put("name", su.name)
                put("capacity", su.capacity)
                put("parentUnitId", su.parentUnitId)
                put("parentUnitName", su.parentUnitName)
                put("unitLevel", su.unitLevel)
                put("countInParent", su.countInParent)
                put("mediumUnitName", su.mediumUnitName)
            })
        }
        json.put("smallerUnits", suArr)

        val stArr = JSONArray()
        itemStatusDao.getAllStatusesList().forEach { st ->
            stArr.put(JSONObject().apply {
                put("id", st.id)
                put("name", st.name)
            })
        }
        json.put("itemStatuses", stArr)

        val serialSubUnitArr = JSONArray()
        serialSubUnits.forEach { unit ->
            serialSubUnitArr.put(JSONObject().apply {
                put("id", unit.id)
                put("name", unit.name)
            })
        }
        json.put("serialSubUnits", serialSubUnitArr)

        val assocArr = JSONArray()
        associations.forEach { a ->
            assocArr.put(JSONObject().apply {
                put("warehouseId", a.warehouseId)
                put("itemId", a.itemId)
                put("customMinStock", a.customMinStock ?: JSONObject.NULL)
                put("isRemoved", a.isRemoved)
            })
        }
        json.put("associations", assocArr)

        // Backward-compatible flat membership list derived from the per-warehouse snapshot.
        val membershipArr = JSONArray()
        for (warehouseIndex in 0 until warehouseInventorySnapshots.length()) {
            val warehouseRow = warehouseInventorySnapshots.getJSONObject(warehouseIndex)
            val itemRows = warehouseRow.optJSONArray("items") ?: continue
            for (itemIndex in 0 until itemRows.length()) {
                val itemRow = itemRows.getJSONObject(itemIndex)
                if (!itemRow.optBoolean("isVisible", false)) continue
                membershipArr.put(JSONObject().apply {
                    put("warehouseId", warehouseRow.optLong("warehouseId"))
                    put("itemId", itemRow.optLong("itemId"))
                    put("customMinStock", if (itemRow.isNull("customMinStock")) JSONObject.NULL else itemRow.optDouble("customMinStock"))
                })
            }
        }
        json.put("warehouseItemMemberships", membershipArr)

        val adjArr = JSONArray()
        adjustments
            .filterNot { it.reasonNote.startsWith(BACKUP_STOCK_BASELINE_PREFIX) }
            .forEach { adj ->
            adjArr.put(JSONObject().apply {
                put("id", adj.id)
                put("warehouseId", adj.warehouseId)
                put("itemId", adj.itemId)
                put("oldQuantity", adj.oldQuantity)
                put("newQuantity", adj.newQuantity)
                put("reasonNote", adj.reasonNote)
                put("adjustedAt", adj.adjustedAt)
            })
        }
        json.put("adjustments", adjArr)

        val vArr = JSONArray()
        vouchers.forEach { v ->
            vArr.put(JSONObject().apply {
                put("id", v.id)
                put("voucherNumber", v.voucherNumber)
                put("voucherType", v.voucherType.name)
                put("date", v.date)
                put("sourceWarehouseId", v.sourceWarehouseId ?: JSONObject.NULL)
                put("destinationWarehouseId", v.destinationWarehouseId ?: JSONObject.NULL)
                put("supplierName", v.supplierName)
                put("receiverName", v.receiverName)
                put("beneficiaryId", v.beneficiaryId ?: JSONObject.NULL)
                put("beneficiaryName", v.beneficiaryName)
                put("disburserName", v.disburserName)
                put("notes", v.notes)
                put("attachmentUri", v.attachmentUri ?: JSONObject.NULL)
                put("attachmentType", v.attachmentType ?: JSONObject.NULL)
                put("createdAt", v.createdAt)
                put("createdBy", v.createdBy)
                put("deviceName", v.deviceName)
                put("numberingWarehouseId", v.numberingWarehouseId ?: JSONObject.NULL)
            })
        }
        json.put("vouchers", vArr)

        val viArr = JSONArray()
        voucherItems.forEach { vi ->
            viArr.put(JSONObject().apply {
                put("id", vi.id)
                put("voucherId", vi.voucherId)
                put("itemId", vi.itemId)
                put("itemName", vi.itemName)
                put("itemUnit", vi.itemUnit)
                put("packageUnit", vi.packageUnit)
                put("packageQuantity", vi.packageQuantity)
                put("mediumUnit", vi.mediumUnit)
                put("mediumQuantity", vi.mediumQuantity)
                put("singleQuantity", vi.singleQuantity)
                put("unitsPerPackage", vi.unitsPerPackage)
                put("mediumUnitsPerLarge", vi.mediumUnitsPerLarge)
                put("smallUnitsPerMedium", vi.smallUnitsPerMedium)
                put("quantity", vi.quantity)
                put("unitPrice", vi.unitPrice)
                put("notes", vi.notes)
                put("serialNumber", vi.serialNumber)
                put("itemStatus", vi.itemStatus)
                put("itemReceiverName", vi.itemReceiverName)
                put("attachmentUri", vi.attachmentUri ?: JSONObject.NULL)
                put("attachmentType", vi.attachmentType ?: JSONObject.NULL)
                put("sourceSerialRecordId", vi.sourceSerialRecordId ?: JSONObject.NULL)
                put("sourceUnitIndex", vi.sourceUnitIndex ?: JSONObject.NULL)
            })
        }
        json.put("voucherItems", viArr)

        val serArr = JSONArray()
        serials.forEach { ser ->
            serArr.put(JSONObject().apply {
                put("id", ser.id)
                put("warehouseId", ser.warehouseId)
                put("itemId", ser.itemId)
                put("unitIndex", ser.unitIndex)
                put("quantity", ser.quantity)
                put("serialNumber", ser.serialNumber)
                put("subUnit", ser.subUnit)
                put("status", ser.status)
                put("statusDate", ser.statusDate)
                put("fuelTypeOverride", ser.fuelTypeOverride)
                put("fuelTankCapacityOverride", ser.fuelTankCapacityOverride ?: JSONObject.NULL)
                put("notes", ser.notes)
                put("receiverNameOverride", ser.receiverNameOverride ?: JSONObject.NULL)
                put("inwardVoucherId", ser.inwardVoucherId ?: JSONObject.NULL)
                put("disbursedVoucherId", ser.disbursedVoucherId ?: JSONObject.NULL)
                put("updatedAt", ser.updatedAt)
                put("isExcluded", ser.isExcluded)
                put("exclusionDate", ser.exclusionDate)
                put("exclusionReason", ser.exclusionReason)
                put("exclusionAttachmentsJson", ser.exclusionAttachmentsJson)
            })
        }
        json.put("itemUnitSerials", serArr)

        // Back up the dedicated audit history separately from stock vouchers:
        // this is the content shown in the "سجل العمليات" screen.
        val personnelArray = JSONArray()
        personnelRecords.forEach { person ->
            personnelArray.put(JSONObject().apply {
                put("id", person.id)
                put("warehouseId", person.warehouseId)
                put("personNumber", person.personNumber)
                put("personName", person.personName)
                put("rank", person.rank)
                put("armedStatus", person.armedStatus)
                put("weaponNumber", person.weaponNumber)
                put("weaponNote", person.weaponNote)
                put("mainUnit", person.mainUnit)
                put("subUnit", person.subUnit)
                put("personStatus", person.personStatus)
                put("statusDate", person.statusDate)
                put("notes", person.notes)
                put("createdAt", person.createdAt)
                put("updatedAt", person.updatedAt)
            })
        }
        json.put("personnelRecords", personnelArray)

        val personnelOptionsArray = JSONArray()
        personnelLookupOptions.forEach { option ->
            personnelOptionsArray.put(JSONObject().apply {
                put("id", option.id)
                put("warehouseId", option.warehouseId)
                put("optionType", option.optionType)
                put("name", option.name)
                put("createdAt", option.createdAt)
            })
        }
        json.put("personnelLookupOptions", personnelOptionsArray)

        val auditArr = JSONArray()
        auditLogDao.getAllList().sortedBy { it.timestamp }.forEach { log ->
            auditArr.put(JSONObject().apply {
                put("id", log.id)
                put("timestamp", log.timestamp)
                put("actorName", log.actorName)
                put("deviceName", log.deviceName)
                put("operationType", log.operationType)
                put("title", log.title)
                put("details", log.details)
            })
        }
        json.put("operationAuditLogs", auditArr)

        val jsonString = if (compactJson) json.toString() else json.toString(2)
        val bytes = jsonString.toByteArray(Charsets.UTF_8)

        return BackupRecord(
            name = name,
            timestamp = backupTimestamp,
            isCloud = isCloud,
            cloudAccount = accountEmail,
            warehouseCount = warehouses.size,
            itemCount = items.size,
            voucherCount = vouchers.size,
            sizeBytes = bytes.size.toLong(),
            backupJson = jsonString
        )
    }

    suspend fun restoreBackup(backupJson: String, replaceExisting: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject(backupJson)
            database.withTransaction {
                // Clear and replace inside the same transaction as every restore insert.
                // If parsing or inserting any row fails, Room rolls the complete operation back.
                if (replaceExisting) {
                    itemUnitSerialDao.clearAll()
                    personnelRecordDao.clearAll()
                    personnelLookupOptionDao.clearAll()
                    voucherDao.clearAllVoucherItems()
                    voucherDao.clearAllVouchers()
                    adjustmentDao.clearAll()
                    warehouseItemAssociationDao.clearAll()
                    beneficiaryDao.clearAll()
                    supplierDao.clearAll()
                    warehousePartyDao.clearAll()
                    categoryDao.clearAll()
                    unitDao.clearAll()
                    smallerUnitDao.clearAll()
                    itemStatusDao.clearAll()
                    itemDao.clearAll()
                    warehouseDao.clearAll()
                    auditLogDao.clearAll()
                    serialSubUnitDao.clearAll()
                }

                // Parse Warehouses
                val wArr = json.optJSONArray("warehouses")
                if (wArr != null) {
                    for (i in 0 until wArr.length()) {
                        val obj = wArr.getJSONObject(i)
                        val w = Warehouse(
                            id = obj.optLong("id", 0L),
                            name = obj.getString("name"),
                            location = obj.optString("location", ""),
                            managerName = obj.optString("managerName", ""),
                            phone = obj.optString("phone", ""),
                            notes = obj.optString("notes", ""),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                        )
                        warehouseDao.insertWarehouse(w)
                    }
                }

                // Parse Items
                val iArr = json.optJSONArray("items")
                if (iArr != null) {
                    for (i in 0 until iArr.length()) {
                        val obj = iArr.getJSONObject(i)
                        val item = Item(
                            id = obj.optLong("id", 0L),
                            name = obj.getString("name"),
                            barcode = obj.optString("barcode", ""),
                            unit = obj.optString("unit", "حبة"),
                            packageUnit = obj.optString("packageUnit", "صندوق"),
                            unitsPerPackage = obj.optDouble("unitsPerPackage", 1.0),
                            hasMediumUnit = obj.optBoolean("hasMediumUnit", false),
                            mediumUnit = obj.optString("mediumUnit", ""),
                            mediumUnitsPerLarge = obj.optDouble("mediumUnitsPerLarge", 0.0),
                            smallUnitsPerMedium = obj.optDouble("smallUnitsPerMedium", 1.0),
                            openingStock = obj.optDouble("openingStock", 0.0),
                            category = obj.optString("category", "عام"),
                            minStockLevel = obj.optDouble("minStockLevel", 5.0),
                            purchasePrice = obj.optDouble("purchasePrice", 0.0),
                            salePrice = obj.optDouble("salePrice", 0.0),
                            notes = obj.optString("notes", ""),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            smallerUnitCapacity = obj.optDouble("smallerUnitCapacity", 1.0),
                            hasSerialNumbers = obj.optBoolean("hasSerialNumbers", false),
                            fuelType = obj.optString("fuelType", ""),
                            fuelTankCapacity = obj.optDouble("fuelTankCapacity", 0.0),
                            attachmentUri = if (obj.isNull("attachmentUri")) null else obj.optString("attachmentUri"),
                            attachmentType = if (obj.isNull("attachmentType")) null else obj.optString("attachmentType")
                        )
                        itemDao.insertItem(item)
                    }
                }

                // Some legacy warehouse backups can retain a stock row after its
                // catalogue row was removed. Recreate the missing catalogue entry from
                // the authoritative warehouse snapshot before restoring associations,
                // serials and balances; otherwise those rows are silently skipped.
                val restoredCatalogueIds = itemDao.getAllItemsList().mapTo(mutableSetOf()) { it.id }
                val restoredSnapshots = json.optJSONArray("warehouseInventorySnapshots")
                if (restoredSnapshots != null) {
                    for (snapshotIndex in 0 until restoredSnapshots.length()) {
                        val snapshot = restoredSnapshots.optJSONObject(snapshotIndex) ?: continue
                        val rows = snapshot.optJSONArray("items") ?: continue
                        for (rowIndex in 0 until rows.length()) {
                            val row = rows.optJSONObject(rowIndex) ?: continue
                            val itemId = row.optLong("itemId", 0L)
                            if (itemId <= 0L || itemId in restoredCatalogueIds) continue
                            val hasWarehouseData = row.optBoolean("isVisible", false) ||
                                kotlin.math.abs(row.optDouble("quantity", 0.0)) > 0.0001 ||
                                row.optInt("serialCount", 0) > 0
                            if (!hasWarehouseData) continue
                            val itemName = row.optString("itemName").trim()
                                .ifBlank { "صنف رقم $itemId" }
                            itemDao.insertItem(
                                Item(
                                    id = itemId,
                                    name = itemName,
                                    barcode = row.optString("barcode"),
                                    unit = row.optString("unit", "حبة").ifBlank { "حبة" },
                                    packageUnit = row.optString("packageUnit", "صندوق").ifBlank { "صندوق" },
                                    unitsPerPackage = row.optDouble("unitsPerPackage", 1.0).coerceAtLeast(1.0),
                                    hasMediumUnit = row.optBoolean("hasMediumUnit", false),
                                    mediumUnit = row.optString("mediumUnit"),
                                    mediumUnitsPerLarge = row.optDouble("mediumUnitsPerLarge", 0.0),
                                    smallUnitsPerMedium = row.optDouble("smallUnitsPerMedium", 1.0).coerceAtLeast(0.0001),
                                    openingStock = row.optDouble("openingStock", 0.0),
                                    category = row.optString("category", "عام").ifBlank { "عام" },
                                    minStockLevel = row.optDouble("minStockLevel", 5.0),
                                    purchasePrice = row.optDouble("purchasePrice", 0.0),
                                    salePrice = row.optDouble("salePrice", 0.0),
                                    notes = row.optString("notes"),
                                    hasSerialNumbers = row.optBoolean("hasSerialNumbers", row.optInt("serialCount", 0) > 0),
                                    fuelType = row.optString("fuelType"),
                                    fuelTankCapacity = row.optDouble("fuelTankCapacity", 0.0)
                                )
                            )
                            restoredCatalogueIds += itemId
                        }
                    }
                }
                // Older backups may omit the warehouse snapshot but retain voucher lines.
                val voucherItemRowsForCatalogue = json.optJSONArray("voucherItems")
                if (voucherItemRowsForCatalogue != null) {
                    for (rowIndex in 0 until voucherItemRowsForCatalogue.length()) {
                        val row = voucherItemRowsForCatalogue.optJSONObject(rowIndex) ?: continue
                        val itemId = row.optLong("itemId", 0L)
                        val itemName = row.optString("itemName").trim()
                        if (itemId <= 0L || itemId in restoredCatalogueIds || itemName.isBlank()) continue
                        itemDao.insertItem(
                            Item(
                                id = itemId,
                                name = itemName,
                                unit = row.optString("itemUnit", "حبة").ifBlank { "حبة" },
                                packageUnit = row.optString("packageUnit", "صندوق").ifBlank { "صندوق" }
                            )
                        )
                        restoredCatalogueIds += itemId
                    }
                }

                // Parse Beneficiaries
                val bArr = json.optJSONArray("beneficiaries")
                if (bArr != null) {
                    for (i in 0 until bArr.length()) {
                        val obj = bArr.getJSONObject(i)
                        val b = Beneficiary(
                            id = obj.optLong("id", 0L),
                            name = obj.getString("name"),
                            phone = obj.optString("phone", ""),
                            department = obj.optString("department", ""),
                            notes = obj.optString("notes", ""),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                        )
                        beneficiaryDao.insertBeneficiary(b)
                    }
                }

                // Parse Suppliers
                val sArr = json.optJSONArray("suppliers")
                if (sArr != null) {
                    for (i in 0 until sArr.length()) {
                        val obj = sArr.getJSONObject(i)
                        val s = Supplier(
                            id = obj.optLong("id", 0L),
                            name = obj.getString("name"),
                            phone = obj.optString("phone", ""),
                            address = obj.optString("address", ""),
                            notes = obj.optString("notes", "")
                        )
                        supplierDao.insertSupplier(s)
                    }
                }

                // Parse Parties
                val pArr = json.optJSONArray("parties")
                if (pArr != null) {
                    for (i in 0 until pArr.length()) {
                        val obj = pArr.getJSONObject(i)
                        val p = WarehouseParty(
                            id = obj.optLong("id", 0L),
                            name = obj.getString("name"),
                            role = obj.optString("role", "RECEIVER"),
                            phone = obj.optString("phone", "")
                        )
                        warehousePartyDao.insertParty(p)
                    }
                }

                // Parse Vouchers
                val vArr = json.optJSONArray("vouchers")
                if (vArr != null) {
                    for (i in 0 until vArr.length()) {
                        val obj = vArr.getJSONObject(i)
                        val vType = try {
                            VoucherType.valueOf(obj.getString("voucherType"))
                        } catch (e: Exception) {
                            VoucherType.INWARD
                        }
                        val v = Voucher(
                            id = obj.optLong("id", 0L),
                            voucherNumber = obj.optString("voucherNumber", ""),
                            voucherType = vType,
                            date = obj.optLong("date", System.currentTimeMillis()),
                            sourceWarehouseId = if (obj.isNull("sourceWarehouseId")) null else obj.optLong("sourceWarehouseId"),
                            destinationWarehouseId = if (obj.isNull("destinationWarehouseId")) null else obj.optLong("destinationWarehouseId"),
                            supplierName = obj.optString("supplierName", ""),
                            receiverName = obj.optString("receiverName", ""),
                            beneficiaryId = if (obj.isNull("beneficiaryId")) null else obj.optLong("beneficiaryId"),
                            beneficiaryName = obj.optString("beneficiaryName", ""),
                            disburserName = obj.optString("disburserName", ""),
                            notes = obj.optString("notes", ""),
                            attachmentUri = if (obj.isNull("attachmentUri")) null else obj.optString("attachmentUri"),
                            attachmentType = if (obj.isNull("attachmentType")) null else obj.optString("attachmentType"),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            createdBy = obj.optString("createdBy", ""),
                            deviceName = obj.optString("deviceName", "الجهاز الرئيسي"),
                            numberingWarehouseId = if (obj.isNull("numberingWarehouseId")) null else obj.optLong("numberingWarehouseId")
                        )
                        voucherDao.insertVoucher(v)
                    }
                }

                // Parse Categories
                val cArr = json.optJSONArray("categories")
                if (cArr != null) {
                    for (i in 0 until cArr.length()) {
                        val obj = cArr.getJSONObject(i)
                        categoryDao.insertCategory(
                            ItemCategory(
                                id = obj.optLong("id", 0L),
                                name = obj.optString("name", "عام"),
                                notes = obj.optString("notes", "")
                            )
                        )
                    }
                }

                // Parse Units
                val uArr = json.optJSONArray("units")
                if (uArr != null) {
                    for (i in 0 until uArr.length()) {
                        val obj = uArr.getJSONObject(i)
                        unitDao.insertUnit(
                            ItemUnit(
                                id = obj.optLong("id", 0L),
                                name = obj.optString("name", "حبة"),
                                smallerUnit = obj.optString("smallerUnit", "حبة"),
                                smallerUnitsCount = obj.optDouble("smallerUnitsCount", 1.0),
                                smallerUnitCapacity = obj.optDouble("smallerUnitCapacity", 1.0),
                                hasMediumUnit = obj.optBoolean("hasMediumUnit", false),
                                mediumUnit = obj.optString("mediumUnit", ""),
                                mediumUnitsCount = obj.optDouble("mediumUnitsCount", 0.0),
                                smallUnitsPerMedium = obj.optDouble("smallUnitsPerMedium", 1.0)
                            )
                        )
                    }
                }

                // Parse Smaller Units
                val suArr = json.optJSONArray("smallerUnits")
                if (suArr != null) {
                    for (i in 0 until suArr.length()) {
                        val obj = suArr.getJSONObject(i)
                        smallerUnitDao.insertSmallerUnit(
                            SmallerUnit(
                                id = obj.optLong("id", 0L),
                                name = obj.optString("name", "حبة"),
                                capacity = obj.optDouble("capacity", 1.0),
                                parentUnitId = obj.optLong("parentUnitId", 0L),
                                parentUnitName = obj.optString("parentUnitName", ""),
                                unitLevel = obj.optString("unitLevel", "SMALL"),
                                countInParent = obj.optDouble("countInParent", 1.0),
                                mediumUnitName = obj.optString("mediumUnitName", "")
                            )
                        )
                    }
                }

                // Parse Item Statuses
                val stArr = json.optJSONArray("itemStatuses")
                if (stArr != null) {
                    for (i in 0 until stArr.length()) {
                        val obj = stArr.getJSONObject(i)
                        itemStatusDao.insertStatus(
                            ItemStatus(
                                id = obj.optLong("id", 0L),
                                name = obj.optString("name", "موجود")
                            )
                        )
                    }
                }

                // Parse personnel dropdown options. Older backups may not contain these lists.
                val personnelOptionsArr = json.optJSONArray("personnelLookupOptions")
                if (personnelOptionsArr != null) {
                    for (i in 0 until personnelOptionsArr.length()) {
                        val row = personnelOptionsArr.optJSONObject(i) ?: continue
                        val warehouseId = row.optLong("warehouseId", 0L)
                        val optionType = row.optString("optionType")
                        val name = row.optString("name").trim()
                        if (warehouseId > 0L && name.isNotBlank() &&
                            optionType in setOf("MAIN_UNIT", "SUB_UNIT", "PERSON_STATUS")
                        ) {
                            personnelLookupOptionDao.insert(
                                PersonnelLookupOption(
                                    id = row.optLong("id", 0L),
                                    warehouseId = warehouseId,
                                    optionType = optionType,
                                    name = name,
                                    createdAt = row.optLong("createdAt", System.currentTimeMillis())
                                )
                            )
                        }
                    }
                }

                // Parse serial sub-unit lookup options. Older backups may not have this array.
                val serialSubUnitArr = json.optJSONArray("serialSubUnits")
                if (serialSubUnitArr != null) {
                    for (i in 0 until serialSubUnitArr.length()) {
                        val obj = serialSubUnitArr.getJSONObject(i)
                        serialSubUnitDao.insert(
                            SerialSubUnit(
                                id = obj.optLong("id", 0L),
                                name = obj.optString("name", "")
                            )
                        )
                    }
                }

                // Parse Associations
                val assocArr = json.optJSONArray("associations")
                if (assocArr != null) {
                    for (i in 0 until assocArr.length()) {
                        val obj = assocArr.getJSONObject(i)
                        warehouseItemAssociationDao.insertAssociation(
                            WarehouseItemAssociation(
                                warehouseId = obj.getLong("warehouseId"),
                                itemId = obj.getLong("itemId"),
                                customMinStock = if (obj.isNull("customMinStock")) null else obj.optDouble("customMinStock"),
                                isRemoved = obj.optBoolean("isRemoved", false)
                            )
                        )
                    }
                }

                // Backward-compatible restore for earlier backup versions.
                val membershipArr = json.optJSONArray("warehouseItemMemberships")
                if (membershipArr != null) {
                    for (i in 0 until membershipArr.length()) {
                        val obj = membershipArr.getJSONObject(i)
                        val warehouseId = obj.optLong("warehouseId", 0L)
                        val itemId = obj.optLong("itemId", 0L)
                        if (warehouseId <= 0L || itemId <= 0L) continue
                        warehouseItemAssociationDao.insertAssociation(
                            WarehouseItemAssociation(
                                warehouseId = warehouseId,
                                itemId = itemId,
                                customMinStock = if (obj.isNull("customMinStock")) null else obj.optDouble("customMinStock"),
                                isRemoved = false
                            )
                        )
                    }
                }

                // Version 8 is the source of truth: rebuild the complete membership
                // matrix for every warehouse and every catalogue item. Explicit
                // removal tombstones for non-members prevent ghost rows, while active
                // rows restore zero-stock items that were intentionally assigned.
                val warehouseSnapshots = json.optJSONArray("warehouseInventorySnapshots")
                if (warehouseSnapshots != null) {
                    warehouseItemAssociationDao.clearAll()
                    val validWarehouseIds = warehouseDao.getAllWarehousesList().mapTo(mutableSetOf()) { it.id }
                    val validItemIds = itemDao.getAllItemsList().mapTo(mutableSetOf()) { it.id }
                    for (warehouseIndex in 0 until warehouseSnapshots.length()) {
                        val warehouseRow = warehouseSnapshots.optJSONObject(warehouseIndex) ?: continue
                        val warehouseId = warehouseRow.optLong("warehouseId", 0L)
                        if (warehouseId <= 0L || warehouseId !in validWarehouseIds) continue
                        val rows = warehouseRow.optJSONArray("items") ?: continue
                        for (itemIndex in 0 until rows.length()) {
                            val itemRow = rows.optJSONObject(itemIndex) ?: continue
                            val itemId = itemRow.optLong("itemId", 0L)
                            if (itemId <= 0L || itemId !in validItemIds) continue
                            warehouseItemAssociationDao.insertAssociation(
                                WarehouseItemAssociation(
                                    warehouseId = warehouseId,
                                    itemId = itemId,
                                    customMinStock = if (itemRow.isNull("customMinStock")) null else itemRow.optDouble("customMinStock"),
                                    isRemoved = !itemRow.optBoolean("isVisible", false)
                                )
                            )
                        }
                    }
                }

                // Parse Adjustments
                val adjArr = json.optJSONArray("adjustments")
                if (adjArr != null) {
                    for (i in 0 until adjArr.length()) {
                        val obj = adjArr.getJSONObject(i)
                        adjustmentDao.insertLog(
                            StockAdjustmentLog(
                                id = obj.optLong("id", 0L),
                                warehouseId = obj.getLong("warehouseId"),
                                itemId = obj.getLong("itemId"),
                                oldQuantity = obj.optDouble("oldQuantity", 0.0),
                                newQuantity = obj.optDouble("newQuantity", 0.0),
                                reasonNote = obj.optString("reasonNote", ""),
                                adjustedAt = obj.optLong("adjustedAt", System.currentTimeMillis())
                            )
                        )
                    }
                }

                // Parse Voucher Items
                val viArr = json.optJSONArray("voucherItems")
                if (viArr != null) {
                    val viList = mutableListOf<VoucherItem>()
                    for (i in 0 until viArr.length()) {
                        val obj = viArr.getJSONObject(i)
                        viList.add(
                            VoucherItem(
                                id = obj.optLong("id", 0L),
                                voucherId = obj.getLong("voucherId"),
                                itemId = obj.getLong("itemId"),
                                itemName = obj.getString("itemName"),
                                itemUnit = obj.optString("itemUnit", "حبة"),
                                packageUnit = obj.optString("packageUnit", "صندوق"),
                                packageQuantity = obj.optDouble("packageQuantity", 0.0),
                                mediumUnit = obj.optString("mediumUnit", ""),
                                mediumQuantity = obj.optDouble("mediumQuantity", 0.0),
                                singleQuantity = obj.optDouble("singleQuantity", 0.0),
                                unitsPerPackage = obj.optDouble("unitsPerPackage", 1.0),
                                mediumUnitsPerLarge = obj.optDouble("mediumUnitsPerLarge", 0.0),
                                smallUnitsPerMedium = obj.optDouble("smallUnitsPerMedium", 1.0),
                                quantity = obj.optDouble("quantity", 0.0),
                                unitPrice = obj.optDouble("unitPrice", 0.0),
                                notes = obj.optString("notes", ""),
                                serialNumber = obj.optString("serialNumber", ""),
                                itemStatus = obj.optString("itemStatus", ""),
                                itemReceiverName = obj.optString("itemReceiverName", ""),
                                attachmentUri = if (obj.isNull("attachmentUri")) null else obj.optString("attachmentUri"),
                                attachmentType = if (obj.isNull("attachmentType")) null else obj.optString("attachmentType"),
                                sourceSerialRecordId = if (obj.isNull("sourceSerialRecordId")) null else obj.optLong("sourceSerialRecordId"),
                                sourceUnitIndex = if (obj.isNull("sourceUnitIndex")) null else obj.optInt("sourceUnitIndex")
                            )
                        )
                    }
                    if (viList.isNotEmpty()) {
                        voucherDao.insertVoucherItems(viList)
                    }
                }

                // Parse Item Unit Serials
                val serArr = json.optJSONArray("itemUnitSerials")
                if (serArr != null) {
                    val serList = mutableListOf<ItemUnitSerialRecord>()
                    for (i in 0 until serArr.length()) {
                        val obj = serArr.getJSONObject(i)
                        serList.add(
                            ItemUnitSerialRecord(
                                id = obj.optLong("id", 0L),
                                warehouseId = obj.getLong("warehouseId"),
                                itemId = obj.getLong("itemId"),
                                unitIndex = obj.getInt("unitIndex"),
                                quantity = obj.optInt("quantity", 1).coerceAtLeast(1),
                                serialNumber = obj.optString("serialNumber", ""),
                                subUnit = obj.optString("subUnit", ""),
                                status = obj.optString("status", "موجود"),
                                statusDate = obj.optString("statusDate", ""),
                                fuelTypeOverride = obj.optString("fuelTypeOverride", ""),
                                fuelTankCapacityOverride = if (obj.isNull("fuelTankCapacityOverride")) null else obj.optDouble("fuelTankCapacityOverride"),
                                notes = obj.optString("notes", ""),
                                receiverNameOverride = if (!obj.has("receiverNameOverride") || obj.isNull("receiverNameOverride")) null else obj.optString("receiverNameOverride"),
                                inwardVoucherId = if (!obj.has("inwardVoucherId") || obj.isNull("inwardVoucherId")) null else obj.optLong("inwardVoucherId"),
                                disbursedVoucherId = if (obj.isNull("disbursedVoucherId")) null else obj.optLong("disbursedVoucherId"),
                                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                                isExcluded = obj.optBoolean("isExcluded", false),
                                exclusionDate = obj.optString("exclusionDate", ""),
                                exclusionReason = obj.optString("exclusionReason", ""),
                                exclusionAttachmentsJson = obj.optString("exclusionAttachmentsJson", "[]")
                            )
                        )
                    }
                    if (serList.isNotEmpty()) {
                        itemUnitSerialDao.insertOrUpdateSerials(serList)
                    }
                }

                // Restore personnel records independently from the stock ledger.
                val personnelArray = json.optJSONArray("personnelRecords")
                if (personnelArray != null) {
                    for (i in 0 until personnelArray.length()) {
                        val row = personnelArray.optJSONObject(i) ?: continue
                        val warehouseId = row.optLong("warehouseId", 0L)
                        val personNumber = row.optString("personNumber").trim()
                        if (warehouseId <= 0L || personNumber.isBlank()) continue
                        personnelRecordDao.insert(
                            PersonnelRecord(
                                id = row.optLong("id", 0L),
                                warehouseId = warehouseId,
                                personNumber = personNumber,
                                personName = row.optString("personName", ""),
                                classification = row.optString("classification", ""),
                                rank = row.optString("rank", ""),
                                armedStatus = row.optString("armedStatus", "غير مسلح"),
                                weaponNumber = row.optString("weaponNumber", ""),
                                weaponNote = row.optString("weaponNote", ""),
                                mainUnit = row.optString("mainUnit", ""),
                                subUnit = row.optString("subUnit", ""),
                                personStatus = row.optString("personStatus", "موجود"),
                                statusDate = row.optString("statusDate", ""),
                                notes = row.optString("notes", ""),
                                createdAt = row.optLong("createdAt", System.currentTimeMillis()),
                                updatedAt = row.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                    }
                }

                // Version 9 restores stock directly from each warehouse's own snapshot.
                // The flattened array remains as a compatibility fallback for older backups.
                val warehouseSnapshotsForBalances = json.optJSONArray("warehouseInventorySnapshots")
                val legacyBalanceArr = json.optJSONArray("warehouseStockBalances")
                val hasWarehouseSnapshots = warehouseSnapshotsForBalances != null &&
                    warehouseSnapshotsForBalances.length() > 0
                if (hasWarehouseSnapshots || legacyBalanceArr != null) {
                    val validWarehouseIds = warehouseDao.getAllWarehousesList().mapTo(mutableSetOf()) { it.id }
                    val validItemIds = itemDao.getAllItemsList().mapTo(mutableSetOf()) { it.id }
                    val exactBalances = linkedMapOf<Pair<Long, Long>, Double>()

                    if (hasWarehouseSnapshots) {
                        for (warehouseIndex in 0 until warehouseSnapshotsForBalances!!.length()) {
                            val warehouseRow = warehouseSnapshotsForBalances.optJSONObject(warehouseIndex) ?: continue
                            val warehouseId = warehouseRow.optLong("warehouseId", 0L)
                            if (warehouseId <= 0L || warehouseId !in validWarehouseIds) continue
                            val itemRows = warehouseRow.optJSONArray("items") ?: continue
                            for (itemIndex in 0 until itemRows.length()) {
                                val itemRow = itemRows.optJSONObject(itemIndex) ?: continue
                                val itemId = itemRow.optLong("itemId", 0L)
                                if (itemId <= 0L || itemId !in validItemIds) continue
                                exactBalances[warehouseId to itemId] = itemRow.optDouble("quantity", 0.0)
                            }
                        }
                    }

                    // Fill any missing pairs from the old flat array, without overriding
                    // the more complete per-warehouse snapshot.
                    if (legacyBalanceArr != null) {
                        for (index in 0 until legacyBalanceArr.length()) {
                            val row = legacyBalanceArr.optJSONObject(index) ?: continue
                            val warehouseId = row.optLong("warehouseId", 0L)
                            val itemId = row.optLong("itemId", 0L)
                            if (warehouseId <= 0L || warehouseId !in validWarehouseIds ||
                                itemId <= 0L || itemId !in validItemIds
                            ) continue
                            val key = warehouseId to itemId
                            if (key !in exactBalances) {
                                exactBalances[key] = row.optDouble("quantity", 0.0)
                            }
                        }
                    }

                    val serializedAdjustments = json.optJSONArray("adjustments")
                    var latestAdjustmentAt = 0L
                    if (serializedAdjustments != null) {
                        for (index in 0 until serializedAdjustments.length()) {
                            latestAdjustmentAt = maxOf(
                                latestAdjustmentAt,
                                serializedAdjustments.optJSONObject(index)?.optLong("adjustedAt", 0L) ?: 0L
                            )
                        }
                    }
                    val serializedVouchers = json.optJSONArray("vouchers")
                    var latestVoucherAt = 0L
                    if (serializedVouchers != null) {
                        for (index in 0 until serializedVouchers.length()) {
                            val row = serializedVouchers.optJSONObject(index) ?: continue
                            latestVoucherAt = maxOf(
                                latestVoucherAt,
                                row.optLong("createdAt", 0L),
                                row.optLong("date", 0L)
                            )
                        }
                    }
                    val balanceBaselineAt = json.optLong("warehouseStockBaselineAt", 0L)
                        .takeIf { it > 0L }
                        ?: (maxOf(
                            System.currentTimeMillis(),
                            json.optLong("timestamp", 0L),
                            latestAdjustmentAt,
                            latestVoucherAt
                        ) + 1L)

                    exactBalances.forEach { (pair, quantity) ->
                        adjustmentDao.insertLog(
                            StockAdjustmentLog(
                                id = 0L,
                                warehouseId = pair.first,
                                itemId = pair.second,
                                oldQuantity = quantity,
                                newQuantity = quantity,
                                reasonNote = "$BACKUP_STOCK_BASELINE_PREFIX:$balanceBaselineAt",
                                adjustedAt = balanceBaselineAt
                            )
                        )
                    }
                }

                // Restore operation/audit history as its own table. Older backups simply
                // have no operationAuditLogs array and remain compatible.
                val auditArr = json.optJSONArray("operationAuditLogs")
                if (auditArr != null) {
                    for (i in 0 until auditArr.length()) {
                        val obj = auditArr.getJSONObject(i)
                        auditLogDao.insert(
                            OperationAuditLog(
                                id = obj.optLong("id", 0L),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                                actorName = obj.optString("actorName", ""),
                                deviceName = obj.optString("deviceName", "الجهاز الرئيسي"),
                                operationType = obj.optString("operationType", "GENERAL"),
                                title = obj.optString("title", ""),
                                details = obj.optString("details", "")
                            )
                        )
                    }
                }
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun deleteBackup(backup: BackupRecord) = withContext(Dispatchers.IO) {
        backupDao.deleteBackup(backup)
    }

    suspend fun restoreBackupReplacingExisting(backupJson: String): Boolean {
        return try {
            val json = JSONObject(backupJson)
            val partType = json.optString("backupPartType").trim()
            if (partType.isNotBlank()) {
                val merged = mergeBackupPartIntoCurrentSnapshot(json, partType) ?: return false
                restoreBackup(merged, replaceExisting = true)
            } else {
                val hasInventoryStructure = json.has("warehouses") || json.has("items") || json.has("vouchers")
                if (!hasInventoryStructure) false
                else restoreBackup(backupJson, replaceExisting = true)
            }
        } catch (error: Exception) {
            error.printStackTrace()
            false
        }
    }

    /**
     * Reassemble every part of a multi-warehouse backup and restore it atomically.
     * No existing database rows are changed unless the complete set validates.
     */
    suspend fun restoreBackupSetReplacingExisting(partJsons: List<String>): Boolean {
        return try {
            if (partJsons.isEmpty()) return false
            if (partJsons.size == 1) {
                val single = JSONObject(partJsons.single())
                if (single.optString("backupPartType").isBlank()) {
                    return restoreBackupReplacingExisting(partJsons.single())
                }
            }

            val parts = partJsons.map { JSONObject(it) }
            val setIds = parts.map { it.optString("backupSetId").trim() }.toSet()
            val timestamps = parts.map {
                it.optLong("backupSetTimestamp", it.optLong("timestamp", 0L))
            }.toSet()
            val expectedCounts = parts.map { it.optInt("backupPartCount", 0) }.toSet()
            val indices = parts.map { it.optInt("backupPartIndex", 0) }.sorted()

            require(setIds.size == 1 && setIds.single().isNotBlank()) {
                "أجزاء النسخة لا تنتمي إلى مجموعة واحدة"
            }
            require(timestamps.size == 1 && timestamps.single() > 0L) {
                "توقيت أجزاء النسخة غير متطابق"
            }
            require(expectedCounts.size == 1 && expectedCounts.single() == parts.size) {
                "النسخة غير مكتملة؛ لم يتم العثور على جميع أجزائها"
            }
            require(indices == (1..parts.size).toList()) {
                "ترتيب أجزاء النسخة غير مكتمل أو يحتوي على أجزاء مكررة"
            }

            val catalogParts = parts.filter { it.optString("backupPartType") == "CATALOG_OPERATIONS" }
            val warehouseParts = parts.filter { it.optString("backupPartType") == "WAREHOUSE" }
            require(catalogParts.size == 1 && catalogParts.size + warehouseParts.size == parts.size) {
                "ملف الأصناف والعمليات مفقود أو يوجد جزء غير معروف"
            }
            val catalog = catalogParts.single()
            val warehouseIds = warehouseParts.map { it.optLong("backupWarehouseId", 0L) }
            require(warehouseIds.all { it > 0L } && warehouseIds.distinct().size == warehouseIds.size) {
                "تحتوي النسخة على مخزن مكرر أو معرّف غير صالح"
            }

            val complete = JSONObject(catalog.toString())
            fun combineWarehouseArray(key: String): JSONArray {
                val combined = JSONArray()
                warehouseParts.sortedBy { it.optInt("backupPartIndex", Int.MAX_VALUE) }.forEach { part ->
                    val source = part.optJSONArray(key) ?: JSONArray()
                    for (index in 0 until source.length()) {
                        val row = source.opt(index)
                        if (row != null && row !== JSONObject.NULL) combined.put(row)
                    }
                }
                return combined
            }

            listOf(
                "warehouses",
                "warehouseInventorySnapshots",
                "warehouseStockBalances",
                "associations",
                "warehouseItemMemberships",
                "adjustments",
                "itemUnitSerials"
            ).forEach { key ->
                complete.put(key, combineWarehouseArray(key))
            }
            complete.put("timestamp", timestamps.single())
            complete.put("backupName", catalog.optString("backupName", "نسخة احتياطية مجمعة"))
            complete.put(
                "warehouseInventorySnapshotVersion",
                catalog.optInt("warehouseInventorySnapshotVersion", 2)
            )
            listOf(
                "backupPartType",
                "backupSetId",
                "backupSetTimestamp",
                "backupPartIndex",
                "backupPartCount",
                "backupPartTitle",
                "backupWarehouseId",
                "backupWarehouseName"
            ).forEach { key -> complete.remove(key) }

            restoreBackup(complete.toString(), replaceExisting = true)
        } catch (error: Exception) {
            error.printStackTrace()
            false
        }
    }

    /**
     * Restore an individual warehouse/catalog part without deleting unrelated data.
     * The selected part is merged into a fresh snapshot of the current database,
     * then passed through the existing atomic full-restore transaction.
     */
    private suspend fun mergeBackupPartIntoCurrentSnapshot(
        part: JSONObject,
        partType: String
    ): String? {
        val currentRecord = buildBackupRecord(
            name = "حالة الجهاز قبل استعادة جزء من النسخة",
            isCloud = false,
            accountEmail = "",
            compactJson = true
        )
        val merged = JSONObject(currentRecord.backupJson)

        fun arrayRows(array: JSONArray?): MutableList<JSONObject> {
            val rows = mutableListOf<JSONObject>()
            if (array != null) {
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let { rows.add(it) }
                }
            }
            return rows
        }

        fun replaceArray(key: String, rows: List<JSONObject>) {
            val array = JSONArray()
            rows.forEach { row -> array.put(row) }
            merged.put(key, array)
        }

        fun mergeById(currentRows: JSONArray?, restoredRows: JSONArray?, idKey: String): JSONArray {
            val rows = linkedMapOf<Long, JSONObject>()
            arrayRows(currentRows).forEach { row ->
                val id = row.optLong(idKey, 0L)
                if (id > 0L) rows[id] = row
            }
            arrayRows(restoredRows).forEach { row ->
                val id = row.optLong(idKey, 0L)
                if (id > 0L) rows[id] = row
            }
            return JSONArray().apply { rows.values.forEach { put(it) } }
        }

        when (partType) {
            "WAREHOUSE" -> {
                val warehouseId = part.optLong("backupWarehouseId", 0L)
                if (warehouseId <= 0L) return null
                val restoredWarehouse = part.optJSONArray("warehouses")?.optJSONObject(0) ?: return null
                val restoredSnapshot = part.optJSONArray("warehouseInventorySnapshots")?.optJSONObject(0) ?: return null

                // Item master details are shared by warehouses. Restore provided item
                // definitions and synthesize any still-visible warehouse row whose
                // catalogue definition is absent from both the current DB and this part.
                val suppliedItems = arrayRows(part.optJSONArray("items"))
                val suppliedItemIds = (arrayRows(merged.optJSONArray("items")) + suppliedItems)
                    .mapTo(mutableSetOf()) { it.optLong("id", 0L) }
                val orphanWarehouseItems = arrayRows(restoredSnapshot.optJSONArray("items"))
                    .filter { row ->
                        val id = row.optLong("itemId", 0L)
                        id > 0L && id !in suppliedItemIds &&
                            (row.optBoolean("isVisible", false) ||
                                kotlin.math.abs(row.optDouble("quantity", 0.0)) > 0.0001 ||
                                row.optInt("serialCount", 0) > 0)
                    }
                    .map { row ->
                        JSONObject().apply {
                            put("id", row.optLong("itemId"))
                            put("name", row.optString("itemName").trim().ifBlank { "صنف رقم ${row.optLong("itemId")}" })
                            put("barcode", row.optString("barcode"))
                            put("unit", row.optString("unit", "حبة").ifBlank { "حبة" })
                            put("packageUnit", row.optString("packageUnit", "صندوق").ifBlank { "صندوق" })
                            put("unitsPerPackage", row.optDouble("unitsPerPackage", 1.0).coerceAtLeast(1.0))
                            put("hasMediumUnit", row.optBoolean("hasMediumUnit", false))
                            put("mediumUnit", row.optString("mediumUnit"))
                            put("mediumUnitsPerLarge", row.optDouble("mediumUnitsPerLarge", 0.0))
                            put("smallUnitsPerMedium", row.optDouble("smallUnitsPerMedium", 1.0).coerceAtLeast(0.0001))
                            put("openingStock", row.optDouble("openingStock", 0.0))
                            put("category", row.optString("category", "عام").ifBlank { "عام" })
                            put("minStockLevel", row.optDouble("minStockLevel", 5.0))
                            put("purchasePrice", row.optDouble("purchasePrice", 0.0))
                            put("salePrice", row.optDouble("salePrice", 0.0))
                            put("notes", row.optString("notes"))
                            put("hasSerialNumbers", row.optBoolean("hasSerialNumbers", row.optInt("serialCount", 0) > 0))
                            put("fuelType", row.optString("fuelType"))
                            put("fuelTankCapacity", row.optDouble("fuelTankCapacity", 0.0))
                        }
                    }
                val completePartItems = JSONArray().apply {
                    suppliedItems.forEach { put(it) }
                    orphanWarehouseItems.forEach { put(it) }
                }
                merged.put("items", mergeById(
                    merged.optJSONArray("items"),
                    completePartItems,
                    "id"
                ))
                merged.put("warehouses", mergeById(
                    merged.optJSONArray("warehouses"),
                    part.optJSONArray("warehouses"),
                    "id"
                ))

                val masterItems = arrayRows(merged.optJSONArray("items"))
                val restoredRows = arrayRows(restoredSnapshot.optJSONArray("items"))
                    .associateBy { it.optLong("itemId", 0L) }
                val existingSnapshots = arrayRows(merged.optJSONArray("warehouseInventorySnapshots"))
                val snapshots = mutableListOf<JSONObject>()
                var targetWasPresent = false

                existingSnapshots.forEach { snapshot ->
                    val currentWarehouseId = snapshot.optLong("warehouseId", 0L)
                    val sourceRows = if (currentWarehouseId == warehouseId) {
                        restoredRows
                    } else {
                        arrayRows(snapshot.optJSONArray("items")).associateBy { it.optLong("itemId", 0L) }
                    }
                    val rows = JSONArray()
                    var visibleCount = 0
                    var totalQuantity = 0.0
                    masterItems.forEach { item ->
                        val itemId = item.optLong("id", 0L)
                        if (itemId <= 0L) return@forEach
                        val row = sourceRows[itemId] ?: JSONObject().apply {
                            put("itemId", itemId)
                            put("itemName", item.optString("name", ""))
                            put("unit", item.optString("unit", "حبة"))
                            put("quantity", 0.0)
                            put("isVisible", false)
                            put("customMinStock", JSONObject.NULL)
                            put("minStockLevel", item.optDouble("minStockLevel", 5.0))
                            put("serialCount", 0)
                        }
                        rows.put(row)
                        if (row.optBoolean("isVisible", false)) {
                            visibleCount++
                            totalQuantity += row.optDouble("quantity", 0.0)
                        }
                    }
                    if (currentWarehouseId == warehouseId) {
                        snapshot.put("warehouseName", restoredWarehouse.optString("name", ""))
                        targetWasPresent = true
                    }
                    snapshot.put("items", rows)
                    snapshot.put("itemCount", visibleCount)
                    snapshot.put("totalQuantity", totalQuantity)
                    snapshots.add(if (currentWarehouseId == warehouseId) restoredSnapshot.apply {
                        put("items", rows)
                        put("itemCount", visibleCount)
                        put("totalQuantity", totalQuantity)
                    } else snapshot)
                }

                if (!targetWasPresent) {
                    val rows = JSONArray()
                    var visibleCount = 0
                    var totalQuantity = 0.0
                    masterItems.forEach { item ->
                        val itemId = item.optLong("id", 0L)
                        if (itemId <= 0L) return@forEach
                        val row = restoredRows[itemId] ?: JSONObject().apply {
                            put("itemId", itemId)
                            put("itemName", item.optString("name", ""))
                            put("unit", item.optString("unit", "حبة"))
                            put("quantity", 0.0)
                            put("isVisible", false)
                            put("customMinStock", JSONObject.NULL)
                            put("minStockLevel", item.optDouble("minStockLevel", 5.0))
                            put("serialCount", 0)
                        }
                        rows.put(row)
                        if (row.optBoolean("isVisible", false)) {
                            visibleCount++
                            totalQuantity += row.optDouble("quantity", 0.0)
                        }
                    }
                    snapshots.add(restoredSnapshot.apply {
                        put("items", rows)
                        put("itemCount", visibleCount)
                        put("totalQuantity", totalQuantity)
                    })
                }
                replaceArray("warehouseInventorySnapshots", snapshots)

                // Keep all other warehouses' adjustment and serial histories intact.
                merged.put("adjustments", JSONArray().apply {
                    arrayRows(merged.optJSONArray("adjustments"))
                        .filter { it.optLong("warehouseId", 0L) != warehouseId }
                        .forEach { put(it) }
                    arrayRows(part.optJSONArray("adjustments")).forEach { put(it) }
                })
                merged.put("itemUnitSerials", JSONArray().apply {
                    arrayRows(merged.optJSONArray("itemUnitSerials"))
                        .filter { it.optLong("warehouseId", 0L) != warehouseId }
                        .forEach { put(it) }
                    arrayRows(part.optJSONArray("itemUnitSerials")).forEach { put(it) }
                })
                // Operations and the audit log are restored by the separate final part.
            }

            "CATALOG_OPERATIONS" -> {
                val catalogKeys = listOf(
                    "items", "beneficiaries", "suppliers", "parties",
                    "categories", "units", "smallerUnits", "itemStatuses",
                    "serialSubUnits", "vouchers", "voucherItems", "operationAuditLogs"
                )
                catalogKeys.forEach { key ->
                    if (part.has(key)) merged.put(key, part.get(key))
                }

                val currentCatalogueRows = arrayRows(merged.optJSONArray("items"))
                val knownCatalogueIds = currentCatalogueRows.mapTo(mutableSetOf()) { it.optLong("id", 0L) }
                val orphanSnapshotItems = arrayRows(merged.optJSONArray("warehouseInventorySnapshots"))
                    .flatMap { snapshot -> arrayRows(snapshot.optJSONArray("items")) }
                    .filter { row ->
                        val id = row.optLong("itemId", 0L)
                        id > 0L && id !in knownCatalogueIds &&
                            (row.optBoolean("isVisible", false) ||
                                kotlin.math.abs(row.optDouble("quantity", 0.0)) > 0.0001 ||
                                row.optInt("serialCount", 0) > 0)
                    }
                    .distinctBy { it.optLong("itemId", 0L) }
                orphanSnapshotItems.forEach { row ->
                    currentCatalogueRows += JSONObject().apply {
                        put("id", row.optLong("itemId"))
                        put("name", row.optString("itemName").trim().ifBlank { "صنف رقم ${row.optLong("itemId")}" })
                        put("barcode", row.optString("barcode"))
                        put("unit", row.optString("unit", "حبة").ifBlank { "حبة" })
                        put("packageUnit", row.optString("packageUnit", "صندوق").ifBlank { "صندوق" })
                        put("unitsPerPackage", row.optDouble("unitsPerPackage", 1.0).coerceAtLeast(1.0))
                        put("hasMediumUnit", row.optBoolean("hasMediumUnit", false))
                        put("mediumUnit", row.optString("mediumUnit"))
                        put("mediumUnitsPerLarge", row.optDouble("mediumUnitsPerLarge", 0.0))
                        put("smallUnitsPerMedium", row.optDouble("smallUnitsPerMedium", 1.0).coerceAtLeast(0.0001))
                        put("openingStock", row.optDouble("openingStock", 0.0))
                        put("category", row.optString("category", "عام").ifBlank { "عام" })
                        put("minStockLevel", row.optDouble("minStockLevel", 5.0))
                        put("purchasePrice", row.optDouble("purchasePrice", 0.0))
                        put("salePrice", row.optDouble("salePrice", 0.0))
                        put("notes", row.optString("notes"))
                        put("hasSerialNumbers", row.optBoolean("hasSerialNumbers", row.optInt("serialCount", 0) > 0))
                        put("fuelType", row.optString("fuelType"))
                        put("fuelTankCapacity", row.optDouble("fuelTankCapacity", 0.0))
                    }
                    knownCatalogueIds += row.optLong("itemId")
                }
                replaceArray("items", currentCatalogueRows)

                val masterItems = arrayRows(merged.optJSONArray("items"))
                val validItemIds = masterItems.mapTo(mutableSetOf()) { it.optLong("id", 0L) }
                    .filterTo(mutableSetOf()) { it > 0L }
                val snapshots = arrayRows(merged.optJSONArray("warehouseInventorySnapshots"))
                snapshots.forEach { snapshot ->
                    val oldRows = arrayRows(snapshot.optJSONArray("items"))
                        .filter { it.optLong("itemId", 0L) in validItemIds }
                        .associateBy { it.optLong("itemId", 0L) }
                    val rows = JSONArray()
                    var visibleCount = 0
                    var totalQuantity = 0.0
                    masterItems.forEach { item ->
                        val itemId = item.optLong("id", 0L)
                        if (itemId <= 0L) return@forEach
                        val row = oldRows[itemId] ?: JSONObject().apply {
                            put("itemId", itemId)
                            put("itemName", item.optString("name", ""))
                            put("unit", item.optString("unit", "حبة"))
                            put("quantity", 0.0)
                            put("isVisible", false)
                            put("customMinStock", JSONObject.NULL)
                            put("minStockLevel", item.optDouble("minStockLevel", 5.0))
                            put("serialCount", 0)
                        }
                        rows.put(row)
                        if (row.optBoolean("isVisible", false)) {
                            visibleCount++
                            totalQuantity += row.optDouble("quantity", 0.0)
                        }
                    }
                    snapshot.put("items", rows)
                    snapshot.put("itemCount", visibleCount)
                    snapshot.put("totalQuantity", totalQuantity)
                }
                replaceArray("warehouseInventorySnapshots", snapshots)

                // Keep current quantities while replacing the catalogue and history.
                merged.put("adjustments", JSONArray().apply {
                    arrayRows(merged.optJSONArray("adjustments"))
                        .filter { it.optLong("itemId", 0L) in validItemIds }
                        .forEach { put(it) }
                })
                merged.put("itemUnitSerials", JSONArray().apply {
                    arrayRows(merged.optJSONArray("itemUnitSerials"))
                        .filter { it.optLong("itemId", 0L) in validItemIds }
                        .forEach { put(it) }
                })
            }

            else -> return null
        }

        // Rebuild the flattened compatibility arrays from the exact warehouse snapshots.
        val updatedSnapshots = merged.optJSONArray("warehouseInventorySnapshots") ?: JSONArray()
        val stockBalances = JSONArray()
        val memberships = JSONArray()
        val associations = JSONArray()
        for (warehouseIndex in 0 until updatedSnapshots.length()) {
            val warehouseRow = updatedSnapshots.optJSONObject(warehouseIndex) ?: continue
            val warehouseId = warehouseRow.optLong("warehouseId", 0L)
            val itemRows = warehouseRow.optJSONArray("items") ?: JSONArray()
            for (itemIndex in 0 until itemRows.length()) {
                val row = itemRows.optJSONObject(itemIndex) ?: continue
                val itemId = row.optLong("itemId", 0L)
                if (warehouseId <= 0L || itemId <= 0L) continue
                val visible = row.optBoolean("isVisible", false)
                val customMinStock = if (row.isNull("customMinStock")) JSONObject.NULL else row.optDouble("customMinStock")
                stockBalances.put(JSONObject().apply {
                    put("warehouseId", warehouseId)
                    put("itemId", itemId)
                    put("quantity", row.optDouble("quantity", 0.0))
                })
                associations.put(JSONObject().apply {
                    put("warehouseId", warehouseId)
                    put("itemId", itemId)
                    put("customMinStock", customMinStock)
                    put("isRemoved", !visible)
                })
                if (visible) {
                    memberships.put(JSONObject().apply {
                        put("warehouseId", warehouseId)
                        put("itemId", itemId)
                        put("customMinStock", customMinStock)
                    })
                }
            }
        }
        merged.put("warehouseStockBalances", stockBalances)
        merged.put("warehouseItemMemberships", memberships)
        merged.put("associations", associations)
        merged.put(
            "warehouseStockBaselineAt",
            maxOf(
                merged.optLong("warehouseStockBaselineAt", 0L),
                part.optLong("warehouseStockBaselineAt", 0L),
                System.currentTimeMillis()
            ) + 1L
        )
        merged.put("timestamp", System.currentTimeMillis())
        return merged.toString()
    }

    // 12. Native Map Serialization & Atomic Cloud Replacement (Multi-Device Sync & Reinstall Recovery)
    suspend fun isLikelyFreshSeedOnly(): Boolean = withContext(Dispatchers.IO) {
        val warehouses = warehouseDao.getAllWarehousesList()
        val vouchers = voucherDao.getAllVouchers()
        warehouses.isEmpty() || (
            warehouses.size <= 2 &&
                warehouses.any { it.name == "المستودع الرئيسي (صنعاء)" } &&
                vouchers.size <= 3
            )
    }

    /**
     * One-time cleanup of the demonstration inventory previously bundled with test builds.
     * Keeps master data (warehouses, items, units, categories, suppliers and parties),
     * but removes stock-affecting vouchers, adjustments, serial test rows and their audit
     * entries, and resets every item's opening balance. Google Drive backups are untouched.
     */
    suspend fun clearDemonstrationInventoryData() = withContext(Dispatchers.IO) {
        database.withTransaction {
            voucherDao.clearAllVoucherItems()
            voucherDao.clearAllVouchers()
            adjustmentDao.clearAll()
            itemUnitSerialDao.clearAll()
            itemDao.clearOpeningStocks()
            auditLogDao.clearAll()
        }
    }

    suspend fun clearAllUserData(preserveAuditLogs: Boolean = false) = withContext(Dispatchers.IO) {
        database.withTransaction {
            itemUnitSerialDao.clearAll()
            personnelRecordDao.clearAll()
            personnelLookupOptionDao.clearAll()
            voucherDao.clearAllVoucherItems()
            voucherDao.clearAllVouchers()
            adjustmentDao.clearAll()
            warehouseItemAssociationDao.clearAll()
            beneficiaryDao.clearAll()
            supplierDao.clearAll()
            warehousePartyDao.clearAll()
            categoryDao.clearAll()
            unitDao.clearAll()
            smallerUnitDao.clearAll()
            itemStatusDao.clearAll()
            itemDao.clearAll()
            warehouseDao.clearAll()
            backupDao.clearAll()
            if (!preserveAuditLogs) auditLogDao.clearAll()
        }
        // Remove app-private files belonging to the previous linked user as well as DB rows.
        File(context.filesDir, "attachments").deleteRecursively()
        File(context.filesDir, "item_attachments").deleteRecursively()
        File(context.cacheDir, "backups").deleteRecursively()
        File(context.cacheDir, "reports").deleteRecursively()
    }

    suspend fun recordOperation(log: OperationAuditLog) = withContext(Dispatchers.IO) {
        auditLogDao.insert(log)
    }

    suspend fun getOperationLogsForDevice(deviceName: String): List<OperationAuditLog> = withContext(Dispatchers.IO) {
        auditLogDao.getAllList()
            .filter { it.deviceName.equals(deviceName, ignoreCase = true) }
            .sortedBy { it.timestamp }
    }

    /** Import the device history after a clean re-pair. IDs are regenerated locally to avoid collisions. */
    suspend fun importOperationLogsFromMain(logs: List<OperationAuditLog>) = withContext(Dispatchers.IO) {
        if (logs.isEmpty()) return@withContext
        database.withTransaction {
            logs.forEach { log -> auditLogDao.insert(log.copy(id = 0L)) }
        }
    }

    suspend fun deleteOperationLogs(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isNotEmpty()) auditLogDao.deleteByIds(ids)
    }

    suspend fun deleteOperationLogsByCloudReferences(
        operationIds: Set<String>,
        auditIds: Set<String>,
        fingerprints: List<OperationAuditLog>
    ) = withContext(Dispatchers.IO) {
        if (operationIds.isEmpty() && auditIds.isEmpty() && fingerprints.isEmpty()) return@withContext
        val operationMarkers = operationIds.map { "[cloud-operation:$it]" }
        val auditMarkers = auditIds.map { "[supabase-audit:$it]" }
        val trailingMarker = Regex("""\s*•?\s*\[(?:cloud-operation|supabase-audit):[0-9a-fA-F-]{36}\]\s*$""")
        val allLogs = auditLogDao.getAllList()
        val idsToDelete = allLogs.filter { local ->
            val byMarker = operationMarkers.any { it in local.details } ||
                auditMarkers.any { it in local.details }
            val cleanDetails = local.details.replace(trailingMarker, "").trim()
            val byFingerprint = fingerprints.any { fingerprint ->
                local.actorName == fingerprint.actorName &&
                    local.deviceName == fingerprint.deviceName &&
                    local.operationType == fingerprint.operationType &&
                    local.title == fingerprint.title &&
                    cleanDetails == fingerprint.details.trim() &&
                    kotlin.math.abs(local.timestamp - fingerprint.timestamp) <= 180_000L
            }
            byMarker || byFingerprint
        }.map { it.id }
        if (idsToDelete.isNotEmpty()) auditLogDao.deleteByIds(idsToDelete)
    }

    suspend fun clearOperationAuditLogs() = withContext(Dispatchers.IO) {
        auditLogDao.clearAll()
    }

    suspend fun clearAllSyncedData() = withContext(Dispatchers.IO) {
        database.withTransaction {
            itemUnitSerialDao.clearAll()
            personnelRecordDao.clearAll()
            personnelLookupOptionDao.clearAll()
            voucherDao.clearAllVoucherItems()
            voucherDao.clearAllVouchers()
            adjustmentDao.clearAll()
            warehouseItemAssociationDao.clearAll()
            beneficiaryDao.clearAll()
            supplierDao.clearAll()
            warehousePartyDao.clearAll()
            categoryDao.clearAll()
            unitDao.clearAll()
            smallerUnitDao.clearAll()
            itemStatusDao.clearAll()
            itemDao.clearAll()
            warehouseDao.clearAll()
        }
    }

    /**
     * Export only the stock/serial entities touched by an inventory edit. A serial edit
     * must not materialize every personnel row, voucher, and serial unit in every warehouse.
     */
    /**
     * Refresh only the serial rows referenced by queued serial-edit snapshots.
     * This keeps reconnect recovery proportional to the edited records, not the
     * total ammunition inventory across every warehouse.
     */
    suspend fun exportSerialRecordsForCloud(recordIds: Set<Long>): List<CloudEntityUpsert> =
        withContext(Dispatchers.IO) {
            if (recordIds.isEmpty()) return@withContext emptyList()
            recordIds.toList().chunked(500).flatMap { idBatch ->
                itemUnitSerialDao.getSerialsByIds(idBatch).map { serial ->
                    CloudEntityUpsert(
                        docId = "serial_${serial.id}",
                        entityType = "serial",
                        localId = serial.id,
                        payload = mapOf(
                            "id" to serial.id,
                            "warehouseId" to serial.warehouseId,
                            "itemId" to serial.itemId,
                            "unitIndex" to serial.unitIndex,
                            "quantity" to serial.quantity,
                            "serialNumber" to serial.serialNumber,
                            "subUnit" to serial.subUnit,
                            "status" to serial.status,
                            "statusDate" to serial.statusDate,
                            "fuelTypeOverride" to serial.fuelTypeOverride,
                            "fuelTankCapacityOverride" to serial.fuelTankCapacityOverride,
                            "notes" to serial.notes,
                            "receiverNameOverride" to serial.receiverNameOverride,
                            "inwardVoucherId" to serial.inwardVoucherId,
                            "disbursedVoucherId" to serial.disbursedVoucherId,
                            "updatedAt" to serial.updatedAt,
                            "isExcluded" to serial.isExcluded,
                            "exclusionDate" to serial.exclusionDate,
                            "exclusionReason" to serial.exclusionReason,
                            "exclusionAttachmentsJson" to serial.exclusionAttachmentsJson
                        )
                    )
                }
            }
        }

    suspend fun exportScopedWarehouseItemsForCloud(
        warehouseIds: Set<Long>,
        itemIds: Set<Long>,
        serialRecordsOverride: List<ItemUnitSerialRecord>? = null,
        targetAdjustmentIdsOverride: Set<Long>? = null,
        includeAdjustmentHistory: Boolean = true
    ): List<CloudEntityUpsert> = withContext(Dispatchers.IO) {
        if (warehouseIds.isEmpty() || itemIds.isEmpty()) return@withContext emptyList()
        val result = mutableListOf<CloudEntityUpsert>()

        warehouseItemAssociationDao.getAssociationsForWarehouseItems(
            warehouseIds = warehouseIds.toList(),
            itemIds = itemIds.toList()
        ).forEach { association ->
                result.add(
                    CloudEntityUpsert(
                        docId = "assoc_${association.warehouseId}_${association.itemId}",
                        entityType = "association",
                        localId = association.warehouseId,
                        payload = mapOf(
                            "warehouseId" to association.warehouseId,
                            "itemId" to association.itemId,
                            "customMinStock" to association.customMinStock,
                            "isRemoved" to association.isRemoved
                        )
                    )
                )
            }

        val adjustmentRows = targetAdjustmentIdsOverride?.let { ids ->
            if (ids.isEmpty()) emptyList() else adjustmentDao.getLogsByIds(ids.toList())
        } ?: if (!includeAdjustmentHistory) {
            emptyList()
        } else {
            warehouseIds.toList().chunked(400).flatMap { warehouseBatch ->
                itemIds.toList().chunked(400).flatMap { itemBatch ->
                    adjustmentDao.getLogsForWarehouseItems(warehouseBatch, itemBatch)
                }
            }
        }
        adjustmentRows.forEach { adjustment ->
                result.add(
                    CloudEntityUpsert(
                        docId = "adj_${adjustment.id}",
                        entityType = "adjustment",
                        localId = adjustment.id,
                        payload = mapOf(
                            "id" to adjustment.id,
                            "warehouseId" to adjustment.warehouseId,
                            "itemId" to adjustment.itemId,
                            "oldQuantity" to adjustment.oldQuantity,
                            "newQuantity" to adjustment.newQuantity,
                            "reasonNote" to adjustment.reasonNote,
                            "adjustedAt" to adjustment.adjustedAt
                        )
                    )
                )
            }

        val serialRows = if (serialRecordsOverride != null) {
            serialRecordsOverride
        } else {
            val rows = mutableListOf<ItemUnitSerialRecord>()
            for (warehouseId in warehouseIds) {
                for (itemId in itemIds) {
                    rows.addAll(itemUnitSerialDao.getAllSerialsForWarehouseItem(warehouseId, itemId))
                }
            }
            rows
        }
        serialRows.asSequence()
            .filter { it.warehouseId in warehouseIds && it.itemId in itemIds }
            .forEach { serial ->
                    result.add(
                        CloudEntityUpsert(
                            docId = "serial_${serial.id}",
                            entityType = "serial",
                            localId = serial.id,
                            payload = mapOf(
                                "id" to serial.id,
                                "warehouseId" to serial.warehouseId,
                                "itemId" to serial.itemId,
                                "unitIndex" to serial.unitIndex,
                                "quantity" to serial.quantity,
                                "serialNumber" to serial.serialNumber,
                                "subUnit" to serial.subUnit,
                                "status" to serial.status,
                                "statusDate" to serial.statusDate,
                                "fuelTypeOverride" to serial.fuelTypeOverride,
                                "fuelTankCapacityOverride" to serial.fuelTankCapacityOverride,
                                "notes" to serial.notes,
                                "receiverNameOverride" to serial.receiverNameOverride,
                                "inwardVoucherId" to serial.inwardVoucherId,
                                "disbursedVoucherId" to serial.disbursedVoucherId,
                                "updatedAt" to serial.updatedAt,
                                "isExcluded" to serial.isExcluded,
                                "exclusionDate" to serial.exclusionDate,
                                "exclusionReason" to serial.exclusionReason,
                                "exclusionAttachmentsJson" to serial.exclusionAttachmentsJson
                            )
                        )
                    )
                }
        result
    }

    suspend fun exportCatalogItemsForCloud(itemIds: Set<Long>): List<CloudEntityUpsert> =
        withContext(Dispatchers.IO) {
            if (itemIds.isEmpty()) return@withContext emptyList()
            val result = mutableListOf<CloudEntityUpsert>()
            itemIds.distinct().forEach { itemId ->
                val item = itemDao.getItemById(itemId) ?: return@forEach
                result += CloudEntityUpsert(
                    docId = "item_${item.id}",
                    entityType = "item",
                    localId = item.id,
                    payload = mapOf(
                        "id" to item.id,
                        "name" to item.name,
                        "barcode" to item.barcode,
                        "unit" to item.unit,
                        "packageUnit" to item.packageUnit,
                        "unitsPerPackage" to item.unitsPerPackage,
                        "hasMediumUnit" to item.hasMediumUnit,
                        "mediumUnit" to item.mediumUnit,
                        "mediumUnitsPerLarge" to item.mediumUnitsPerLarge,
                        "smallUnitsPerMedium" to item.smallUnitsPerMedium,
                        "openingStock" to item.openingStock,
                        "category" to item.category,
                        "minStockLevel" to item.minStockLevel,
                        "purchasePrice" to item.purchasePrice,
                        "salePrice" to item.salePrice,
                        "notes" to item.notes,
                        "attachmentType" to item.attachmentType,
                        "createdAt" to item.createdAt,
                        "smallerUnitCapacity" to item.smallerUnitCapacity,
                        "hasSerialNumbers" to item.hasSerialNumbers,
                        "fuelType" to item.fuelType,
                        "fuelTankCapacity" to item.fuelTankCapacity
                    )
                )
            }
            result
        }

    suspend fun exportScopedWarehousesForCloud(warehouseIds: Set<Long>): List<CloudEntityUpsert> =
        withContext(Dispatchers.IO) {
            if (warehouseIds.isEmpty()) return@withContext emptyList()
            warehouseDao.getAllWarehousesList()
                .asSequence()
                .filter { it.id in warehouseIds }
                .map { warehouse ->
                    CloudEntityUpsert(
                        docId = "warehouse_${warehouse.id}",
                        entityType = "warehouse",
                        localId = warehouse.id,
                        payload = mapOf(
                            "id" to warehouse.id,
                            "name" to warehouse.name,
                            "location" to warehouse.location,
                            "managerName" to warehouse.managerName,
                            "phone" to warehouse.phone,
                            "notes" to warehouse.notes,
                            "createdAt" to warehouse.createdAt
                        )
                    )
                }
                .toList()
        }

    suspend fun exportAllEntitiesForCloud(): List<CloudEntityUpsert> = withContext(Dispatchers.IO) {
        val result = mutableListOf<CloudEntityUpsert>()

        warehouseDao.getAllWarehousesList().forEach { w ->
            result.add(
                CloudEntityUpsert(
                    docId = "warehouse_${w.id}",
                    entityType = "warehouse",
                    localId = w.id,
                    payload = mapOf(
                        "id" to w.id,
                        "name" to w.name,
                        "location" to w.location,
                        "managerName" to w.managerName,
                        "phone" to w.phone,
                        "notes" to w.notes,
                        "createdAt" to w.createdAt
                    )
                )
            )
        }

        itemDao.getAllItemsList().forEach { i ->
            result.add(
                CloudEntityUpsert(
                    docId = "item_${i.id}",
                    entityType = "item",
                    localId = i.id,
                    payload = mapOf(
                        "id" to i.id,
                        "name" to i.name,
                        "barcode" to i.barcode,
                        "unit" to i.unit,
                        "packageUnit" to i.packageUnit,
                        "unitsPerPackage" to i.unitsPerPackage,
                        "hasMediumUnit" to i.hasMediumUnit,
                        "mediumUnit" to i.mediumUnit,
                        "mediumUnitsPerLarge" to i.mediumUnitsPerLarge,
                        "smallUnitsPerMedium" to i.smallUnitsPerMedium,
                        "openingStock" to i.openingStock,
                        "category" to i.category,
                        "minStockLevel" to i.minStockLevel,
                        "purchasePrice" to i.purchasePrice,
                        "salePrice" to i.salePrice,
                        "notes" to i.notes,
                        "attachmentType" to i.attachmentType,
                        "createdAt" to i.createdAt,
                        "smallerUnitCapacity" to i.smallerUnitCapacity,
                        "hasSerialNumbers" to i.hasSerialNumbers,
                        "fuelType" to i.fuelType,
                        "fuelTankCapacity" to i.fuelTankCapacity
                    )
                )
            )
        }

        beneficiaryDao.getAllBeneficiariesList().forEach { b ->
            result.add(
                CloudEntityUpsert(
                    docId = "beneficiary_${b.id}",
                    entityType = "beneficiary",
                    localId = b.id,
                    payload = mapOf(
                        "id" to b.id,
                        "name" to b.name,
                        "phone" to b.phone,
                        "department" to b.department,
                        "notes" to b.notes,
                        "createdAt" to b.createdAt
                    )
                )
            )
        }

        supplierDao.getAllSuppliersList().forEach { s ->
            result.add(
                CloudEntityUpsert(
                    docId = "supplier_${s.id}",
                    entityType = "supplier",
                    localId = s.id,
                    payload = mapOf(
                        "id" to s.id,
                        "name" to s.name,
                        "phone" to s.phone,
                        "address" to s.address,
                        "notes" to s.notes,
                        "createdAt" to s.createdAt
                    )
                )
            )
        }

        warehousePartyDao.getAllPartiesList().forEach { p ->
            result.add(
                CloudEntityUpsert(
                    docId = "party_${p.id}",
                    entityType = "party",
                    localId = p.id,
                    payload = mapOf(
                        "id" to p.id,
                        "name" to p.name,
                        "role" to p.role,
                        "phone" to p.phone,
                        "notes" to p.notes,
                        "createdAt" to p.createdAt
                    )
                )
            )
        }

        categoryDao.getAllCategoriesList().forEach { c ->
            result.add(
                CloudEntityUpsert(
                    docId = "category_${c.id}",
                    entityType = "category",
                    localId = c.id,
                    payload = mapOf(
                        "id" to c.id,
                        "name" to c.name,
                        "notes" to c.notes
                    )
                )
            )
        }

        unitDao.getAllUnitsList().forEach { u ->
            result.add(
                CloudEntityUpsert(
                    docId = "unit_${u.id}",
                    entityType = "unit",
                    localId = u.id,
                    payload = mapOf(
                        "id" to u.id,
                        "name" to u.name,
                        "smallerUnit" to u.smallerUnit,
                        "smallerUnitsCount" to u.smallerUnitsCount,
                        "smallerUnitCapacity" to u.smallerUnitCapacity,
                        "hasMediumUnit" to u.hasMediumUnit,
                        "mediumUnit" to u.mediumUnit,
                        "mediumUnitsCount" to u.mediumUnitsCount,
                        "smallUnitsPerMedium" to u.smallUnitsPerMedium
                    )
                )
            )
        }

        smallerUnitDao.getAllSmallerUnitsList().forEach { su ->
            result.add(
                CloudEntityUpsert(
                    docId = "smaller_unit_${su.id}",
                    entityType = "smaller_unit",
                    localId = su.id,
                    payload = mapOf(
                        "id" to su.id,
                        "name" to su.name,
                        "capacity" to su.capacity,
                        "parentUnitId" to su.parentUnitId,
                        "parentUnitName" to su.parentUnitName,
                        "unitLevel" to su.unitLevel,
                        "countInParent" to su.countInParent,
                        "mediumUnitName" to su.mediumUnitName
                    )
                )
            )
        }

        itemStatusDao.getAllStatusesList().forEach { st ->
            result.add(
                CloudEntityUpsert(
                    docId = "item_status_${st.id}",
                    entityType = "item_status",
                    localId = st.id,
                    payload = mapOf(
                        "id" to st.id,
                        "name" to st.name
                    )
                )
            )
        }

        warehouseItemAssociationDao.getAllAssociationsList().forEach { a ->
            result.add(
                CloudEntityUpsert(
                    docId = "assoc_${a.warehouseId}_${a.itemId}",
                    entityType = "association",
                    localId = a.warehouseId,
                    payload = mapOf(
                        "warehouseId" to a.warehouseId,
                        "itemId" to a.itemId,
                        "customMinStock" to a.customMinStock,
                        "isRemoved" to a.isRemoved
                    )
                )
            )
        }

        adjustmentDao.getAllLogs().forEach { adj ->
            result.add(
                CloudEntityUpsert(
                    docId = "adj_${adj.id}",
                    entityType = "adjustment",
                    localId = adj.id,
                    payload = mapOf(
                        "id" to adj.id,
                        "warehouseId" to adj.warehouseId,
                        "itemId" to adj.itemId,
                        "oldQuantity" to adj.oldQuantity,
                        "newQuantity" to adj.newQuantity,
                        "reasonNote" to adj.reasonNote,
                        "adjustedAt" to adj.adjustedAt
                    )
                )
            )
        }

        voucherDao.getAllVouchers().forEach { v ->
            result.add(
                CloudEntityUpsert(
                    docId = "voucher_${v.id}",
                    entityType = "voucher",
                    localId = v.id,
                    payload = mapOf(
                        "id" to v.id,
                        "voucherNumber" to v.voucherNumber,
                        "voucherType" to v.voucherType.name,
                        "date" to v.date,
                        "sourceWarehouseId" to v.sourceWarehouseId,
                        "destinationWarehouseId" to v.destinationWarehouseId,
                        "supplierName" to v.supplierName,
                        "receiverName" to v.receiverName,
                        "beneficiaryId" to v.beneficiaryId,
                        "beneficiaryName" to v.beneficiaryName,
                        "disburserName" to v.disburserName,
                        "notes" to v.notes,
                        "attachmentType" to v.attachmentType,
                        "createdAt" to v.createdAt,
                        "createdBy" to v.createdBy,
                        "deviceName" to v.deviceName,
                        "numberingWarehouseId" to v.numberingWarehouseId
                    )
                )
            )
        }

        val voucherTypeById = voucherDao.getAllVouchers().associateBy({ it.id }, { it.voucherType.name })
        voucherDao.getAllVoucherItems().forEach { vi ->
            result.add(
                CloudEntityUpsert(
                    docId = "vitem_${vi.id}",
                    entityType = "voucher_item",
                    localId = vi.id,
                    payload = mapOf(
                        "id" to vi.id,
                        "voucherId" to vi.voucherId,
                        "voucherType" to (voucherTypeById[vi.voucherId] ?: VoucherType.INWARD.name),
                        "itemId" to vi.itemId,
                        "itemName" to vi.itemName,
                        "itemUnit" to vi.itemUnit,
                        "packageUnit" to vi.packageUnit,
                        "packageQuantity" to vi.packageQuantity,
                        "mediumUnit" to vi.mediumUnit,
                        "mediumQuantity" to vi.mediumQuantity,
                        "singleQuantity" to vi.singleQuantity,
                        "unitsPerPackage" to vi.unitsPerPackage,
                        "mediumUnitsPerLarge" to vi.mediumUnitsPerLarge,
                        "smallUnitsPerMedium" to vi.smallUnitsPerMedium,
                        "quantity" to vi.quantity,
                        "unitPrice" to vi.unitPrice,
                        "notes" to vi.notes,
                        "serialNumber" to vi.serialNumber,
                        "itemStatus" to vi.itemStatus,
                        "itemReceiverName" to vi.itemReceiverName,
                        "attachmentType" to vi.attachmentType,
                        "sourceSerialRecordId" to vi.sourceSerialRecordId,
                        "sourceUnitIndex" to vi.sourceUnitIndex
                    )
                )
            )
        }

        itemUnitSerialDao.getAllSerialsList().forEach { ser ->
            result.add(
                CloudEntityUpsert(
                    docId = "serial_${ser.id}",
                    entityType = "serial",
                    localId = ser.id,
                    payload = mapOf(
                        "id" to ser.id,
                        "warehouseId" to ser.warehouseId,
                        "itemId" to ser.itemId,
                        "unitIndex" to ser.unitIndex,
                        "quantity" to ser.quantity,
                        "serialNumber" to ser.serialNumber,
                        "subUnit" to ser.subUnit,
                        "status" to ser.status,
                        "statusDate" to ser.statusDate,
                        "fuelTypeOverride" to ser.fuelTypeOverride,
                        "fuelTankCapacityOverride" to ser.fuelTankCapacityOverride,
                        "notes" to ser.notes,
                        "receiverNameOverride" to ser.receiverNameOverride,
                        "inwardVoucherId" to ser.inwardVoucherId,
                        "disbursedVoucherId" to ser.disbursedVoucherId,
                        "updatedAt" to ser.updatedAt,
                        "isExcluded" to ser.isExcluded,
                        "exclusionDate" to ser.exclusionDate,
                        "exclusionReason" to ser.exclusionReason,
                        "exclusionAttachmentsJson" to ser.exclusionAttachmentsJson
                    )
                )
            )
        }

        serialSubUnitDao.getAllList().forEach { unit ->
            result.add(
                CloudEntityUpsert(
                    docId = "serial_sub_unit_${unit.id}",
                    entityType = "serial_sub_unit",
                    localId = unit.id,
                    payload = mapOf("id" to unit.id, "name" to unit.name)
                )
            )
        }

        personnelRecordDao.getAllList().forEach { person ->
            result.add(
                CloudEntityUpsert(
                    docId = "personnel_${person.id}",
                    entityType = "personnel",
                    localId = person.id,
                    payload = mapOf(
                        "id" to person.id,
                        "warehouseId" to person.warehouseId,
                        "personNumber" to person.personNumber,
                        "personName" to person.personName,
                        "rank" to person.rank,
                        "armedStatus" to person.armedStatus,
                        "weaponNumber" to person.weaponNumber,
                        "weaponNote" to person.weaponNote,
                        "mainUnit" to person.mainUnit,
                        "subUnit" to person.subUnit,
                        "personStatus" to person.personStatus,
                        "statusDate" to person.statusDate,
                        "notes" to person.notes,
                        "createdAt" to person.createdAt,
                        "updatedAt" to person.updatedAt
                    )
                )
            )
        }
        personnelLookupOptionDao.getAllList().forEach { option ->
            result.add(
                CloudEntityUpsert(
                    docId = "personnel_option_${option.id}",
                    entityType = "personnel_option",
                    localId = option.id,
                    payload = mapOf(
                        "id" to option.id,
                        "warehouseId" to option.warehouseId,
                        "optionType" to option.optionType,
                        "name" to option.name,
                        "createdAt" to option.createdAt
                    )
                )
            )
        }

        return@withContext result
    }

    suspend fun replaceDatabaseFromCloudEntitiesSafely(
        records: List<CloudEntityRecord>
    ): Result<CloudRecoverySummary> = runCatching {
        replaceDatabaseFromCloudEntitiesInternal(records, replaceAll = true)
    }

    suspend fun replaceDatabaseFromCloudEntities(records: List<CloudEntityRecord>) {
        replaceDatabaseFromCloudEntitiesInternal(records, replaceAll = true)
    }

    /**
     * Apply only cloud rows visible to this device. Unlike the initial restore, this
     * path never clears local tables, so a restricted sub-device keeps unrelated
     * warehouse data and local work while receiving new shared records.
     */
    suspend fun mergeDatabaseFromCloudEntities(records: List<CloudEntityRecord>): CloudRecoverySummary {
        return replaceDatabaseFromCloudEntitiesInternal(records, replaceAll = false)
    }

    private suspend fun replaceDatabaseFromCloudEntitiesInternal(
        records: List<CloudEntityRecord>,
        replaceAll: Boolean
    ): CloudRecoverySummary = withContext(Dispatchers.IO) {
        // A shared entity can exist in more than one warehouse scope in older cloud
        // snapshots. If any copy carries a deletion tombstone, that tombstone must win
        // over every stale live copy of the same entity ID, otherwise it is reinserted
        // immediately after the delete loop below.
        val tombstonedEntityKeys = records.asSequence()
            .filter { it.isDeleted }
            .map { it.entityType to it.localId }
            .toSet()
        val active = records.filter { record ->
            !record.isDeleted && (record.entityType to record.localId) !in tombstonedEntityKeys
        }

        fun asLong(m: Map<String, Any?>, key: String, fallback: Long = 0L): Long =
            when (val v = m[key]) {
                is Number -> v.toLong()
                is String -> v.toLongOrNull() ?: v.toDoubleOrNull()?.toLong() ?: fallback
                else -> fallback
            }

        fun asNullableLong(m: Map<String, Any?>, key: String): Long? =
            when (val v = m[key]) {
                is Number -> v.toLong()
                is String -> v.toLongOrNull() ?: v.toDoubleOrNull()?.toLong()
                else -> null
            }

        fun asDouble(m: Map<String, Any?>, key: String, fallback: Double = 0.0): Double =
            when (val v = m[key]) {
                is Number -> v.toDouble()
                is String -> v.toDoubleOrNull() ?: fallback
                else -> fallback
            }

        fun asNullableDouble(m: Map<String, Any?>, key: String): Double? =
            when (val v = m[key]) {
                is Number -> v.toDouble()
                is String -> v.toDoubleOrNull()
                else -> null
            }

        fun asInt(m: Map<String, Any?>, key: String, fallback: Int = 0): Int =
            when (val v = m[key]) {
                is Number -> v.toInt()
                is String -> v.toIntOrNull() ?: v.toDoubleOrNull()?.toInt() ?: fallback
                else -> fallback
            }

        fun asStr(m: Map<String, Any?>, key: String, fallback: String = ""): String =
            when (val v = m[key]) {
                is String -> v
                is Number, is Boolean -> v.toString()
                else -> fallback
            }

        fun asNullableStr(m: Map<String, Any?>, key: String): String? =
            when (val v = m[key]) {
                is String -> v
                else -> null
            }

        fun asBool(m: Map<String, Any?>, key: String, fallback: Boolean = false): Boolean =
            when (val v = m[key]) {
                is Boolean -> v
                is String -> v.equals("true", ignoreCase = true)
                is Number -> v.toInt() != 0
                else -> fallback
            }

        val existingAttachmentUris = itemDao.getAllItemsList().associate { it.id to it.attachmentUri }
        val existingVoucherAttachmentUris = voucherDao.getAllVouchers().associate { it.id to it.attachmentUri }
        val existingVoucherItemAttachmentUris = voucherDao.getAllVoucherItems().associate { it.id to it.attachmentUri }

        val warehouses = mutableListOf<Warehouse>()
        val items = mutableListOf<Item>()
        val beneficiaries = mutableListOf<Beneficiary>()
        val suppliers = mutableListOf<Supplier>()
        val parties = mutableListOf<WarehouseParty>()
        val categories = mutableListOf<ItemCategory>()
        val units = mutableListOf<ItemUnit>()
        val smallerUnits = mutableListOf<SmallerUnit>()
        val itemStatuses = mutableListOf<ItemStatus>()
        val associations = mutableListOf<WarehouseItemAssociation>()
        val adjustments = mutableListOf<StockAdjustmentLog>()
        val vouchers = mutableListOf<Voucher>()
        val voucherItems = mutableListOf<VoucherItem>()
        val serials = mutableListOf<ItemUnitSerialRecord>()
        val serialSubUnits = mutableListOf<SerialSubUnit>()
        val personnelRecords = mutableListOf<PersonnelRecord>()
        val personnelOptions = mutableListOf<PersonnelLookupOption>()

        active.forEach { rec ->
            val p = rec.payload
            when (rec.entityType) {
                "warehouse" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        warehouses.add(
                            Warehouse(
                                id = id,
                                name = asStr(p, "name").ifBlank { "مخزن #$id" },
                                location = asStr(p, "location"),
                                managerName = asStr(p, "managerName"),
                                phone = asStr(p, "phone"),
                                notes = asStr(p, "notes"),
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                "item" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        items.add(
                            Item(
                                id = id,
                                name = asStr(p, "name").ifBlank { "صنف #$id" },
                                barcode = asStr(p, "barcode"),
                                unit = asStr(p, "unit", "حبة"),
                                packageUnit = asStr(p, "packageUnit", "صندوق"),
                                unitsPerPackage = asDouble(p, "unitsPerPackage", 1.0).coerceAtLeast(1.0),
                                hasMediumUnit = asBool(p, "hasMediumUnit", false),
                                mediumUnit = asStr(p, "mediumUnit"),
                                mediumUnitsPerLarge = asDouble(p, "mediumUnitsPerLarge", 0.0),
                                smallUnitsPerMedium = asDouble(p, "smallUnitsPerMedium", 1.0),
                                openingStock = asDouble(p, "openingStock", 0.0),
                                category = asStr(p, "category", "عام"),
                                minStockLevel = asDouble(p, "minStockLevel", 5.0),
                                purchasePrice = asDouble(p, "purchasePrice", 0.0),
                                salePrice = asDouble(p, "salePrice", 0.0),
                                notes = asStr(p, "notes"),
                                attachmentUri = existingAttachmentUris[id] ?: asNullableStr(p, "attachmentUri"),
                                attachmentType = asNullableStr(p, "attachmentType"),
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis()),
                                smallerUnitCapacity = asDouble(p, "smallerUnitCapacity", 1.0),
                                hasSerialNumbers = asBool(p, "hasSerialNumbers", false),
                                fuelType = asStr(p, "fuelType"),
                                fuelTankCapacity = asDouble(p, "fuelTankCapacity", 0.0)
                            )
                        )
                    }
                }
                "beneficiary" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        beneficiaries.add(
                            Beneficiary(
                                id = id,
                                name = asStr(p, "name").ifBlank { "جهة مستفيدة #$id" },
                                phone = asStr(p, "phone"),
                                department = asStr(p, "department"),
                                notes = asStr(p, "notes"),
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                "supplier" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        suppliers.add(
                            Supplier(
                                id = id,
                                name = asStr(p, "name").ifBlank { "مورد #$id" },
                                phone = asStr(p, "phone"),
                                address = asStr(p, "address"),
                                notes = asStr(p, "notes"),
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                "party" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        parties.add(
                            WarehouseParty(
                                id = id,
                                name = asStr(p, "name").ifBlank { "مسؤول #$id" },
                                role = asStr(p, "role", "RECEIVER"),
                                phone = asStr(p, "phone"),
                                notes = asStr(p, "notes"),
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                "category" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        categories.add(
                            ItemCategory(
                                id = id,
                                name = asStr(p, "name", "عام"),
                                notes = asStr(p, "notes")
                            )
                        )
                    }
                }
                "unit" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        units.add(
                            ItemUnit(
                                id = id,
                                name = asStr(p, "name", "حبة"),
                                smallerUnit = asStr(p, "smallerUnit", "حبة"),
                                smallerUnitsCount = asDouble(p, "smallerUnitsCount", 1.0),
                                smallerUnitCapacity = asDouble(p, "smallerUnitCapacity", 1.0),
                                hasMediumUnit = asBool(p, "hasMediumUnit", false),
                                mediumUnit = asStr(p, "mediumUnit"),
                                mediumUnitsCount = asDouble(p, "mediumUnitsCount", 0.0),
                                smallUnitsPerMedium = asDouble(p, "smallUnitsPerMedium", 1.0)
                            )
                        )
                    }
                }
                "smaller_unit" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        smallerUnits.add(
                            SmallerUnit(
                                id = id,
                                name = asStr(p, "name", "حبة"),
                                capacity = asDouble(p, "capacity", 1.0),
                                parentUnitId = asLong(p, "parentUnitId", 0L),
                                parentUnitName = asStr(p, "parentUnitName"),
                                unitLevel = asStr(p, "unitLevel", "SMALL"),
                                countInParent = asDouble(p, "countInParent", 1.0),
                                mediumUnitName = asStr(p, "mediumUnitName")
                            )
                        )
                    }
                }
                "item_status" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        itemStatuses.add(
                            ItemStatus(
                                id = id,
                                name = asStr(p, "name", "موجود")
                            )
                        )
                    }
                }
                "association" -> {
                    val wId = asLong(p, "warehouseId")
                    val iId = asLong(p, "itemId")
                    if (wId > 0L && iId > 0L) {
                        associations.add(
                            WarehouseItemAssociation(
                                warehouseId = wId,
                                itemId = iId,
                                customMinStock = asNullableDouble(p, "customMinStock"),
                                isRemoved = asBool(p, "isRemoved", false)
                            )
                        )
                    }
                }
                "adjustment" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        adjustments.add(
                            StockAdjustmentLog(
                                id = id,
                                warehouseId = asLong(p, "warehouseId"),
                                itemId = asLong(p, "itemId"),
                                oldQuantity = asDouble(p, "oldQuantity"),
                                newQuantity = asDouble(p, "newQuantity"),
                                reasonNote = asStr(p, "reasonNote"),
                                adjustedAt = asLong(p, "adjustedAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                "voucher" -> {
                    val id = asLong(p, "id", rec.localId)
                    if (id > 0L) {
                        val vType = try {
                            VoucherType.valueOf(asStr(p, "voucherType", VoucherType.INWARD.name))
                        } catch (_: Exception) {
                            VoucherType.INWARD
                        }
                        vouchers.add(
                            Voucher(
                                id = id,
                                voucherNumber = asStr(p, "voucherNumber"),
                                voucherType = vType,
                                date = asLong(p, "date", System.currentTimeMillis()),
                                sourceWarehouseId = asNullableLong(p, "sourceWarehouseId"),
                                destinationWarehouseId = asNullableLong(p, "destinationWarehouseId"),
                                supplierName = asStr(p, "supplierName"),
                                receiverName = asStr(p, "receiverName"),
                                beneficiaryId = asNullableLong(p, "beneficiaryId"),
                                beneficiaryName = asStr(p, "beneficiaryName"),
                                disburserName = asStr(p, "disburserName"),
                                notes = asStr(p, "notes"),
                                attachmentUri = existingVoucherAttachmentUris[id] ?: asNullableStr(p, "attachmentUri"),
                                attachmentType = asNullableStr(p, "attachmentType"),
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis()),
                                createdBy = asStr(p, "createdBy"),
                                deviceName = asStr(p, "deviceName", "الجهاز الرئيسي"),
                                numberingWarehouseId = asNullableLong(p, "numberingWarehouseId")
                            )
                        )
                    }
                }
                "voucher_item" -> {
                    val id = asLong(p, "id", rec.localId)
                    val vId = asLong(p, "voucherId")
                    if (id > 0L && vId > 0L) {
                        voucherItems.add(
                            VoucherItem(
                                id = id,
                                voucherId = vId,
                                itemId = asLong(p, "itemId"),
                                itemName = asStr(p, "itemName"),
                                itemUnit = asStr(p, "itemUnit", "حبة"),
                                packageUnit = asStr(p, "packageUnit", "صندوق"),
                                packageQuantity = asDouble(p, "packageQuantity", 0.0),
                                mediumUnit = asStr(p, "mediumUnit"),
                                mediumQuantity = asDouble(p, "mediumQuantity", 0.0),
                                singleQuantity = asDouble(p, "singleQuantity", 0.0),
                                unitsPerPackage = asDouble(p, "unitsPerPackage", 1.0),
                                mediumUnitsPerLarge = asDouble(p, "mediumUnitsPerLarge", 0.0),
                                smallUnitsPerMedium = asDouble(p, "smallUnitsPerMedium", 1.0),
                                quantity = asDouble(p, "quantity", 0.0),
                                unitPrice = asDouble(p, "unitPrice", 0.0),
                                notes = asStr(p, "notes"),
                                serialNumber = asStr(p, "serialNumber"),
                                itemStatus = asStr(p, "itemStatus"),
                                itemReceiverName = asStr(p, "itemReceiverName"),
                                attachmentUri = existingVoucherItemAttachmentUris[id] ?: asNullableStr(p, "attachmentUri"),
                                attachmentType = asNullableStr(p, "attachmentType"),
                                sourceSerialRecordId = asNullableLong(p, "sourceSerialRecordId"),
                                sourceUnitIndex = asNullableLong(p, "sourceUnitIndex")?.toInt()
                            )
                        )
                    }
                }
                "serial" -> {
                    val id = asLong(p, "id", rec.localId)
                    val wId = asLong(p, "warehouseId")
                    val iId = asLong(p, "itemId")
                    if (id > 0L && wId > 0L && iId > 0L) {
                        serials.add(
                            ItemUnitSerialRecord(
                                id = id,
                                warehouseId = wId,
                                itemId = iId,
                                unitIndex = asInt(p, "unitIndex", 1),
                                quantity = asInt(p, "quantity", 1).coerceAtLeast(1),
                                serialNumber = asStr(p, "serialNumber"),
                                subUnit = asStr(p, "subUnit"),
                                status = asStr(p, "status", "موجود"),
                                statusDate = asStr(p, "statusDate"),
                                fuelTypeOverride = asStr(p, "fuelTypeOverride"),
                                fuelTankCapacityOverride = asNullableDouble(p, "fuelTankCapacityOverride"),
                                notes = asStr(p, "notes"),
                                receiverNameOverride = asNullableStr(p, "receiverNameOverride"),
                                inwardVoucherId = asNullableLong(p, "inwardVoucherId"),
                                disbursedVoucherId = asNullableLong(p, "disbursedVoucherId"),
                                updatedAt = asLong(p, "updatedAt", System.currentTimeMillis()),
                                isExcluded = p["isExcluded"]?.toString()?.toBoolean() ?: false,
                                exclusionDate = asStr(p, "exclusionDate"),
                                exclusionReason = asStr(p, "exclusionReason"),
                                exclusionAttachmentsJson = asStr(p, "exclusionAttachmentsJson", "[]")
                            )
                        )
                    }
                }
                "serial_sub_unit" -> {
                    val id = asLong(p, "id", rec.localId)
                    val name = asStr(p, "name").trim()
                    if (id > 0L && name.isNotBlank()) {
                        serialSubUnits.add(SerialSubUnit(id = id, name = name))
                    }
                }
                "personnel" -> {
                    val id = asLong(p, "id", rec.localId)
                    val warehouseId = asLong(p, "warehouseId")
                    val personNumber = asStr(p, "personNumber").trim()
                    if (id > 0L && warehouseId > 0L && personNumber.isNotBlank()) {
                        personnelRecords.add(
                            PersonnelRecord(
                                id = id,
                                warehouseId = warehouseId,
                                personNumber = personNumber,
                                personName = asStr(p, "personName"),
                                rank = asStr(p, "rank"),
                                armedStatus = asStr(p, "armedStatus", "غير مسلح"),
                                weaponNumber = asStr(p, "weaponNumber"),
                                weaponNote = asStr(p, "weaponNote"),
                                mainUnit = asStr(p, "mainUnit"),
                                subUnit = asStr(p, "subUnit"),
                                personStatus = asStr(p, "personStatus", "موجود"),
                                statusDate = asStr(p, "statusDate"),
                                notes = asStr(p, "notes"),
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis()),
                                updatedAt = asLong(p, "updatedAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
                "personnel_option" -> {
                    val id = asLong(p, "id", rec.localId)
                    val warehouseId = asLong(p, "warehouseId")
                    val optionType = asStr(p, "optionType")
                    val name = asStr(p, "name").trim()
                    if (id > 0L && warehouseId > 0L &&
                        optionType in setOf("MAIN_UNIT", "SUB_UNIT", "PERSON_STATUS", "RANK", "CLASSIFICATION") && name.isNotBlank()
                    ) {
                        personnelOptions.add(
                            PersonnelLookupOption(
                                id = id,
                                warehouseId = warehouseId,
                                optionType = optionType,
                                name = name,
                                createdAt = asLong(p, "createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        }

        database.withTransaction {
            if (replaceAll) {
                itemUnitSerialDao.clearAll()
                serialSubUnitDao.clearAll()
                personnelRecordDao.clearAll()
                personnelLookupOptionDao.clearAll()
                voucherDao.clearAllVoucherItems()
                voucherDao.clearAllVouchers()
                adjustmentDao.clearAll()
                warehouseItemAssociationDao.clearAll()
                beneficiaryDao.clearAll()
                supplierDao.clearAll()
                warehousePartyDao.clearAll()
                categoryDao.clearAll()
                unitDao.clearAll()
                smallerUnitDao.clearAll()
                itemStatusDao.clearAll()
                itemDao.clearAll()
                warehouseDao.clearAll()
            } else {
                // Apply explicit cloud tombstones without clearing unrelated local rows.
                records.filter { it.isDeleted }.forEach { deleted ->
                    when (deleted.entityType) {
                        "warehouse" -> hardDeleteWarehouseScopedData(deleted.localId)
                        "item" -> {
                            itemDao.deleteItemById(deleted.localId)
                            warehouseItemAssociationDao.markItemRemovedFromAllWarehouses(deleted.localId)
                        }
                        "category" -> categoryDao.deleteCategory(
                            ItemCategory(id = deleted.localId, name = "")
                        )
                        "unit" -> {
                            smallerUnitDao.deleteChildrenForParent(deleted.localId)
                            unitDao.deleteUnit(ItemUnit(id = deleted.localId, name = ""))
                        }
                        "smaller_unit" -> smallerUnitDao.deleteSmallerUnit(
                            SmallerUnit(id = deleted.localId, name = "")
                        )
                        "serial" -> itemUnitSerialDao.deleteSerialById(deleted.localId)
                        "serial_sub_unit" -> serialSubUnitDao.deleteById(deleted.localId)
                        "personnel" -> personnelRecordDao.deleteById(deleted.localId)
                        "personnel_option" -> personnelLookupOptionDao.deleteById(deleted.localId)
                        "item_status" -> itemStatusDao.deleteStatus(ItemStatus(id = deleted.localId, name = ""))
                        "adjustment" -> adjustmentDao.deleteLogById(deleted.localId)
                        "voucher" -> voucherDao.deleteVoucherById(deleted.localId)
                    }
                }
            }

            warehouses.forEach { warehouseDao.insertWarehouse(it) }
            items.forEach { itemDao.insertItem(it) }
            beneficiaries.forEach { beneficiaryDao.insertBeneficiary(it) }
            suppliers.forEach { supplierDao.insertSupplier(it) }
            parties.forEach { warehousePartyDao.insertParty(it) }
            categories.forEach { categoryDao.insertCategory(it) }
            units.forEach { unitDao.insertUnit(it) }
            smallerUnits.forEach { smallerUnitDao.insertSmallerUnit(it) }
            itemStatuses.forEach { itemStatusDao.insertStatus(it) }
            associations.forEach { warehouseItemAssociationDao.insertAssociation(it) }
            adjustments.forEach { adjustmentDao.insertLog(it) }
            vouchers.forEach { voucherDao.insertVoucher(it) }
            if (voucherItems.isNotEmpty()) {
                voucherDao.insertVoucherItems(voucherItems)
            }
            if (serials.isNotEmpty()) {
                itemUnitSerialDao.insertOrUpdateSerials(serials)
            }
            serialSubUnits.forEach { serialSubUnitDao.insert(it) }
            if (personnelRecords.isNotEmpty()) personnelRecordDao.insertAll(personnelRecords)
            if (personnelOptions.isNotEmpty()) personnelOptions.forEach { personnelLookupOptionDao.insert(it) }
        }

        return@withContext CloudRecoverySummary(
            warehouses = warehouses.size,
            items = items.size,
            vouchers = vouchers.size,
            serials = serials.size,
            totalRecords = warehouses.size + items.size + beneficiaries.size + suppliers.size +
                parties.size + categories.size + units.size + associations.size +
                adjustments.size + vouchers.size + voucherItems.size + serials.size
        )
    }

    suspend fun ensureDefaultLookupRecords() = withContext(Dispatchers.IO) {
        // Do not seed any default measurement units. The main user creates their own list.
        // Preserve child-unit links for units that the user has already created.
        run {
            val allUnits = unitDao.getAllUnitsList()
            val allChildren = smallerUnitDao.getAllSmallerUnitsList()
            allUnits.forEach { u ->
                val hasScoped = allChildren.any { it.parentUnitId == u.id || it.parentUnitName == u.name }
                if (!hasScoped) {
                    if (u.hasMediumUnit && u.mediumUnit.isNotBlank()) {
                        smallerUnitDao.insertSmallerUnit(
                            SmallerUnit(
                                name = u.mediumUnit,
                                capacity = 1.0,
                                parentUnitId = u.id,
                                parentUnitName = u.name,
                                unitLevel = "MEDIUM",
                                countInParent = u.mediumUnitsCount.coerceAtLeast(1.0)
                            )
                        )
                    }
                    smallerUnitDao.insertSmallerUnit(
                        SmallerUnit(
                            name = u.smallerUnit,
                            capacity = u.smallerUnitCapacity,
                            parentUnitId = u.id,
                            parentUnitName = u.name,
                            unitLevel = "SMALL",
                            countInParent = if (u.hasMediumUnit) u.smallUnitsPerMedium else u.smallerUnitsCount,
                            mediumUnitName = u.mediumUnit
                        )
                    )
                }
            }
        }
        // Remove the obsolete "موجود" lookup option from upgraded installations.
        // Serial records keep their historical status string; only the selectable lookup row
        // is removed. A durable tombstone prevents older cloud snapshots from restoring it.
        val obsoleteExistingOptions = itemStatusDao.getAllStatusesList()
            .filter { it.name.trim() == "موجود" }
        if (obsoleteExistingOptions.isNotEmpty()) {
            val db = database.openHelper.writableDatabase
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pending_lookup_deletions` " +
                    "(`entityType` TEXT NOT NULL, `localId` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`entityType`, `localId`))"
            )
            database.withTransaction {
                obsoleteExistingOptions.forEach { status ->
                    itemStatusDao.deleteStatus(status)
                    db.execSQL(
                        "INSERT OR REPLACE INTO pending_lookup_deletions (entityType, localId) VALUES (?, ?)",
                        arrayOf<Any?>("item_status", status.id)
                    )
                }
            }
        }
        if (itemStatusDao.getAllStatusesList().isEmpty()) {
            val defaultStatuses = listOf("مفقود", "مدمر", "عاطل")
            defaultStatuses.forEach { itemStatusDao.insertStatus(ItemStatus(name = it)) }
        }
    }

    suspend fun seedInitialDataIfEmpty() = withContext(Dispatchers.IO) {
        if (warehouseDao.getCount() == 0 && itemDao.getCount() == 0) {
            // Seed Item Statuses
            listOf("مفقود", "مدمر", "عاطل").forEach {
                itemStatusDao.insertStatus(ItemStatus(name = it))
            }

            // Seed Suppliers
            val defaultSuppliers = listOf(
                Supplier(name = "شركة التكنولوجيا الحديثة", phone = "770111222", address = "صنعاء - شارع الزبيري"),
                Supplier(name = "مؤسسة الوفاق التجارية للتوريدات", phone = "770333444", address = "عدن - المعلا"),
                Supplier(name = "شركة البركة للمستلزمات المكتبية", phone = "770555666", address = "صنعاء - التحرير")
            )
            defaultSuppliers.forEach { supplierDao.insertSupplier(it) }

            // Seed Warehouse Parties (Receivers / Disbursers)
            val defaultParties = listOf(
                WarehouseParty(name = "عيسى عبدربه", role = "GENERAL", phone = "771438740"),
                WarehouseParty(name = "أحمد محمد سالم", role = "RECEIVER", phone = "770998877"),
                WarehouseParty(name = "خالد عبدالله المهدي", role = "DISBURSER", phone = "771223344")
            )
            defaultParties.forEach { warehousePartyDao.insertParty(it) }

            // Seed Warehouses (managerName is mandatory!)
            val wMainId = warehouseDao.insertWarehouse(
                Warehouse(
                    name = "المستودع الرئيسي (صنعاء)",
                    location = "المنطقة المركزية - شارع الستين",
                    managerName = "عيسى عبدربه",
                    phone = "771438740",
                    notes = "المخزن العام المعتمد لكافة البضائع"
                )
            )
            val wBranchId = warehouseDao.insertWarehouse(
                Warehouse(
                    name = "مخزن الفرع الثاني (عدن)",
                    location = "المنطقة الصناعية - خور مكسر",
                    managerName = "أحمد محمد سالم",
                    phone = "770998877",
                    notes = "مخزن التوزيع الإقليمي"
                )
            )

            // Seed Items with Package & UnitsPerPackage
            val i1 = itemDao.insertItem(
                Item(
                    name = "حاسوب محمول Dell Latitude",
                    barcode = "62910001",
                    unit = "حبة",
                    packageUnit = "صندوق",
                    unitsPerPackage = 5.0, // 5 laptops per master box
                    openingStock = 0.0,
                    category = "أجهزة إلكترونية",
                    minStockLevel = 4.0,
                    purchasePrice = 450.0,
                    salePrice = 520.0,
                    smallerUnitCapacity = 1.0,
                    hasSerialNumbers = true
                )
            )
            val i2 = itemDao.insertItem(
                Item(
                    name = "شاشة سامسونج 27 بوصة IPS",
                    barcode = "62910002",
                    unit = "حبة",
                    packageUnit = "كرتون",
                    unitsPerPackage = 4.0,
                    openingStock = 0.0,
                    category = "أجهزة إلكترونية",
                    minStockLevel = 5.0,
                    purchasePrice = 180.0,
                    salePrice = 220.0,
                    smallerUnitCapacity = 1.0,
                    hasSerialNumbers = true
                )
            )
            val i3 = itemDao.insertItem(
                Item(
                    name = "ورق طباعة A4 دبل إيه",
                    barcode = "62910003",
                    unit = "حبة",
                    packageUnit = "صندوق",
                    unitsPerPackage = 5.0, // 5 reams per box
                    openingStock = 0.0,
                    category = "قرطاسية ومكتبيات",
                    minStockLevel = 10.0,
                    purchasePrice = 25.0,
                    salePrice = 32.0,
                    smallerUnitCapacity = 1.0,
                    hasSerialNumbers = false
                )
            )
            val i4 = itemDao.insertItem(
                Item(
                    name = "طابعة HP Laser Pro متعددة المهام",
                    barcode = "62910004",
                    unit = "حبة",
                    packageUnit = "صندوق",
                    unitsPerPackage = 1.0,
                    openingStock = 0.0,
                    category = "أجهزة مكتبية",
                    minStockLevel = 3.0,
                    purchasePrice = 310.0,
                    salePrice = 370.0,
                    smallerUnitCapacity = 1.0,
                    hasSerialNumbers = true
                )
            )

            // Seed Beneficiaries (الجهات المستفيدة)
            val b1 = beneficiaryDao.insertBeneficiary(
                Beneficiary(
                    name = "إدارة تقنية المعلومات والبرمجة",
                    department = "المقر العام",
                    phone = "771112233"
                )
            )
            val b2 = beneficiaryDao.insertBeneficiary(
                Beneficiary(
                    name = "قسم الموارد البشرية والتدريب",
                    department = "المبنى الإداري",
                    phone = "772223344"
                )
            )

            // Seed Initial Inward Voucher
            val vInId = voucherDao.insertVoucher(
                Voucher(
                    voucherNumber = "IN-1001",
                    voucherType = VoucherType.INWARD,
                    date = System.currentTimeMillis() - 86400000L * 3,
                    destinationWarehouseId = wMainId,
                    supplierName = "شركة التكنولوجيا الحديثة",
                    receiverName = "عيسى عبدربه",
                    disburserName = "",
                    notes = "توريد الدفعة الربع سنوية المعتمدة"
                )
            )
            voucherDao.insertVoucherItems(
                listOf(
                    VoucherItem(
                        voucherId = vInId,
                        itemId = i1,
                        itemName = "حاسوب محمول Dell Latitude",
                        itemUnit = "حبة",
                        packageUnit = "صندوق",
                        packageQuantity = 3.0,
                        singleQuantity = 0.0,
                        unitsPerPackage = 5.0,
                        quantity = 15.0, // 3 boxes * 5 = 15 pieces
                        unitPrice = 450.0
                    ),
                    VoucherItem(
                        voucherId = vInId,
                        itemId = i2,
                        itemName = "شاشة سامسونج 27 بوصة IPS",
                        itemUnit = "حبة",
                        packageUnit = "كرتون",
                        packageQuantity = 5.0,
                        singleQuantity = 0.0,
                        unitsPerPackage = 4.0,
                        quantity = 20.0,
                        unitPrice = 180.0
                    ),
                    VoucherItem(
                        voucherId = vInId,
                        itemId = i3,
                        itemName = "ورق طباعة A4 دبل إيه",
                        itemUnit = "حبة",
                        packageUnit = "صندوق",
                        packageQuantity = 1.0,
                        singleQuantity = 3.0,
                        unitsPerPackage = 5.0,
                        quantity = 8.0, // 8 pieces (under min stock of 10)
                        unitPrice = 25.0
                    )
                )
            )

            // Seed Initial Transfer Voucher
            val vTrId = voucherDao.insertVoucher(
                Voucher(
                    voucherNumber = "TR-1001",
                    voucherType = VoucherType.TRANSFER,
                    date = System.currentTimeMillis() - 86400000L * 2,
                    sourceWarehouseId = wMainId,
                    destinationWarehouseId = wBranchId,
                    disburserName = "عيسى عبدربه",
                    receiverName = "أحمد محمد سالم",
                    notes = "تحويل تعزيزي لمخزن عدن"
                )
            )
            voucherDao.insertVoucherItems(
                listOf(
                    VoucherItem(
                        voucherId = vTrId,
                        itemId = i1,
                        itemName = "حاسوب محمول Dell Latitude",
                        itemUnit = "حبة",
                        packageUnit = "صندوق",
                        packageQuantity = 0.0,
                        singleQuantity = 3.0,
                        unitsPerPackage = 5.0,
                        quantity = 3.0,
                        unitPrice = 450.0
                    )
                )
            )

            // Seed Initial Disbursement Voucher to Beneficiary
            val vOutId = voucherDao.insertVoucher(
                Voucher(
                    voucherNumber = "OUT-1001",
                    voucherType = VoucherType.DISBURSEMENT,
                    date = System.currentTimeMillis() - 86400000L * 1,
                    sourceWarehouseId = wMainId,
                    beneficiaryId = b1,
                    beneficiaryName = "إدارة تقنية المعلومات والبرمجة",
                    disburserName = "عيسى عبدربه",
                    receiverName = "خالد عبدالله المهدي",
                    notes = "صرف أجهزة لمهندسي النظم"
                )
            )
            voucherDao.insertVoucherItems(
                listOf(
                    VoucherItem(
                        voucherId = vOutId,
                        itemId = i1,
                        itemName = "حاسوب محمول Dell Latitude",
                        itemUnit = "حبة",
                        packageUnit = "صندوق",
                        packageQuantity = 0.0,
                        singleQuantity = 2.0,
                        unitsPerPackage = 5.0,
                        quantity = 2.0,
                        unitPrice = 450.0
                    )
                )
            )
        }
    }

    suspend fun getLocalDiagnosticsCounts(): LocalDiagnosticsCounts = withContext(Dispatchers.IO) {
        val allSerials = itemUnitSerialDao.getAllSerialsList()
        LocalDiagnosticsCounts(
            warehouses = warehouseDao.getCount(),
            items = itemDao.getCount(),
            vouchers = voucherDao.getAllVouchers().size,
            activeSerials = allSerials.count { it.disbursedVoucherId == null },
            disbursedSerials = allSerials.count { it.disbursedVoucherId != null }
        )
    }
}

data class LocalDiagnosticsCounts(
    val warehouses: Int,
    val items: Int,
    val vouchers: Int,
    val activeSerials: Int,
    val disbursedSerials: Int
)

data class CloudRecoverySummary(
    val warehouses: Int,
    val items: Int,
    val vouchers: Int,
    val serials: Int,
    val totalRecords: Int
)

