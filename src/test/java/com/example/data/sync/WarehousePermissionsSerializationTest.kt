package com.example.data.sync

import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.WarehousePermission
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class WarehousePermissionsSerializationTest {

    @Test
    fun everyWarehouseGrantSurvivesLocalSyncRoundTrip() {
        val grant = WarehousePermission(
            warehouseId = 42L,
            canView = true,
            canInward = true,
            canDisburse = true,
            canTransfer = false,
            canExcludeSerialUnits = true,
            canRestoreExcludedItems = true,
            canDeleteExcludedItems = true,
            canRestoreDeletedItems = true,
            canDeleteDeletedItems = true,
            canRestoreDeletedExcludedItems = true,
            canDeleteDeletedExcludedItems = true,
            canAdjust = true,
            canReports = true,
            canEdit = true,
            canEditInventory = true,
            canDeleteItem = true,
            canEditIssueVoucher = true,
            canDeleteIssueVoucher = true,
            canEditSupplyVoucher = true,
            canDeleteSupplyVoucher = true,
            canAddItem = true,
            canDeleteWarehouse = true,
            canAddPersonnel = true,
            canEditPersonnelArming = true,
            canCorrectPersonnelExcel = true,
            canCorrectPersonnelArmingExcel = true,
            canSavePersonnelReports = true,
            canSavePersonnelArmingReports = true,
            restrictItemCategories = true,
            visibleItemCategories = listOf("الآليات", "الذخائر"),
            restrictPersonnelMainUnits = true,
            visiblePersonnelMainUnits = listOf("الوحدة الأولى"),
            showPersonnelStatusInCards = false,
            showPersonnelNotesInCards = false,
            showPersonnelStatusInReports = false,
            showPersonnelNotesInReports = false,
            showPersonnelArmedStatusInCards = false,
            showPersonnelWeaponNumberInCards = false,
            showPersonnelWeaponNoteInCards = false,
            showPersonnelArmedStatusInEditor = false,
            showPersonnelWeaponNumberInEditor = false,
            showPersonnelWeaponNoteInEditor = false,
            showPersonnelArmedStatusInReports = false,
            showPersonnelWeaponNumberInReports = false,
            showPersonnelWeaponNoteInReports = false,
            showPersonnelOutsideRateOnDashboard = false,
            showPersonnelHomeOnlyToggle = false,
            canViewPrivateReportTemplates = true,
            canViewPersonnelDetailedModel = true,
            canTransferMainOwnership = true
        )
        val permissions = DevicePermissions(
            isMainDevice = false,
            canAddItems = true,
            canImportItemUnits = true,
            canInward = false,
            canDisburse = true,
            canEditDelete = false,
            canEditInventory = true,
            canDeleteItem = true,
            canEditIssueVoucher = false,
            canDeleteIssueVoucher = false,
            canEditSupplyVoucher = false,
            canDeleteSupplyVoucher = false,
            canEditCatalogItems = true,
            canManageUnitsAndCategories = true,
            isKicked = false,
            canBackup = true,
            canViewAllWarehouses = false,
            warehousePermissions = listOf(grant)
        )

        val restored = LocalSyncJson.permissionsFromJson(
            LocalSyncJson.permissionsToJson(permissions)
        )

        assertEquals(permissions, restored)
    }
}
