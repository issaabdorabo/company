package com.example.data.sync

import com.example.data.cloud.CloudEntityRecord
import com.example.data.cloud.CloudEntityUpsert
import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.WarehousePermission
import com.example.data.model.OperationAuditLog
import org.json.JSONArray
import org.json.JSONObject

object LocalSyncJson {
    fun permissionsToJson(p: DevicePermissions): JSONObject = JSONObject().apply {
        put("isMainDevice", p.isMainDevice)
        put("canAddItems", p.canAddItems)
        put("canImportItemUnits", p.canImportItemUnits)
        put("canInward", p.canInward)
        put("canDisburse", p.canDisburse)
        put("canEditDelete", p.canEditDelete)
        put("canEditInventory", p.canEditInventory)
        put("canDeleteItem", p.canDeleteItem)
        put("canEditIssueVoucher", p.canEditIssueVoucher)
        put("canDeleteIssueVoucher", p.canDeleteIssueVoucher)
        put("canEditSupplyVoucher", p.canEditSupplyVoucher)
        put("canDeleteSupplyVoucher", p.canDeleteSupplyVoucher)
        put("canEditCatalogItems", p.canEditCatalogItems)
        put("canManageUnitsAndCategories", p.canManageUnitsAndCategories)
        put("isKicked", p.isKicked)
        put("canBackup", p.canBackup)
        put("canViewAllWarehouses", p.canViewAllWarehouses)
        put("warehousePermissions", JSONArray().apply {
            p.warehousePermissions.forEach { grant ->
                put(JSONObject().apply {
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
                     put("canAddItem", grant.canAddItem)
                     put("canDeleteWarehouse", grant.canDeleteWarehouse)
                     put("canAddPersonnel", grant.canAddPersonnel)
                     put("canEditPersonnelArming", grant.canEditPersonnelArming)
                     put("canCorrectPersonnelExcel", grant.canCorrectPersonnelExcel)
                     put("canCorrectPersonnelArmingExcel", grant.canCorrectPersonnelArmingExcel)
                     put("canSavePersonnelReports", grant.canSavePersonnelReports)
                     put("canSavePersonnelArmingReports", grant.canSavePersonnelArmingReports)
                    put("canEditIssueVoucher", grant.canEditIssueVoucher)
                    put("canDeleteIssueVoucher", grant.canDeleteIssueVoucher)
                    put("canEditSupplyVoucher", grant.canEditSupplyVoucher)
                    put("canDeleteSupplyVoucher", grant.canDeleteSupplyVoucher)
                    put("restrictItemCategories", grant.restrictItemCategories)
                    put("visibleItemCategories", JSONArray(grant.visibleItemCategories))
                    put("manageableSubUserIds", JSONArray(grant.manageableSubUserIds))
                    put("restrictPersonnelMainUnits", grant.restrictPersonnelMainUnits)
                    put("visiblePersonnelMainUnits", JSONArray(grant.visiblePersonnelMainUnits))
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
                    put("canViewPrivateReportTemplates", grant.canViewPrivateReportTemplates)
                    put("canViewPersonnelDetailedModel", grant.canViewPersonnelDetailedModel)
                     put("canTransferMainOwnership", grant.canTransferMainOwnership)
                    put("canManageSubDevicePermissions", grant.canManageSubDevicePermissions)
                })
            }
        })
    }

