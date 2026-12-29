package com.example.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.model.Item
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class ExactUnitDisbursementTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: InventoryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = InventoryRepository(db, context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun disbursingSelectedUnit_hidesExactUnit_andCancellationRestoresAllMetadata() = runBlocking {
        // 1. Setup warehouse, item, and initial inward stock of 3 units
        val whId = repository.insertWarehouse(
            Warehouse(name = "المخزن المركزي", managerName = "أحمد علي")
        )
        val itemId = repository.insertItem(
            Item(name = "جهاز كمبيوتر محمول", unit = "حبة", packageUnit = "كرتون", unitsPerPackage = 1.0)
        )
        repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "IN-1001",
                voucherType = VoucherType.INWARD,
                destinationWarehouseId = whId,
                supplierName = "مورد التقنية"
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "جهاز كمبيوتر محمول",
                    quantity = 3.0,
                    singleQuantity = 3.0
                )
            )
        )

        // 2. Save 3 tracked unit serial records with distinct numbers, statuses, and notes
        val savedSerials = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = whId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "SN-001",
                    status = "موجود",
                    notes = "وحدة سليمة"
                ),
                ItemUnitSerialRecord(
                    warehouseId = whId,
                    itemId = itemId,
                    unitIndex = 2,
                    serialNumber = "SN-SPECIAL",
                    status = "مفقود",
                    notes = "مكسور من الجانب"
                ),
                ItemUnitSerialRecord(
                    warehouseId = whId,
                    itemId = itemId,
                    unitIndex = 3,
                    serialNumber = "SN-003",
                    status = "عاطل",
                    notes = "بحاجة لصيانة"
                )
            )
        )
        assertEquals(3, savedSerials.size)
        val unit2 = savedSerials.first { it.unitIndex == 2 }
        assertTrue(unit2.id > 0L)

        // 3. Disburse ONLY unit #2 (the middle unit with unique serial/status/note)
        val disburseVoucherId = repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "OUT-2001",
                voucherType = VoucherType.DISBURSEMENT,
                sourceWarehouseId = whId,
                beneficiaryName = "قسم المالية",
                disburserName = "أمين المخزن"
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "جهاز كمبيوتر محمول",
                    quantity = 1.0,
                    singleQuantity = 1.0,
                    serialNumber = unit2.serialNumber,
                    itemStatus = unit2.status,
                    notes = unit2.notes,
                    sourceSerialRecordId = unit2.id,
                    sourceUnitIndex = unit2.unitIndex
                )
            )
        )

        // 4. Verify ONLY unit #1 and unit #3 remain active, with their exact metadata preserved
        val activeAfterDisburse = repository.getSerialsList(whId, itemId)
        assertEquals(2, activeAfterDisburse.size)
        assertEquals(listOf(1, 3), activeAfterDisburse.map { it.unitIndex })
        assertEquals("SN-001", activeAfterDisburse[0].serialNumber)
        assertEquals("SN-003", activeAfterDisburse[1].serialNumber)
        assertEquals("بحاجة لصيانة", activeAfterDisburse[1].notes)

        val allWhSerialsAfterDisburse = repository.getAllSerialsForWarehouse(whId)
        assertEquals(2, allWhSerialsAfterDisburse.size)

        val stockAfterDisburse = repository.getCombinedStockStream().first()
            .warehouseItemStocks.first { it.warehouseId == whId && it.itemId == itemId }.currentStock
        assertEquals(2.0, stockAfterDisburse, 0.001)

        val countsDuringDisburse = repository.getLocalDiagnosticsCounts()
        assertEquals(2, countsDuringDisburse.activeSerials)
        assertEquals(1, countsDuringDisburse.disbursedSerials)

        // 5. Cancel / delete the disbursement voucher and assert exact restoration of unit #2
        repository.deleteVoucher(disburseVoucherId)

        val restoredList = repository.getSerialsList(whId, itemId)
        assertEquals(3, restoredList.size)
        val restoredUnit2 = restoredList.first { it.unitIndex == 2 }
        assertEquals(unit2.id, restoredUnit2.id)
        assertEquals("SN-SPECIAL", restoredUnit2.serialNumber)
        assertEquals("مفقود", restoredUnit2.status)
        assertEquals("مكسور من الجانب", restoredUnit2.notes)
        assertNull(restoredUnit2.disbursedVoucherId)

        val stockAfterCancel = repository.getCombinedStockStream().first()
            .warehouseItemStocks.first { it.warehouseId == whId && it.itemId == itemId }.currentStock
        assertEquals(3.0, stockAfterCancel, 0.001)

        val countsAfterCancel = repository.getLocalDiagnosticsCounts()
        assertEquals(3, countsAfterCancel.activeSerials)
        assertEquals(0, countsAfterCancel.disbursedSerials)
    }

    @Test
    fun nextStartUnitIndex_tracksHighestHistoricalUnitIndexIncludingDisbursed() = runBlocking {
        val whId = repository.insertWarehouse(Warehouse(name = "مخزن الاختبار", managerName = "سعيد"))
        val itemId = repository.insertItem(Item(name = "شاشة"))

        val saved = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(warehouseId = whId, itemId = itemId, unitIndex = 1, serialNumber = "A1"),
                ItemUnitSerialRecord(warehouseId = whId, itemId = itemId, unitIndex = 2, serialNumber = "A2")
            )
        )
        val unit2 = saved.first { it.unitIndex == 2 }

        repository.saveVoucherWithItems(
            Voucher(voucherNumber = "OUT-9", voucherType = VoucherType.DISBURSEMENT, sourceWarehouseId = whId),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "شاشة",
                    quantity = 1.0,
                    singleQuantity = 1.0,
                    sourceSerialRecordId = unit2.id,
                    sourceUnitIndex = unit2.unitIndex
                )
            )
        )

        // Next unit index must be 3 (not colliding with disbursed unitIndex = 2)
        val nextIdx = repository.getNextStartUnitIndex(whId, itemId)
        assertEquals(3, nextIdx)
    }
    @Test
    fun permanentlyDeletedSerial_canReuseNumber_andNewUnitDoesNotInheritDeletedDetails() = runBlocking {
        val whId = repository.insertWarehouse(Warehouse(name = "مخزن الحذف", managerName = "أمين"))
        val itemId = repository.insertItem(Item(name = "مولد كهربائي", hasSerialNumbers = true))
        repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "IN-DELETE-1",
                voucherType = VoucherType.INWARD,
                destinationWarehouseId = whId
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "مولد كهربائي",
                    quantity = 1.0,
                    singleQuantity = 1.0
                )
            )
        )

        val deleted = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = whId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "GEN-REMOVED-01",
                    subUnit = "كبير",
                    status = "عاطل",
                    statusDate = "2026/12/01",
                    fuelTypeOverride = "ديزل",
                    fuelTankCapacityOverride = 80.0,
                    notes = "بيانات الوحدة القديمة"
                )
            )
        ).single()

        val (deletedRecords, _) = repository.deleteSerialUnitsAndReduceStock(
            warehouseId = whId,
            itemId = itemId,
            serialRecordIds = setOf(deleted.id),
            reasonNote = "حذف نهائي للوحدة"
        )
        assertEquals(listOf(deleted.id), deletedRecords.map { it.id })
        assertTrue(repository.getSerialsList(whId, itemId).isEmpty())

        // The deleted number is no longer reserved by a stale serial row.
        repository.validateUniqueSerialNumbers(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = whId,
                    itemId = itemId,
                    unitIndex = repository.getNextStartUnitIndex(whId, itemId),
                    serialNumber = "GEN-REMOVED-01"
                )
            )
        )

        val newUnit = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = whId,
                    itemId = itemId,
                    unitIndex = repository.getNextStartUnitIndex(whId, itemId)
                )
            )
        ).single()
        assertTrue(newUnit.id != deleted.id)
        assertEquals("", newUnit.serialNumber)
        assertEquals("", newUnit.subUnit)
        assertEquals("موجود", newUnit.status)
        assertEquals("", newUnit.statusDate)
        assertEquals("", newUnit.fuelTypeOverride)
        assertNull(newUnit.fuelTankCapacityOverride)
        assertEquals("", newUnit.notes)
    }

    @Test
    fun transferredSerial_movesSameUnitWithAllMetadata_andDeletedUnitIsNotRestoredByOldTransfer() = runBlocking {
        val sourceId = repository.insertWarehouse(Warehouse(name = "المصدر", managerName = "أمين 1"))
        val destinationId = repository.insertWarehouse(Warehouse(name = "الوجهة", managerName = "أمين 2"))
        val itemId = repository.insertItem(Item(name = "آلية", hasSerialNumbers = true))
        repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "IN-TRANSFER-1",
                voucherType = VoucherType.INWARD,
                destinationWarehouseId = sourceId
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "آلية",
                    quantity = 1.0,
                    singleQuantity = 1.0
                )
            )
        )
        val sourceUnit = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = sourceId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "VEHICLE-UNIT-77",
                    subUnit = "آلية ثقيلة",
                    status = "بحاجة لصيانة",
                    statusDate = "2026/11/29",
                    fuelTypeOverride = "ديزل",
                    fuelTankCapacityOverride = 120.0,
                    notes = "المحرك يحتاج فحصاً"
                )
            )
        ).single()

        val transferId = repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "TR-TRANSFER-1",
                voucherType = VoucherType.TRANSFER,
                sourceWarehouseId = sourceId,
                destinationWarehouseId = destinationId
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "آلية",
                    quantity = 1.0,
                    singleQuantity = 1.0,
                    serialNumber = sourceUnit.serialNumber,
                    itemStatus = sourceUnit.status,
                    serialSubUnit = sourceUnit.subUnit,
                    serialStatusDate = sourceUnit.statusDate,
                    serialFuelTypeOverride = sourceUnit.fuelTypeOverride,
                    serialFuelTankCapacityOverride = sourceUnit.fuelTankCapacityOverride,
                    notes = sourceUnit.notes,
                    sourceSerialRecordId = sourceUnit.id,
                    sourceUnitIndex = sourceUnit.unitIndex
                )
            )
        )

        assertTrue(repository.getSerialsList(sourceId, itemId).isEmpty())
        val moved = repository.getSerialsList(destinationId, itemId).single()
        assertEquals(sourceUnit.id, moved.id)
        assertEquals(sourceUnit.serialNumber, moved.serialNumber)
        assertEquals(sourceUnit.subUnit, moved.subUnit)
        assertEquals(sourceUnit.status, moved.status)
        assertEquals(sourceUnit.statusDate, moved.statusDate)
        assertEquals(sourceUnit.fuelTypeOverride, moved.fuelTypeOverride)
        assertEquals(sourceUnit.fuelTankCapacityOverride, moved.fuelTankCapacityOverride)
        assertEquals(sourceUnit.notes, moved.notes)

        // A subsequent permanent deletion must not be undone by deleting the old
        // transfer voucher: its historical payload is not an authority to recreate a unit.
        repository.deleteSerialUnitsAndReduceStock(
            warehouseId = destinationId,
            itemId = itemId,
            serialRecordIds = setOf(moved.id),
            reasonNote = "حذف الوحدة المنقولة نهائياً"
        )
        repository.deleteVoucher(transferId)

        assertTrue(repository.getSerialsList(sourceId, itemId).isEmpty())
        assertTrue(repository.getSerialsList(destinationId, itemId).isEmpty())
    }
 
    @Test
    fun newlyAddedUnit_neverReusesDisbursedRecordByVisibleIndex() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن منع استرجاع البيانات"))
        val itemId = repository.insertItem(Item(name = "جهاز تسلسلي", hasSerialNumbers = true))

        val oldUnit = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 4,
                    serialNumber = "OLD-UNIT-004",
                    subUnit = "وحدة قديمة",
                    status = "عاطل",
                    statusDate = "2026/10/10",
                    fuelTypeOverride = "ديزل",
                    fuelTankCapacityOverride = 75.0,
                    notes = "يجب ألا تنتقل هذه البيانات"
                )
            )
        ).single()

        repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "OUT-OLD-UNIT-004",
                voucherType = VoucherType.DISBURSEMENT,
                sourceWarehouseId = warehouseId
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "جهاز تسلسلي",
                    quantity = 1.0,
                    singleQuantity = 1.0,
                    sourceSerialRecordId = oldUnit.id,
                    sourceUnitIndex = oldUnit.unitIndex
                )
            )
        )

        // A fresh Room row at the same visible ordinal must not match the disbursed
        // historical row. This was the stale-data bug in the old index-based fallback.
        val newUnit = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 4,
                    serialNumber = "",
                    subUnit = "",
                    status = "موجود",
                    statusDate = "",
                    fuelTypeOverride = "",
                    fuelTankCapacityOverride = null,
                    notes = ""
                )
            )
        ).single()

        assertTrue(newUnit.id != oldUnit.id)
        assertEquals(oldUnit.id, db.itemUnitSerialDao().getSerialById(oldUnit.id)?.id)
        assertTrue(db.itemUnitSerialDao().getSerialById(oldUnit.id)?.disbursedVoucherId != null)
        assertEquals(listOf(newUnit.id), repository.getSerialsList(warehouseId, itemId).map { it.id })
        assertEquals("", newUnit.serialNumber)
        assertEquals("", newUnit.subUnit)
        assertEquals("موجود", newUnit.status)
        assertEquals("", newUnit.statusDate)
        assertEquals("", newUnit.fuelTypeOverride)
        assertNull(newUnit.fuelTankCapacityOverride)
        assertEquals("", newUnit.notes)
    }

    @Test
    fun remoteTransferSnapshot_updatesStaleReplicaByStableIdWithAllSenderMetadata() = runBlocking {
        val sourceId = repository.insertWarehouse(Warehouse(name = "مصدر المزامنة"))
        val destinationId = repository.insertWarehouse(Warehouse(name = "وجهة المزامنة"))
        val itemId = repository.insertItem(Item(name = "مولد متزامن", hasSerialNumbers = true))

        val staleRemoteCopy = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = sourceId,
                    itemId = itemId,
                    unitIndex = 4,
                    serialNumber = "OLD-SERIAL",
                    subUnit = "وحدة قديمة",
                    status = "عاطل",
                    statusDate = "2020/01/01",
                    fuelTypeOverride = "بترول",
                    fuelTankCapacityOverride = 20.0,
                    notes = "نسخة قديمة على الجهاز المستلم"
                )
            )
        ).single()

        val voucher = Voucher(
            voucherNumber = "TR-REMOTE-METADATA",
            voucherType = VoucherType.TRANSFER,
            sourceWarehouseId = sourceId,
            destinationWarehouseId = destinationId
        )
        val senderSnapshot = VoucherItem(
            voucherId = 0L,
            itemId = itemId,
            itemName = "مولد متزامن",
            quantity = 1.0,
            singleQuantity = 1.0,
            serialNumber = "CURRENT-SERIAL",
            itemStatus = "موجود",
            serialSubUnit = "المحرك الجديد",
            serialStatusDate = "2026/12/06",
            serialFuelTypeOverride = "ديزل",
            serialFuelTankCapacityOverride = 110.0,
            notes = "أحدث تفاصيل من الجهاز الرئيسي",
            sourceSerialRecordId = staleRemoteCopy.id,
            sourceUnitIndex = 4
        )

        repository.applyRemoteVoucherSnapshot(voucher.copy(id = 771122L), listOf(senderSnapshot))

        assertTrue(repository.getSerialsList(sourceId, itemId).isEmpty())
        val received = repository.getSerialsList(destinationId, itemId).single()
        assertEquals(staleRemoteCopy.id, received.id)
        assertEquals("CURRENT-SERIAL", received.serialNumber)
        assertEquals("المحرك الجديد", received.subUnit)
        assertEquals("موجود", received.status)
        assertEquals("2026/12/06", received.statusDate)
        assertEquals("ديزل", received.fuelTypeOverride)
        assertEquals(110.0, received.fuelTankCapacityOverride ?: 0.0, 0.001)
        assertEquals("أحدث تفاصيل من الجهاز الرئيسي", received.notes)
    }

    @Test
    fun remoteTransferSnapshot_replayIsIdempotentAndKeepsStableSerialIdentity() = runBlocking {
        val sourceId = repository.insertWarehouse(Warehouse(name = "مصدر إعادة الإرسال"))
        val destinationId = repository.insertWarehouse(Warehouse(name = "وجهة إعادة الإرسال"))
        val itemId = repository.insertItem(Item(name = "وحدة اختبار إعادة الإرسال", hasSerialNumbers = true))
        val original = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = sourceId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "REPLAY-UNIT-01",
                    subUnit = "المحرك",
                    status = "موجود",
                    statusDate = "2026/12/06",
                    fuelTypeOverride = "ديزل",
                    fuelTankCapacityOverride = 95.0,
                    notes = "بيانات المرسل المعتمدة"
                )
            )
        ).single()
        val voucher = Voucher(
            id = 881177L,
            voucherNumber = "TR-REMOTE-REPLAY",
            voucherType = VoucherType.TRANSFER,
            sourceWarehouseId = sourceId,
            destinationWarehouseId = destinationId
        )
        val snapshot = VoucherItem(
            id = 881178L,
            voucherId = voucher.id,
            itemId = itemId,
            itemName = "وحدة اختبار إعادة الإرسال",
            quantity = 1.0,
            singleQuantity = 1.0,
            serialNumber = "REPLAY-UNIT-01",
            itemStatus = "موجود",
            serialSubUnit = "المحرك",
            serialStatusDate = "2026/12/06",
            serialFuelTypeOverride = "ديزل",
            serialFuelTankCapacityOverride = 95.0,
            notes = "بيانات المرسل المعتمدة",
            sourceSerialRecordId = original.id,
            sourceUnitIndex = original.unitIndex
        )

        repository.applyRemoteVoucherSnapshot(voucher, listOf(snapshot))
        repository.applyRemoteVoucherSnapshot(voucher, listOf(snapshot))

        assertTrue(repository.getSerialsList(sourceId, itemId).isEmpty())
        val received = repository.getSerialsList(destinationId, itemId)
        assertEquals(1, received.size)
        assertEquals(original.id, received.single().id)
        assertEquals("REPLAY-UNIT-01", received.single().serialNumber)
        assertEquals("المحرك", received.single().subUnit)
        assertEquals("ديزل", received.single().fuelTypeOverride)
        assertEquals(95.0, received.single().fuelTankCapacityOverride ?: 0.0, 0.001)
        assertEquals("بيانات المرسل المعتمدة", received.single().notes)
    }

    @Test
    fun deletingMiddleUnitByHiddenId_compactsVisibleNumbersAndKeepsSurvivorIdentities() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن ترتيب الوحدات"))
        val itemId = repository.insertItem(Item(name = "مولد", hasSerialNumbers = true))
        repository.addItemDirectlyToWarehouse(warehouseId, itemId, 3.0)

        val original = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(warehouseId = warehouseId, itemId = itemId, unitIndex = 1, serialNumber = "SER-1", notes = "الأولى"),
                ItemUnitSerialRecord(warehouseId = warehouseId, itemId = itemId, unitIndex = 2, serialNumber = "SER-2", notes = "المحذوفة"),
                ItemUnitSerialRecord(warehouseId = warehouseId, itemId = itemId, unitIndex = 3, serialNumber = "SER-3", notes = "الثالثة")
            )
        )

        val (deleted, _) = repository.deleteSerialUnitsAndReduceStock(
            warehouseId = warehouseId,
            itemId = itemId,
            serialRecordIds = setOf(original[1].id),
            reasonNote = "حذف الوحدة الوسطى"
        )

        assertEquals(listOf(original[1].id), deleted.map { it.id })
        val remaining = repository.getSerialsList(warehouseId, itemId)
        assertEquals(listOf(1, 2), remaining.map { it.unitIndex })
        assertEquals(listOf(original[0].id, original[2].id), remaining.map { it.id })
        assertEquals(listOf("SER-1", "SER-3"), remaining.map { it.serialNumber })
        assertEquals(listOf("الأولى", "الثالثة"), remaining.map { it.notes })
        assertEquals(2.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)
    }

    @Test
    fun stockReconciliationNeverDeletesExtraUnitsAndNewUnitGetsFreshBlankIdentity() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن الوحدات الجديدة"))
        val itemId = repository.insertItem(Item(name = "آلية", hasSerialNumbers = true))
        repository.addItemDirectlyToWarehouse(warehouseId, itemId, 3.0)

        val originalRows = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = warehouseId, itemId = itemId, unitIndex = 1,
                    serialNumber = "LIVE-1", subUnit = "المحرك", notes = "يظل كما هو"
                ),
                ItemUnitSerialRecord(
                    warehouseId = warehouseId, itemId = itemId, unitIndex = 3,
                    serialNumber = "LIVE-3", subUnit = "المولد", notes = "يظل كما هو"
                ),
                ItemUnitSerialRecord(
                    warehouseId = warehouseId, itemId = itemId, unitIndex = 4,
                    serialNumber = "OLD-EXTRA-4", subUnit = "وحدة إضافية",
                    status = "عاطل", statusDate = "2026/11/01",
                    fuelTypeOverride = "ديزل", fuelTankCapacityOverride = 90.0,
                    notes = "لا تحذفها التسوية تلقائياً"
                )
            )
        )

        // A transient stock mismatch must never cause the reconciliation routine to
        // choose and physically delete the row with the greatest visible unitIndex.
        val reconciled = repository.ensureSerialUnitsForStock(warehouseId, itemId, expectedCount = 2)
        assertEquals(listOf(1, 2, 3), reconciled.records.map { it.unitIndex })
        assertEquals(originalRows.map { it.id }, reconciled.records.map { it.id })
        assertTrue(reconciled.deletedRecords.isEmpty())
        assertTrue(reconciled.records.any { it.id == originalRows[2].id && it.notes == "لا تحذفها التسوية تلقائياً" })

        // A user-requested delete removes only the exact stable ID selected.
        val (deleted, _) = repository.deleteSerialUnitsAndReduceStock(
            warehouseId = warehouseId,
            itemId = itemId,
            serialRecordIds = setOf(originalRows[2].id),
            reasonNote = "حذف الوحدة المحددة"
        )
        assertEquals(listOf(originalRows[2].id), deleted.map { it.id })
        val survivors = repository.getSerialsList(warehouseId, itemId)
        assertEquals(listOf(originalRows[0].id, originalRows[1].id), survivors.map { it.id })
        assertEquals(listOf("LIVE-1", "LIVE-3"), survivors.map { it.serialNumber })

        // Adding stock after the explicit deletion creates a genuinely new blank row.
        repository.adjustWarehouseStock(warehouseId, itemId, 3.0, "إضافة وحدة جديدة")
        val afterAdding = repository.ensureSerialUnitsForStock(warehouseId, itemId, expectedCount = 3)
        assertEquals(3, afterAdding.records.size)
        val newUnit = afterAdding.records.last()
        assertTrue(newUnit.id > 0L)
        assertTrue(newUnit.id != originalRows[2].id)
        assertEquals("", newUnit.serialNumber)
        assertEquals("", newUnit.subUnit)
        assertEquals("موجود", newUnit.status)
        assertEquals("", newUnit.statusDate)
        assertEquals("", newUnit.fuelTypeOverride)
        assertNull(newUnit.fuelTankCapacityOverride)
        assertEquals("", newUnit.notes)
        assertEquals("LIVE-1", afterAdding.records[0].serialNumber)
        assertEquals("LIVE-3", afterAdding.records[1].serialNumber)
    }

    @Test
    fun deletingLegacyTransferWithoutStableSerialIdDoesNotResurrectOldUnitMetadata() = runBlocking {
        val sourceId = repository.insertWarehouse(Warehouse(name = "مخزن التحويل القديم"))
        val destinationId = repository.insertWarehouse(Warehouse(name = "مخزن الاستلام القديم"))
        val itemId = repository.insertItem(Item(name = "مولد قديم", hasSerialNumbers = true))
        repository.addItemDirectlyToWarehouse(sourceId, itemId, 1.0)

        val voucher = Voucher(
            id = repository.nextCloudSafeId(),
            voucherNumber = "TR-LEGACY-NO-STABLE-ID",
            voucherType = VoucherType.TRANSFER,
            sourceWarehouseId = sourceId,
            destinationWarehouseId = destinationId
        )
        db.voucherDao().insertVoucher(voucher)
        db.voucherDao().insertVoucherItems(
            listOf(
                VoucherItem(
                    id = repository.nextCloudSafeId(),
                    voucherId = voucher.id,
                    itemId = itemId,
                    itemName = "مولد قديم",
                    quantity = 1.0,
                    singleQuantity = 1.0,
                    serialNumber = "DELETED-OLD-SERIAL",
                    itemStatus = "عاطل",
                    notes = "بيانات قديمة لا يجوز إحياؤها",
                    sourceSerialRecordId = null,
                    sourceUnitIndex = 1
                )
            )
        )

        repository.deleteVoucher(voucher.id)

        assertTrue(repository.getSerialsList(sourceId, itemId).isEmpty())
        val newlyAdded = repository.ensureSerialUnitsForStock(sourceId, itemId, expectedCount = 1).records.single()
        assertEquals("", newlyAdded.serialNumber)
        assertEquals("موجود", newlyAdded.status)
        assertEquals("", newlyAdded.notes)
    }

    @Test
    fun movingMiddleUnit_preservesItsHiddenIdAndAllDetailsAndCompactsBothWarehouses() = runBlocking {
        val sourceId = repository.insertWarehouse(Warehouse(name = "مخزن المعدات المصدر"))
        val destinationId = repository.insertWarehouse(Warehouse(name = "مخزن المعدات المستلم"))
        val itemId = repository.insertItem(Item(name = "مولد متنقل", hasSerialNumbers = true))
        repository.addItemDirectlyToWarehouse(sourceId, itemId, 3.0)
        repository.addItemDirectlyToWarehouse(destinationId, itemId, 1.0)

        val sourceRows = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(warehouseId = sourceId, itemId = itemId, unitIndex = 1, serialNumber = "SRC-1"),
                ItemUnitSerialRecord(
                    warehouseId = sourceId, itemId = itemId, unitIndex = 2,
                    serialNumber = "SRC-2", subUnit = "المحرك", status = "عاطل",
                    statusDate = "2026/12/01", fuelTypeOverride = "ديزل",
                    fuelTankCapacityOverride = 88.0, notes = "تفاصيل الوحدة المنقولة"
                ),
                ItemUnitSerialRecord(warehouseId = sourceId, itemId = itemId, unitIndex = 3, serialNumber = "SRC-3")
            )
        )
        repository.saveSerialsAndReturn(
            listOf(ItemUnitSerialRecord(warehouseId = destinationId, itemId = itemId, unitIndex = 1, serialNumber = "DST-1"))
        )
        val selected = sourceRows[1]

        val transferId = repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "TR-MIDDLE-UNIT",
                voucherType = VoucherType.TRANSFER,
                sourceWarehouseId = sourceId,
                destinationWarehouseId = destinationId
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "مولد متنقل",
                    quantity = 1.0,
                    singleQuantity = 1.0,
                    serialNumber = selected.serialNumber,
                    itemStatus = selected.status,
                    serialSubUnit = selected.subUnit,
                    serialStatusDate = selected.statusDate,
                    serialFuelTypeOverride = selected.fuelTypeOverride,
                    serialFuelTankCapacityOverride = selected.fuelTankCapacityOverride,
                    notes = selected.notes,
                    sourceSerialRecordId = selected.id,
                    sourceUnitIndex = selected.unitIndex
                )
            )
        )

        val sourceAfter = repository.getSerialsList(sourceId, itemId)
        assertEquals(listOf(1, 2), sourceAfter.map { it.unitIndex })
        assertEquals(listOf(sourceRows[0].id, sourceRows[2].id), sourceAfter.map { it.id })

        val destinationAfter = repository.getSerialsList(destinationId, itemId)
        assertEquals(listOf(1, 2), destinationAfter.map { it.unitIndex })
        val moved = destinationAfter.last()
        assertEquals(selected.id, moved.id)
        assertEquals(selected.serialNumber, moved.serialNumber)
        assertEquals(selected.subUnit, moved.subUnit)
        assertEquals(selected.status, moved.status)
        assertEquals(selected.statusDate, moved.statusDate)
        assertEquals(selected.fuelTypeOverride, moved.fuelTypeOverride)
        assertEquals(selected.fuelTankCapacityOverride, moved.fuelTankCapacityOverride)
        assertEquals(selected.notes, moved.notes)

        repository.deleteVoucher(transferId)
        val sourceRestored = repository.getSerialsList(sourceId, itemId)
        assertEquals(listOf(1, 2, 3), sourceRestored.map { it.unitIndex })
        assertTrue(sourceRestored.any { it.id == selected.id && it.notes == selected.notes })
        val destinationRestored = repository.getSerialsList(destinationId, itemId)
        assertEquals(listOf(1), destinationRestored.map { it.unitIndex })
        assertEquals("DST-1", destinationRestored.single().serialNumber)
    }

    @Test
    fun transferNeverSubstitutesAnotherUnitWhenTheSameStableIdIsSelectedTwice() = runBlocking {
        val sourceId = repository.insertWarehouse(Warehouse(name = "المصدر"))
        val destinationId = repository.insertWarehouse(Warehouse(name = "الوجهة"))
        val itemId = repository.insertItem(Item(name = "مولد تسلسلي", hasSerialNumbers = true))
        repository.addItemDirectlyToWarehouse(sourceId, itemId, 2.0)

        val original = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = sourceId, itemId = itemId, unitIndex = 1,
                    serialNumber = "UNIT-A", notes = "بيانات الوحدة الأولى"
                ),
                ItemUnitSerialRecord(
                    warehouseId = sourceId, itemId = itemId, unitIndex = 2,
                    serialNumber = "UNIT-B", notes = "بيانات الوحدة الثانية"
                )
            )
        )
        val selected = original.first()
        val line = VoucherItem(
            voucherId = 0L,
            itemId = itemId,
            itemName = "مولد تسلسلي",
            quantity = 1.0,
            singleQuantity = 1.0,
            serialNumber = selected.serialNumber,
            notes = selected.notes,
            sourceSerialRecordId = selected.id,
            sourceUnitIndex = selected.unitIndex
        )

        var rejected = false
        try {
            repository.saveVoucherWithItems(
                Voucher(
                    voucherNumber = "TR-DUPLICATE-UNIT-ID",
                    voucherType = VoucherType.TRANSFER,
                    sourceWarehouseId = sourceId,
                    destinationWarehouseId = destinationId
                ),
                listOf(line, line.copy(id = 0L))
            )
        } catch (error: IllegalStateException) {
            rejected = error.message.orEmpty().contains("الوحدة التسلسلية نفسها")
        }

        assertTrue("Duplicate unit identity must be rejected, not replaced with another row", rejected)
        val sourceAfter = repository.getSerialsList(sourceId, itemId)
        assertEquals(original.map { it.id }, sourceAfter.map { it.id })
        assertEquals(listOf("UNIT-A", "UNIT-B"), sourceAfter.map { it.serialNumber })
        assertTrue(repository.getSerialsList(destinationId, itemId).isEmpty())
        assertEquals(2.0, repository.getWarehouseItemStockQty(sourceId, itemId), 0.001)
        assertEquals(0.0, repository.getWarehouseItemStockQty(destinationId, itemId), 0.001)
    }

    @Test
    fun hidingWarehouseItemOnlyRemovesTableMembershipAndRestorePreservesStockAndSerialMetadata() = runBlocking {
        val warehouseId = repository.insertWarehouse(
            Warehouse(name = "مخزن الإخفاء", managerName = "أمين")
        )
        val itemId = repository.insertItem(
            Item(name = "جهاز محفوظ", hasSerialNumbers = true)
        )
        repository.ensureWarehouseItemAssociation(warehouseId, itemId)
        repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "IN-HIDE-1",
                voucherType = VoucherType.INWARD,
                destinationWarehouseId = warehouseId
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "جهاز محفوظ",
                    quantity = 2.0,
                    singleQuantity = 2.0
                )
            )
        )
        val originalSerials = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "KEEP-001",
                    notes = "ملاحظة محفوظة 1"
                ),
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 2,
                    serialNumber = "KEEP-002",
                    notes = "ملاحظة محفوظة 2"
                )
            )
        )
        val originalBalance = repository.getWarehouseItemStockQty(warehouseId, itemId)
        assertEquals(2.0, originalBalance, 0.001)

        val hidden = repository.removeItemFromWarehouse(warehouseId, itemId)
        assertNull(hidden.first)
        assertTrue(hidden.second.isEmpty())
        assertEquals(originalBalance, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)
        assertEquals(
            originalSerials.map { it.id }.toSet(),
            repository.getSerialsList(warehouseId, itemId).map { it.id }.toSet()
        )
        assertTrue(
            repository.getCombinedStockStream().first().warehouseItemStocks.none {
                it.warehouseId == warehouseId && it.itemId == itemId
            }
        )

        val restoredBalance = repository.restoreRemovedWarehouseItem(warehouseId, itemId)
        assertTrue(restoredBalance != null)
        assertEquals(originalBalance, restoredBalance!!, 0.001)
        assertEquals(
            originalSerials.map { it.id to it.notes }.toMap(),
            repository.getSerialsList(warehouseId, itemId).associate { it.id to it.notes }
        )
        assertTrue(
            repository.getCombinedStockStream().first().warehouseItemStocks.any {
                it.warehouseId == warehouseId && it.itemId == itemId && kotlin.math.abs(it.currentStock - originalBalance) < 0.001
            }
        )
    }


    @Test
    fun permanentlyDeletingMachineryItem_removesUnitRowsAndZerosBalance_beforeFreshReAdd() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن الآليات"))
        val itemId = repository.insertItem(Item(name = "رافعة شوكية", category = "الآليات", hasSerialNumbers = true))
        repository.addItemDirectlyToWarehouse(warehouseId, itemId, 2.0)
        val original = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "FORK-001",
                    subUnit = "رافعة",
                    status = "موجود",
                    notes = "بيانات يجب حذفها"
                ),
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 2,
                    serialNumber = "FORK-002",
                    subUnit = "رافعة",
                    status = "عاطل",
                    notes = "ملاحظة قديمة"
                )
            )
        )
        assertEquals(2.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)

        val deleted = repository.permanentlyDeleteItemFromWarehouse(
            warehouseId = warehouseId,
            itemId = itemId,
            actorName = "اختبار",
            actorDeviceName = "جهاز الاختبار"
        )
        assertEquals(
            original.map { it.id }.toSet(),
            deleted.deletedSerialRecords.map { it.id }.toSet()
        )
        assertTrue(deleted.adjustmentVoucherId != null)
        assertEquals(2.0, deleted.deletedQuantity, 0.001)
        assertEquals(0.0, deleted.remainingQuantity, 0.001)
        assertEquals(0.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)
        assertTrue(repository.getSerialsList(warehouseId, itemId).isEmpty())
        assertTrue(repository.getExcludedSerialsList(warehouseId, itemId).isEmpty())
        assertTrue(
            repository.getCombinedStockStream().first().warehouseItemStocks.none {
                it.warehouseId == warehouseId && it.itemId == itemId
            }
        )

        // Re-activating the tombstoned item after permanent deletion must start at zero.
        val restoredBalance = repository.restoreRemovedWarehouseItem(warehouseId, itemId)
        assertTrue(restoredBalance != null)
        assertEquals(0.0, restoredBalance!!, 0.001)
        assertEquals(0.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)

        repository.adjustWarehouseStock(
            warehouseId = warehouseId,
            itemId = itemId,
            newQuantity = 1.0,
            reasonNote = "إضافة رصيد جديد بعد الحذف"
        )
        val freshRows = repository.ensureSerialUnitsForStock(
            warehouseId = warehouseId,
            itemId = itemId,
            expectedCount = 1
        ).records
        assertEquals(1, freshRows.size)
        assertTrue(freshRows.none { fresh -> original.any { old -> old.id == fresh.id } })
        assertEquals("", freshRows.single().serialNumber)
        assertEquals("", freshRows.single().notes)
        assertEquals("موجود", freshRows.single().status)
        assertEquals(1.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)
    }


    @Test
    fun ammunitionReceiptsAndEditsUseQuantityBatchesNotOneRowPerRound() = runBlocking {
        val warehouseId = repository.insertWarehouse(
            Warehouse(name = "مخزن الذخائر", managerName = "أمين الذخائر")
        )
        val itemId = repository.insertItem(
            Item(
                name = "ذخيرة اختبار",
                unit = "طلقة",
                category = "ذخائر",
                hasSerialNumbers = false
            )
        )
        repository.insertSerialSubUnit("الكتيبة الأولى")

        repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "AMMO-IN-001",
                voucherType = VoucherType.INWARD,
                destinationWarehouseId = warehouseId,
                supplierName = "مورد الذخائر"
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "ذخيرة اختبار",
                    itemUnit = "طلقة",
                    quantity = 1200.0,
                    singleQuantity = 1200.0,
                    serialSubUnit = "الكتيبة الأولى"
                )
            )
        )

        val afterReceipt = repository.getSerialsList(warehouseId, itemId)
        assertEquals("التوريد يجب أن ينشئ دفعة واحدة مهما كانت الكمية", 1, afterReceipt.size)
        assertEquals(1200, afterReceipt.single().quantity)
        assertEquals(1200, repository.getAmmunitionSubUnitCount(warehouseId, itemId, "الكتيبة الأولى"))

        val increase = repository.increaseAmmunitionSubUnitCount(
            warehouseId = warehouseId,
            itemId = itemId,
            subUnit = "الكتيبة الأولى",
            additionalUnits = 25,
            reasonNote = "زيادة اختبار"
        )
        assertEquals(1, increase.second.size)
        assertEquals(25, increase.second.single().quantity)

        val decrease = repository.deleteAmmunitionSubUnitUnitsAndReduceStock(
            warehouseId = warehouseId,
            itemId = itemId,
            subUnit = "الكتيبة الأولى",
            unitsToRemove = 10,
            reasonNote = "تخفيض اختبار"
        )
        assertTrue(decrease.deletedRecords.isEmpty())
        assertEquals(1, decrease.changedRecords.size)
        assertEquals(15, decrease.changedRecords.single().quantity)
        assertEquals(1215, repository.getAmmunitionSubUnitCount(warehouseId, itemId, "الكتيبة الأولى"))

        val disbursementId = repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "AMMO-OUT-001",
                voucherType = VoucherType.DISBURSEMENT,
                sourceWarehouseId = warehouseId,
                beneficiaryName = "الوحدة المستفيدة",
                disburserName = "أمين الذخائر"
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "ذخيرة اختبار",
                    itemUnit = "طلقة",
                    quantity = 1000.0,
                    singleQuantity = 1000.0,
                    serialSubUnit = "الكتيبة الأولى"
                )
            )
        )

        val activeAfterDisbursement = repository.getSerialsList(warehouseId, itemId)
        assertEquals(215, activeAfterDisbursement.sumOf { it.quantity })
        assertEquals(215.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)

        repository.deleteVoucher(disbursementId)
        val restored = repository.getSerialsList(warehouseId, itemId)
        assertEquals(1215, restored.sumOf { it.quantity })
        assertEquals(1215.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)
    }


    @Test
    fun ammunitionTransferMovesOnlyRequestedBatchQuantityAndCancellationRestoresIt() = runBlocking {
        val sourceId = repository.insertWarehouse(Warehouse(name = "مخزن مصدر الذخائر"))
        val destinationId = repository.insertWarehouse(Warehouse(name = "مخزن مستلم الذخائر"))
        val itemId = repository.insertItem(
            Item(
                name = "ذخيرة تحويل",
                unit = "طلقة",
                category = "ذخائر",
                hasSerialNumbers = false
            )
        )
        repository.insertSerialSubUnit("الكتيبة الثانية")

        repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "AMMO-IN-TR-001",
                voucherType = VoucherType.INWARD,
                destinationWarehouseId = sourceId,
                supplierName = "مورد"
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "ذخيرة تحويل",
                    itemUnit = "طلقة",
                    quantity = 100.0,
                    singleQuantity = 100.0,
                    serialSubUnit = "الكتيبة الثانية"
                )
            )
        )

        val transferId = repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "AMMO-TR-001",
                voucherType = VoucherType.TRANSFER,
                sourceWarehouseId = sourceId,
                destinationWarehouseId = destinationId
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "ذخيرة تحويل",
                    itemUnit = "طلقة",
                    quantity = 60.0,
                    singleQuantity = 60.0,
                    serialSubUnit = "الكتيبة الثانية"
                )
            )
        )

        assertEquals(40, repository.getAmmunitionSubUnitCount(sourceId, itemId, "الكتيبة الثانية"))
        assertEquals(60, repository.getAmmunitionSubUnitCount(destinationId, itemId, "الكتيبة الثانية"))
        assertEquals(40.0, repository.getWarehouseItemStockQty(sourceId, itemId), 0.001)
        assertEquals(60.0, repository.getWarehouseItemStockQty(destinationId, itemId), 0.001)

        repository.deleteVoucher(transferId)

        assertEquals(100, repository.getAmmunitionSubUnitCount(sourceId, itemId, "الكتيبة الثانية"))
        assertEquals(0, repository.getAmmunitionSubUnitCount(destinationId, itemId, "الكتيبة الثانية"))
        assertEquals(100.0, repository.getWarehouseItemStockQty(sourceId, itemId), 0.001)
        assertEquals(0.0, repository.getWarehouseItemStockQty(destinationId, itemId), 0.001)
    }

}
