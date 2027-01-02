package com.example.data.cloud

enum class DeviceRole {
    MAIN,
    SUB
}

data class WarehousePermission(
    val warehouseId: Long,
    val canView: Boolean = true,
    val canInward: Boolean = false,
    val canDisburse: Boolean = false,
    val canTransfer: Boolean = false, // Legacy compatibility only; the transfer permission is disabled.
    val canExcludeSerialUnits: Boolean = false,
    val canRestoreExcludedItems: Boolean = false,
    val canDeleteExcludedItems: Boolean = false,
    val canRestoreDeletedItems: Boolean = false,
    val canDeleteDeletedItems: Boolean = false,
    val canRestoreDeletedExcludedItems: Boolean = false,
    val canDeleteDeletedExcludedItems: Boolean = false,
    val canAdjust: Boolean = false,
    val canReports: Boolean = false,
    val canEdit: Boolean = false,
    val canEditInventory: Boolean = canEdit,
    val canDeleteItem: Boolean = canEdit,
    // Voucher history actions belong to the selected warehouse, never to global device permissions.
    val canEditIssueVoucher: Boolean = false,
    val canDeleteIssueVoucher: Boolean = false,
    val canEditSupplyVoucher: Boolean = false,
    val canDeleteSupplyVoucher: Boolean = false,
    val canAddItem: Boolean = false,
    val canDeleteWarehouse: Boolean = false,
    val canAddPersonnel: Boolean = false,
    val canEditPersonnelArming: Boolean = false,
    val canCorrectPersonnelExcel: Boolean = false,
    val canCorrectPersonnelArmingExcel: Boolean = false,
    val canSavePersonnelReports: Boolean = false,
    val canSavePersonnelArmingReports: Boolean = false,
    val restrictItemCategories: Boolean = false,
    val visibleItemCategories: List<String> = emptyList(),
    val restrictPersonnelMainUnits: Boolean = false,
    val visiblePersonnelMainUnits: List<String> = emptyList(),
    val showPersonnelStatusInCards: Boolean = true,
    val showPersonnelNotesInCards: Boolean = true,
    val showPersonnelStatusInReports: Boolean = true,
    val showPersonnelNotesInReports: Boolean = true,
    val showPersonnelArmedStatusInCards: Boolean = true,
    val showPersonnelWeaponNumberInCards: Boolean = true,
    val showPersonnelWeaponNoteInCards: Boolean = true,
    val showPersonnelArmedStatusInEditor: Boolean = true,
    val showPersonnelWeaponNumberInEditor: Boolean = true,
    val showPersonnelWeaponNoteInEditor: Boolean = true,
    val showPersonnelArmedStatusInReports: Boolean = true,
    val showPersonnelWeaponNumberInReports: Boolean = true,
    val showPersonnelWeaponNoteInReports: Boolean = true,
    val showPersonnelOutsideRateOnDashboard: Boolean = true,
    val showPersonnelHomeOnlyToggle: Boolean = true,
    val canViewPrivateReportTemplates: Boolean = false,
    val canViewPersonnelDetailedModel: Boolean = false,
    val canTransferMainOwnership: Boolean = false,
    val canManageSubDevicePermissions: Boolean = false,
    // If enabled, every inventory/personnel mutation on the sub-device requires validated internet.
    val requireInternetForModifications: Boolean = false,
    // Categories this delegated manager is allowed to grant to other sub-users.
    val manageableItemCategories: List<String> = emptyList(),
    // Explicit sub-users selected by the owner for this delegate to administer.
    val manageableSubUserIds: List<String> = emptyList()
)


/**
 * Every warehouse action grant requires warehouse visibility. Older permission
 * profiles could retain an action flag after canView was cleared, leaving the
 * action looking granted in the owner profile but unusable on the linked device.
 * Treat an explicit action grant as also granting the required visibility.
 */
fun WarehousePermission.withVisibilityForGrantedActions(): WarehousePermission {
    val hasActionGrant = canInward || canDisburse || canTransfer || canExcludeSerialUnits ||
        canRestoreExcludedItems || canDeleteExcludedItems || canRestoreDeletedItems ||
        canDeleteDeletedItems || canRestoreDeletedExcludedItems || canDeleteDeletedExcludedItems ||
        canAdjust || canReports || canEdit || canEditInventory || canDeleteItem || canAddItem ||
        canEditIssueVoucher || canDeleteIssueVoucher || canEditSupplyVoucher || canDeleteSupplyVoucher ||
        canDeleteWarehouse || canAddPersonnel || canEditPersonnelArming || canCorrectPersonnelExcel ||
        canCorrectPersonnelArmingExcel || canSavePersonnelReports || canSavePersonnelArmingReports ||
        canViewPrivateReportTemplates || canViewPersonnelDetailedModel || canTransferMainOwnership || canManageSubDevicePermissions
    return if (canView || !hasActionGrant) this else copy(canView = true)
}