    fun permissionsFromJson(obj: JSONObject?): DevicePermissions {
        if (obj == null) return DevicePermissions(isMainDevice = false)
        return DevicePermissions(
            isMainDevice = obj.optBoolean("isMainDevice", false),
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
            isKicked = obj.optBoolean("isKicked", false),
            canBackup = obj.optBoolean("canBackup", false),
            // Legacy paired slots predate per-warehouse permissions: preserve their existing global access.
            canViewAllWarehouses = obj.optBoolean("canViewAllWarehouses", true),
            warehousePermissions = buildList {
                val grants = obj.optJSONArray("warehousePermissions") ?: JSONArray()
                for (i in 0 until grants.length()) {
                    val g = grants.optJSONObject(i) ?: continue
                    val id = g.optLong("warehouseId", 0L)
                    if (id > 0L) add(WarehousePermission(
                        warehouseId = id,
                        canView = g.optBoolean("canView", true),
                        canInward = g.optBoolean("canInward", false),
                        canDisburse = g.optBoolean("canDisburse", false),
                        canTransfer = false,
                        canExcludeSerialUnits = g.optBoolean("canExcludeSerialUnits", false),
                        canRestoreExcludedItems = g.optBoolean("canRestoreExcludedItems", false),
                        canDeleteExcludedItems = g.optBoolean("canDeleteExcludedItems", false),
                         canRestoreDeletedItems = g.optBoolean("canRestoreDeletedItems", false),
                         canDeleteDeletedItems = g.optBoolean("canDeleteDeletedItems", false),
                         canRestoreDeletedExcludedItems = g.optBoolean("canRestoreDeletedExcludedItems", false),
                         canDeleteDeletedExcludedItems = g.optBoolean("canDeleteDeletedExcludedItems", false),
                        canAdjust = g.optBoolean("canAdjust", false),
                        canReports = g.optBoolean("canReports", false),
                        canEdit = g.optBoolean("canEdit", false),
                        canEditInventory = g.optBoolean("canEditInventory", g.optBoolean("canEdit", false)),
                        canDeleteItem = g.optBoolean("canDeleteItem", g.optBoolean("canEdit", false)),
                         canAddItem = g.optBoolean("canAddItem", false),
                         canDeleteWarehouse = g.optBoolean("canDeleteWarehouse", false),
                         canAddPersonnel = g.optBoolean("canAddPersonnel", false),
                         canEditPersonnelArming = g.optBoolean("canEditPersonnelArming", false),
                         canCorrectPersonnelExcel = g.optBoolean("canCorrectPersonnelExcel", false),
                         canCorrectPersonnelArmingExcel = g.optBoolean("canCorrectPersonnelArmingExcel", false),
                         canSavePersonnelReports = g.optBoolean("canSavePersonnelReports", false),
                         canSavePersonnelArmingReports = g.optBoolean("canSavePersonnelArmingReports", false),
                        canEditIssueVoucher = g.optBoolean("canEditIssueVoucher", false),
                        canDeleteIssueVoucher = g.optBoolean("canDeleteIssueVoucher", false),
                        canEditSupplyVoucher = g.optBoolean("canEditSupplyVoucher", false),
                        canDeleteSupplyVoucher = g.optBoolean("canDeleteSupplyVoucher", false),
                        restrictItemCategories = g.optBoolean("restrictItemCategories", false),
                        visibleItemCategories = g.optJSONArray("visibleItemCategories")?.let { arr ->
                            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                        }.orEmpty(),
                        manageableSubUserIds = g.optJSONArray("manageableSubUserIds")?.let { arr ->
                            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.distinct()
                        }.orEmpty(),
                        restrictPersonnelMainUnits = g.optBoolean("restrictPersonnelMainUnits", false),
                        visiblePersonnelMainUnits = g.optJSONArray("visiblePersonnelMainUnits")?.let { arr ->
                            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                        }.orEmpty(),
                        showPersonnelStatusInCards = g.optBoolean("showPersonnelStatusInCards", true),
                        showPersonnelNotesInCards = g.optBoolean("showPersonnelNotesInCards", true),
                        showPersonnelStatusInReports = g.optBoolean("showPersonnelStatusInReports", true),
                        showPersonnelNotesInReports = g.optBoolean("showPersonnelNotesInReports", true),
                        showPersonnelArmedStatusInCards = g.optBoolean("showPersonnelArmedStatusInCards", true),
                        showPersonnelWeaponNumberInCards = g.optBoolean("showPersonnelWeaponNumberInCards", true),
                        showPersonnelWeaponNoteInCards = g.optBoolean("showPersonnelWeaponNoteInCards", true),
                        showPersonnelArmedStatusInEditor = g.optBoolean("showPersonnelArmedStatusInEditor", true),
                        showPersonnelWeaponNumberInEditor = g.optBoolean("showPersonnelWeaponNumberInEditor", true),
                        showPersonnelWeaponNoteInEditor = g.optBoolean("showPersonnelWeaponNoteInEditor", true),
                        showPersonnelArmedStatusInReports = g.optBoolean("showPersonnelArmedStatusInReports", true),
                        showPersonnelWeaponNumberInReports = g.optBoolean("showPersonnelWeaponNumberInReports", true),
                         showPersonnelWeaponNoteInReports = g.optBoolean("showPersonnelWeaponNoteInReports", true),
                        showPersonnelOutsideRateOnDashboard = g.optBoolean("showPersonnelOutsideRateOnDashboard", true),
                        showPersonnelHomeOnlyToggle = g.optBoolean("showPersonnelHomeOnlyToggle", true),
                        canViewPrivateReportTemplates = g.optBoolean("canViewPrivateReportTemplates", false),
                        canViewPersonnelDetailedModel = g.optBoolean("canViewPersonnelDetailedModel", false),
                         canTransferMainOwnership = g.optBoolean("canTransferMainOwnership", false),
                        canManageSubDevicePermissions = g.optBoolean("canManageSubDevicePermissions", false)
                    ))
                }
            }
        )
    }

