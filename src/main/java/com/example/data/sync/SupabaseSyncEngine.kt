package com.example.data.sync

import android.content.Context
import com.example.data.cloud.SupabaseOperationRepository
import com.example.data.cloud.DeviceRole
import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.WarehousePermission
import com.example.data.model.OperationAuditLog
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.preferences.UserPreferencesManager
import com.example.data.repository.InventoryRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class SupabaseSyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val auditLogs: Int,
    val serverTimestamp: Long
)

/**
 * Local-first operation transport. Room remains the inventory source of truth.
 * Only voucher events and their minimal audit metadata are sent to Supabase.
 * Pending events are stored in an app-private durable file until acknowledged.
 */
class SupabaseSyncEngine(
    context: Context,
    private val repository: InventoryRepository,
    private val preferences: UserPreferencesManager,
    private val cloud: SupabaseOperationRepository
) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val outboxFile = File(appContext.noBackupFilesDir, "supabase-stock-outbox.json")

    suspend fun enqueueVoucherUpsert(
        voucherId: Long,
        operationType: String,
        title: String,
        details: String
    ) {
        val snapshot = repository.getVoucherWithItemsById(voucherId)
            ?: throw IllegalStateException("تعذر تجهيز السند للمزامنة")
        val voucher = snapshot.voucher
        val payload = JSONObject()
            .put("kind", "VOUCHER_UPSERT")
            .put("voucher", voucherToJson(voucher))
            .put("items", JSONArray().also { array -> snapshot.items.forEach { array.put(voucherItemToJson(it)) } })
        enqueue(
            operationType = operationType,
            warehouseIds = setOfNotNull(voucher.sourceWarehouseId, voucher.destinationWarehouseId),
            payload = payload,
            title = title,
            details = details
        )
    }

    suspend fun enqueueVoucherDelete(
        voucherId: Long,
        warehouseIds: Set<Long>,
        operationType: String,
        title: String,
        details: String
    ) {
        enqueue(
            operationType = operationType,
            warehouseIds = warehouseIds,
            payload = JSONObject().put("kind", "VOUCHER_DELETE").put("voucherId", voucherId),
            title = title,
            details = details
        )
    }

    private suspend fun enqueue(
        operationType: String,
        warehouseIds: Set<Long>,
        payload: JSONObject,
        title: String,
        details: String
    ) = mutex.withLock {
        require(warehouseIds.isNotEmpty()) { "لا يمكن مزامنة عملية من دون مخزن محدد" }
        val queue = readQueue()
        val eventId = UUID.randomUUID().toString()
        queue.put(
            JSONObject()
                .put("clientOperationId", eventId)
                .put("operationType", operationType)
                .put("warehouseLocalIds", JSONArray().also { ids -> warehouseIds.sorted().forEach { id -> ids.put(id) } })
                .put("payload", payload)
                .put("title", title)
                .put("details", details)
                .put("createdAt", System.currentTimeMillis())
        )
        writeQueue(queue)
    }

    suspend fun syncOnce(): SupabaseSyncResult = mutex.withLock {
        com.example.data.cloud.SupabaseAuthClient.awaitInitialization()
        check(!com.example.data.cloud.SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) {
            "سجّل الدخول بحساب Google أولاً"
        }
        val workspaceId = preferences.getSupabaseWorkspaceId()
        val deviceId = preferences.getSupabaseDeviceId()
        check(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية جهاز Supabase غير مكتملة. أعد تسجيل الدخول أو اعتماد طلب الربط."
        }

        var uploaded = 0
        var downloaded = 0
        val role = preferences.deviceRoleFlow.first()
        cloud.heartbeatDevice(deviceId, "FOREGROUND")
        if (role == DeviceRole.SUB) refreshSubDevicePermissions(workspaceId)
        val queue = readQueue()
        val remoteWarehouseMap = cloud.getMyWorkspaceWarehouseMap(workspaceId).associateBy { it.localId }

        // Upload first. If any step fails, retain the stable idempotency key in the outbox.
        val remaining = JSONArray()
        for (index in 0 until queue.length()) {
            val event = queue.getJSONObject(index)
            try {
                val localIds = event.getJSONArray("warehouseLocalIds")
                val remoteIds = linkedSetOf<String>()
                for (i in 0 until localIds.length()) {
                    val localId = localIds.getLong(i)
                    val mapped = remoteWarehouseMap[localId]?.warehouseId
                        ?: if (role == com.example.data.cloud.DeviceRole.MAIN) {
                            val warehouse = repository.allWarehouses.first().firstOrNull { it.id == localId }
                                ?: throw IllegalStateException("لم يتم العثور على المخزن المحلي رقم $localId")
                            cloud.ensureCloudWarehouse(workspaceId, localId, warehouse.name)
                        } else {
                            throw IllegalStateException("لا توجد صلاحية سحابية للمخزن رقم $localId. اطلب من المالك إعادة منح الصلاحية.")
                        }
                    remoteIds += mapped
                }
                val operation = cloud.submitOperation(
                    workspaceId = workspaceId,
                    clientOperationId = event.getString("clientOperationId"),
                    deviceId = deviceId,
                    operationType = event.getString("operationType"),
                    warehouseIds = remoteIds,
                    payload = Json.parseToJsonElement(event.getJSONObject("payload").toString()).jsonObject,
                    title = event.optString("title"),
                    details = event.optString("details")
                )
                cloud.enqueueOperationReceipts(operation.id)
                uploaded++
            } catch (error: Exception) {
                remaining.put(event)
                // Preserve ordering: do not skip a blocked earlier operation and upload later ones.
                for (rest in index + 1 until queue.length()) remaining.put(queue.getJSONObject(rest))
                break
            }
        }
        writeQueue(remaining)

        // Apply only operations with a durable receipt addressed to this exact device.
        val pending = cloud.listPendingOperations(deviceId)
        for (event in pending) {
            applyIncomingEvent(event)
            cloud.acknowledgeOperationReceived(event.operationId, deviceId)
            downloaded++
        }

        SupabaseSyncResult(uploaded, downloaded, downloaded, System.currentTimeMillis())
    }

    private suspend fun refreshSubDevicePermissions(workspaceId: String) {
        val rows = cloud.getMyWarehousePermissions(workspaceId)
        fun flag(row: com.example.data.cloud.SupabaseWarehousePermissionRow, key: String, default: Boolean = false): Boolean =
            row.permissions[key]?.toString()?.trim('"')?.toBooleanStrictOrNull() ?: default
        val grants = rows.map { row ->
            WarehousePermission(
                warehouseId = row.localId,
                canView = flag(row, "canView", true),
                canInward = flag(row, "canInward"),
                canDisburse = flag(row, "canDisburse"),
                canTransfer = flag(row, "canTransfer"),
                canAdjust = flag(row, "canAdjust"),
                canReports = flag(row, "canReports"),
                canEdit = flag(row, "canEdit"),
                canEditInventory = flag(row, "canEditInventory"),
                canDeleteItem = flag(row, "canDeleteItem"),
                canAddItem = flag(row, "canAddItems")
            )
        }
        preferences.updateSubDevicePermissions(
            DevicePermissions(
                isMainDevice = false,
                canAddItems = rows.any { flag(it, "canAddItems") },
                canInward = rows.any { flag(it, "canInward") },
                canDisburse = rows.any { flag(it, "canDisburse") },
                canEditDelete = rows.any { flag(it, "canEdit") },
                canEditInventory = rows.any { flag(it, "canEditInventory") },
                canDeleteItem = rows.any { flag(it, "canDeleteItem") },
                canEditIssueVoucher = rows.any { flag(it, "canEditIssueVoucher") },
                canDeleteIssueVoucher = rows.any { flag(it, "canDeleteIssueVoucher") },
                canEditSupplyVoucher = rows.any { flag(it, "canEditSupplyVoucher") },
                canDeleteSupplyVoucher = rows.any { flag(it, "canDeleteSupplyVoucher") },
                canEditCatalogItems = rows.any { flag(it, "canEditCatalogItems") },
                canBackup = rows.any { flag(it, "canBackup") },
                canViewAllWarehouses = false,
                warehousePermissions = grants
            )
        )
    }

    private suspend fun applyIncomingEvent(event: com.example.data.cloud.SupabasePendingStockOperation) {
        val payload = event.payload
        when (payload["kind"]?.toString()?.trim('"')) {
            "VOUCHER_UPSERT" -> {
                val voucherJson = JSONObject(payload["voucher"].toString())
                val voucher = voucherFromJson(voucherJson)
                val itemsJson = JSONArray(payload["items"].toString())
                val items = (0 until itemsJson.length()).map { voucherItemFromJson(itemsJson.getJSONObject(it)) }
                repository.applyRemoteVoucherSnapshot(voucher, items)
            }
            "VOUCHER_DELETE" -> {
                val voucherId = payload["voucherId"]?.toString()?.trim('"')?.toLongOrNull()
                    ?: throw IllegalStateException("حدث حذف سند غير صالح")
                repository.deleteVoucher(voucherId)
            }
            else -> throw IllegalStateException("نوع عملية Supabase غير مدعوم: ${payload["kind"]}")
        }
        val timestamp = System.currentTimeMillis()
        val auditDetails = "تم استلام العملية السحابية رقم ${event.operationId}"
        val alreadyLogged = repository.operationAuditLogs.first().any { auditDetails in it.details }
        if (!alreadyLogged) {
            repository.recordOperation(
                OperationAuditLog(
                    timestamp = timestamp,
                    actorName = event.actorUserId,
                    deviceName = "جهاز مرتبط",
                    operationType = event.operationType,
                    title = "عملية مخزنية واردة من جهاز مرتبط",
                    details = auditDetails
                )
            )
        }
    }

    private fun readQueue(): JSONArray {
        if (!outboxFile.exists()) return JSONArray()
        // Never discard an unreadable outbox silently: preserving the file is safer
        // than losing operations that may not yet have reached Supabase.
        return JSONArray(outboxFile.readText())
    }

    private fun writeQueue(queue: JSONArray) {
        outboxFile.parentFile?.mkdirs()
        val temp = File(outboxFile.parentFile, outboxFile.name + ".tmp")
        temp.writeText(queue.toString())
        if (!temp.renameTo(outboxFile)) {
            outboxFile.writeText(temp.readText())
            temp.delete()
        }
    }

    private fun voucherToJson(v: Voucher) = JSONObject()
        .put("id", v.id).put("voucherNumber", v.voucherNumber).put("voucherType", v.voucherType.name)
        .put("date", v.date).put("sourceWarehouseId", v.sourceWarehouseId ?: JSONObject.NULL)
        .put("destinationWarehouseId", v.destinationWarehouseId ?: JSONObject.NULL)
        .put("supplierName", v.supplierName).put("receiverName", v.receiverName)
        .put("beneficiaryId", v.beneficiaryId ?: JSONObject.NULL).put("beneficiaryName", v.beneficiaryName)
        .put("disburserName", v.disburserName).put("notes", v.notes)
        // Attachment URIs are device-local and must never be copied to another phone.
        .put("attachmentType", v.attachmentType ?: JSONObject.NULL)
        .put("createdAt", v.createdAt).put("createdBy", v.createdBy).put("deviceName", v.deviceName)
        .put("numberingWarehouseId", v.numberingWarehouseId ?: JSONObject.NULL)

    private fun voucherItemToJson(v: VoucherItem) = JSONObject()
        .put("id", v.id).put("voucherId", v.voucherId).put("itemId", v.itemId).put("itemName", v.itemName)
        .put("itemUnit", v.itemUnit).put("packageUnit", v.packageUnit)
        .put("packageQuantity", v.packageQuantity).put("mediumUnit", v.mediumUnit)
        .put("mediumQuantity", v.mediumQuantity).put("singleQuantity", v.singleQuantity)
        .put("unitsPerPackage", v.unitsPerPackage).put("mediumUnitsPerLarge", v.mediumUnitsPerLarge)
        .put("smallUnitsPerMedium", v.smallUnitsPerMedium).put("quantity", v.quantity)
        .put("unitPrice", v.unitPrice).put("notes", v.notes).put("serialNumber", v.serialNumber)
        .put("itemStatus", v.itemStatus).put("itemReceiverName", v.itemReceiverName)
        .put("attachmentType", v.attachmentType ?: JSONObject.NULL)
        .put("sourceSerialRecordId", v.sourceSerialRecordId ?: JSONObject.NULL)
        .put("sourceUnitIndex", v.sourceUnitIndex ?: JSONObject.NULL)

    private fun JSONObject.longOrNull(key: String): Long? =
        if (isNull(key) || !has(key)) null else optLong(key)

    private fun JSONObject.intOrNull(key: String): Int? =
        if (isNull(key) || !has(key)) null else optInt(key)

    private fun JSONObject.stringOrNull(key: String): String? =
        if (isNull(key) || !has(key)) null else optString(key)

    private fun voucherFromJson(j: JSONObject) = Voucher(
        id = j.getLong("id"),
        voucherNumber = j.getString("voucherNumber"),
        voucherType = VoucherType.valueOf(j.getString("voucherType")),
        date = j.optLong("date"),
        sourceWarehouseId = j.longOrNull("sourceWarehouseId"),
        destinationWarehouseId = j.longOrNull("destinationWarehouseId"),
        supplierName = j.optString("supplierName"),
        receiverName = j.optString("receiverName"),
        beneficiaryId = j.longOrNull("beneficiaryId"),
        beneficiaryName = j.optString("beneficiaryName"),
        disburserName = j.optString("disburserName"),
        notes = j.optString("notes"),
        attachmentUri = null,
        attachmentType = j.stringOrNull("attachmentType"),
        createdAt = j.optLong("createdAt"),
        createdBy = j.optString("createdBy"),
        deviceName = j.optString("deviceName"),
        numberingWarehouseId = j.longOrNull("numberingWarehouseId")
    )

    private fun voucherItemFromJson(j: JSONObject) = VoucherItem(
        id = j.getLong("id"),
        voucherId = j.getLong("voucherId"),
        itemId = j.getLong("itemId"),
        itemName = j.optString("itemName"),
        itemUnit = j.optString("itemUnit", "حبة"),
        packageUnit = j.optString("packageUnit", "صندوق"),
        packageQuantity = j.optDouble("packageQuantity"),
        mediumUnit = j.optString("mediumUnit"),
        mediumQuantity = j.optDouble("mediumQuantity"),
        singleQuantity = j.optDouble("singleQuantity"),
        unitsPerPackage = j.optDouble("unitsPerPackage", 1.0),
        mediumUnitsPerLarge = j.optDouble("mediumUnitsPerLarge"),
        smallUnitsPerMedium = j.optDouble("smallUnitsPerMedium", 1.0),
        quantity = j.optDouble("quantity"),
        unitPrice = j.optDouble("unitPrice"),
        notes = j.optString("notes"),
        serialNumber = j.optString("serialNumber"),
        itemStatus = j.optString("itemStatus"),
        itemReceiverName = j.optString("itemReceiverName"),
        attachmentUri = null,
        attachmentType = j.stringOrNull("attachmentType"),
        sourceSerialRecordId = j.longOrNull("sourceSerialRecordId"),
        sourceUnitIndex = j.intOrNull("sourceUnitIndex")
    )
}
