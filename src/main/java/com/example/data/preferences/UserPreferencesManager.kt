package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.DeviceRole
import com.example.data.cloud.LinkedSubDevice
import com.example.data.cloud.WarehousePermission
import com.example.ui.theme.AppTheme
import com.example.util.SecurityUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_settings")

data class SavedReportTemplate(
    val name: String,
    val payload: String,
    val updatedAt: Long
)

data class SavedReportArchive(
    val id: String,
    val name: String,
    val categoryKey: String,
    val month: Int,
    val year: Int,
    val payload: String,
    val updatedAt: Long,
    val isComparison: Boolean = false
)

class UserPreferencesManager(private val context: Context) {
    companion object {
        val KEY_THEME = stringPreferencesKey("app_theme")
        val KEY_USER_NAME = stringPreferencesKey("user_name")
        val KEY_ORG_NAME = stringPreferencesKey("organization_name")
        val KEY_SUPABASE_USER_ID = stringPreferencesKey("supabase_user_id")
        val KEY_SUPABASE_WORKSPACE_ID = stringPreferencesKey("supabase_workspace_id")
        val KEY_SUPABASE_DEVICE_ID = stringPreferencesKey("supabase_device_id")
        val KEY_IMPORTED_HISTORY_DEVICE_ID = stringPreferencesKey("imported_history_device_id")
        val KEY_IMPORTED_SNAPSHOT_DEVICE_ID = stringPreferencesKey("imported_snapshot_device_id")
        val KEY_PENDING_WORKSPACE_RESTORE = booleanPreferencesKey("pending_workspace_restore")

        // Direct Multi-Device Sync & Pairing Keys (No Google Auth / No Fingerprint)
        val KEY_INSTALLATION_ID = stringPreferencesKey("installation_id")
        val KEY_DEVICE_ROLE = stringPreferencesKey("device_role")
        val KEY_WORKSPACE_CODE = stringPreferencesKey("workspace_code")
        val KEY_MAIN_HOST_URL = stringPreferencesKey("main_host_url")
        val KEY_SUB_SESSION_TOKEN = stringPreferencesKey("sub_session_token")
        val KEY_DEVICE_SLOT_ID = stringPreferencesKey("device_slot_id")
        val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        val KEY_LINKED_DEVICES_JSON = stringPreferencesKey("linked_devices_json")
        val KEY_SYNC_REVISION = longPreferencesKey("sync_revision")
        val KEY_LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val KEY_LAST_APPLIED_REVISION = longPreferencesKey("last_applied_revision")

        val KEY_PERM_ADD_ITEMS = booleanPreferencesKey("perm_add_items")
        val KEY_PERM_IMPORT_ITEM_UNITS = booleanPreferencesKey("perm_import_item_units")
        val KEY_PERM_INWARD = booleanPreferencesKey("perm_inward")
        val KEY_PERM_DISBURSE = booleanPreferencesKey("perm_disburse")
        val KEY_PERM_EDIT_DELETE = booleanPreferencesKey("perm_edit_delete")
        val KEY_PERM_EDIT_INVENTORY = booleanPreferencesKey("perm_edit_inventory")
        val KEY_PERM_DELETE_ITEM = booleanPreferencesKey("perm_delete_item")
        val KEY_PERM_EDIT_ISSUE = booleanPreferencesKey("perm_edit_issue_voucher")
        val KEY_PERM_DELETE_ISSUE = booleanPreferencesKey("perm_delete_issue_voucher")
        val KEY_PERM_EDIT_SUPPLY = booleanPreferencesKey("perm_edit_supply_voucher")
        val KEY_PERM_DELETE_SUPPLY = booleanPreferencesKey("perm_delete_supply_voucher")
        val KEY_PERM_EDIT_CATALOG_ITEMS = booleanPreferencesKey("perm_edit_catalog_items")
        val KEY_PERM_MANAGE_UNITS_AND_CATEGORIES = booleanPreferencesKey("perm_manage_units_and_categories")
        val KEY_PERM_BACKUP = booleanPreferencesKey("perm_backup")
        val KEY_PERM_REQUIRE_INTERNET = booleanPreferencesKey("perm_require_internet")
        val KEY_CAN_VIEW_ALL_WAREHOUSES = booleanPreferencesKey("can_view_all_warehouses")
        val KEY_WAREHOUSE_PERMISSIONS_JSON = stringPreferencesKey("warehouse_permissions_json")
        val KEY_IS_KICKED = booleanPreferencesKey("is_kicked")
        val KEY_DEMO_INVENTORY_CLEANUP_V1 = booleanPreferencesKey("demo_inventory_cleanup_v1")
        // A fresh versioned readiness marker prevents older installations whose demo-cleanup
        // flag was already true from starting cloud sync before this version's DB preparation.
        val KEY_LOCAL_DATABASE_STARTUP_READY_V1 = booleanPreferencesKey("local_database_startup_ready_v1")

        val KEY_PAIRING_FAILED_ATTEMPTS = intPreferencesKey("pairing_failed_attempts")
        val KEY_PAIRING_LOCKED_UNTIL = longPreferencesKey("pairing_locked_until")

        // Cloud Backup Status & Verified Google Email Keys
        val KEY_VERIFIED_GOOGLE_EMAIL = stringPreferencesKey("verified_google_email")
        val KEY_LAST_CLOUD_BACKUP_AT = longPreferencesKey("last_cloud_backup_at")
        val KEY_LAST_CLOUD_BACKUP_EMAIL = stringPreferencesKey("last_cloud_backup_email")
        val KEY_LAST_CLOUD_BACKUP_NAME = stringPreferencesKey("last_cloud_backup_name")
        val KEY_AUTO_BACKUP_NEEDS_CONSENT = booleanPreferencesKey("auto_backup_needs_consent")
        val KEY_SAVED_CLOUD_EMAILS_JSON = stringPreferencesKey("saved_cloud_emails_json")
        val KEY_REPORT_TEMPLATES_JSON = stringPreferencesKey("report_templates_json")
        val KEY_SAVED_REPORT_ARCHIVES_JSON = stringPreferencesKey("saved_report_archives_json")
    }

    val themeFlow: Flow<AppTheme> = context.dataStore.data.map { prefs ->
        val name = prefs[KEY_THEME] ?: AppTheme.LIGHT.name
        try {
            AppTheme.valueOf(name)
        } catch (_: Exception) {
            AppTheme.LIGHT
        }
    }