data class DevicePermissions(
    val isMainDevice: Boolean = true,
    // Restrictive defaults: a secondary device must receive explicit grants from its main device.
    val canAddItems: Boolean = false,
    val canImportItemUnits: Boolean = false,
    val canInward: Boolean = false,
    val canDisburse: Boolean = false,
    val canEditDelete: Boolean = false, // Legacy compatibility for older paired devices
    val canEditInventory: Boolean = canEditDelete,
    val canDeleteItem: Boolean = canEditDelete,
    val canEditIssueVoucher: Boolean = canEditDelete,
    val canDeleteIssueVoucher: Boolean = canEditDelete,
    val canEditSupplyVoucher: Boolean = canEditDelete,
    val canDeleteSupplyVoucher: Boolean = canEditDelete,
    val canEditCatalogItems: Boolean = false,
    val canManageUnitsAndCategories: Boolean = false,
    val isKicked: Boolean = false,
    val canBackup: Boolean = false,
    val canViewAllWarehouses: Boolean = false,
    val warehousePermissions: List<WarehousePermission> = emptyList(),
    val requireInternetForModifications: Boolean = false
) {
    val isReadOnly: Boolean
        get() = !isMainDevice && !isKicked && !canAddItems && !canImportItemUnits && !canInward && !canDisburse && !canEditDelete && !canEditInventory && !canDeleteItem && !canEditIssueVoucher && !canDeleteIssueVoucher && !canEditSupplyVoucher && !canDeleteSupplyVoucher && !canEditCatalogItems && !canManageUnitsAndCategories &&
            warehousePermissions.none {
                it.canInward || it.canDisburse || it.canExcludeSerialUnits ||
                    it.canRestoreExcludedItems || it.canDeleteExcludedItems ||
                    it.canRestoreDeletedItems || it.canDeleteDeletedItems ||
                    it.canRestoreDeletedExcludedItems || it.canDeleteDeletedExcludedItems || it.canAdjust ||
                    it.canEdit || it.canEditInventory || it.canDeleteItem || it.canAddItem ||
                    it.canEditIssueVoucher || it.canDeleteIssueVoucher ||
                    it.canEditSupplyVoucher || it.canDeleteSupplyVoucher ||
                    it.canDeleteWarehouse || it.canAddPersonnel || it.canEditPersonnelArming ||
                    it.canCorrectPersonnelExcel || it.canCorrectPersonnelArmingExcel ||
                    it.canSavePersonnelReports || it.canSavePersonnelArmingReports ||
                    it.canViewPrivateReportTemplates || it.canViewPersonnelDetailedModel ||
                    it.restrictItemCategories || it.restrictPersonnelMainUnits || it.canTransferMainOwnership || it.canManageSubDevicePermissions
            }
}

