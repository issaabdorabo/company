package com.example.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudEntityRecord
import com.example.data.database.AppDatabase
import com.example.data.model.Item
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class CloudRecoveryOfflineTest {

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
    fun reapprovedSubDevice_fullOwnerRestoreRemovesStaleLocalItemsAndWarehouses() = runBlocking {
        repository.insertWarehouse(Warehouse(id = 990L, name = "مخزن محلي قديم"))
        repository.insertItem(Item(id = 990L, name = "صنف محذوف من الرئيسي"))

        val ownerSnapshot = listOf(
            CloudEntityRecord(
                id = "warehouse_1",
                workspaceId = "ws_1",
                entityType = "warehouse",
                localId = 1L,
                payload = mapOf("id" to 1L, "name" to "مخزن الرئيسي")
            ),
            CloudEntityRecord(
                id = "item_10",
                workspaceId = "ws_1",
                entityType = "item",
                localId = 10L,
                payload = mapOf("id" to 10L, "name" to "الصنف الحالي")
            )
        )

        val result = repository.replaceDatabaseFromCloudEntitiesSafely(ownerSnapshot)

        assertTrue(result.isSuccess)
        assertEquals(listOf(1L), repository.allWarehouses.first().map { it.id })
        assertEquals(listOf(10L), repository.allItems.first().map { it.id })
    }

    @Test
    fun cloudItemDeletionTombstoneWinsOverStaleScopedItemCopies() = runBlocking {
        repository.insertWarehouse(Warehouse(id = 1L, name = "مخزن الرئيسي"))
        repository.insertItem(Item(id = 10L, name = "صنف محذوف سابقاً"))

        repository.mergeDatabaseFromCloudEntities(
            listOf(
                // Older snapshots may contain one live copy for each warehouse.
                CloudEntityRecord(
                    id = "item_10",
                    workspaceId = "ws_1",
                    entityType = "item",
                    localId = 10L,
                    payload = mapOf("id" to 10L, "name" to "نسخة قديمة")
                ),
                CloudEntityRecord(
                    id = "item_10",
                    workspaceId = "ws_1",
                    entityType = "item",
                    localId = 10L,
                    payload = mapOf("id" to 10L),
                    isDeleted = true
                )
            )
        )

        // A single global tombstone must suppress every stale scoped copy.
        assertTrue(repository.allItems.first().none { it.id == 10L })
    }

    @Test
    fun replaceDatabaseFromCloudEntitiesSafely_restoresFullWorkspaceAndSerialStatesWithoutErrors() = runBlocking {
        val cloudRecords = listOf(
            CloudEntityRecord(
                id = "warehouse_1",
                workspaceId = "ws_1",
                entityType = "warehouse",
                localId = 1L,
                payload = mapOf(
                    "id" to 1L,
                    "name" to "المستودع الرئيسي",
                    "managerName" to "عيسى عبدربه"
                )
            ),
            CloudEntityRecord(
                id = "item_10",
                workspaceId = "ws_1",
                entityType = "item",
                localId = 10L,
                payload = mapOf(
                    "id" to "10", // String coercion resilience
                    "name" to "طابعة شبكة",
                    "unit" to "حبة",
                    "packageUnit" to "صندوق",
                    "unitsPerPackage" to 2,
                    "minStockLevel" to 1.0
                )
            ),
            CloudEntityRecord(
                id = "voucher_100",
                workspaceId = "ws_1",
                entityType = "voucher",
                localId = 100L,
                payload = mapOf(
                    "id" to 100L,
                    "voucherNumber" to "IN-100",
                    "voucherType" to VoucherType.INWARD.name,
                    "destinationWarehouseId" to 1L
                )
            ),
            CloudEntityRecord(
                id = "vitem_101",
                workspaceId = "ws_1",
                entityType = "voucher_item",
                localId = 101L,
                payload = mapOf(
                    "id" to 101L,
                    "voucherId" to 100L,
                    "itemId" to 10L,
                    "itemName" to "طابعة شبكة",
                    "quantity" to 3.0,
                    "singleQuantity" to 3.0
                )
            ),
            CloudEntityRecord(
                id = "voucher_200",
                workspaceId = "ws_1",
                entityType = "voucher",
                localId = 200L,
                payload = mapOf(
                    "id" to 200L,
                    "voucherNumber" to "OUT-200",
                    "voucherType" to VoucherType.DISBURSEMENT.name,
                    "sourceWarehouseId" to 1L,
                    "beneficiaryName" to "الإدارة العامة"
                )
            ),
            CloudEntityRecord(
                id = "vitem_201",
                workspaceId = "ws_1",
                entityType = "voucher_item",
                localId = 201L,
                payload = mapOf(
                    "id" to 201L,
                    "voucherId" to 200L,
                    "itemId" to 10L,
                    "itemName" to "طابعة شبكة",
                    "quantity" to 1.0,
                    "singleQuantity" to 1.0,
                    "sourceSerialRecordId" to 501L,
                    "sourceUnitIndex" to 1
                )
            ),
            CloudEntityRecord(
                id = "serial_501",
                workspaceId = "ws_1",
                entityType = "serial",
                localId = 501L,
                payload = mapOf(
                    "id" to 501L,
                    "warehouseId" to 1L,
                    "itemId" to 10L,
                    "unitIndex" to 1,
                    "serialNumber" to "PRN-001",
                    "status" to "موجود",
                    "notes" to "مصروفة",
                    "disbursedVoucherId" to 200L
                )
            ),
            CloudEntityRecord(
                id = "serial_502",
                workspaceId = "ws_1",
                entityType = "serial",
                localId = 502L,
                payload = mapOf(
                    "id" to 502L,
                    "warehouseId" to 1L,
                    "itemId" to 10L,
                    "unitIndex" to 2,
                    "serialNumber" to "PRN-002",
                    "status" to "موجود",
                    "notes" to "متاحة بالمخزن",
                    "disbursedVoucherId" to null
                )
            ),
            // Corrupted / invalid record with id <= 0 should be safely ignored
            CloudEntityRecord(
                id = "item_bad",
                workspaceId = "ws_1",
                entityType = "item",
                localId = 0L,
                payload = mapOf("id" to 0L, "name" to "")
            )
        )

        val result = repository.replaceDatabaseFromCloudEntitiesSafely(cloudRecords)
        assertTrue(result.isSuccess)
        val summary = result.getOrNull()
        assertNotNull(summary)
        assertEquals(1, summary!!.warehouses)
        assertEquals(1, summary.items)
        assertEquals(2, summary.vouchers)
        assertEquals(2, summary.serials)

        val activeSerials = repository.getSerialsList(1L, 10L)
        assertEquals(1, activeSerials.size)
        assertEquals("PRN-002", activeSerials.first().serialNumber)

        val snapshot = repository.getCombinedStockStream().first()
        val stock = snapshot.warehouseItemStocks.first { it.warehouseId == 1L && it.itemId == 10L }.currentStock
        assertEquals(2.0, stock, 0.001)
    }

    @Test
    fun createAndRenameLocalAndCloudBackupSnapshot_preservesEmailAndUpdatesName() = runBlocking {
        val warehouseId = repository.insertWarehouse(
            com.example.data.model.Warehouse(name = "مخزن الاختبار", managerName = "أحمد")
        )
        assertTrue(warehouseId > 0L)

        val localBackup = repository.createBackup(name = "نسخة_أولية")
        assertEquals("نسخة_أولية", localBackup.name)

        repository.renameBackup(localBackup.id, "نسخة_معدلة")
        val updatedList = repository.allBackups.first()
        assertEquals("نسخة_معدلة", updatedList.first { it.id == localBackup.id }.name)

        val cloudSnapshot = repository.buildCloudBackupSnapshot(
            name = "سحابة_يدوية",
            accountEmail = "user@example.com"
        )
        assertTrue(cloudSnapshot.isCloud)
        assertEquals("user@example.com", cloudSnapshot.cloudAccount)
        assertTrue(cloudSnapshot.backupJson.contains("user@example.com"))
        assertTrue(cloudSnapshot.backupJson.contains("مخزن الاختبار"))

        // Clear warehouse via direct DAO or replace restore and verify snapshot restores cleanly
        val ok = repository.restoreBackupReplacingExisting(cloudSnapshot.backupJson)
        assertTrue(ok)
        val restoredWarehouses = repository.allWarehouses.first()
        assertTrue(restoredWarehouses.any { it.name == "مخزن الاختبار" })
    }

    @Test
    fun backupRestore_preservesEachWarehouseBalanceAndSerialMetadataForLocalAndCloud() = runBlocking {
        val firstWarehouseId = repository.insertWarehouse(Warehouse(name = "مخزن آ"))
        val secondWarehouseId = repository.insertWarehouse(Warehouse(name = "مخزن ب"))
        val itemId = repository.insertItem(
            Item(
                name = "آلية اختبار",
                category = "آليات",
                hasSerialNumbers = true,
                fuelType = "ديزل",
                fuelTankCapacity = 70.0
            )
        )

        repository.adjustWarehouseStock(firstWarehouseId, itemId, 6.0, "رصيد أول مخزن")
        repository.adjustWarehouseStock(secondWarehouseId, itemId, 3.0, "رصيد ثاني مخزن")
        repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = secondWarehouseId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "TRUCK-001",
                    status = "عاطل",
                    statusDate = "2026/12/04",
                    fuelTypeOverride = "بترول",
                    fuelTankCapacityOverride = 85.0
                )
            )
        )

        val localBackup = repository.createBackup("نسخة محلية شاملة")
        val localJson = JSONObject(localBackup.backupJson)
        assertTrue(localJson.has("warehouseStockBalances"))
        assertTrue(localJson.getJSONArray("warehouseStockBalances").length() >= 2)

        assertTrue(repository.restoreBackupReplacingExisting(localBackup.backupJson))
        assertEquals(6.0, repository.getWarehouseItemStockQty(firstWarehouseId, itemId), 0.001)
        assertEquals(3.0, repository.getWarehouseItemStockQty(secondWarehouseId, itemId), 0.001)

        val localSerial = repository.getSerialsList(secondWarehouseId, itemId).single()
        assertEquals("2026/12/04", localSerial.statusDate)
        assertEquals("بترول", localSerial.fuelTypeOverride)
        assertEquals(85.0, localSerial.fuelTankCapacityOverride!!, 0.001)

        val cloudBackup = repository.buildCloudBackupSnapshot("نسخة سحابية شاملة", "owner@example.com")
        assertTrue(repository.restoreBackupReplacingExisting(cloudBackup.backupJson))
        assertEquals(6.0, repository.getWarehouseItemStockQty(firstWarehouseId, itemId), 0.001)
        assertEquals(3.0, repository.getWarehouseItemStockQty(secondWarehouseId, itemId), 0.001)
        val cloudSerial = repository.getSerialsList(secondWarehouseId, itemId).single()
        assertEquals("2026/12/04", cloudSerial.statusDate)
        assertEquals("بترول", cloudSerial.fuelTypeOverride)
        assertEquals(85.0, cloudSerial.fuelTankCapacityOverride!!, 0.001)
    }

    @Test
    fun failedReplacingRestore_rollsBackClearingAndKeepsExistingWorkspace() = runBlocking {
        repository.insertWarehouse(Warehouse(name = "مخزن النسخة"))
        val sourceBackup = repository.createBackup(name = "نسخة اختبار")
        repository.insertWarehouse(Warehouse(name = "المخزن الحالي"))

        val invalidPayload = JSONObject(sourceBackup.backupJson).apply {
            put("items", JSONArray().put(JSONObject().put("id", 987L)))
        }.toString()

        assertTrue(!repository.restoreBackupReplacingExisting(invalidPayload))

        val namesAfterFailure = repository.allWarehouses.first().map { it.name }.toSet()
        assertTrue(namesAfterFailure.contains("مخزن النسخة"))
        assertTrue(namesAfterFailure.contains("المخزن الحالي"))
    }

    @Test
    fun userPreferences_recordCloudBackupSuccess_persistsEmailNameAndLastSyncedTimestamp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = com.example.data.preferences.UserPreferencesManager(context)
        val ts = 1763480000000L

        prefs.recordCloudBackupSuccess(
            email = "warehouse.admin@gmail.com",
            backupName = "نسخة_الشهر",
            timestampMillis = ts
        )

        assertEquals("warehouse.admin@gmail.com", prefs.lastCloudBackupEmailFlow.first())
        assertEquals("نسخة_الشهر", prefs.lastCloudBackupNameFlow.first())
        assertEquals(ts, prefs.lastCloudBackupAtFlow.first())
    }

    @Test
    fun userPreferences_savedCloudEmails_deduplicatesAndOrdersMostRecentFirst() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = com.example.data.preferences.UserPreferencesManager(context)

        prefs.saveLastCloudEmail("first@gmail.com")
        prefs.rememberSavedCloudEmail("second@gmail.com")
        prefs.saveLastCloudEmail("FIRST@gmail.com")

        val list = prefs.savedCloudEmailsFlow.first()
        assertEquals(1, list.count { it.equals("first@gmail.com", ignoreCase = true) })
        assertEquals("FIRST@gmail.com", list[0])
        assertEquals("second@gmail.com", list[1])
        assertEquals("FIRST@gmail.com", prefs.lastCloudBackupEmailFlow.first())
    }

    @Test
    fun userPreferences_verifiedGoogleEmail_savesAndClearsCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = com.example.data.preferences.UserPreferencesManager(context)

        prefs.setVerifiedGoogleEmail("verified.user@gmail.com")
        assertEquals("verified.user@gmail.com", prefs.verifiedGoogleEmailFlow.first())

        prefs.clearVerifiedGoogleEmail()
        assertEquals("", prefs.verifiedGoogleEmailFlow.first())
    }



    @Test
    fun saveSerialsAndReturn_persistsChangedSerialNumberAcrossReload() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن الأرقام"))
        val itemId = repository.insertItem(Item(name = "مولد تسلسلي", hasSerialNumbers = true))
        val original = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "GEN-OLD"
                )
            )
        ).single()

        repository.saveSerialsAndReturn(listOf(original.copy(serialNumber = "GEN-NEW")))

        val reloaded = repository.getSerialsList(warehouseId, itemId).single()
        assertEquals(original.id, reloaded.id)
        assertEquals("GEN-NEW", reloaded.serialNumber)
    }

    @Test
    fun localAndCloudBackups_restoreWarehouseItemMembershipAfterLaterRemoval() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن استعادة الصنف"))
        val itemId = repository.insertItem(Item(name = "صنف قابل للاستعادة"))
        repository.addItemDirectlyToWarehouse(warehouseId, itemId, 4.0)

        val localBackup = repository.createBackup("نسخة قبل الحذف")
        val savedMemberships = JSONObject(localBackup.backupJson).getJSONArray("warehouseItemMemberships")
        assertTrue((0 until savedMemberships.length()).any {
            val row = savedMemberships.getJSONObject(it)
            row.optLong("warehouseId") == warehouseId && row.optLong("itemId") == itemId
        })

        repository.removeItemFromWarehouse(warehouseId, itemId)
        assertTrue(repository.getCombinedStockStream().first().warehouseItemStocks.none {
            it.warehouseId == warehouseId && it.itemId == itemId
        })

        assertTrue(repository.restoreBackupReplacingExisting(localBackup.backupJson))
        var restoredRows = repository.getCombinedStockStream().first().warehouseItemStocks
        assertTrue(restoredRows.any { it.warehouseId == warehouseId && it.itemId == itemId })
        assertEquals(4.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)

        val cloudBackup = repository.buildCloudBackupSnapshot("نسخة سحابية قبل الحذف", "owner@example.com")
        repository.removeItemFromWarehouse(warehouseId, itemId)
        assertTrue(repository.getCombinedStockStream().first().warehouseItemStocks.none {
            it.warehouseId == warehouseId && it.itemId == itemId
        })

        assertTrue(repository.restoreBackupReplacingExisting(cloudBackup.backupJson))
        restoredRows = repository.getCombinedStockStream().first().warehouseItemStocks
        assertTrue(restoredRows.any { it.warehouseId == warehouseId && it.itemId == itemId })
        assertEquals(4.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)
    }


    @Test
    fun perWarehouseBackupSnapshot_restoresIndependentItemMembershipsAndExactBalances() = runBlocking {
        val firstWarehouseId = repository.insertWarehouse(Warehouse(name = "مخزن المحركات"))
        val secondWarehouseId = repository.insertWarehouse(Warehouse(name = "مخزن القطع"))
        val engineId = repository.insertItem(Item(name = "محرك ديزل"))
        val filterId = repository.insertItem(Item(name = "فلتر زيت"))
        val tireId = repository.insertItem(Item(name = "إطار"))

        repository.addItemDirectlyToWarehouse(firstWarehouseId, engineId, 11.0)
        repository.addItemDirectlyToWarehouse(firstWarehouseId, filterId, 5.0)
        repository.addItemDirectlyToWarehouse(secondWarehouseId, engineId, 7.0)
        repository.addItemDirectlyToWarehouse(secondWarehouseId, tireId, 4.0)

        val localBackup = repository.createBackup("نسخة مستقلة لكل مخزن")
        val localJson = JSONObject(localBackup.backupJson)
        val snapshots = localJson.getJSONArray("warehouseInventorySnapshots")
        assertEquals(2, snapshots.length())
        assertEquals(6, localJson.getJSONArray("warehouseStockBalances").length())

        fun rowForWarehouse(warehouseId: Long): JSONObject {
            for (i in 0 until snapshots.length()) {
                val row = snapshots.getJSONObject(i)
                if (row.optLong("warehouseId") == warehouseId) return row
            }
            throw AssertionError("لم يتم حفظ مخزن رقم $warehouseId في النسخة")
        }

        fun isVisible(warehouseId: Long, itemId: Long): Boolean {
            val rows = rowForWarehouse(warehouseId).getJSONArray("items")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.optLong("itemId") == itemId) return row.optBoolean("isVisible")
            }
            throw AssertionError("لم يتم حفظ الصنف رقم $itemId في المخزن رقم $warehouseId")
        }

        assertTrue(isVisible(firstWarehouseId, engineId))
        assertTrue(isVisible(firstWarehouseId, filterId))
        assertTrue(!isVisible(firstWarehouseId, tireId))
        assertTrue(isVisible(secondWarehouseId, engineId))
        assertTrue(isVisible(secondWarehouseId, tireId))
        assertTrue(!isVisible(secondWarehouseId, filterId))

        val snapshotOnlyLocalBackup = JSONObject(localBackup.backupJson).apply {
            remove("warehouseStockBalances")
            remove("adjustments")
        }.toString()

        repository.removeItemFromWarehouse(firstWarehouseId, engineId)
        repository.removeItemFromWarehouse(firstWarehouseId, filterId)
        repository.removeItemFromWarehouse(secondWarehouseId, engineId)
        repository.removeItemFromWarehouse(secondWarehouseId, tireId)

        assertTrue(repository.restoreBackupReplacingExisting(snapshotOnlyLocalBackup))
        var snapshot = repository.getCombinedStockStream().first()
        val firstVisible = snapshot.warehouseItemStocks.filter { it.warehouseId == firstWarehouseId }.map { it.itemId }.toSet()
        val secondVisible = snapshot.warehouseItemStocks.filter { it.warehouseId == secondWarehouseId }.map { it.itemId }.toSet()
        assertTrue(engineId in firstVisible && filterId in firstVisible)
        assertTrue(engineId in secondVisible && tireId in secondVisible)
        assertEquals(11.0, repository.getWarehouseItemStockQty(firstWarehouseId, engineId), 0.001)
        assertEquals(5.0, repository.getWarehouseItemStockQty(firstWarehouseId, filterId), 0.001)
        assertEquals(7.0, repository.getWarehouseItemStockQty(secondWarehouseId, engineId), 0.001)
        assertEquals(4.0, repository.getWarehouseItemStockQty(secondWarehouseId, tireId), 0.001)

        val cloudBackup = repository.buildCloudBackupSnapshot("نسخة سحابية مستقلة لكل مخزن", "owner@example.com")
        val snapshotOnlyCloudBackup = JSONObject(cloudBackup.backupJson).apply {
            remove("warehouseStockBalances")
            remove("adjustments")
        }.toString()
        repository.removeItemFromWarehouse(firstWarehouseId, engineId)
        repository.removeItemFromWarehouse(firstWarehouseId, filterId)
        repository.removeItemFromWarehouse(secondWarehouseId, engineId)
        repository.removeItemFromWarehouse(secondWarehouseId, tireId)

        assertTrue(repository.restoreBackupReplacingExisting(snapshotOnlyCloudBackup))
        snapshot = repository.getCombinedStockStream().first()
        val cloudFirstVisible = snapshot.warehouseItemStocks.filter { it.warehouseId == firstWarehouseId }.map { it.itemId }.toSet()
        val cloudSecondVisible = snapshot.warehouseItemStocks.filter { it.warehouseId == secondWarehouseId }.map { it.itemId }.toSet()
        assertTrue(engineId in cloudFirstVisible && filterId in cloudFirstVisible)
        assertTrue(engineId in cloudSecondVisible && tireId in cloudSecondVisible)
        assertEquals(11.0, repository.getWarehouseItemStockQty(firstWarehouseId, engineId), 0.001)
        assertEquals(5.0, repository.getWarehouseItemStockQty(firstWarehouseId, filterId), 0.001)
        assertEquals(7.0, repository.getWarehouseItemStockQty(secondWarehouseId, engineId), 0.001)
        assertEquals(4.0, repository.getWarehouseItemStockQty(secondWarehouseId, tireId), 0.001)
    }


    @Test
    fun backupSet_restoresOneWarehouseAtATimeAndPreservesOtherWarehouseBalances() = runBlocking {
        val sourceWarehouse = repository.insertWarehouse(Warehouse(name = "مخزن الميكانيكا"))
        val otherWarehouse = repository.insertWarehouse(Warehouse(name = "مخزن الكهرباء"))
        val itemId = repository.insertItem(Item(name = "مضخة مياه", minStockLevel = 3.0))

        repository.addItemDirectlyToWarehouse(sourceWarehouse, itemId, 5.0)
        repository.addItemDirectlyToWarehouse(otherWarehouse, itemId, 2.0)

        val parts = repository.createBackupSet("نسخة المخازن")
        assertEquals(3, parts.size)
        assertTrue(parts.all { it.timestamp == parts.first().timestamp })

        val warehouseParts = parts.map { JSONObject(it.backupJson) }
            .filter { it.optString("backupPartType") == "WAREHOUSE" }
        val catalogPart = parts.map { JSONObject(it.backupJson) }
            .first { it.optString("backupPartType") == "CATALOG_OPERATIONS" }
        assertEquals(2, warehouseParts.size)
        assertTrue(warehouseParts.all {
            it.optString("backupSetId") == catalogPart.optString("backupSetId") &&
                it.optLong("backupSetTimestamp") == catalogPart.optLong("backupSetTimestamp")
        })

        val sourcePart = parts.first {
            val json = JSONObject(it.backupJson)
            json.optString("backupPartType") == "WAREHOUSE" &&
                json.optLong("backupWarehouseId") == sourceWarehouse
        }
        repository.removeItemFromWarehouse(sourceWarehouse, itemId)
        repository.removeItemFromWarehouse(otherWarehouse, itemId)
        repository.addItemDirectlyToWarehouse(sourceWarehouse, itemId, 9.0)
        repository.addItemDirectlyToWarehouse(otherWarehouse, itemId, 8.0)
        // Re-adding a hidden item now restores its old balance instead of
        // overwriting it with the dialog's initial quantity. Change the
        // unrelated warehouse through a real stock adjustment so this test
        // still verifies that restoring one warehouse preserves the other.
        repository.adjustWarehouseStock(
            warehouseId = otherWarehouse,
            itemId = itemId,
            newQuantity = 8.0,
            reasonNote = "تغيير رصيد المخزن الآخر بعد النسخة"
        )

        assertTrue(repository.restoreBackupReplacingExisting(sourcePart.backupJson))
        assertEquals(5.0, repository.getWarehouseItemStockQty(sourceWarehouse, itemId), 0.001)
        assertEquals(8.0, repository.getWarehouseItemStockQty(otherWarehouse, itemId), 0.001)

        assertTrue(repository.restoreBackupReplacingExisting(catalogPart.toString()))
        assertEquals(5.0, repository.getWarehouseItemStockQty(sourceWarehouse, itemId), 0.001)
        assertEquals(8.0, repository.getWarehouseItemStockQty(otherWarehouse, itemId), 0.001)
    }

    @Test
    fun backupSetRestore_selectedPartRestoresAllWarehousesAsOneCompleteSnapshot() = runBlocking {
        val firstWarehouse = repository.insertWarehouse(Warehouse(name = "مخزن النسخة الأول"))
        val secondWarehouse = repository.insertWarehouse(Warehouse(name = "مخزن النسخة الثاني"))
        val itemId = repository.insertItem(Item(name = "مولد احتياطي", minStockLevel = 2.0))
        repository.addItemDirectlyToWarehouse(firstWarehouse, itemId, 6.0)
        repository.addItemDirectlyToWarehouse(secondWarehouse, itemId, 3.0)

        val parts = repository.createBackupSet("نسخة كاملة")
        assertEquals(3, parts.size)
        val selectedPart = parts.first { JSONObject(it.backupJson).optString("backupPartType") == "WAREHOUSE" }

        repository.removeItemFromWarehouse(firstWarehouse, itemId)
        repository.removeItemFromWarehouse(secondWarehouse, itemId)
        val extraWarehouse = repository.insertWarehouse(Warehouse(name = "مخزن أُضيف بعد النسخة"))
        val extraItem = repository.insertItem(Item(name = "صنف أُضيف بعد النسخة"))
        repository.addItemDirectlyToWarehouse(extraWarehouse, extraItem, 9.0)

        // The user selects one part; the repository must reassemble every part
        // sharing its set ID/timestamp and replace the whole database atomically.
        assertTrue(
            repository.restoreBackupSetReplacingExisting(
                parts.reversed().map { it.backupJson }
            )
        )

        assertEquals(6.0, repository.getWarehouseItemStockQty(firstWarehouse, itemId), 0.001)
        assertEquals(3.0, repository.getWarehouseItemStockQty(secondWarehouse, itemId), 0.001)
        val restoredWarehouses = repository.allWarehouses.first().map { it.id }.toSet()
        assertEquals(setOf(firstWarehouse, secondWarehouse), restoredWarehouses)
        assertTrue(repository.allItems.first().none { it.id == extraItem })

        // A missing part must not partially restore or clear the current database.
        repository.addItemDirectlyToWarehouse(firstWarehouse, itemId, 8.0)
        val beforeIncompleteRestore = repository.getWarehouseItemStockQty(firstWarehouse, itemId)
        assertTrue(!repository.restoreBackupSetReplacingExisting(parts.dropLast(1).map { it.backupJson }))
        assertEquals(beforeIncompleteRestore, repository.getWarehouseItemStockQty(firstWarehouse, itemId), 0.001)
        assertTrue(selectedPart.backupJson.isNotBlank())
    }

    @Test
    fun serialEdits_saveAndReloadPreservesEveryEditableField() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن وحدات الاختبار"))
        val itemId = repository.insertItem(
            Item(
                name = "مولد ديزل",
                hasSerialNumbers = true,
                category = "آليات",
                fuelType = "ديزل",
                fuelTankCapacity = 90.0
            )
        )
        repository.addItemDirectlyToWarehouse(warehouseId, itemId, 1.0)

        val initial = repository.saveSerialsAndReturn(
            listOf(ItemUnitSerialRecord(warehouseId = warehouseId, itemId = itemId, unitIndex = 1))
        ).single()
        val edited = initial.copy(
            serialNumber = "GEN-UPDATED-01",
            subUnit = "المحرك",
            status = "عاطل",
            statusDate = "2026/12/05",
            fuelTypeOverride = "بترول",
            fuelTankCapacityOverride = 75.5,
            notes = "تم تعديل جميع التفاصيل"
        )

        val saved = repository.saveSerialsAndReturn(listOf(edited)).single()
        val reloaded = repository.getSerialsList(warehouseId, itemId).single()

        assertEquals(saved.id, reloaded.id)
        assertEquals("GEN-UPDATED-01", reloaded.serialNumber)
        assertEquals("المحرك", reloaded.subUnit)
        assertEquals("عاطل", reloaded.status)
        assertEquals("2026/12/05", reloaded.statusDate)
        assertEquals("بترول", reloaded.fuelTypeOverride)
        assertEquals(75.5, reloaded.fuelTankCapacityOverride ?: 0.0, 0.001)
        assertEquals("تم تعديل جميع التفاصيل", reloaded.notes)
    }

    @Test
    fun deletingSelectedSerialUnitsAlsoReducesOnlyTheirWarehouseBalance() = runBlocking {
        val warehouseId = repository.insertWarehouse(Warehouse(name = "مخزن حذف الوحدات"))
        val itemId = repository.insertItem(Item(name = "آلية اختبار", hasSerialNumbers = true))
        repository.addItemDirectlyToWarehouse(warehouseId, itemId, 2.0)
        val saved = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 1,
                    serialNumber = "UNIT-DELETE-1",
                    subUnit = "المحرك",
                    status = "عاطل",
                    statusDate = "2026/12/05",
                    fuelTypeOverride = "ديزل",
                    fuelTankCapacityOverride = 80.0,
                    notes = "سجل يجب حذفه"
                ),
                ItemUnitSerialRecord(
                    warehouseId = warehouseId,
                    itemId = itemId,
                    unitIndex = 2,
                    serialNumber = "UNIT-KEEP-2",
                    subUnit = "المولد",
                    status = "موجود",
                    notes = "يبقى في المخزن"
                )
            )
        )

        val (deletedRecords, adjustmentId) = repository.deleteSerialUnitsAndReduceStock(
            warehouseId = warehouseId,
            itemId = itemId,
            serialRecordIds = setOf(saved.first().id),
            reasonNote = "حذف وحدة محددة من اختبار",
            actorName = "اختبار",
            actorDeviceName = "جهاز الاختبار"
        )

        assertEquals(1, deletedRecords.size)
        assertEquals(saved.first().id, deletedRecords.single().id)
        assertEquals("UNIT-DELETE-1", deletedRecords.single().serialNumber)
        assertNotNull(adjustmentId)
        assertEquals(1.0, repository.getWarehouseItemStockQty(warehouseId, itemId), 0.001)
        val remaining = repository.getSerialsList(warehouseId, itemId)
        assertEquals(1, remaining.size)
        assertEquals("UNIT-KEEP-2", remaining.single().serialNumber)
        assertEquals("يبقى في المخزن", remaining.single().notes)
    }

    @Test
    fun transferVoucher_movesWholeSerialRecordToDestinationAndDeleteRestoresIt() = runBlocking {
        val sourceWarehouse = repository.insertWarehouse(Warehouse(name = "مخزن المصدر"))
        val destinationWarehouse = repository.insertWarehouse(Warehouse(name = "مخزن الوجهة"))
        val itemId = repository.insertItem(
            Item(name = "مولد كهربائي", hasSerialNumbers = true, category = "آليات")
        )
        repository.addItemDirectlyToWarehouse(sourceWarehouse, itemId, 1.0)

        val savedSerial = repository.saveSerialsAndReturn(
            listOf(
                ItemUnitSerialRecord(
                    warehouseId = sourceWarehouse,
                    itemId = itemId,
                    unitIndex = 4,
                    serialNumber = "GEN-004",
                    subUnit = "المحرك",
                    status = "عاطل",
                    statusDate = "2026-12-01",
                    fuelTypeOverride = "ديزل",
                    fuelTankCapacityOverride = 85.0,
                    notes = "يحتاج فحص"
                )
            )
        ).single()

        val transferId = repository.saveVoucherWithItems(
            Voucher(
                voucherNumber = "TR-TEST-004",
                voucherType = VoucherType.TRANSFER,
                date = System.currentTimeMillis() + 5_000L,
                sourceWarehouseId = sourceWarehouse,
                destinationWarehouseId = destinationWarehouse,
                createdAt = System.currentTimeMillis() + 5_000L
            ),
            listOf(
                VoucherItem(
                    voucherId = 0L,
                    itemId = itemId,
                    itemName = "مولد كهربائي",
                    quantity = 1.0,
                    singleQuantity = 1.0,
                    sourceSerialRecordId = savedSerial.id,
                    sourceUnitIndex = savedSerial.unitIndex,
                    serialNumber = savedSerial.serialNumber,
                    itemStatus = savedSerial.status,
                    notes = savedSerial.notes
                )
            )
        )

        assertEquals(0.0, repository.getWarehouseItemStockQty(sourceWarehouse, itemId), 0.001)
        assertEquals(1.0, repository.getWarehouseItemStockQty(destinationWarehouse, itemId), 0.001)
        assertTrue(repository.getSerialsList(sourceWarehouse, itemId).none { it.id == savedSerial.id })
        val movedSerial = repository.getSerialsList(destinationWarehouse, itemId).single()
        assertEquals(savedSerial.id, movedSerial.id)
        assertEquals(savedSerial.serialNumber, movedSerial.serialNumber)
        assertEquals(savedSerial.subUnit, movedSerial.subUnit)
        assertEquals(savedSerial.status, movedSerial.status)
        assertEquals(savedSerial.statusDate, movedSerial.statusDate)
        assertEquals(savedSerial.fuelTypeOverride, movedSerial.fuelTypeOverride)
        assertEquals(savedSerial.fuelTankCapacityOverride, movedSerial.fuelTankCapacityOverride)
        assertEquals(savedSerial.notes, movedSerial.notes)

        repository.deleteVoucher(transferId)
        assertEquals(1.0, repository.getWarehouseItemStockQty(sourceWarehouse, itemId), 0.001)
        assertEquals(0.0, repository.getWarehouseItemStockQty(destinationWarehouse, itemId), 0.001)
        val restoredSerial = repository.getSerialsList(sourceWarehouse, itemId).single()
        assertEquals(savedSerial.id, restoredSerial.id)
        // The hidden identity is stable; the visible ordinal is compacted after return.
        assertEquals(1, restoredSerial.unitIndex)
        assertEquals(savedSerial.statusDate, restoredSerial.statusDate)
        assertEquals(savedSerial.fuelTankCapacityOverride, restoredSerial.fuelTankCapacityOverride)
    }

}