    val userNameFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_USER_NAME] ?: "عيسى عبدربه"
    }

    val orgNameFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_ORG_NAME] ?: "المؤسسة العامة للتوريد والمخازن"
    }

    val deviceRoleFlow: Flow<DeviceRole> = context.dataStore.data.map { prefs ->
        val raw = prefs[KEY_DEVICE_ROLE] ?: DeviceRole.SUB.name
        try {
            DeviceRole.valueOf(raw)
        } catch (_: Exception) {
            DeviceRole.SUB
        }
    }

    val isMainDeviceFlow: Flow<Boolean> = deviceRoleFlow.map { it == DeviceRole.MAIN }

    val workspaceCodeFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_WORKSPACE_CODE] ?: ""
    }

    val mainHostUrlFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_MAIN_HOST_URL] ?: ""
    }

    val subSessionTokenFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_SUB_SESSION_TOKEN] ?: ""
    }

    val deviceSlotIdFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_DEVICE_SLOT_ID] ?: ""
    }

    val deviceNameFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_DEVICE_NAME] ?: ""
    }

    suspend fun setDeviceName(name: String) {
        val clean = name.trim()
        if (clean.isNotEmpty()) {
            context.dataStore.edit { prefs -> prefs[KEY_DEVICE_NAME] = clean }
        }
    }

    val syncRevisionFlow: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[KEY_SYNC_REVISION] ?: 1L
    }

    val lastSyncAtFlow: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_SYNC_AT] ?: 0L
    }

    val lastAppliedRevisionFlow: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_APPLIED_REVISION] ?: 0L
    }

    val pairingLockedUntilFlow: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[KEY_PAIRING_LOCKED_UNTIL] ?: 0L
    }

    val linkedSubDevicesFlow: Flow<List<LinkedSubDevice>> = context.dataStore.data.map { prefs ->
        parseLinkedSubDevices(prefs[KEY_LINKED_DEVICES_JSON] ?: "[]")
    }

    val verifiedGoogleEmailFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_VERIFIED_GOOGLE_EMAIL] ?: ""
    }

    val lastCloudBackupAtFlow: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_CLOUD_BACKUP_AT] ?: 0L
    }

    val lastCloudBackupEmailFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_CLOUD_BACKUP_EMAIL] ?: ""
    }

    val lastCloudBackupNameFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_CLOUD_BACKUP_NAME] ?: ""
    }

    val autoBackupNeedsConsentFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_AUTO_BACKUP_NEEDS_CONSENT] ?: false
    }

    val savedCloudEmailsFlow: Flow<List<String>> = context.dataStore.data.map { prefs ->
        parseSavedEmails(prefs[KEY_SAVED_CLOUD_EMAILS_JSON] ?: "[]")
    }

    val devicePermissionsFlow: Flow<DevicePermissions> = context.dataStore.data.map { prefs ->
        val role = try {
            DeviceRole.valueOf(prefs[KEY_DEVICE_ROLE] ?: DeviceRole.SUB.name)
        } catch (_: Exception) {
            DeviceRole.SUB
        }
        if (role == DeviceRole.MAIN) {
            DevicePermissions(
                isMainDevice = true,
                canAddItems = true,
                canImportItemUnits = true,
                canInward = true,
                canDisburse = true,
                canEditDelete = true,
                canManageUnitsAndCategories = true,
                isKicked = false,
                canBackup = true,
                canViewAllWarehouses = true
            )
        } else {
            val kicked = prefs[KEY_IS_KICKED] ?: false
            if (kicked) {
                DevicePermissions(
                    isMainDevice = false,
                    canAddItems = false,
                    canImportItemUnits = false,
                    canInward = false,
                    canDisburse = false,
                    canEditDelete = false,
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
                    canAddItems = prefs[KEY_PERM_ADD_ITEMS] ?: false,
                    canImportItemUnits = prefs[KEY_PERM_IMPORT_ITEM_UNITS] ?: false,
                    canInward = prefs[KEY_PERM_INWARD] ?: false,
                    canDisburse = prefs[KEY_PERM_DISBURSE] ?: false,
                    canEditDelete = prefs[KEY_PERM_EDIT_DELETE] ?: false,
                    canEditInventory = prefs[KEY_PERM_EDIT_INVENTORY] ?: (prefs[KEY_PERM_EDIT_DELETE] ?: false),
                    canDeleteItem = prefs[KEY_PERM_DELETE_ITEM] ?: (prefs[KEY_PERM_EDIT_DELETE] ?: false),
                    canEditIssueVoucher = prefs[KEY_PERM_EDIT_ISSUE] ?: (prefs[KEY_PERM_EDIT_DELETE] ?: false),
                    canDeleteIssueVoucher = prefs[KEY_PERM_DELETE_ISSUE] ?: (prefs[KEY_PERM_EDIT_DELETE] ?: false),
                    canEditSupplyVoucher = prefs[KEY_PERM_EDIT_SUPPLY] ?: (prefs[KEY_PERM_EDIT_DELETE] ?: false),
                    canDeleteSupplyVoucher = prefs[KEY_PERM_DELETE_SUPPLY] ?: (prefs[KEY_PERM_EDIT_DELETE] ?: false),
                    canEditCatalogItems = prefs[KEY_PERM_EDIT_CATALOG_ITEMS] ?: false,
                    canManageUnitsAndCategories = prefs[KEY_PERM_MANAGE_UNITS_AND_CATEGORIES] ?: (prefs[KEY_PERM_EDIT_DELETE] ?: false),
                    isKicked = false,
                    canBackup = prefs[KEY_PERM_BACKUP] ?: false,
                    canViewAllWarehouses = prefs[KEY_CAN_VIEW_ALL_WAREHOUSES] ?: false,
                    warehousePermissions = parseWarehousePermissions(prefs[KEY_WAREHOUSE_PERMISSIONS_JSON] ?: "[]"),
                    requireInternetForModifications = prefs[KEY_PERM_REQUIRE_INTERNET] ?: false
                )
            }
        }
    }

    suspend fun setTheme(theme: AppTheme) {
        context.dataStore.edit { prefs -> prefs[KEY_THEME] = theme.name }
    }

    suspend fun setUserName(name: String) {
        context.dataStore.edit { prefs -> prefs[KEY_USER_NAME] = name }
    }

    suspend fun setOrgName(name: String) {
        context.dataStore.edit { prefs -> prefs[KEY_ORG_NAME] = name }
    }

    suspend fun setVerifiedGoogleEmail(email: String) {
        val clean = email.trim()
        if (clean.isBlank()) return
        context.dataStore.edit { prefs ->
            prefs[KEY_VERIFIED_GOOGLE_EMAIL] = clean
            prefs[KEY_LAST_CLOUD_BACKUP_EMAIL] = clean
            val existing = parseSavedEmails(prefs[KEY_SAVED_CLOUD_EMAILS_JSON] ?: "[]")
            val updated = listOf(clean) + existing.filterNot { it.equals(clean, ignoreCase = true) }
            prefs[KEY_SAVED_CLOUD_EMAILS_JSON] = encodeSavedEmails(updated.take(10))
        }
    }

    suspend fun clearVerifiedGoogleEmail() {
        context.dataStore.edit { prefs ->
            prefs[KEY_VERIFIED_GOOGLE_EMAIL] = ""
        }
    }

    suspend fun saveLastCloudEmail(email: String) {
        val clean = email.trim()
        if (clean.isBlank()) return
        context.dataStore.edit { prefs ->
            prefs[KEY_LAST_CLOUD_BACKUP_EMAIL] = clean
            val existing = parseSavedEmails(prefs[KEY_SAVED_CLOUD_EMAILS_JSON] ?: "[]")
            val updated = listOf(clean) + existing.filterNot { it.equals(clean, ignoreCase = true) }
            prefs[KEY_SAVED_CLOUD_EMAILS_JSON] = encodeSavedEmails(updated.take(10))
        }
    }

    suspend fun rememberSavedCloudEmail(email: String) {
        val clean = email.trim()
        if (clean.isBlank()) return
        context.dataStore.edit { prefs ->
            val existing = parseSavedEmails(prefs[KEY_SAVED_CLOUD_EMAILS_JSON] ?: "[]")
            val updated = listOf(clean) + existing.filterNot { it.equals(clean, ignoreCase = true) }
            prefs[KEY_SAVED_CLOUD_EMAILS_JSON] = encodeSavedEmails(updated.take(10))
        }
    }

    suspend fun setAutoBackupNeedsConsent(required: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_AUTO_BACKUP_NEEDS_CONSENT] = required
        }
    }

    suspend fun recordCloudBackupSuccess(
        email: String,
        backupName: String,
        timestampMillis: Long = System.currentTimeMillis()
    ) {
        context.dataStore.edit { prefs ->
            val cleanEmail = email.trim()
            if (cleanEmail.isNotBlank()) {
                prefs[KEY_LAST_CLOUD_BACKUP_EMAIL] = cleanEmail
                val existing = parseSavedEmails(prefs[KEY_SAVED_CLOUD_EMAILS_JSON] ?: "[]")
                val updated = listOf(cleanEmail) + existing.filterNot { it.equals(cleanEmail, ignoreCase = true) }
                prefs[KEY_SAVED_CLOUD_EMAILS_JSON] = encodeSavedEmails(updated.take(10))
            }
            if (backupName.isNotBlank()) {
                prefs[KEY_LAST_CLOUD_BACKUP_NAME] = backupName.trim()
            }
            if (timestampMillis > 0L) {
                prefs[KEY_LAST_CLOUD_BACKUP_AT] = timestampMillis
            }
            prefs[KEY_AUTO_BACKUP_NEEDS_CONSENT] = false
        }
    }

    suspend fun hasCompletedDemoInventoryCleanup(): Boolean =
        context.dataStore.data.first()[KEY_DEMO_INVENTORY_CLEANUP_V1] ?: false

    suspend fun markDemoInventoryCleanupCompleted() {
        context.dataStore.edit { prefs ->
            prefs[KEY_DEMO_INVENTORY_CLEANUP_V1] = true
        }
    }

    suspend fun hasCompletedLocalDatabaseStartupPreparation(): Boolean =
        context.dataStore.data.first()[KEY_LOCAL_DATABASE_STARTUP_READY_V1] ?: false

    suspend fun markLocalDatabaseStartupPreparationCompleted() {
        context.dataStore.edit { prefs ->
            prefs[KEY_LOCAL_DATABASE_STARTUP_READY_V1] = true
        }
    }

    suspend fun saveSupabaseIdentity(userId: String, workspaceId: String, deviceId: String) {
        require(userId.isNotBlank() && workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "بيانات هوية Supabase غير مكتملة"
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_SUPABASE_USER_ID] = userId
            prefs[KEY_SUPABASE_WORKSPACE_ID] = workspaceId
            prefs[KEY_SUPABASE_DEVICE_ID] = deviceId
        }
    }

    suspend fun getSupabaseUserId(): String =
        context.dataStore.data.first()[KEY_SUPABASE_USER_ID].orEmpty()

    suspend fun getSupabaseWorkspaceId(): String =
        context.dataStore.data.first()[KEY_SUPABASE_WORKSPACE_ID].orEmpty()

    suspend fun getSupabaseDeviceId(): String =
        context.dataStore.data.first()[KEY_SUPABASE_DEVICE_ID].orEmpty()

    suspend fun hasImportedWorkspaceHistory(deviceId: String): Boolean {
        if (deviceId.isBlank()) return false
        return context.dataStore.data.first()[KEY_IMPORTED_HISTORY_DEVICE_ID] == deviceId
    }

    suspend fun markWorkspaceHistoryImported(deviceId: String) {
        if (deviceId.isBlank()) return
        context.dataStore.edit { prefs ->
            prefs[KEY_IMPORTED_HISTORY_DEVICE_ID] = deviceId
            prefs[KEY_PENDING_WORKSPACE_RESTORE] = false
        }
    }

    suspend fun hasImportedWorkspaceSnapshot(deviceId: String): Boolean {
        if (deviceId.isBlank()) return false
        return context.dataStore.data.first()[KEY_IMPORTED_SNAPSHOT_DEVICE_ID] == deviceId
    }

    suspend fun markWorkspaceSnapshotImported(deviceId: String) {
        if (deviceId.isBlank()) return
        context.dataStore.edit { prefs ->
            prefs[KEY_IMPORTED_SNAPSHOT_DEVICE_ID] = deviceId
        }
    }

    suspend fun isWorkspaceRestorePending(): Boolean =
        context.dataStore.data.first()[KEY_PENDING_WORKSPACE_RESTORE] == true

    /** Set only after a fresh join request; checking an already-approved request never resets it. */
    suspend fun markWorkspaceRestorePending() {
        context.dataStore.edit { prefs ->
            prefs[KEY_PENDING_WORKSPACE_RESTORE] = true
            prefs.remove(KEY_IMPORTED_HISTORY_DEVICE_ID)
            prefs.remove(KEY_IMPORTED_SNAPSHOT_DEVICE_ID)
        }
    }

    suspend fun clearWorkspaceRestorePending() {
        context.dataStore.edit { prefs -> prefs[KEY_PENDING_WORKSPACE_RESTORE] = false }
    }

    suspend fun clearImportedWorkspaceHistoryMarker() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_IMPORTED_HISTORY_DEVICE_ID)
            prefs.remove(KEY_IMPORTED_SNAPSHOT_DEVICE_ID)
        }
    }

    suspend fun clearSupabaseIdentity() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_SUPABASE_USER_ID)
            prefs.remove(KEY_SUPABASE_WORKSPACE_ID)
            prefs.remove(KEY_SUPABASE_DEVICE_ID)
            prefs.remove(KEY_IMPORTED_HISTORY_DEVICE_ID)
            prefs.remove(KEY_IMPORTED_SNAPSHOT_DEVICE_ID)
            prefs[KEY_PENDING_WORKSPACE_RESTORE] = false
        }
    }

    suspend fun getOrCreateInstallationId(): String {
        val current = context.dataStore.data.first()[KEY_INSTALLATION_ID]
        if (!current.isNullOrBlank()) return current
        val created = UUID.randomUUID().toString()
        context.dataStore.edit { prefs -> prefs[KEY_INSTALLATION_ID] = created }
        return created
    }

    suspend fun ensureWorkspaceCode(): String {
        val current = context.dataStore.data.first()[KEY_WORKSPACE_CODE]
        if (!current.isNullOrBlank()) return current
        val generated = SecurityUtils.generateWorkspaceCode()
        context.dataStore.edit { prefs -> prefs[KEY_WORKSPACE_CODE] = generated }
        return generated
    }

    suspend fun setCanonicalWorkspaceCode(workspaceId: String) {
        val clean = workspaceId.trim().uppercase()
        require(clean.isNotBlank()) { "معرّف مساحة العمل السحابية غير صالح" }
        context.dataStore.edit { prefs -> prefs[KEY_WORKSPACE_CODE] = clean }
    }

    suspend fun regenerateWorkspaceCode(): String {
        val generated = SecurityUtils.generateWorkspaceCode()
        context.dataStore.edit { prefs -> prefs[KEY_WORKSPACE_CODE] = generated }
        return generated
    }

    suspend fun setDeviceRole(role: DeviceRole) {
        context.dataStore.edit { prefs ->
            prefs[KEY_DEVICE_ROLE] = role.name
            if (role == DeviceRole.MAIN) {
                prefs[KEY_IS_KICKED] = false
                if (prefs[KEY_WORKSPACE_CODE].isNullOrBlank()) {
                    prefs[KEY_WORKSPACE_CODE] = SecurityUtils.generateWorkspaceCode()
                }
            }
        }
    }

    /**
     * Convert a device whose account has just become a workspace sub-user into the
     * cloud-linked SUB role without discarding its existing local warehouse data.
     */
    suspend fun switchMainToCloudSubDevice(workspaceId: String, deviceId: String) {
        require(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية مساحة العمل أو الجهاز غير مكتملة"
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_DEVICE_ROLE] = DeviceRole.SUB.name
            prefs[KEY_MAIN_HOST_URL] = "cloud://$workspaceId"
            prefs[KEY_WORKSPACE_CODE] = workspaceId
            prefs[KEY_DEVICE_SLOT_ID] = deviceId
            prefs[KEY_SUB_SESSION_TOKEN] = "SUPABASE_ACCOUNT"
            prefs[KEY_DEVICE_NAME] = prefs[KEY_DEVICE_NAME]?.ifBlank { "الجهاز الفرعي" } ?: "الجهاز الفرعي"
            prefs[KEY_IS_KICKED] = false
        }
    }

    suspend fun savePairedSubDevice(
        hostUrl: String,
        workspaceCode: String,
        deviceSlotId: String,
        deviceName: String,
        sessionToken: String,
        permissions: DevicePermissions,
        appliedRevision: Long
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_DEVICE_ROLE] = DeviceRole.SUB.name
            prefs[KEY_MAIN_HOST_URL] = hostUrl
            prefs[KEY_WORKSPACE_CODE] = workspaceCode
            prefs[KEY_DEVICE_SLOT_ID] = deviceSlotId
            prefs[KEY_DEVICE_NAME] = deviceName
            prefs[KEY_SUB_SESSION_TOKEN] = sessionToken
            prefs[KEY_PERM_ADD_ITEMS] = permissions.canAddItems
            prefs[KEY_PERM_IMPORT_ITEM_UNITS] = permissions.canImportItemUnits
            prefs[KEY_PERM_INWARD] = permissions.canInward
            prefs[KEY_PERM_DISBURSE] = permissions.canDisburse
            prefs[KEY_PERM_EDIT_DELETE] = permissions.canEditDelete
            prefs[KEY_PERM_EDIT_INVENTORY] = permissions.canEditInventory
            prefs[KEY_PERM_DELETE_ITEM] = permissions.canDeleteItem
            prefs[KEY_PERM_EDIT_ISSUE] = permissions.canEditIssueVoucher
            prefs[KEY_PERM_DELETE_ISSUE] = permissions.canDeleteIssueVoucher
            prefs[KEY_PERM_EDIT_SUPPLY] = permissions.canEditSupplyVoucher
            prefs[KEY_PERM_DELETE_SUPPLY] = permissions.canDeleteSupplyVoucher
            prefs[KEY_PERM_EDIT_CATALOG_ITEMS] = permissions.canEditCatalogItems
            prefs[KEY_PERM_MANAGE_UNITS_AND_CATEGORIES] = permissions.canManageUnitsAndCategories
            prefs[KEY_PERM_BACKUP] = permissions.canBackup
            prefs[KEY_PERM_REQUIRE_INTERNET] = permissions.requireInternetForModifications
            prefs[KEY_CAN_VIEW_ALL_WAREHOUSES] = permissions.canViewAllWarehouses
            prefs[KEY_WAREHOUSE_PERMISSIONS_JSON] = encodeWarehousePermissions(permissions.warehousePermissions)
            prefs[KEY_IS_KICKED] = false
            prefs[KEY_LAST_SYNC_AT] = System.currentTimeMillis()
            prefs[KEY_LAST_APPLIED_REVISION] = appliedRevision
            prefs[KEY_PAIRING_FAILED_ATTEMPTS] = 0
            prefs[KEY_PAIRING_LOCKED_UNTIL] = 0L
        }
    }

    suspend fun updateSubDevicePermissions(permissions: DevicePermissions) {
        context.dataStore.edit { prefs ->
            prefs[KEY_PERM_ADD_ITEMS] = permissions.canAddItems
            prefs[KEY_PERM_IMPORT_ITEM_UNITS] = permissions.canImportItemUnits
            prefs[KEY_PERM_INWARD] = permissions.canInward
            prefs[KEY_PERM_DISBURSE] = permissions.canDisburse
            prefs[KEY_PERM_EDIT_DELETE] = permissions.canEditDelete
            prefs[KEY_PERM_EDIT_INVENTORY] = permissions.canEditInventory
            prefs[KEY_PERM_DELETE_ITEM] = permissions.canDeleteItem
            prefs[KEY_PERM_EDIT_ISSUE] = permissions.canEditIssueVoucher
            prefs[KEY_PERM_DELETE_ISSUE] = permissions.canDeleteIssueVoucher
            prefs[KEY_PERM_EDIT_SUPPLY] = permissions.canEditSupplyVoucher
            prefs[KEY_PERM_DELETE_SUPPLY] = permissions.canDeleteSupplyVoucher
            prefs[KEY_PERM_EDIT_CATALOG_ITEMS] = permissions.canEditCatalogItems
            prefs[KEY_PERM_MANAGE_UNITS_AND_CATEGORIES] = permissions.canManageUnitsAndCategories
            prefs[KEY_PERM_BACKUP] = permissions.canBackup
            prefs[KEY_PERM_REQUIRE_INTERNET] = permissions.requireInternetForModifications
            prefs[KEY_CAN_VIEW_ALL_WAREHOUSES] = permissions.canViewAllWarehouses
            prefs[KEY_WAREHOUSE_PERMISSIONS_JSON] = encodeWarehousePermissions(permissions.warehousePermissions)
            prefs[KEY_IS_KICKED] = permissions.isKicked
            // A kicked Firestore member has its local session token cleared. Restore the
            // cloud-account marker only after the server confirms ACTIVE permissions.
            if (!permissions.isKicked && prefs[KEY_DEVICE_ROLE] == DeviceRole.SUB.name &&
                prefs[KEY_SUB_SESSION_TOKEN].isNullOrBlank()
            ) {
                prefs[KEY_SUB_SESSION_TOKEN] = "FIRESTORE_ACCOUNT"
            }
        }
    }

    suspend fun markSubDeviceKicked() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_IMPORTED_HISTORY_DEVICE_ID)
            prefs.remove(KEY_IMPORTED_SNAPSHOT_DEVICE_ID)
            prefs[KEY_PENDING_WORKSPACE_RESTORE] = false
            prefs[KEY_IS_KICKED] = true
            prefs[KEY_SUB_SESSION_TOKEN] = ""
            prefs[KEY_PERM_ADD_ITEMS] = false
            prefs[KEY_PERM_IMPORT_ITEM_UNITS] = false
            prefs[KEY_PERM_INWARD] = false
            prefs[KEY_PERM_DISBURSE] = false
            prefs[KEY_PERM_EDIT_DELETE] = false
            prefs[KEY_PERM_EDIT_INVENTORY] = false
            prefs[KEY_PERM_DELETE_ITEM] = false
            prefs[KEY_PERM_EDIT_ISSUE] = false
            prefs[KEY_PERM_DELETE_ISSUE] = false
            prefs[KEY_PERM_EDIT_SUPPLY] = false
            prefs[KEY_PERM_DELETE_SUPPLY] = false
            prefs[KEY_PERM_EDIT_CATALOG_ITEMS] = false
            prefs[KEY_PERM_MANAGE_UNITS_AND_CATEGORIES] = false
            prefs[KEY_PERM_BACKUP] = false
            prefs[KEY_PERM_REQUIRE_INTERNET] = false
            prefs[KEY_CAN_VIEW_ALL_WAREHOUSES] = false
            prefs[KEY_WAREHOUSE_PERMISSIONS_JSON] = "[]"
            prefs[KEY_LAST_APPLIED_REVISION] = 0L
        }
    }

    suspend fun markSubDeviceUnlinked() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_IMPORTED_HISTORY_DEVICE_ID)
            prefs.remove(KEY_IMPORTED_SNAPSHOT_DEVICE_ID)
            prefs[KEY_PENDING_WORKSPACE_RESTORE] = false
            // Keep this Firebase account in SUB mode after an unlink. The owner UID
            // is the only account allowed to become MAIN; retain workspace/slot identity
            // so this same account can submit a fresh join request later.
            prefs[KEY_DEVICE_ROLE] = DeviceRole.SUB.name
            prefs[KEY_MAIN_HOST_URL] = "cloud://${prefs[KEY_WORKSPACE_CODE].orEmpty()}"
            prefs[KEY_SUB_SESSION_TOKEN] = ""
            prefs[KEY_IS_KICKED] = false
            prefs[KEY_LAST_APPLIED_REVISION] = 0L
            prefs[KEY_PERM_ADD_ITEMS] = false
            prefs[KEY_PERM_IMPORT_ITEM_UNITS] = false
            prefs[KEY_PERM_INWARD] = false
            prefs[KEY_PERM_DISBURSE] = false
            prefs[KEY_PERM_EDIT_DELETE] = false
            prefs[KEY_PERM_EDIT_INVENTORY] = false
            prefs[KEY_PERM_DELETE_ITEM] = false
            prefs[KEY_PERM_EDIT_ISSUE] = false
            prefs[KEY_PERM_DELETE_ISSUE] = false
            prefs[KEY_PERM_EDIT_SUPPLY] = false
            prefs[KEY_PERM_DELETE_SUPPLY] = false
            prefs[KEY_PERM_EDIT_CATALOG_ITEMS] = false
            prefs[KEY_PERM_MANAGE_UNITS_AND_CATEGORIES] = false
            prefs[KEY_PERM_BACKUP] = false
            prefs[KEY_PERM_REQUIRE_INTERNET] = false
            prefs[KEY_CAN_VIEW_ALL_WAREHOUSES] = false
            prefs[KEY_WAREHOUSE_PERMISSIONS_JSON] = "[]"
        }
    }

    suspend fun clearSubPairingAndSwitchToMain() {
        context.dataStore.edit { prefs ->
            prefs[KEY_DEVICE_ROLE] = DeviceRole.MAIN.name
            prefs[KEY_MAIN_HOST_URL] = ""
            prefs[KEY_SUB_SESSION_TOKEN] = ""
            prefs[KEY_DEVICE_SLOT_ID] = ""
            prefs[KEY_DEVICE_NAME] = ""
            prefs[KEY_IS_KICKED] = false
            prefs[KEY_LAST_APPLIED_REVISION] = 0L
            if (prefs[KEY_WORKSPACE_CODE].isNullOrBlank()) {
                prefs[KEY_WORKSPACE_CODE] = SecurityUtils.generateWorkspaceCode()
            }
        }
    }

    suspend fun recordPairingFailure(): Pair<Int, Long> {
        var attemptsResult = 0
        var lockedUntilResult = 0L
        context.dataStore.edit { prefs ->
            val next = (prefs[KEY_PAIRING_FAILED_ATTEMPTS] ?: 0) + 1
            attemptsResult = next
            prefs[KEY_PAIRING_FAILED_ATTEMPTS] = next
            if (next >= 5) {
                lockedUntilResult = System.currentTimeMillis() + 60_000L
                prefs[KEY_PAIRING_LOCKED_UNTIL] = lockedUntilResult
                prefs[KEY_PAIRING_FAILED_ATTEMPTS] = 0
            }
        }
        return attemptsResult to lockedUntilResult
    }

    suspend fun resetPairingFailures() {
        context.dataStore.edit { prefs ->
            prefs[KEY_PAIRING_FAILED_ATTEMPTS] = 0
            prefs[KEY_PAIRING_LOCKED_UNTIL] = 0L
        }
    }

    suspend fun incrementSyncRevision(): Long {
        var nextRev = 1L
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_SYNC_REVISION] ?: 1L
            nextRev = current + 1L
            prefs[KEY_SYNC_REVISION] = nextRev
            prefs[KEY_LAST_SYNC_AT] = System.currentTimeMillis()
        }
        return nextRev
    }

    suspend fun updateLastSync(revision: Long) {
        context.dataStore.edit { prefs ->
            prefs[KEY_LAST_SYNC_AT] = System.currentTimeMillis()
            prefs[KEY_LAST_APPLIED_REVISION] = revision
        }
    }

    suspend fun saveLinkedSubDevices(devices: List<LinkedSubDevice>) {
        val arr = JSONArray()
        devices.forEach { d ->
            arr.put(
                JSONObject().apply {
                    put("id", d.id)
                    put("deviceName", d.deviceName)
                    put("passwordSalt", d.passwordSalt)
                    put("passwordHash", d.passwordHash)
                    put("sessionToken", d.sessionToken)
                    put("boundInstallationId", d.boundInstallationId)
                    put("isClaimed", d.isClaimed)
                    put("isKicked", d.isKicked)
                    put("wasUnlinked", d.wasUnlinked)
                    put("canAddItems", d.canAddItems)
                    put("canImportItemUnits", d.canImportItemUnits)
                    put("canInward", d.canInward)
                    put("canDisburse", d.canDisburse)
                    put("canEditDelete", d.canEditDelete)
                    put("canEditInventory", d.canEditInventory)
                    put("canDeleteItem", d.canDeleteItem)
                    put("canEditIssueVoucher", d.canEditIssueVoucher)
                    put("canDeleteIssueVoucher", d.canDeleteIssueVoucher)
                    put("canEditSupplyVoucher", d.canEditSupplyVoucher)
                    put("canDeleteSupplyVoucher", d.canDeleteSupplyVoucher)
                    put("canEditCatalogItems", d.canEditCatalogItems)
                    put("canManageUnitsAndCategories", d.canManageUnitsAndCategories)
                    put("canBackup", d.canBackup)
                    put("requireInternetForModifications", d.requireInternetForModifications)
                    put("canViewAllWarehouses", d.canViewAllWarehouses)
                    put("warehousePermissions", JSONArray().apply {
                        d.warehousePermissions.forEach { grant ->
                            put(JSONObject().apply {
                                put("warehouseId", grant.warehouseId)
                                put("canView", grant.canView)
                                put("canInward", grant.canInward)
                                put("canDisburse", grant.canDisburse)
                                put("canTransfer", false)
                                put("canExcludeSerialUnits", grant.canExcludeSerialUnits)
                                put("canAdjust", grant.canAdjust)
                                put("canReports", grant.canReports)
                                put("canEdit", grant.canEdit)
                                put("canEditInventory", grant.canEditInventory)
                                put("canDeleteItem", grant.canDeleteItem)
                                put("canAddItem", grant.canAddItem)
                                put("canDeleteWarehouse", grant.canDeleteWarehouse)
                put("canAddPersonnel", grant.canAddPersonnel)
                put("canEditPersonnelArming", grant.canEditPersonnelArming)
                put("canCorrectPersonnelExcel", grant.canCorrectPersonnelExcel)
                put("canCorrectPersonnelArmingExcel", grant.canCorrectPersonnelArmingExcel)
                put("canSavePersonnelReports", grant.canSavePersonnelReports)
                put("canSavePersonnelArmingReports", grant.canSavePersonnelArmingReports)
                                put("restrictItemCategories", grant.restrictItemCategories)
                                put("visibleItemCategories", JSONArray(grant.visibleItemCategories))
                                put("restrictPersonnelMainUnits", grant.restrictPersonnelMainUnits)
                                put("visiblePersonnelMainUnits", JSONArray(grant.visiblePersonnelMainUnits))
                put("canViewPrivateReportTemplates", grant.canViewPrivateReportTemplates)
                put("showPersonnelStatusInCards", grant.showPersonnelStatusInCards)
                put("showPersonnelNotesInCards", grant.showPersonnelNotesInCards)
                put("showPersonnelStatusInReports", grant.showPersonnelStatusInReports)
                put("showPersonnelNotesInReports", grant.showPersonnelNotesInReports)
                put("showPersonnelArmedStatusInCards", grant.showPersonnelArmedStatusInCards)
                put("showPersonnelWeaponNumberInCards", grant.showPersonnelWeaponNumberInCards)
                put("showPersonnelWeaponNoteInCards", grant.showPersonnelWeaponNoteInCards)
                put("showPersonnelArmedStatusInEditor", grant.showPersonnelArmedStatusInEditor)
                put("showPersonnelWeaponNumberInEditor", grant.showPersonnelWeaponNumberInEditor)
                put("showPersonnelWeaponNoteInEditor", grant.showPersonnelWeaponNoteInEditor)
                put("showPersonnelArmedStatusInReports", grant.showPersonnelArmedStatusInReports)
                put("showPersonnelWeaponNumberInReports", grant.showPersonnelWeaponNumberInReports)
                put("showPersonnelWeaponNoteInReports", grant.showPersonnelWeaponNoteInReports)
                put("showPersonnelOutsideRateOnDashboard", grant.showPersonnelOutsideRateOnDashboard)
                put("showPersonnelHomeOnlyToggle", grant.showPersonnelHomeOnlyToggle)
                put("canViewPersonnelDetailedModel", grant.canViewPersonnelDetailedModel)
                put("canTransferMainOwnership", grant.canTransferMainOwnership)
                put("canManageSubDevicePermissions", grant.canManageSubDevicePermissions)
                put("requireInternetForModifications", grant.requireInternetForModifications)
                put("manageableItemCategories", JSONArray(grant.manageableItemCategories))
                put("manageableSubUserIds", JSONArray(grant.manageableSubUserIds))
                            })
                        }
                    })
                    put("createdAt", d.createdAt)
                    put("updatedAt", d.updatedAt)
                    put("lastSeenAt", d.lastSeenAt)
                }
            )
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_LINKED_DEVICES_JSON] = arr.toString()
        }
    }

    suspend fun getLinkedSubDevicesSnapshot(): List<LinkedSubDevice> {
        val json = context.dataStore.data.first()[KEY_LINKED_DEVICES_JSON] ?: "[]"
        return parseLinkedSubDevices(json)
    }

    private fun parseLinkedSubDevices(json: String): List<LinkedSubDevice> {
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        LinkedSubDevice(
                            id = obj.optString("id"),
                            deviceName = obj.optString("deviceName"),
                            passwordSalt = obj.optString("passwordSalt"),
                            passwordHash = obj.optString("passwordHash"),
                            sessionToken = obj.optString("sessionToken"),
                            boundInstallationId = obj.optString("boundInstallationId"),
                            isClaimed = obj.optBoolean("isClaimed", false),
                            isKicked = obj.optBoolean("isKicked", false),
                            wasUnlinked = obj.optBoolean("wasUnlinked", false),
                            canAddItems = obj.optBoolean("canAddItems", false),
                            canImportItemUnits = obj.optBoolean("canImportItemUnits", false),
                            canInward = obj.optBoolean("canInward", false),
                            canDisburse = obj.optBoolean("canDisburse", false),
                            canEditDelete = obj.optBoolean("canEditDelete", false),
                            canEditInventory = obj.optBoolean("canEditInventory", obj.optBoolean("canEditDelete", false)),
                            canDeleteItem = obj.optBoolean("canDeleteItem", obj.optBoolean("canEditDelete", false)),
                            canEditIssueVoucher = obj.optBoolean("canEditIssueVoucher", obj.optBoolean("canEditDelete", false)),
                            canDeleteIssueVoucher = obj.optBoolean("canDeleteIssueVoucher", obj.optBoolean("canEditDelete", false)),
                            canEditSupplyVoucher = obj.optBoolean("canEditSupplyVoucher", obj.optBoolean("canEditDelete", false)),
                            canDeleteSupplyVoucher = obj.optBoolean("canDeleteSupplyVoucher", obj.optBoolean("canEditDelete", false)),
                            canEditCatalogItems = obj.optBoolean("canEditCatalogItems", false),
                            canManageUnitsAndCategories = obj.optBoolean("canManageUnitsAndCategories", obj.optBoolean("canEditDelete", false)),
                            canBackup = obj.optBoolean("canBackup", false),
                            requireInternetForModifications = obj.optBoolean("requireInternetForModifications", false),
                            canViewAllWarehouses = obj.optBoolean("canViewAllWarehouses", true),
                            warehousePermissions = parseWarehousePermissions(obj.optJSONArray("warehousePermissions")?.toString() ?: "[]"),
                            createdAt = obj.optLong("createdAt", 0L),
                            updatedAt = obj.optLong("updatedAt", 0L),
                            lastSeenAt = obj.optLong("lastSeenAt", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeWarehousePermissions(grants: List<WarehousePermission>): String {
        val arr = JSONArray()
        grants.forEach { grant ->
            arr.put(JSONObject().apply {
                put("warehouseId", grant.warehouseId)
                put("canView", grant.canView)
                put("canInward", grant.canInward)
                put("canDisburse", grant.canDisburse)
                put("canTransfer", false)
                put("canExcludeSerialUnits", grant.canExcludeSerialUnits)
                put("canRestoreExcludedItems", grant.canRestoreExcludedItems)
                put("canDeleteExcludedItems", grant.canDeleteExcludedItems)
                put("canRestoreDeletedItems", grant.canRestoreDeletedItems)
                put("canDeleteDeletedItems", grant.canDeleteDeletedItems)
                put("canRestoreDeletedExcludedItems", grant.canRestoreDeletedExcludedItems)
                put("canDeleteDeletedExcludedItems", grant.canDeleteDeletedExcludedItems)
                put("canAdjust", grant.canAdjust)
                put("canReports", grant.canReports)
                put("canEdit", grant.canEdit)
                put("canEditInventory", grant.canEditInventory)
                put("canDeleteItem", grant.canDeleteItem)
                put("canEditIssueVoucher", grant.canEditIssueVoucher)
                put("canDeleteIssueVoucher", grant.canDeleteIssueVoucher)
                put("canEditSupplyVoucher", grant.canEditSupplyVoucher)
                put("canDeleteSupplyVoucher", grant.canDeleteSupplyVoucher)
                put("canAddItem", grant.canAddItem)
                put("canDeleteWarehouse", grant.canDeleteWarehouse)
                put("canAddPersonnel", grant.canAddPersonnel)
                put("canEditPersonnelArming", grant.canEditPersonnelArming)
                put("canCorrectPersonnelExcel", grant.canCorrectPersonnelExcel)
                put("canCorrectPersonnelArmingExcel", grant.canCorrectPersonnelArmingExcel)
                put("canSavePersonnelReports", grant.canSavePersonnelReports)
                put("canSavePersonnelArmingReports", grant.canSavePersonnelArmingReports)
                                put("restrictItemCategories", grant.restrictItemCategories)
                                put("visibleItemCategories", JSONArray(grant.visibleItemCategories))
                                put("restrictPersonnelMainUnits", grant.restrictPersonnelMainUnits)
                                put("visiblePersonnelMainUnits", JSONArray(grant.visiblePersonnelMainUnits))
                put("canViewPrivateReportTemplates", grant.canViewPrivateReportTemplates)
                put("showPersonnelStatusInCards", grant.showPersonnelStatusInCards)
                put("showPersonnelNotesInCards", grant.showPersonnelNotesInCards)
                put("showPersonnelStatusInReports", grant.showPersonnelStatusInReports)
                put("showPersonnelNotesInReports", grant.showPersonnelNotesInReports)
                put("showPersonnelArmedStatusInCards", grant.showPersonnelArmedStatusInCards)
                put("showPersonnelWeaponNumberInCards", grant.showPersonnelWeaponNumberInCards)
                put("showPersonnelWeaponNoteInCards", grant.showPersonnelWeaponNoteInCards)
                put("showPersonnelArmedStatusInEditor", grant.showPersonnelArmedStatusInEditor)
                put("showPersonnelWeaponNumberInEditor", grant.showPersonnelWeaponNumberInEditor)
                put("showPersonnelWeaponNoteInEditor", grant.showPersonnelWeaponNoteInEditor)
                put("showPersonnelArmedStatusInReports", grant.showPersonnelArmedStatusInReports)
                put("showPersonnelWeaponNumberInReports", grant.showPersonnelWeaponNumberInReports)
                put("showPersonnelWeaponNoteInReports", grant.showPersonnelWeaponNoteInReports)
                put("showPersonnelOutsideRateOnDashboard", grant.showPersonnelOutsideRateOnDashboard)
                put("showPersonnelHomeOnlyToggle", grant.showPersonnelHomeOnlyToggle)
                put("canViewPersonnelDetailedModel", grant.canViewPersonnelDetailedModel)
                put("canTransferMainOwnership", grant.canTransferMainOwnership)
                put("canManageSubDevicePermissions", grant.canManageSubDevicePermissions)
                put("requireInternetForModifications", grant.requireInternetForModifications)
                put("manageableItemCategories", JSONArray(grant.manageableItemCategories))
                put("manageableSubUserIds", JSONArray(grant.manageableSubUserIds))
            })
        }
        return arr.toString()
    }

    private fun parseWarehousePermissions(json: String): List<WarehousePermission> = try {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optLong("warehouseId", 0L)
                if (id > 0L) add(WarehousePermission(
                    warehouseId = id,
                    canView = obj.optBoolean("canView", true),
                    canInward = obj.optBoolean("canInward", false),
                    canDisburse = obj.optBoolean("canDisburse", false),
                    canTransfer = false,
                    canExcludeSerialUnits = obj.optBoolean("canExcludeSerialUnits", false),
                    canRestoreExcludedItems = obj.optBoolean("canRestoreExcludedItems", false),
                    canDeleteExcludedItems = obj.optBoolean("canDeleteExcludedItems", false),
                    canRestoreDeletedItems = obj.optBoolean("canRestoreDeletedItems", false),
                    canDeleteDeletedItems = obj.optBoolean("canDeleteDeletedItems", false),
                    canRestoreDeletedExcludedItems = obj.optBoolean("canRestoreDeletedExcludedItems", false),
                    canDeleteDeletedExcludedItems = obj.optBoolean("canDeleteDeletedExcludedItems", false),
                    canAdjust = obj.optBoolean("canAdjust", false),
                    canReports = obj.optBoolean("canReports", false),
                    canEdit = obj.optBoolean("canEdit", false),
                    canEditInventory = obj.optBoolean("canEditInventory", obj.optBoolean("canEdit", false)),
                    canDeleteItem = obj.optBoolean("canDeleteItem", obj.optBoolean("canEdit", false)),
                    canEditIssueVoucher = obj.optBoolean("canEditIssueVoucher", false),
                    canDeleteIssueVoucher = obj.optBoolean("canDeleteIssueVoucher", false),
                    canEditSupplyVoucher = obj.optBoolean("canEditSupplyVoucher", false),
                    canDeleteSupplyVoucher = obj.optBoolean("canDeleteSupplyVoucher", false),
                    canAddItem = obj.optBoolean("canAddItem", false),
                    canDeleteWarehouse = obj.optBoolean("canDeleteWarehouse", false),
                    canAddPersonnel = obj.optBoolean("canAddPersonnel", false),
                    canEditPersonnelArming = obj.optBoolean("canEditPersonnelArming", false),
                    canCorrectPersonnelExcel = obj.optBoolean("canCorrectPersonnelExcel", false),
                    canCorrectPersonnelArmingExcel = obj.optBoolean("canCorrectPersonnelArmingExcel", false),
                    canSavePersonnelReports = obj.optBoolean("canSavePersonnelReports", false),
                    canSavePersonnelArmingReports = obj.optBoolean("canSavePersonnelArmingReports", false),
                    restrictItemCategories = obj.optBoolean("restrictItemCategories", false),
                    visibleItemCategories = obj.optJSONArray("visibleItemCategories")?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                    }.orEmpty(),
                    manageableItemCategories = obj.optJSONArray("manageableItemCategories")?.let { categories ->
                        (0 until categories.length()).map { categories.optString(it) }.filter { it.isNotBlank() }
                    }.orEmpty(),
                    manageableSubUserIds = obj.optJSONArray("manageableSubUserIds")?.let { ids ->
                        (0 until ids.length()).map { ids.optString(it) }.filter { it.isNotBlank() }.distinct()
                    }.orEmpty(),
                    restrictPersonnelMainUnits = obj.optBoolean("restrictPersonnelMainUnits", false),
                    visiblePersonnelMainUnits = obj.optJSONArray("visiblePersonnelMainUnits")?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                    }.orEmpty(),
                    canViewPrivateReportTemplates = obj.optBoolean("canViewPrivateReportTemplates", false),
                    showPersonnelStatusInCards = obj.optBoolean("showPersonnelStatusInCards", true),
                    showPersonnelNotesInCards = obj.optBoolean("showPersonnelNotesInCards", true),
                    showPersonnelStatusInReports = obj.optBoolean("showPersonnelStatusInReports", true),
                    showPersonnelNotesInReports = obj.optBoolean("showPersonnelNotesInReports", true),
                    showPersonnelArmedStatusInCards = obj.optBoolean("showPersonnelArmedStatusInCards", true),
                    showPersonnelWeaponNumberInCards = obj.optBoolean("showPersonnelWeaponNumberInCards", true),
                    showPersonnelWeaponNoteInCards = obj.optBoolean("showPersonnelWeaponNoteInCards", true),
                    showPersonnelArmedStatusInEditor = obj.optBoolean("showPersonnelArmedStatusInEditor", true),
                    showPersonnelWeaponNumberInEditor = obj.optBoolean("showPersonnelWeaponNumberInEditor", true),
                    showPersonnelWeaponNoteInEditor = obj.optBoolean("showPersonnelWeaponNoteInEditor", true),
                    showPersonnelArmedStatusInReports = obj.optBoolean("showPersonnelArmedStatusInReports", true),
                    showPersonnelWeaponNumberInReports = obj.optBoolean("showPersonnelWeaponNumberInReports", true),
                    showPersonnelWeaponNoteInReports = obj.optBoolean("showPersonnelWeaponNoteInReports", true),
                    showPersonnelOutsideRateOnDashboard = obj.optBoolean("showPersonnelOutsideRateOnDashboard", true),
                    showPersonnelHomeOnlyToggle = obj.optBoolean("showPersonnelHomeOnlyToggle", true),
                    canViewPersonnelDetailedModel = obj.optBoolean("canViewPersonnelDetailedModel", false),
                    canTransferMainOwnership = obj.optBoolean("canTransferMainOwnership", false),
                    canManageSubDevicePermissions = obj.optBoolean("canManageSubDevicePermissions", false),
                    requireInternetForModifications = obj.optBoolean("requireInternetForModifications", false)
                ))
            }
        }
    } catch (_: Exception) { emptyList() }

    suspend fun getSavedReportArchives(ownerKey: String, reportType: String): List<SavedReportArchive> {
        val normalizedOwner = ownerKey.trim().ifBlank { "local" }.lowercase()
        val bucket = "$normalizedOwner::$reportType"
        val root = runCatching {
            JSONObject(context.dataStore.data.first()[KEY_SAVED_REPORT_ARCHIVES_JSON] ?: "{}")
        }.getOrElse { JSONObject() }
        val rows = root.optJSONArray(bucket) ?: JSONArray()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val id = row.optString("id").trim()
                val name = row.optString("name").trim()
                val categoryKey = row.optString("categoryKey").trim()
                val month = row.optInt("month", 0)
                val year = row.optInt("year", 0)
                val payload = row.optString("payload")
                if (id.isNotBlank() && name.isNotBlank() && month in 1..12 &&
                    year in 2000..2200 && payload.isNotBlank()
                ) {
                    add(
                        SavedReportArchive(
                            id = id,
                            name = name,
                            categoryKey = categoryKey,
                            month = month,
                            year = year,
                            payload = payload,
                            updatedAt = row.optLong("updatedAt", 0L),
                            isComparison = row.optBoolean("isComparison", false)
                        )
                    )
                }
            }
        }.sortedByDescending { it.updatedAt }
    }

    suspend fun saveReportArchive(ownerKey: String, reportType: String, archive: SavedReportArchive) {
        val normalizedOwner = ownerKey.trim().ifBlank { "local" }.lowercase()
        val bucket = "$normalizedOwner::$reportType"
        require(archive.name.isNotBlank()) { "أدخل اسماً للتقرير المحفوظ" }
        require(archive.month in 1..12 && archive.year in 2000..2200) { "الشهر أو السنة غير صالحين" }
        require(archive.payload.isNotBlank()) { "بيانات التقرير فارغة ولا يمكن حفظها" }
        context.dataStore.edit { prefs ->
            val root = runCatching { JSONObject(prefs[KEY_SAVED_REPORT_ARCHIVES_JSON] ?: "{}") }
                .getOrElse { JSONObject() }
            val rows = root.optJSONArray(bucket) ?: JSONArray()
            val updated = JSONArray()
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val isSameArchive = row.optString("categoryKey").equals(archive.categoryKey, true) &&
                    row.optInt("month") == archive.month &&
                    row.optInt("year") == archive.year &&
                    row.optBoolean("isComparison", false) == archive.isComparison &&
                    row.optString("name").equals(archive.name.trim(), true)
                if (!isSameArchive && row.optString("id") != archive.id) updated.put(row)
            }
            updated.put(JSONObject().apply {
                put("id", archive.id)
                put("name", archive.name.trim().take(120))
                put("categoryKey", archive.categoryKey.take(120))
                put("month", archive.month)
                put("year", archive.year)
                put("payload", archive.payload)
                put("updatedAt", archive.updatedAt.takeIf { it > 0L } ?: System.currentTimeMillis())
                put("isComparison", archive.isComparison)
            })
            root.put(bucket, updated)
            prefs[KEY_SAVED_REPORT_ARCHIVES_JSON] = root.toString()
        }
    }

    suspend fun deleteReportArchive(ownerKey: String, reportType: String, archiveId: String) {
        val normalizedOwner = ownerKey.trim().ifBlank { "local" }.lowercase()
        val bucket = "$normalizedOwner::$reportType"
        context.dataStore.edit { prefs ->
            val root = runCatching { JSONObject(prefs[KEY_SAVED_REPORT_ARCHIVES_JSON] ?: "{}") }
                .getOrElse { JSONObject() }
            val rows = root.optJSONArray(bucket) ?: JSONArray()
            val updated = JSONArray()
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (row.optString("id") != archiveId) updated.put(row)
            }
            root.put(bucket, updated)
            prefs[KEY_SAVED_REPORT_ARCHIVES_JSON] = root.toString()
        }
    }

    suspend fun renameReportArchive(
        ownerKey: String,
        reportType: String,
        archiveId: String,
        newName: String
    ) {
        val cleanName = newName.trim().take(120)
        require(cleanName.isNotBlank()) { "أدخل اسماً جديداً للتقرير" }
        val normalizedOwner = ownerKey.trim().ifBlank { "local" }.lowercase()
        val bucket = "$normalizedOwner::$reportType"
        context.dataStore.edit { prefs ->
            val root = runCatching { JSONObject(prefs[KEY_SAVED_REPORT_ARCHIVES_JSON] ?: "{}") }
                .getOrElse { JSONObject() }
            val rows = root.optJSONArray(bucket) ?: JSONArray()
            val updated = JSONArray()
            var found = false
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (row.optString("id") == archiveId) {
                    val duplicate = (0 until rows.length()).any { otherIndex ->
                        if (otherIndex == index) false else {
                            val other = rows.optJSONObject(otherIndex) ?: return@any false
                            other.optString("categoryKey").equals(row.optString("categoryKey"), true) &&
                                other.optInt("month") == row.optInt("month") &&
                                other.optInt("year") == row.optInt("year") &&
                                other.optBoolean("isComparison", false) == row.optBoolean("isComparison", false) &&
                                other.optString("name").equals(cleanName, true)
                        }
                    }
                    require(!duplicate) { "يوجد تقرير محفوظ بالاسم نفسه للشهر والسنة نفسيهما" }
                    row.put("name", cleanName)
                    row.put("updatedAt", System.currentTimeMillis())
                    found = true
                }
                updated.put(row)
            }
            require(found) { "التقرير المطلوب غير موجود" }
            root.put(bucket, updated)
            prefs[KEY_SAVED_REPORT_ARCHIVES_JSON] = root.toString()
        }
    }

    suspend fun getSavedReportTemplates(ownerKey: String, reportType: String): List<SavedReportTemplate> {
        val normalizedOwner = ownerKey.trim().ifBlank { "local" }.lowercase()
        val bucket = "$normalizedOwner::$reportType"
        val root = runCatching {
            JSONObject(context.dataStore.data.first()[KEY_REPORT_TEMPLATES_JSON] ?: "{}")
        }.getOrElse { JSONObject() }
        val rows = root.optJSONArray(bucket) ?: JSONArray()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val name = row.optString("name").trim()
                val payload = row.optString("payload")
                if (name.isNotBlank() && payload.isNotBlank()) {
                    add(SavedReportTemplate(name, payload, row.optLong("updatedAt", 0L)))
                }
            }
        }.sortedByDescending { it.updatedAt }
    }

    suspend fun saveReportTemplate(ownerKey: String, reportType: String, name: String, payload: String) {
        val normalizedOwner = ownerKey.trim().ifBlank { "local" }.lowercase()
        val bucket = "$normalizedOwner::$reportType"
        val cleanName = name.trim()
        require(cleanName.isNotBlank()) { "أدخل اسماً لطريقة التقرير" }
        require(payload.isNotBlank()) { "لا توجد إعدادات لحفظها" }
        context.dataStore.edit { prefs ->
            val root = runCatching { JSONObject(prefs[KEY_REPORT_TEMPLATES_JSON] ?: "{}") }.getOrElse { JSONObject() }
            val rows = root.optJSONArray(bucket) ?: JSONArray()
            val updated = JSONArray()
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (!row.optString("name").equals(cleanName, ignoreCase = true)) updated.put(row)
            }
            updated.put(JSONObject().apply {
                put("name", cleanName)
                put("payload", payload)
                put("updatedAt", System.currentTimeMillis())
            })
            root.put(bucket, updated)
            prefs[KEY_REPORT_TEMPLATES_JSON] = root.toString()
        }
    }

    suspend fun deleteReportTemplate(ownerKey: String, reportType: String, name: String) {
        val normalizedOwner = ownerKey.trim().ifBlank { "local" }.lowercase()
        val bucket = "$normalizedOwner::$reportType"
        context.dataStore.edit { prefs ->
            val root = runCatching { JSONObject(prefs[KEY_REPORT_TEMPLATES_JSON] ?: "{}") }.getOrElse { JSONObject() }
            val rows = root.optJSONArray(bucket) ?: JSONArray()
            val updated = JSONArray()
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (!row.optString("name").equals(name.trim(), ignoreCase = true)) updated.put(row)
            }
            root.put(bucket, updated)
            prefs[KEY_REPORT_TEMPLATES_JSON] = root.toString()
        }
    }

    private fun parseSavedEmails(json: String): List<String> {
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).trim()
                    if (value.isNotBlank() && none { it.equals(value, ignoreCase = true) }) {
                        add(value)
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeSavedEmails(emails: List<String>): String {
        val arr = JSONArray()
        emails.forEach { arr.put(it) }
        return arr.toString()
    }
}