data class LinkedSubDevice(
    val id: String,
    val deviceName: String,
    val passwordSalt: String,
    val passwordHash: String,
    val sessionToken: String,
    val boundInstallationId: String = "",
    val isClaimed: Boolean = false,
    val isKicked: Boolean = false,
    val wasUnlinked: Boolean = false,
    val canAddItems: Boolean = false,
    val canImportItemUnits: Boolean = false,
    val canInward: Boolean = false,
    val canDisburse: Boolean = false,
    val canEditDelete: Boolean = false, // Legacy compatibility for older paired devices
    val canEditInventory: Boolean = canEditDelete,
    val canDeleteItem: Boolean = canEditDelete,
    val canEditIssueVoucher: Boolean = canEditDelete,
    val canDeleteIssueVoucher: Boolean = canEditDelete,
    val canEditSupplyVoucher: Boolean = canEditDelete,
    val canDeleteSupplyVoucher: Boolean = canEditDelete,
    val canEditCatalogItems: Boolean = false,
    val canManageUnitsAndCategories: Boolean = false,
    val canBackup: Boolean = false,
    val canViewAllWarehouses: Boolean = false,
    val warehousePermissions: List<WarehousePermission> = emptyList(),
    val requireInternetForModifications: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastSeenAt: Long = 0L
) {
    fun toPermissions(): DevicePermissions {
        return if (isKicked) {
            DevicePermissions(
                isMainDevice = false,
                canAddItems = false,
                canImportItemUnits = false,
                canInward = false,
                canDisburse = false,
                canEditDelete = false,
                canEditInventory = false, canDeleteItem = false,
                canEditIssueVoucher = false, canDeleteIssueVoucher = false,
                canEditSupplyVoucher = false, canDeleteSupplyVoucher = false,
                canEditCatalogItems = false,
                canManageUnitsAndCategories = false,
                isKicked = true,
                canBackup = false,
                canViewAllWarehouses = false,
                warehousePermissions = emptyList(),
                requireInternetForModifications = false
            )
        } else {
            DevicePermissions(
                isMainDevice = false,
                canAddItems = canAddItems,
                canImportItemUnits = canImportItemUnits,
                canInward = canInward,
                canDisburse = canDisburse,
                canEditDelete = canEditDelete,
                canEditInventory = canEditInventory, canDeleteItem = canDeleteItem,
                canEditIssueVoucher = canEditIssueVoucher, canDeleteIssueVoucher = canDeleteIssueVoucher,
                canEditSupplyVoucher = canEditSupplyVoucher, canDeleteSupplyVoucher = canDeleteSupplyVoucher,
                canEditCatalogItems = canEditCatalogItems,
                canManageUnitsAndCategories = canManageUnitsAndCategories,
                isKicked = false,
                canBackup = canBackup,
                canViewAllWarehouses = canViewAllWarehouses,
                warehousePermissions = warehousePermissions.map { it.withVisibilityForGrantedActions() },
                requireInternetForModifications = requireInternetForModifications
            )
        }
    }
}

data class ManagedSubDeviceMember(
    val userId: String,
    val displayName: String,
    val email: String,
    val isCurrentUser: Boolean = false,
    val canAddItems: Boolean = false,
    val canImportItemUnits: Boolean = false,
    val canEditDelete: Boolean = false,
    val canDeleteItem: Boolean = false,
    val canEditCatalogItems: Boolean = false,
    val canManageUnitsAndCategories: Boolean = false,
    val canBackup: Boolean = false,
    val requireInternetForModifications: Boolean = false,
    val warehousePermissions: List<WarehousePermission>
)

data class CreatedDeviceCredentials(
    val deviceSlotId: String,
    val deviceName: String,
    val workspaceCode: String,
    val hostAddress: String,
    val plainPassword: String
)

data class DiscoveredMainDevice(
    val serviceName: String,
    val workspaceCode: String,
    val hostAddress: String,
    val orgName: String = ""
)

data class LocalServerStatus(
    val isRunning: Boolean = false,
    val port: Int = 8765,
    val hostAddresses: List<String> = emptyList(),
    val workspaceCode: String = "",
    val errorMessage: String? = null
) {
    val primaryAddress: String
        get() = hostAddresses.firstOrNull()?.let { "$it:$port" } ?: "127.0.0.1:$port"
}

data class SyncSnapshotResult(
    val workspaceCode: String,
    val orgName: String,
    val permissions: DevicePermissions,
    val isKicked: Boolean,
    val syncVersion: Long,
    val entities: List<CloudEntityRecord>,
    val auditLogs: List<com.example.data.model.OperationAuditLog> = emptyList()
)

data class PairingResult(
    val workspaceCode: String,
    val orgName: String,
    val deviceSlotId: String,
    val deviceName: String,
    val sessionToken: String,
    val permissions: DevicePermissions,
    val syncVersion: Long,
    val entities: List<CloudEntityRecord>,
    val auditLogs: List<com.example.data.model.OperationAuditLog> = emptyList()
)

data class CloudEntityRecord(
    val id: String = "",
    val workspaceId: String = "",
    val entityType: String = "",
    val localId: Long = 0L,
    val payload: Map<String, Any?> = emptyMap(),
    val updatedByUid: String = "",
    val isDeleted: Boolean = false
)

data class CloudEntityUpsert(
    val docId: String,
    val entityType: String,
    val localId: Long,
    val payload: Map<String, Any?>,
    val isDeleted: Boolean = false
)