    fun auditLogsToJsonArray(logs: List<OperationAuditLog>): JSONArray = JSONArray().apply {
        logs.forEach { log ->
            put(JSONObject().apply {
                put("id", log.id)
                put("timestamp", log.timestamp)
                put("actorName", log.actorName)
                put("deviceName", log.deviceName)
                put("operationType", log.operationType)
                put("title", log.title)
                put("details", log.details)
            })
        }
    }

    fun auditLogsFromJsonArray(arr: JSONArray?): List<OperationAuditLog> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(OperationAuditLog(
                    id = 0L,
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    actorName = obj.optString("actorName", ""),
                    deviceName = obj.optString("deviceName", "الجهاز الرئيسي"),
                    operationType = obj.optString("operationType", "GENERAL"),
                    title = obj.optString("title", "عملية متزامنة"),
                    details = obj.optString("details", "")
                ))
            }
        }
    }

    fun upsertsToJsonArray(items: List<CloudEntityUpsert>): JSONArray {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.docId)
                    put("entityType", item.entityType)
                    put("localId", item.localId)
                    put("isDeleted", item.isDeleted)
                    put("payload", mapToJsonObject(item.payload))
                }
            )
        }
        return arr
    }

    fun recordsFromJsonArray(arr: JSONArray?, workspaceCode: String = ""): List<CloudEntityRecord> {
        if (arr == null) return emptyList()
        val result = ArrayList<CloudEntityRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            result.add(
                CloudEntityRecord(
                    id = obj.optString("id"),
                    workspaceId = workspaceCode,
                    entityType = obj.optString("entityType"),
                    localId = obj.optLong("localId", 0L),
                    payload = jsonObjectToMap(obj.optJSONObject("payload")),
                    isDeleted = obj.optBoolean("isDeleted", false)
                )
            )
        }
        return result
    }

    fun mapToJsonObject(map: Map<String, Any?>): JSONObject {
        val obj = JSONObject()
        map.forEach { (k, v) ->
            obj.put(k, wrapValue(v))
        }
        return obj
    }

    private fun wrapValue(value: Any?): Any {
        return when (value) {
            null -> JSONObject.NULL
            is Map<*, *> -> {
                val obj = JSONObject()
                value.forEach { (k, v) ->
                    if (k != null) obj.put(k.toString(), wrapValue(v))
                }
                obj
            }
            is Iterable<*> -> {
                val arr = JSONArray()
                value.forEach { arr.put(wrapValue(it)) }
                arr
            }
            is Number, is Boolean, is String -> value
            else -> value.toString()
        }
    }

    fun jsonObjectToMap(obj: JSONObject?): Map<String, Any?> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = unwrapValue(obj.opt(key))
        }
        return map
    }

    private fun unwrapValue(value: Any?): Any? {
        return when (value) {
            null, JSONObject.NULL -> null
            is JSONObject -> jsonObjectToMap(value)
            is JSONArray -> buildList {
                for (i in 0 until value.length()) {
                    add(unwrapValue(value.opt(i)))
                }
            }
            else -> value
        }
    }
}
