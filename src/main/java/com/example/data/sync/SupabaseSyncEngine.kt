package com.example.data.sync

import android.content.Context
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import com.example.data.cloud.SupabaseOperationRepository
import com.example.data.cloud.CloudEntityRecord
import com.example.data.cloud.CloudEntityUpsert
import com.example.data.cloud.DeviceRole
import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.WarehousePermission
import com.example.data.cloud.withVisibilityForGrantedActions
import com.example.data.model.OperationAuditLog
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.StockAdjustmentLog
import com.example.data.preferences.UserPreferencesManager
import com.example.util.AppNotificationManager
import com.example.util.AppDiagnostics
import com.example.data.repository.InventoryRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.security.MessageDigest
import java.time.Instant

data class SupabaseSyncResult(
    val uploaded: Int,
    val downloaded: Int,
    val auditLogs: Int,
    val serverTimestamp: Long
)

internal fun resolveOwnerGlobalDeleteWarehouseIds(
    localWarehouseIds: List<Long>,
    remoteWarehouseIdsByLocalId: Map<Long, String>
): List<String> {
    val mappedIds = localWarehouseIds.mapNotNull(remoteWarehouseIdsByLocalId::get).distinct()
    return mappedIds.ifEmpty {
        remoteWarehouseIdsByLocalId.values.firstOrNull()?.let(::listOf).orEmpty()
    }
}

internal fun refreshStaleSerialSnapshotEvents(
    queuedEvents: JSONArray,
    latestSerialRows: Map<Long, CloudEntityUpsert>
): JSONArray {
    val refreshed = JSONArray()
    for (eventIndex in 0 until queuedEvents.length()) {
        val event = queuedEvents.optJSONObject(eventIndex) ?: continue
        val payload = event.optJSONObject("payload")
        if (event.optString("operationType") !in setOf("EDIT_SERIALS", "SERIAL_RECONCILIATION") ||
            payload?.optString("kind") != "ENTITY_SNAPSHOT"
        ) {
            refreshed.put(JSONObject(event.toString()))
            continue
        }

        val inputRecords = payload.optJSONArray("records") ?: JSONArray()
        val records = JSONArray()
        val warehouseScopes = linkedSetOf<Long>()
        for (recordIndex in 0 until inputRecords.length()) {
            val row = inputRecords.optJSONObject(recordIndex) ?: continue
            if (row.optString("entity_type") != "serial") {
                records.put(JSONObject(row.toString()))
                val oldScopes = row.optJSONArray("warehouseLocalIds") ?: JSONArray()
                for (scopeIndex in 0 until oldScopes.length()) {
                    val scopeId = oldScopes.optLong(scopeIndex)
                    if (scopeId > 0L) warehouseScopes += scopeId
                }
                continue
            }

            val localId = row.optLong("local_id", 0L)
            val latest = latestSerialRows[localId] ?: continue
            val latestWarehouseId = when (val value = latest.payload["warehouseId"]) {
                is Number -> value.toLong()
                is String -> value.toLongOrNull() ?: 0L
                else -> 0L
            }
            val scopes = JSONArray()
            if (latestWarehouseId > 0L) {
                scopes.put(latestWarehouseId)
                warehouseScopes += latestWarehouseId
            }
            records.put(
                JSONObject()
                    .put("document_id", latest.docId)
                    .put("entity_type", latest.entityType)
                    .put("local_id", latest.localId)
                    .put("payload", JSONObject(latest.payload))
                    .put("is_deleted", latest.isDeleted)
                    .put("warehouseLocalIds", scopes)
            )
        }

        // A row deleted locally is omitted here; its dedicated serial tombstone
        // event is preserved elsewhere in the outbox and remains authoritative.
        // If no serial state remains, an empty old edit must not block newer events.
        if (records.length() == 0) continue

        val updatedEvent = JSONObject(event.toString())
        updatedEvent.put(
            "warehouseLocalIds",
            JSONArray().also { scopes -> warehouseScopes.sorted().forEach { scopeId -> scopes.put(scopeId) } }
        )
        updatedEvent.getJSONObject("payload").put("records", records)
        refreshed.put(updatedEvent)
    }
    return refreshed
}

/**
 * Serial uniqueness is checked by a deferred database constraint at commit.
 * If an offline deletion is queued after an older serial edit, uploading the edit
 * first makes the still-active cloud copy collide with the newly edited unit.
 * Upload serial tombstones before the first active serial snapshot; leave every
 * unrelated event and the relative order of non-tombstone events unchanged.
 */
internal fun prioritizeSerialDeletionOrder(
    activeSerialEvents: List<Boolean>,
    serialTombstoneEvents: List<Boolean>
): List<Int> {
    val originalIndexes = activeSerialEvents.indices.toList()
    val firstActiveIndex = activeSerialEvents.indexOfFirst { it }
    if (firstActiveIndex < 0) return originalIndexes
    val movedIndexes = originalIndexes.filter { index ->
        index > firstActiveIndex && serialTombstoneEvents.getOrElse(index) { false }
    }.toSet()
    if (movedIndexes.isEmpty()) return originalIndexes
    val moved = originalIndexes.filter { it in movedIndexes }
    return buildList {
        originalIndexes.forEach { index ->
            if (index == firstActiveIndex) addAll(moved)
            if (index !in movedIndexes) add(index)
        }
    }
}

internal fun prioritizeSerialDeletionSnapshots(queuedEvents: JSONArray): JSONArray {
    fun serialRows(event: JSONObject): JSONArray? {
        val payload = event.optJSONObject("payload") ?: return null
        if (payload.optString("kind") != "ENTITY_SNAPSHOT") return null
        return payload.optJSONArray("records")
    }
    fun containsSerialTombstone(event: JSONObject): Boolean {
        val rows = serialRows(event) ?: return false
        return (0 until rows.length()).any { index ->
            val row = rows.optJSONObject(index) ?: return@any false
            row.optString("entity_type") == "serial" && row.optBoolean("is_deleted", false)
        }
    }
    fun containsActiveSerial(event: JSONObject): Boolean {
        val rows = serialRows(event) ?: return false
        return (0 until rows.length()).any { index ->
            val row = rows.optJSONObject(index) ?: return@any false
            row.optString("entity_type") == "serial" && !row.optBoolean("is_deleted", false)
        }
    }
    val original = (0 until queuedEvents.length()).mapNotNull { index -> queuedEvents.optJSONObject(index) }
    val order = prioritizeSerialDeletionOrder(
        activeSerialEvents = original.map(::containsActiveSerial),
        serialTombstoneEvents = original.map(::containsSerialTombstone)
    )
    return JSONArray().also { result -> order.forEach { index -> result.put(original[index]) } }
}

/**
 * Local-first operation transport. Room remains the inventory source of truth.
 * The owner publishes a scoped bootstrap snapshot; later changes travel as operation events.
 * Pending events are stored in an app-private durable file until acknowledged.
 */
class SupabaseSyncEngine(
    context: Context,
    private val repository: InventoryRepository,
    private val preferences: UserPreferencesManager,
    private val cloud: SupabaseOperationRepository
) {
    private val appContext = context.applicationContext
    private val syncMutex = Mutex()
    private val outboxMutex = Mutex()
    private val localSerialMutationMutex = Mutex()
    @Volatile private var lastSubPersonnelHydrationAt = 0L
    private val outboxFile = File(appContext.noBackupFilesDir, "supabase-stock-outbox.json")
    private val notificationManager = AppNotificationManager(appContext)

    /**
     * Watches this exact SUB device row. The table remains readable by its owner
     * after revocation so the online device receives the is_revoked update immediately.
     */
    suspend fun observeDeviceRevocation(onRevoked: suspend () -> Unit) {
        if (preferences.deviceRoleFlow.first() != DeviceRole.SUB) return
        val workspaceId = preferences.getSupabaseWorkspaceId()
        val deviceId = preferences.getSupabaseDeviceId()
        if (workspaceId.isBlank() || deviceId.isBlank()) return

        val client = com.example.data.cloud.SupabaseAuthClient.client
        val channel = client.realtime.channel("device-revocation-$deviceId")
        val changes = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "devices"
        }
        try {
            coroutineScope {
                // Start collecting before subscribing so a revocation cannot fall
                // into the small gap between channel join and flow collection.
                val revokedEvent = async(start = CoroutineStart.UNDISPATCHED) {
                    changes.first { change ->
                        val changedDeviceId = (change.record["id"] as? JsonPrimitive)?.contentOrNull
                        changedDeviceId == deviceId &&
                            (change.record["is_revoked"] as? JsonPrimitive)?.booleanOrNull == true
                    }
                }
                client.realtime.connect()
                channel.subscribe(blockUntilSubscribed = true)

                // Close the small race between the last sync and joining the realtime channel.
                if (!cloud.isMyWorkspaceDeviceActive(workspaceId, deviceId)) {
                    revokedEvent.cancel()
                    clearRevokedSubDeviceLocally()
                    onRevoked()
                    return@coroutineScope
                }

                revokedEvent.await()
                clearRevokedSubDeviceLocally()
                onRevoked()
            }
        } finally {
            runCatching { client.realtime.removeChannel(channel) }
        }
    }

    /**
     * Wait for workspace operations committed by another device. The caller performs
     * a normal authenticated sync, which reads only events addressed to this device.
     * WorkManager remains the offline/background fallback if Android suspends this flow.
     */
    suspend fun observeWorkspaceOperations(onRemoteChange: suspend (sourceDeviceId: String) -> Unit) {
        com.example.data.cloud.SupabaseAuthClient.awaitInitialization()
        if (com.example.data.cloud.SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) return
        val workspaceId = preferences.getSupabaseWorkspaceId()
        val deviceId = preferences.getSupabaseDeviceId()
        if (workspaceId.isBlank() || deviceId.isBlank()) return

        val client = com.example.data.cloud.SupabaseAuthClient.client
        val channel = client.realtime.channel("workspace-stock-operations-$deviceId")
        val roleChannel = client.realtime.channel("workspace-role-changes-$deviceId")
        val permissionChannel = client.realtime.channel("workspace-warehouse-permissions-$deviceId")
        // This supabase-kt version does not expose the Realtime filter setter.
        // RLS limits rows sent to the authenticated member; verify workspace and
        // source device again before using an insert as a sync wake-up signal.
        val changes = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "stock_operations"
        }
        // The membership publication contains only the authenticated user's row under
        // members_read RLS. It wakes the old owner immediately after an atomic role swap.
        val membershipChanges = roleChannel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "workspace_members"
        }
        // Owners are allowed by RLS to observe all grants in their workspace;
        // secondary accounts can observe only their own membership rows. Any
        // insert/delete/update wakes a scoped permission refresh on the client.
        val warehousePermissionInserts = permissionChannel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "warehouse_memberships"
        }
        val warehousePermissionUpdates = permissionChannel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "warehouse_memberships"
        }
        val warehousePermissionDeletes = permissionChannel.postgresChangeFlow<PostgresAction.Delete>(schema = "public") {
            table = "warehouse_memberships"
        }
        try {
            coroutineScope {
                val operationEvents = async(start = CoroutineStart.UNDISPATCHED) {
                    changes.collect { change ->
                        val sourceWorkspace = (change.record["workspace_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        val sourceDevice = (change.record["device_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        if (sourceWorkspace == workspaceId &&
                            sourceDevice.isNotBlank() &&
                            sourceDevice != deviceId
                        ) {
                            onRemoteChange(sourceDevice)
                        }
                    }
                }
                val roleEvents = async(start = CoroutineStart.UNDISPATCHED) {
                    membershipChanges.collect { change ->
                        val changedWorkspace = (change.record["workspace_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        val changedUser = (change.record["user_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        val currentUser = com.example.data.cloud.SupabaseAuthClient.currentUserIdOrNull().orEmpty()
                        if (changedWorkspace == workspaceId && changedUser == currentUser) {
                            onRemoteChange("workspace-role-change")
                        }
                    }
                }
                val permissionInsertEvents = async(start = CoroutineStart.UNDISPATCHED) {
                    warehousePermissionInserts.collect { onRemoteChange("warehouse-permissions-change") }
                }
                val permissionUpdateEvents = async(start = CoroutineStart.UNDISPATCHED) {
                    warehousePermissionUpdates.collect { onRemoteChange("warehouse-permissions-change") }
                }
                val permissionDeleteEvents = async(start = CoroutineStart.UNDISPATCHED) {
                    warehousePermissionDeletes.collect { onRemoteChange("warehouse-permissions-change") }
                }
                client.realtime.connect()
                channel.subscribe(blockUntilSubscribed = true)
                roleChannel.subscribe(blockUntilSubscribed = true)
                permissionChannel.subscribe(blockUntilSubscribed = true)
                // Catch up any operation that committed while the socket was offline
                // or before the subscriptions became active.
                onRemoteChange("realtime-connected")
                operationEvents.await()
                roleEvents.await()
                permissionInsertEvents.await()
                permissionUpdateEvents.await()
                permissionDeleteEvents.await()
            }
        } finally {
            runCatching { client.realtime.removeChannel(channel) }
            runCatching { client.realtime.removeChannel(roleChannel) }
            runCatching { client.realtime.removeChannel(permissionChannel) }
        }
    }

    private suspend fun ensureSubDeviceStillAuthorized(workspaceId: String, deviceId: String) {
        if (preferences.deviceRoleFlow.first() != DeviceRole.SUB) return
        if (!cloud.isMyWorkspaceDeviceActive(workspaceId, deviceId)) {
            clearRevokedSubDeviceLocally()
            throw IllegalStateException("DEVICE_REVOKED: تم طرد هذا الجهاز من مساحة العمل")
        }
    }

    private suspend fun clearRevokedSubDeviceLocally() {
        // Do not delete Supabase identity: the same Google account must be able to
        // submit a new join request and recover the owner's retained history/grants.
        repository.clearAllUserData(preserveAuditLogs = false)
        runCatching { outboxMutex.withLock { outboxFile.delete() } }
        preferences.markSubDeviceKicked()
    }

    suspend fun enqueueVoucherUpsert(
        voucherId: Long,
        operationType: String,
        title: String,
        details: String,
        actorName: String,
        deviceName: String,
        notifyOnRemote: Boolean = true
    ) {
        val snapshot = repository.getVoucherWithItemsById(voucherId)
            ?: throw IllegalStateException("تعذر تجهيز السند للمزامنة")
        val voucher = snapshot.voucher
        val payload = JSONObject()
            .put("kind", "VOUCHER_UPSERT")
            .put("voucher", voucherToJson(voucher))
            .put("items", JSONArray().also { array -> snapshot.items.forEach { array.put(voucherItemToJson(it)) } })
            .put("scopeItemIds", JSONArray().also { ids ->
                snapshot.items.map { it.itemId }.distinct().forEach(ids::put)
            })
            .put("auditTitle", title)
            .put("auditDetails", details)
            .put("actorName", actorName)
            .put("deviceName", deviceName)
            .put("notifyOnRemote", notifyOnRemote)
            .put("timestamp", System.currentTimeMillis())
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
        details: String,
        actorName: String,
        deviceName: String,
        preserveStock: Boolean = false,
        stockBaselines: List<StockAdjustmentLog> = emptyList(),
        scopeItemIds: Set<Long> = emptySet()
    ) {
        enqueue(
            operationType = operationType,
            warehouseIds = warehouseIds,
            payload = JSONObject()
                .put("kind", "VOUCHER_DELETE")
                .put("voucherId", voucherId)
                .put("preserveStock", preserveStock)
                .put("scopeItemIds", JSONArray().also { ids ->
                    scopeItemIds.distinct().forEach(ids::put)
                })
                .put("stockBaselines", JSONArray().also { array ->
                    stockBaselines.forEach { baseline ->
                        array.put(
                            JSONObject()
                                .put("id", baseline.id)
                                .put("warehouseId", baseline.warehouseId)
                                .put("itemId", baseline.itemId)
                                .put("oldQuantity", baseline.oldQuantity)
                                .put("newQuantity", baseline.newQuantity)
                                .put("reasonNote", baseline.reasonNote)
                                .put("adjustedAt", baseline.adjustedAt)
                        )
                    }
                })
                .put("auditTitle", title)
                .put("auditDetails", details)
                .put("actorName", actorName)
                .put("deviceName", deviceName)
                .put("timestamp", System.currentTimeMillis()),
            title = title,
            details = details
        )
    }

    suspend fun enqueueAuditOperation(
        operationType: String,
        warehouseIds: Set<Long>,
        title: String,
        details: String,
        actorName: String,
        deviceName: String,
        scopeItemIds: Set<Long> = emptySet(),
        scopePersonnelMainUnits: Set<String> = emptySet()
    ) {
        val payload = JSONObject()
            .put("kind", "AUDIT_LOG")
            .put("scopeItemIds", JSONArray().also { ids -> scopeItemIds.distinct().forEach(ids::put) })
            .put("personnelMainUnits", JSONArray().also { units ->
                scopePersonnelMainUnits.map(String::trim).filter(String::isNotBlank).distinct().forEach(units::put)
            })
            .put("auditTitle", title)
            .put("auditDetails", details)
            .put("actorName", actorName)
            .put("deviceName", deviceName)
            .put("timestamp", System.currentTimeMillis())
        enqueue(
            operationType = operationType,
            warehouseIds = warehouseIds,
            payload = payload,
            title = title,
            details = details
        )
    }

    suspend fun enqueueAuditLogDeletion(
        operationType: String,
        warehouseIds: Set<Long>,
        logs: List<OperationAuditLog>,
        title: String,
        details: String,
        actorName: String,
        deviceName: String
    ) {
        require(logs.isNotEmpty()) { "لم يتم تحديد سجلات لحذفها" }
        val operationIds = linkedSetOf<String>()
        val auditIds = linkedSetOf<String>()
        val fingerprints = JSONArray()
        val cloudMarker = Regex("""\[cloud-operation:([0-9a-fA-F-]{36})\]""")
        val auditMarker = Regex("""\[supabase-audit:([0-9a-fA-F-]{36})\]""")
        val trailingMarker = Regex("""\s*•?\s*\[(?:cloud-operation|supabase-audit):[0-9a-fA-F-]{36}\]\s*$""")
        logs.forEach { log ->
            cloudMarker.findAll(log.details).forEach { operationIds += it.groupValues[1] }
            auditMarker.findAll(log.details).forEach { auditIds += it.groupValues[1] }
            val cleanDetails = log.details.replace(trailingMarker, "").trim()
            fingerprints.put(
                JSONObject()
                    .put("timestamp", log.timestamp)
                    .put("actorName", log.actorName)
                    .put("deviceName", log.deviceName)
                    .put("operationType", log.operationType)
                    .put("title", log.title)
                    .put("details", cleanDetails)
            )
        }
        val payload = JSONObject()
            .put("kind", "AUDIT_LOG_DELETE")
            .put("operationIds", JSONArray().also { ids -> operationIds.forEach(ids::put) })
            .put("auditIds", JSONArray().also { ids -> auditIds.forEach(ids::put) })
            .put("fingerprints", fingerprints)
            .put("auditTitle", title)
            .put("auditDetails", details)
            .put("actorName", actorName)
            .put("deviceName", deviceName)
            .put("timestamp", System.currentTimeMillis())
        enqueue(
            operationType = operationType,
            warehouseIds = warehouseIds,
            payload = payload,
            title = title,
            details = details
        )
    }

    suspend fun enqueueEntitySnapshot(
        operationType: String,
        warehouseIds: Set<Long>,
        targetItemIds: Set<Long>,
        targetVoucherIds: Set<Long>,
        includeSerialSubUnits: Boolean = false,
        deletedSerialSubUnitIds: Set<Long> = emptySet(),
        deletedSerialRecords: List<ItemUnitSerialRecord> = emptyList(),
        deletedPersonnelIds: Set<Long> = emptySet(),
        deletedPersonnelMainUnits: Map<Long, String> = emptyMap(),
        deletedPersonnelOptionIds: Set<Long> = emptySet(),
        deletedBeneficiaryIds: Set<Long> = emptySet(),
        deletedSupplierIds: Set<Long> = emptySet(),
        deletedPartyIds: Set<Long> = emptySet(),
        deletedItemStatusIds: Set<Long> = emptySet(),
        deletedCategoryIds: Set<Long> = emptySet(),
        deletedUnitIds: Set<Long> = emptySet(),
        deletedSmallerUnitIds: Set<Long> = emptySet(),
        deletedWarehouseIds: Set<Long> = emptySet(),
        deletedWarehouseNames: Map<Long, String> = emptyMap(),
        deletedAdjustmentIds: Set<Long> = emptySet(),
        serialRecordsOverride: List<ItemUnitSerialRecord>? = null,
        targetAdjustmentIdsOverride: Set<Long>? = null,
        title: String,
        details: String,
        actorName: String,
        deviceName: String
    ) {
        // Capture Room before waiting behind an in-flight cloud pull. Otherwise a
        // sync that already owns the mutex can merge an older cloud snapshot first
        // and the queued event would accidentally capture that rolled-back state.
        val globalCatalogSnapshot = operationType in setOf(
            "ADD_OR_MANAGE_CATALOG",
            "EDIT_CATALOG_ITEMS",
            "DELETE_ITEM",
            "MANAGE_UNITS_AND_CATEGORIES"
        )
        val allRecords = when {
            serialRecordsOverride != null || targetAdjustmentIdsOverride != null ->
                repository.exportScopedWarehouseItemsForCloud(
                    warehouseIds = warehouseIds,
                    itemIds = targetItemIds,
                    serialRecordsOverride = serialRecordsOverride,
                    targetAdjustmentIdsOverride = targetAdjustmentIdsOverride,
                    includeAdjustmentHistory = operationType != "EDIT_SERIALS"
                )

            // Deletes are represented by explicit tombstones below; no full export is needed.
            operationType in setOf("DELETE_WAREHOUSE", "DELETE_ITEM") -> emptyList()

            // A catalogue edit for selected items publishes only those item rows.
            operationType in setOf("ADD_OR_MANAGE_CATALOG", "EDIT_CATALOG_ITEMS") &&
                targetItemIds.isNotEmpty() &&
                !includeSerialSubUnits ->
                repository.exportCatalogItemsForCloud(targetItemIds)

            // Normal warehouse edits only need the selected items in the selected stores.
            warehouseIds.isNotEmpty() &&
                targetItemIds.isNotEmpty() &&
                !includeSerialSubUnits &&
                !globalCatalogSnapshot ->
                repository.exportScopedWarehouseItemsForCloud(
                    warehouseIds,
                    targetItemIds,
                    includeAdjustmentHistory = operationType != "EDIT_SERIALS"
                )

            // Editing a warehouse requires only its own warehouse row.
            warehouseIds.isNotEmpty() &&
                targetItemIds.isEmpty() &&
                !includeSerialSubUnits &&
                operationType == "EDIT_OR_DELETE" ->
                repository.exportScopedWarehousesForCloud(warehouseIds)

            else -> repository.exportAllEntitiesForCloud()
        }
        withContext(Dispatchers.IO) {
            outboxMutex.withLock {
        val vouchersById = allRecords.filter { it.entityType == "voucher" }.associateBy { it.localId }
        fun asLong(value: Any?): Long? = when (value) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        }
        fun scopeIds(record: CloudEntityUpsert): Set<Long> = when (record.entityType) {
            "warehouse" -> setOf(record.localId)
            "association", "adjustment", "serial", "personnel", "personnel_option" ->
                setOfNotNull(asLong(record.payload["warehouseId"]))
            "voucher" -> setOfNotNull(
                asLong(record.payload["sourceWarehouseId"]),
                asLong(record.payload["destinationWarehouseId"])
            )
            "voucher_item" -> {
                val voucherId = asLong(record.payload["voucherId"])
                val voucher = voucherId?.let(vouchersById::get)
                if (voucher == null) emptySet() else setOfNotNull(
                    asLong(voucher.payload["sourceWarehouseId"]),
                    asLong(voucher.payload["destinationWarehouseId"])
                )
            }
            else -> emptySet()
        }
        val catalogAction = operationType in setOf(
            "ADD_OR_MANAGE_CATALOG",
            "EDIT_CATALOG_ITEMS",
            "DELETE_ITEM",
            "MANAGE_UNITS_AND_CATEGORIES"
        )
        val role = preferences.deviceRoleFlow.first()
        val devicePermissions = preferences.devicePermissionsFlow.first()
        val isCatalogDelete = operationType == "DELETE_ITEM"
        val scopedIds = if (isCatalogDelete && role == DeviceRole.SUB) emptySet() else warehouseIds
        val selected = allRecords.filter { record ->
            val rowScopes = scopeIds(record)
            val itemId = asLong(record.payload["itemId"])
            when (record.entityType) {
                "serial_sub_unit" -> includeSerialSubUnits
                "item" -> catalogAction && targetItemIds.isNotEmpty() && record.localId in targetItemIds
                "category", "unit", "smaller_unit", "beneficiary", "supplier", "party" ->
                    catalogAction && targetItemIds.isEmpty() && !includeSerialSubUnits
                "item_status" ->
                    catalogAction && role == DeviceRole.MAIN && targetItemIds.isEmpty() && !includeSerialSubUnits
                "warehouse" -> record.localId in scopedIds && operationType in setOf("EDIT_OR_DELETE", "ADD_OR_MANAGE_CATALOG")
                "association", "adjustment", "serial" ->
                    operationType != "DELETE_WAREHOUSE" && !isCatalogDelete &&
                        rowScopes.any { it in scopedIds } &&
                        (targetItemIds.isEmpty() || itemId in targetItemIds)
                "personnel" ->
                    operationType in setOf(
                        "EDIT_INVENTORY",
                        "ADD_PERSONNEL",
                        "EDIT_PERSONNEL",
                        "DELETE_PERSONNEL",
                        "EDIT_PERSONNEL_WITH_ARMING",
                        "EDIT_PERSONNEL_ARMING_ONLY",
                        "CORRECT_PERSONNEL_EXCEL",
                        "CORRECT_PERSONNEL_ARMING_EXCEL",
                        "CORRECT_PERSONNEL_EXCEL_WITH_ARMING"
                    ) && rowScopes.any { it in scopedIds }
                "personnel_option" ->
                    operationType in setOf("EDIT_INVENTORY", "ADD_OR_MANAGE_CATALOG") &&
                        rowScopes.any { it in scopedIds }
                else -> false
            }
        }.toMutableList()

        // A catalogue deletion removes the Room row, so publish an explicit tombstone.
        if (operationType == "DELETE_ITEM") {
            targetItemIds.forEach { id ->
                selected.removeAll { it.entityType == "item" && it.localId == id }
                selected += CloudEntityUpsert(
                    docId = "item_$id",
                    entityType = "item",
                    localId = id,
                    payload = mapOf("id" to id),
                    isDeleted = true
                )
            }
        }

        deletedCategoryIds.forEach { id ->
            selected.removeAll { it.entityType == "category" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "category_$id",
                entityType = "category",
                localId = id,
                payload = mapOf("id" to id),
                isDeleted = true
            )
        }
        deletedUnitIds.forEach { id ->
            selected.removeAll { it.entityType == "unit" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "unit_$id",
                entityType = "unit",
                localId = id,
                payload = mapOf("id" to id),
                isDeleted = true
            )
        }
        deletedSmallerUnitIds.forEach { id ->
            selected.removeAll { it.entityType == "smaller_unit" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "smaller_unit_$id",
                entityType = "smaller_unit",
                localId = id,
                payload = mapOf("id" to id),
                isDeleted = true
            )
        }

        if (includeSerialSubUnits) {
            deletedSerialSubUnitIds.forEach { id ->
                selected.removeAll { it.entityType == "serial_sub_unit" && it.localId == id }
                selected += CloudEntityUpsert(
                    docId = "serial_sub_unit_$id",
                    entityType = "serial_sub_unit",
                    localId = id,
                    payload = mapOf("id" to id),
                    isDeleted = true
                )
            }
        }
        // Serial-unit deletion must be replicated as an explicit tombstone. A normal
        // snapshot omits deleted Room rows and therefore cannot remove stale copies
        // from the linked device by itself.
        deletedSerialRecords.forEach { deleted ->
            selected.removeAll { it.entityType == "serial" && it.localId == deleted.id }
            selected += CloudEntityUpsert(
                docId = "serial_${deleted.id}",
                entityType = "serial",
                localId = deleted.id,
                payload = mapOf(
                    "id" to deleted.id,
                    "warehouseId" to deleted.warehouseId,
                    "itemId" to deleted.itemId
                ),
                isDeleted = true
            )
        }
        deletedPersonnelIds.forEach { id ->
            selected.removeAll { it.entityType == "personnel" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "personnel_$id",
                entityType = "personnel",
                localId = id,
                payload = mapOf(
                    "id" to id,
                    "warehouseId" to warehouseIds.firstOrNull(),
                    "mainUnit" to deletedPersonnelMainUnits[id].orEmpty()
                ),
                isDeleted = true
            )
        }
        deletedPersonnelOptionIds.forEach { id ->
            selected.removeAll { it.entityType == "personnel_option" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "personnel_option_$id",
                entityType = "personnel_option",
                localId = id,
                payload = mapOf("id" to id, "warehouseId" to warehouseIds.firstOrNull()),
                isDeleted = true
            )
        }
        deletedItemStatusIds.forEach { id ->
            selected.removeAll { it.entityType == "item_status" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "item_status_$id",
                entityType = "item_status",
                localId = id,
                payload = mapOf("id" to id),
                isDeleted = true
            )
        }
        deletedWarehouseIds.forEach { id ->
            selected.removeAll { it.entityType == "warehouse" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "warehouse_$id",
                entityType = "warehouse",
                localId = id,
                payload = mapOf(
                    "id" to id,
                    "name" to deletedWarehouseNames[id].orEmpty()
                ),
                isDeleted = true
            )
        }
        // Stock-adjustment history is a separate source of truth. Publish a tombstone
        // when its paired adjustment voucher is deleted so the other device removes the baseline too.
        deletedAdjustmentIds.forEach { id ->
            selected.removeAll { it.entityType == "adjustment" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "adj_$id",
                entityType = "adjustment",
                localId = id,
                payload = mapOf("id" to id),
                isDeleted = true
            )
        }
        // Explicit tombstones are required because deleted Room rows are absent
        // from the normal snapshot and cannot be inferred by linked devices.
        deletedBeneficiaryIds.forEach { id ->
            selected.removeAll { it.entityType == "beneficiary" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "beneficiary_$id", entityType = "beneficiary", localId = id,
                payload = mapOf("id" to id), isDeleted = true
            )
        }
        deletedSupplierIds.forEach { id ->
            selected.removeAll { it.entityType == "supplier" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "supplier_$id", entityType = "supplier", localId = id,
                payload = mapOf("id" to id), isDeleted = true
            )
        }
        deletedPartyIds.forEach { id ->
            selected.removeAll { it.entityType == "party" && it.localId == id }
            selected += CloudEntityUpsert(
                docId = "party_$id", entityType = "party", localId = id,
                payload = mapOf("id" to id), isDeleted = true
            )
        }
        if (selected.isEmpty()) return@withLock

        val permissionAnchor = if (
            role == DeviceRole.SUB &&
            (scopedIds.isEmpty() || isCatalogDelete || operationType == "MANAGE_UNITS_AND_CATEGORIES")
        ) {
            val catalogAllowed = when (operationType) {
                "EDIT_CATALOG_ITEMS" -> devicePermissions.canEditCatalogItems
                "DELETE_ITEM" -> devicePermissions.canDeleteItem
                "MANAGE_UNITS_AND_CATEGORIES" -> devicePermissions.canManageUnitsAndCategories
                else -> devicePermissions.canAddItems
            }
            check(catalogAllowed) { "لا توجد صلاحية لتعديل دليل الأصناف على هذا الجهاز" }
            devicePermissions.warehousePermissions.firstOrNull { it.canView }?.warehouseId
                ?: throw IllegalStateException("لا يوجد مخزن مصرح به لاستخدامه في مزامنة دليل الأصناف")
        } else null

        val recordJson = JSONArray()
        selected.sortedWith(compareBy({ it.entityType }, { it.docId })).forEach { record ->
            val recordScopes = scopeIds(record).distinct()
            recordJson.put(
                JSONObject()
                    .put("document_id", record.docId)
                    .put("entity_type", record.entityType)
                    .put("local_id", record.localId)
                    .put("payload", JSONObject(record.payload))
                    .put("is_deleted", record.isDeleted)
                    .put("warehouseLocalIds", JSONArray().also { ids ->
                        recordScopes.forEach { ids.put(it) }
                    })
            )
        }
        val operationScopes = when {
            isCatalogDelete && role == DeviceRole.SUB -> setOfNotNull(permissionAnchor)
            isCatalogDelete && role == DeviceRole.MAIN ->
                scopedIds.firstOrNull()?.let(::setOf).orEmpty()
            else -> (scopedIds + setOfNotNull(permissionAnchor) + selected.flatMap(::scopeIds)).toSet()
        }
        val queue = readQueue()
        val eventId = UUID.randomUUID().toString()
        queue.put(
            JSONObject()
                .put("clientOperationId", eventId)
                .put("operationType", operationType)
                .put("warehouseLocalIds", JSONArray().also { ids ->
                    operationScopes.sorted().forEach { ids.put(it) }
                })
                .put("payload", JSONObject()
                    .put("kind", "ENTITY_SNAPSHOT")
                    .put("records", recordJson)
                    .put("actorName", actorName)
                    .put("deviceName", deviceName)
                )
                .put("title", title)
                .put("details", details)
                .put("createdAt", System.currentTimeMillis())
        )
        writeQueue(queue)
            }
        }
    }

    private suspend fun enqueue(
        operationType: String,
        warehouseIds: Set<Long>,
        payload: JSONObject,
        title: String,
        details: String
    ) = withContext(Dispatchers.IO) {
        outboxMutex.withLock {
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
    }

    /** Frequent lightweight foreground heartbeat, separate from the heavier sync batch. */
    suspend fun heartbeatNow(appState: String = "FOREGROUND") {
        com.example.data.cloud.SupabaseAuthClient.awaitInitialization()
        if (com.example.data.cloud.SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) return
        val deviceId = preferences.getSupabaseDeviceId()
        val workspaceId = preferences.getSupabaseWorkspaceId()
        if (deviceId.isNotBlank() && workspaceId.isNotBlank()) {
            ensureSubDeviceStillAuthorized(workspaceId, deviceId)
            cloud.heartbeatDevice(deviceId, appState)
            // Keep the owner's linked-device cards fresh even when no inventory
            // operation is waiting; heartbeat runs independently every 30 seconds.
            if (preferences.deviceRoleFlow.first() == DeviceRole.MAIN) {
                refreshMainDevicePresence(workspaceId)
            }
        }
    }

    suspend fun syncOnce(): SupabaseSyncResult = withContext(Dispatchers.IO) {
        syncMutex.withLock {
        com.example.data.cloud.SupabaseAuthClient.awaitInitialization()
        check(preferences.hasCompletedLocalDatabaseStartupPreparation()) {
            "تم تأجيل المزامنة حتى اكتمال تهيئة قاعدة البيانات المحلية."
        }
        check(!com.example.data.cloud.SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) {
            "سجّل الدخول بحساب Google أولاً"
        }
        val workspaceId = preferences.getSupabaseWorkspaceId()
        val deviceId = preferences.getSupabaseDeviceId()
        check(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية جهاز Supabase غير مكتملة. أعد تسجيل الدخول أو اعتماد طلب الربط."
        }
        // Register (or refresh) this installation's push token after its workspace
        // identity is ready. The request runs independently and never delays inventory sync.
        (appContext as? com.example.InventoryApp)?.registerPushTokenAsync()

        var uploaded = 0
        var downloaded = 0
        // The server role is authoritative. This makes ownership changes converge on
        // every device at its next sync, without creating a second workspace.
        when (cloud.getMyWorkspaceRole(workspaceId, deviceId)) {
            "OWNER" -> {
                if (preferences.deviceRoleFlow.first() != DeviceRole.MAIN) {
                    preferences.clearSubPairingAndSwitchToMain()
                }
            }
            "SUBUSER", "MULTI_WAREHOUSE" -> {
                if (preferences.deviceRoleFlow.first() != DeviceRole.SUB) {
                    preferences.switchMainToCloudSubDevice(workspaceId, deviceId)
                }
            }
            else -> throw IllegalStateException("دور حساب مساحة العمل غير معروف")
        }
        val role = preferences.deviceRoleFlow.first()
        // Full history replay is only for a fresh/cleared secondary database (new
        // installation or approved re-link after revocation). Existing active
        // devices must not replay old snapshots over newer local/offline work.
        val hasLocalWorkspaceData = repository.allWarehouses.first().isNotEmpty()
        val hasImportedSnapshot = preferences.hasImportedWorkspaceSnapshot(deviceId)
        val hasImportedHistory = preferences.hasImportedWorkspaceHistory(deviceId)
        var restoreWasRequested = role == DeviceRole.SUB && preferences.isWorkspaceRestorePending()
        ensureSubDeviceStillAuthorized(workspaceId, deviceId)
        if (role == DeviceRole.SUB && !hasLocalWorkspaceData && !restoreWasRequested &&
            !hasImportedSnapshot && !hasImportedHistory
        ) {
            // A fresh installation has no local warehouses or successful restore markers.
            // Do not mistake a legitimate deletion of the last warehouse for a new device.
            preferences.markWorkspaceRestorePending()
            restoreWasRequested = true
        }
        val shouldRestoreSubHistory = role == DeviceRole.SUB && restoreWasRequested
        cloud.heartbeatDevice(deviceId, "FOREGROUND")
        if (role == DeviceRole.MAIN) refreshMainDevicePresence(workspaceId)
        if (role == DeviceRole.SUB) refreshSubDevicePermissions(workspaceId)
        // Read deletion receipts before mapping or uploading local warehouses. A remote hard
        // delete may already have removed the cloud mapping while this device still has an old
        // Room copy; recreating every missing mapping here would resurrect that warehouse.
        val pendingAtStart = cloud.listPendingOperations(deviceId, limit = 500)
        val cloudDeletedWarehouseIds = pendingAtStart
            .filter { (it.payload["kind"] as? JsonPrimitive)?.contentOrNull == "ENTITY_DELETIONS" }
            .flatMap { event ->
                (event.payload["deleted_records"] as? JsonArray).orEmpty().mapNotNull { value ->
                    val record = value as? JsonObject ?: return@mapNotNull null
                    if ((record["entity_type"] as? JsonPrimitive)?.contentOrNull != "warehouse") {
                        return@mapNotNull null
                    }
                    (record["local_id"] as? JsonPrimitive)?.longOrNull
                }
            }.toSet()

        // A new or re-approved account must use the owner's current database as its
        // canonical baseline. Download and validate it before discarding any old local
        // queue or activity log; if the owner has not published a snapshot, keep local data
        // intact and retry rather than replacing it with an empty database.
        if (role == DeviceRole.SUB && shouldRestoreSubHistory &&
            !preferences.hasImportedWorkspaceSnapshot(deviceId)
        ) {
            importInitialSubDeviceSnapshot(workspaceId, requireSnapshot = true)
            // Drop stale local pending edits/logs only after the owner baseline was
            // fetched and replaced successfully. Mark it last so a failed cleanup retries.
            outboxMutex.withLock { writeQueue(JSONArray()) }
            repository.clearOperationAuditLogs()
            preferences.markWorkspaceSnapshotImported(deviceId)
        }

        var queue = outboxMutex.withLock { JSONArray(readQueue().toString()) }
        val hasSerialEditsWaiting = (0 until queue.length()).any { index ->
            val queued = queue.optJSONObject(index) ?: return@any false
            queued.optString("operationType") in setOf("EDIT_SERIALS", "SERIAL_RECONCILIATION") &&
                queued.optJSONObject("payload")?.optString("kind") == "ENTITY_SNAPSHOT"
        }
        if (hasSerialEditsWaiting) {
            // Old queued EDIT_SERIALS snapshots may contain a previous value that the
            // user has since corrected. Read only the exact serial IDs in those events;
            // exporting every entity or every ammunition unit here can exhaust memory.
            localSerialMutationMutex.withLock {
                val baseQueue = outboxMutex.withLock { JSONArray(readQueue().toString()) }
                val queuedSerialIds = linkedSetOf<Long>()
                for (eventIndex in 0 until baseQueue.length()) {
                    val event = baseQueue.optJSONObject(eventIndex) ?: continue
                    if (event.optString("operationType") !in setOf("EDIT_SERIALS", "SERIAL_RECONCILIATION")) continue
                    val payload = event.optJSONObject("payload") ?: continue
                    if (payload.optString("kind") != "ENTITY_SNAPSHOT") continue
                    val records = payload.optJSONArray("records") ?: continue
                    for (recordIndex in 0 until records.length()) {
                        val record = records.optJSONObject(recordIndex) ?: continue
                        if (record.optString("entity_type") == "serial" && !record.optBoolean("is_deleted", false)) {
                            val id = record.optLong("local_id", 0L)
                            if (id > 0L) queuedSerialIds += id
                        }
                    }
                }
                val latestSerialRows = repository.exportSerialRecordsForCloud(queuedSerialIds)
                    .associateBy { it.localId }
                val refreshed = refreshStaleSerialSnapshotEvents(baseQueue, latestSerialRows)
                queue = replaceQueuePreservingConcurrentEvents(baseQueue, refreshed)
            }
        }

        // A serial deletion must reach the cloud before an older queued edit can
        // be rejected by the deferred duplicate-number constraint.
        queue = prioritizeSerialDeletionSnapshots(queue)

        // The 11->12 database migration stores the IDs it removed locally.
        // The owner must publish those tombstones once so older Supabase catalog
        // rows cannot be merged back into Room on the next sync.
        if (role == DeviceRole.MAIN) {
            val pendingLookupTombstones = repository.getPendingLookupDeletionTombstones()
            val alreadyQueued = linkedSetOf<Pair<String, Long>>()
            for (queueIndex in 0 until queue.length()) {
                val payload = queue.optJSONObject(queueIndex)?.optJSONObject("payload") ?: continue
                if (payload.optString("kind") != "ENTITY_SNAPSHOT") continue
                val records = payload.optJSONArray("records") ?: continue
                for (recordIndex in 0 until records.length()) {
                    val record = records.optJSONObject(recordIndex) ?: continue
                    val type = record.optString("entity_type")
                    val id = record.optLong("local_id", 0L)
                    if (record.optBoolean("is_deleted", false) &&
                        type in setOf("category", "unit", "smaller_unit", "item_status") && id > 0L
                    ) {
                        alreadyQueued += type to id
                    }
                }
            }
            val missingTombstones = pendingLookupTombstones.filterNot { it in alreadyQueued }
            if (missingTombstones.isNotEmpty()) {
                val tombstoneRecords = JSONArray()
                missingTombstones.forEach { (type, id) ->
                    val prefix = when (type) {
                        "category" -> "category"
                        "unit" -> "unit"
                        "smaller_unit" -> "smaller_unit"
                        "item_status" -> "item_status"
                        else -> return@forEach
                    }
                    tombstoneRecords.put(
                        JSONObject()
                            .put("document_id", "${prefix}_${id}")
                            .put("entity_type", type)
                            .put("local_id", id)
                            .put("payload", JSONObject().put("id", id))
                            .put("is_deleted", true)
                            .put("warehouseLocalIds", JSONArray())
                    )
                }
                val localWarehouseIds = repository.allWarehouses.first().map { it.id }
                queue = appendQueueEvent(
                    JSONObject()
                        .put("clientOperationId", UUID.randomUUID().toString())
                        .put("operationType", "MANAGE_UNITS_AND_CATEGORIES")
                        .put("warehouseLocalIds", JSONArray().also { ids ->
                            localWarehouseIds.forEach { ids.put(it) }
                        })
                        .put(
                            "payload",
                            JSONObject()
                                .put("kind", "ENTITY_SNAPSHOT")
                                .put("records", tombstoneRecords)
                                .put("actorName", "الجهاز الرئيسي")
                                .put("deviceName", "الجهاز الرئيسي")
                        )
                        .put("title", "حذف القوائم الافتراضية")
                        .put("details", "تم حذف حالة أو تصنيف أو وحدة قياس نهائياً من مساحة العمل")
                        .put("createdAt", System.currentTimeMillis())
                )
            }
        }

        fun eventWarehouseScopes(event: JSONObject): Set<Long> {
            val ids = linkedSetOf<Long>()
            val topLevel = event.optJSONArray("warehouseLocalIds")
            if (topLevel != null) for (i in 0 until topLevel.length()) ids += topLevel.optLong(i)
            val records = event.optJSONObject("payload")?.optJSONArray("records")
            if (records != null) for (i in 0 until records.length()) {
                val recordScopes = records.optJSONObject(i)?.optJSONArray("warehouseLocalIds") ?: continue
                for (j in 0 until recordScopes.length()) ids += recordScopes.optLong(j)
            }
            return ids.filter { it > 0L }.toSet()
        }
        fun eventWarehouseTombstones(event: JSONObject): Set<Long> {
            val records = event.optJSONObject("payload")?.optJSONArray("records") ?: return emptySet()
            return buildSet {
                for (i in 0 until records.length()) {
                    val record = records.optJSONObject(i) ?: continue
                    if (record.optString("entity_type") == "warehouse" && record.optBoolean("is_deleted", false)) {
                        val id = record.optLong("local_id", 0L)
                        if (id > 0L) add(id)
                    }
                }
            }
        }
        val queuedWarehouseDeletionIds = buildSet {
            for (i in 0 until queue.length()) addAll(eventWarehouseTombstones(queue.getJSONObject(i)))
        }

        // Drop stale outbox operations for a warehouse that already has a cloud deletion
        // receipt, or older outbox events preceding its local tombstone. Keep the tombstone
        // itself so that a create/delete sequence performed offline can still be finalized.
        val retainedQueue = JSONArray()
        for (i in 0 until queue.length()) {
            val event = queue.getJSONObject(i)
            val scopes = eventWarehouseScopes(event)
            val tombstones = eventWarehouseTombstones(event)
            val alreadyDeletedRemotely = scopes.any { it in cloudDeletedWarehouseIds }
            val staleLocalOperation = scopes.any { it in queuedWarehouseDeletionIds } && tombstones.isEmpty()
            if (!alreadyDeletedRemotely && !staleLocalOperation) retainedQueue.put(event)
        }
        if (retainedQueue.length() != queue.length()) {
            queue = replaceQueuePreservingConcurrentEvents(queue, retainedQueue)
        }

        val pendingWarehouseDeletionIds = cloudDeletedWarehouseIds + queuedWarehouseDeletionIds
        var remoteWarehouseMap = cloud.getMyWorkspaceWarehouseMap(workspaceId).associateBy { it.localId }

        // The owner publishes the initial inventory catalog and warehouse-scoped records.
        // A sub-device imports this snapshot only while it has no local warehouses, so a
        // later sync can never wipe local work or its pending operation outbox.
        if (role == DeviceRole.MAIN) {
            val localWarehouses = repository.allWarehouses.first()
            localWarehouses.forEach { warehouse ->
                if (remoteWarehouseMap[warehouse.id] == null &&
                    warehouse.id !in pendingWarehouseDeletionIds
                ) {
                    cloud.ensureCloudWarehouse(workspaceId, warehouse.id, warehouse.name)
                }
            }
            remoteWarehouseMap = cloud.getMyWorkspaceWarehouseMap(workspaceId).associateBy { it.localId }
            syncOwnerWarehouseGrants(workspaceId, remoteWarehouseMap)
        }

        // Learn deleted warehouse names from the complete outbox. This matters when a
        // device creates and deletes a warehouse while offline: older queued events still
        // need a stable cloud warehouse mapping so the later tombstone can be uploaded.
        val queuedDeletedWarehouseNames = mutableMapOf<Long, String>()
        for (queueIndex in 0 until queue.length()) {
            val queuedPayload = queue.optJSONObject(queueIndex)?.optJSONObject("payload") ?: continue
            if (queuedPayload.optString("kind") != "ENTITY_SNAPSHOT") continue
            val queuedRecords = queuedPayload.optJSONArray("records") ?: continue
            for (recordIndex in 0 until queuedRecords.length()) {
                val record = queuedRecords.optJSONObject(recordIndex) ?: continue
                if (record.optString("entity_type") == "warehouse" && record.optBoolean("is_deleted", false)) {
                    val localId = record.optLong("local_id", 0L)
                    val name = record.optJSONObject("payload")?.optString("name").orEmpty()
                    if (localId > 0L && name.isNotBlank()) queuedDeletedWarehouseNames[localId] = name
                }
            }
        }

        // Remove migration tombstones from the local pending table only after
        // their cloud snapshot has been accepted successfully.
        val acknowledgedLookupTombstones = linkedSetOf<Pair<String, Long>>()
        var firstUploadFailure: Exception? = null
        var firstBlockedOperationType = ""

        // Upload first. If any step fails, retain the stable idempotency key in the outbox.
        val remaining = JSONArray()
        for (index in 0 until queue.length()) {
            val event = queue.getJSONObject(index)
            try {
                val eventPayload = event.getJSONObject("payload")
                suspend fun resolveRemoteWarehouseId(localId: Long): String {
                    remoteWarehouseMap[localId]?.warehouseId?.let { return it }
                    if (role == DeviceRole.MAIN) {
                        val localName = repository.allWarehouses.first().firstOrNull { it.id == localId }?.name
                        val name = localName ?: queuedDeletedWarehouseNames[localId]
                            ?: throw IllegalStateException("لم يتم العثور على المخزن المحلي رقم $localId أو سجل حذفه")
                        val createdRemoteId = cloud.ensureCloudWarehouse(workspaceId, localId, name)
                        remoteWarehouseMap = cloud.getMyWorkspaceWarehouseMap(workspaceId).associateBy { it.localId }
                        return remoteWarehouseMap[localId]?.warehouseId ?: createdRemoteId
                    }
                    throw IllegalStateException("لا توجد صلاحية سحابية للمخزن رقم $localId. اطلب من المالك إعادة منح الصلاحية.")
                }

                val localIds = event.getJSONArray("warehouseLocalIds")
                val ownerGlobalCatalogDelete =
                    role == DeviceRole.MAIN && event.optString("operationType").equals("DELETE_ITEM", ignoreCase = true)
                val remoteIds = linkedSetOf<String>()
                if (ownerGlobalCatalogDelete) {
                    val localDeleteScopes = (0 until localIds.length()).map { localIds.getLong(it) }
                    remoteIds += resolveOwnerGlobalDeleteWarehouseIds(
                        localDeleteScopes,
                        remoteWarehouseMap.mapValues { (_, row) -> row.warehouseId }
                    )
                } else {
                    for (i in 0 until localIds.length()) {
                        remoteIds += resolveRemoteWarehouseId(localIds.getLong(i))
                    }
                }
                if (eventPayload.optString("kind") == "ENTITY_SNAPSHOT") {
                    val inputRecords = eventPayload.getJSONArray("records")
                    val cloudRecords = JSONArray()
                    for (recordIndex in 0 until inputRecords.length()) {
                        val input = inputRecords.getJSONObject(recordIndex)
                        val localScopes = input.optJSONArray("warehouseLocalIds") ?: JSONArray()
                        val mappedScopes = linkedSetOf<String>()
                        // Owner catalogue deletion is workspace-global. Child rows may
                        // still carry stale warehouse IDs from associations/serial units
                        // that were removed with an old warehouse. The item tombstone
                        // itself deletes all scoped copies server-side, so do not resolve
                        // any of those obsolete per-record local warehouse IDs.
                        if (!ownerGlobalCatalogDelete) {
                            for (scopeIndex in 0 until localScopes.length()) {
                                val localScopeId = localScopes.getLong(scopeIndex)
                                val remoteScope = resolveRemoteWarehouseId(localScopeId)
                                mappedScopes += remoteScope
                                remoteIds += remoteScope
                            }
                        }
                        val scopesToWrite = mappedScopes.toList()
                        if (scopesToWrite.isEmpty()) {
                            cloudRecords.put(
                                JSONObject()
                                    .put("document_id", input.getString("document_id"))
                                    .put("entity_type", input.getString("entity_type"))
                                    .put("local_id", input.getLong("local_id"))
                                    .put("warehouse_id", JSONObject.NULL)
                                    .put("payload", input.optJSONObject("payload") ?: JSONObject())
                                    .put("is_deleted", input.optBoolean("is_deleted", false))
                            )
                        } else {
                            scopesToWrite.forEach { remoteScope ->
                                cloudRecords.put(
                                    JSONObject()
                                        .put("document_id", input.getString("document_id"))
                                        .put("entity_type", input.getString("entity_type"))
                                        .put("local_id", input.getLong("local_id"))
                                        .put("warehouse_id", remoteScope)
                                        .put("payload", input.optJSONObject("payload") ?: JSONObject())
                                        .put("is_deleted", input.optBoolean("is_deleted", false))
                                )
                            }
                        }
                    }
                    cloud.pushCloudEntitySnapshot(
                        workspaceId = workspaceId,
                        deviceId = deviceId,
                        clientOperationId = event.getString("clientOperationId"),
                        warehouseIds = remoteIds.toList(),
                        records = Json.parseToJsonElement(cloudRecords.toString()).jsonArray,
                        operationType = event.getString("operationType"),
                        title = event.optString("title"),
                        details = event.optString("details")
                    )
                    for (recordIndex in 0 until inputRecords.length()) {
                        val record = inputRecords.optJSONObject(recordIndex) ?: continue
                        val type = record.optString("entity_type")
                        val id = record.optLong("local_id", 0L)
                        if (record.optBoolean("is_deleted", false) &&
                            type in setOf("category", "unit", "smaller_unit", "item_status") && id > 0L
                        ) {
                            acknowledgedLookupTombstones += type to id
                        }
                    }
                } else {
                    val operation = cloud.submitOperation(
                        workspaceId = workspaceId,
                        clientOperationId = event.getString("clientOperationId"),
                        deviceId = deviceId,
                        operationType = event.getString("operationType"),
                        warehouseIds = remoteIds,
                        payload = Json.parseToJsonElement(eventPayload.toString()).jsonObject,
                        title = event.optString("title"),
                        details = event.optString("details")
                    )
                    cloud.enqueueOperationReceipts(operation.id)
                }
                uploaded++
            } catch (error: Exception) {
                if (firstUploadFailure == null) {
                    firstUploadFailure = error
                    firstBlockedOperationType = event.optString("operationType")
                }
                val failureText = (error.message ?: error.javaClass.simpleName).lowercase()
                val accessRejected = listOf("401", "403", "permission denied", "not authorized", "row-level security")
                    .any(failureText::contains)
                AppDiagnostics.recordNonFatal(
                    context = appContext,
                    eventType = if (accessRejected) "PERMISSION_DENIED" else "SYNC_FAILURE",
                    throwable = error,
                    severity = if (accessRejected) "WARNING" else "ERROR"
                )
                remaining.put(event)
                // Preserve ordering: do not skip a blocked earlier operation and upload later ones.
                for (rest in index + 1 until queue.length()) remaining.put(queue.getJSONObject(rest))
                break
            }
        }
        val finalRemaining = replaceQueuePreservingConcurrentEvents(queue, remaining)
        if (acknowledgedLookupTombstones.isNotEmpty()) {
            repository.acknowledgePendingLookupDeletionTombstones(
                acknowledgedLookupTombstones.toList()
            )
        }

        // Never merge a cloud snapshot over Room while any local outbox event is
        // still blocked. A rejected upload followed by a pull used to restore stale
        // serial rows over the user's successful offline/local edit or deletion.
        if (finalRemaining.length() > 0) {
            val reason = firstUploadFailure?.localizedMessage
                ?.takeIf { it.isNotBlank() }
                ?: "تعذر اعتماد التغيير لدى الخادم"
            val operation = firstBlockedOperationType.ifBlank { "عملية مخزنية" }
            throw IllegalStateException(
                "تعذر رفع ($operation) إلى Supabase: $reason. احتُفظ بالتغيير في طابور المزامنة، " +
                    "وأوقفنا تنزيل ودمج البيانات السحابية حتى لا تستبدل نسخة أقدم بيانات هذا الجهاز.",
                firstUploadFailure
            )
        }

        // A previous app version acknowledged snapshot receipts without pulling their
        // cloud_entity_records. Repair the human-resources warehouse once (only those
        // three small entity families; never fetch the full serial/ammunition catalogue).
        var firstIncomingFailure: Exception? = null
        if (role == DeviceRole.MAIN) {
            try {
                importMainPersonnelBaselineIfNeeded(workspaceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                firstIncomingFailure = error
            }
        }

        // Snapshot receipts contain only a hash/count in stock_operations. Pull the
        // corresponding cloud_entity_records delta before acknowledging them. Use the
        // server operation timestamp so only rows changed in that upload are fetched.
        // Re-query after each acknowledged page; this drains queues larger than 500
        // without a 15-minute wait between pages or downloading unchanged serial rows.
        var pendingBatch = pendingAtStart
        var incomingBatches = 0
        while (pendingBatch.isNotEmpty() && incomingBatches < 20) {
            val snapshotEvents = pendingBatch.filter { event ->
                event.payload.containsKey("records_hash") ||
                    event.payload.containsKey("entity_record_count")
            }
            var snapshotMergeFailure: Exception? = null
            if (snapshotEvents.isNotEmpty()) {
                try {
                    mergeChangedCloudEntityRows(workspaceId, snapshotEvents, role)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    snapshotMergeFailure = error
                    if (firstIncomingFailure == null) firstIncomingFailure = error
                }
            }

            // Apply each delivery independently. One incompatible legacy event must
            // not block later valid operations; a failed snapshot remains unacknowledged.
            val successfullyAppliedOperationIds = mutableListOf<String>()
            for (event in pendingBatch) {
                val isSnapshotDelivery = event.payload.containsKey("records_hash") ||
                    event.payload.containsKey("entity_record_count")
                if (isSnapshotDelivery && snapshotMergeFailure != null) continue
                try {
                    applyIncomingEvent(event)
                    successfullyAppliedOperationIds += event.operationId
                    downloaded++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (firstIncomingFailure == null) firstIncomingFailure = error
                }
            }
            if (successfullyAppliedOperationIds.isNotEmpty()) {
                cloud.acknowledgeOperationsReceived(
                    operationIds = successfullyAppliedOperationIds,
                    deviceId = deviceId
                )
            }

            // A short page means the queue is drained. If a permanently incompatible
            // event remains, the next sync can retry it without spinning in this pass.
            if (pendingBatch.size < 500 || successfullyAppliedOperationIds.isEmpty()) break
            pendingBatch = cloud.listPendingOperations(deviceId, limit = 500)
            incomingBatches++
        }
        if (incomingBatches >= 20 && pendingBatch.size >= 500 && firstIncomingFailure == null) {
            firstIncomingFailure = IllegalStateException(
                "ما زالت هناك عمليات مزامنة كثيرة معلّقة؛ أُنجزت 20 دفعة وسيُستكمل الباقي في المزامنة التالية."
            )
        }

        if (role == DeviceRole.MAIN) {
            val ownerOutboxPending = outboxMutex.withLock { readQueue().length() > 0 }
            val bootstrapHashFile = File(appContext.noBackupFilesDir, "supabase-bootstrap-$workspaceId.sha256")
            // Publish the heavy full owner baseline only once. Subsequent local edits are
            // already represented by scoped outbox snapshots; re-exporting every serial
            // and personnel row just to recompute a SHA-256 on each sync is unnecessary.
            if (!ownerOutboxPending && !bootstrapHashFile.exists()) {
                remoteWarehouseMap = cloud.getMyWorkspaceWarehouseMap(workspaceId).associateBy { it.localId }
                uploadMainInventorySnapshot(workspaceId, deviceId, remoteWarehouseMap, force = false)
            }
        }

        // A newly approved/re-linked secondary device must recover the historical
        // vouchers and shared audit activity for warehouses visible to its account.
        // RLS on stock_operations and operation_audit_logs constrains both reads to
        // the owner's workspace or this member's warehouse memberships.
        if (role == DeviceRole.SUB) {
            importAuthorizedWorkspaceHistory(workspaceId, deviceId, shouldRestoreSubHistory)
        }

        // A deleted warehouse has already removed its server memberships. Refresh the
        // sub-device grants after applying deletion receipts, and reconcile the owner's
        // cached permission cards against the remaining local warehouses.
        if (role == DeviceRole.SUB) refreshSubDevicePermissions(workspaceId)
        if (role == DeviceRole.MAIN) refreshMainDevicePresence(workspaceId)

        firstIncomingFailure?.let { error ->
            throw IllegalStateException(
                "تعذر تطبيق إحدى العمليات المستلمة محلياً؛ تم تأكيد العمليات الناجحة فقط والإبقاء على العملية المتعثرة لإعادة المحاولة: ${error.localizedMessage ?: error.javaClass.simpleName}",
                error
            )
        }

        SupabaseSyncResult(uploaded, downloaded, downloaded, System.currentTimeMillis())
        }
    }

    /**
     * Imports the accessible server operation history exactly once per device activation.
     * Replaying in server timestamp order reconstructs old voucher upserts/deletions after
     * a kicked device has had its local database purged. Operation IDs make the replay
     * idempotent; audit RLS limits results to the warehouses granted to this member.
     */
    private suspend fun importAuthorizedWorkspaceHistory(
        workspaceId: String,
        deviceId: String,
        shouldRestoreHistory: Boolean
    ) {
        if (preferences.hasImportedWorkspaceHistory(deviceId) && !shouldRestoreHistory) return
        if (!shouldRestoreHistory) {
            preferences.markWorkspaceHistoryImported(deviceId)
            return
        }

        val operations = cloud.listOperations(workspaceId)
        val auditRows = cloud.listAudit(workspaceId)
        val activeAuditOperationIds = auditRows.mapNotNull { it.operationId }.toSet()

        // Keep audit deletion tombstones authoritative during history recovery.
        // Without this filter, a deleted legacy audit row (which has no cloud marker
        // in its local details) is removed by AUDIT_LOG_DELETE and then immediately
        // imported again from operation_audit_logs below.
        val deletedAuditOperationIds = linkedSetOf<String>()
        val deletedAuditIds = linkedSetOf<String>()
        val deletedAuditFingerprints = mutableListOf<OperationAuditLog>()
        operations.forEach operationLoop@{ operation ->
            val payload = operation.payload
            if ((payload["kind"] as? JsonPrimitive)?.contentOrNull != "AUDIT_LOG_DELETE") return@operationLoop
            (payload["operationIds"] as? JsonArray).orEmpty().forEach { value ->
                (value as? JsonPrimitive)?.contentOrNull?.let(deletedAuditOperationIds::add)
            }
            (payload["auditIds"] as? JsonArray).orEmpty().forEach { value ->
                (value as? JsonPrimitive)?.contentOrNull?.let(deletedAuditIds::add)
            }
            (payload["fingerprints"] as? JsonArray).orEmpty().forEach fingerprintLoop@{ value ->
                val row = value as? JsonObject ?: return@fingerprintLoop
                val timestamp = row["timestamp"]?.jsonPrimitive?.longOrNull ?: return@fingerprintLoop
                deletedAuditFingerprints += OperationAuditLog(
                    timestamp = timestamp,
                    actorName = row["actorName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    deviceName = row["deviceName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    operationType = row["operationType"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    title = row["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    details = row["details"]?.jsonPrimitive?.contentOrNull.orEmpty()
                )
            }
        }
        for (operation in operations) {
            val kind = (operation.payload["kind"] as? JsonPrimitive)?.contentOrNull
            // Do not replay historical audit operations whose server audit rows were deleted.
            if (kind !in setOf("VOUCHER_DELETE", "AUDIT_LOG", "AUDIT_LOG_DELETE")) continue
            if (kind == "AUDIT_LOG" && operation.id !in activeAuditOperationIds) continue

            applyIncomingEvent(
                com.example.data.cloud.SupabasePendingStockOperation(
                    operationId = operation.id,
                    workspaceId = operation.workspaceId,
                    clientOperationId = operation.clientOperationId,
                    actorUserId = operation.actorUserId,
                    deviceId = operation.deviceId,
                    operationType = operation.operationType,
                    warehouseIds = operation.warehouseIds,
                    payload = operation.payload,
                    status = operation.status,
                    createdAt = operation.createdAt,
                    receiptId = "historical-import"
                )
            )
        }

        val operationById = operations.associateBy { it.id }
        val knownLogs = repository.operationAuditLogs.first().toMutableList()
        for (audit in auditRows) {
            if (audit.operationType.equals("SERIAL_RECONCILIATION", ignoreCase = true) ||
                (audit.operationType.equals("EDIT_SERIALS", ignoreCase = true) &&
                    audit.title.contains("مراجعة تسوية ترقيم الصنف", ignoreCase = true))
            ) continue
            val marker = audit.operationId?.let { "[cloud-operation:$it]" }
                ?: "[supabase-audit:${audit.id}]"
            val sourceOperation = audit.operationId?.let(operationById::get)
            val actorName = (sourceOperation?.payload?.get("actorName") as? JsonPrimitive)
                ?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: audit.actorUserId
            val timestamp = (sourceOperation?.payload?.get("timestamp") as? JsonPrimitive)?.longOrNull
                ?: runCatching { Instant.parse(audit.createdAt).toEpochMilli() }
                    .getOrDefault(System.currentTimeMillis())
            val deviceLabel = (sourceOperation?.payload?.get("deviceName") as? JsonPrimitive)
                ?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: audit.deviceName.ifBlank { "جهاز مرتبط" }
            val wasDeleted = audit.id in deletedAuditIds ||
                audit.operationId?.let { it in deletedAuditOperationIds } == true ||
                deletedAuditFingerprints.any { deleted ->
                    deleted.actorName == actorName &&
                        deleted.deviceName == deviceLabel &&
                        deleted.operationType == audit.operationType &&
                        deleted.title == audit.title &&
                        deleted.details.trim() == audit.details.trim() &&
                        kotlin.math.abs(deleted.timestamp - timestamp) <= 180_000L
                }
            if (wasDeleted) continue
            val duplicateLocalLog = knownLogs.any { local ->
                local.actorName == actorName &&
                    local.deviceName == deviceLabel &&
                    local.operationType == audit.operationType &&
                    local.title == audit.title &&
                    local.details.replace(
                        Regex("""\s*•?\s*\[(?:cloud-operation|supabase-audit):[0-9a-fA-F-]{36}\]\s*$"""),
                        ""
                    ).trim() == audit.details.trim() &&
                    kotlin.math.abs(local.timestamp - timestamp) <= 180_000L
            }
            if (knownLogs.any { marker in it.details } || duplicateLocalLog) continue

            val imported = OperationAuditLog(
                timestamp = timestamp,
                actorName = actorName,
                deviceName = deviceLabel,
                operationType = audit.operationType,
                title = audit.title,
                details = listOf(audit.details, marker).filter { it.isNotBlank() }.joinToString(" • ")
            )
            repository.recordOperation(imported)
            knownLogs += imported
        }

        preferences.markWorkspaceHistoryImported(deviceId)
    }

    private suspend fun refreshMainDevicePresence(workspaceId: String) {
        val remoteDevices = cloud.listWorkspaceDevicePresence(workspaceId)
            .filterNot { it.isRevoked }
            .associateBy { it.deviceFingerprint.trim().lowercase() }
        val localSlots = preferences.getLinkedSubDevicesSnapshot()
        val activeWarehouseIds = repository.allWarehouses.first().map { it.id }.toSet()
        val now = System.currentTimeMillis()
        val refreshed = localSlots.map { slot ->
            val remote = remoteDevices[slot.boundInstallationId.trim().lowercase()]
            val lastSeen = remote?.lastSeenAt?.let { value ->
                runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
            } ?: slot.lastSeenAt
            // DataStore grants are a cached copy of the server permissions. Remove stale
            // references to warehouses no longer present locally, but preserve every grant
            // belonging to a warehouse that still exists and preserve global device flags.
            val liveWarehouseGrants = slot.warehousePermissions.filter { it.warehouseId in activeWarehouseIds }
            val grantsChanged = liveWarehouseGrants.size != slot.warehousePermissions.size
            if (lastSeen != slot.lastSeenAt || grantsChanged) {
                slot.copy(
                    lastSeenAt = lastSeen,
                    warehousePermissions = liveWarehouseGrants,
                    updatedAt = if (grantsChanged) now else slot.updatedAt
                )
            } else {
                slot
            }
        }
        // Persist heartbeat timestamps and remove cached grants for deleted warehouses.
        if (refreshed != localSlots) preferences.saveLinkedSubDevices(refreshed)
    }

    /**
     * Reconcile explicit warehouse grants kept on the main device with Supabase.
     * Older linked accounts may have valid local grants but no warehouse_memberships
     * rows, which prevents their devices from receiving scoped inventory events.
     */
    private suspend fun syncOwnerWarehouseGrants(
        workspaceId: String,
        remoteWarehouseMap: Map<Long, com.example.data.cloud.SupabaseWarehouseMapRow>
    ) {
        val slots = preferences.getLinkedSubDevicesSnapshot()
            .filter { it.isClaimed && !it.isKicked && !it.wasUnlinked && it.sessionToken == "SUPABASE_ACCOUNT" && it.id.matches(Regex("^[0-9a-fA-F-]{36}$")) }
        if (slots.isEmpty()) return
        val warehouses = repository.allWarehouses.first()
        val grantsPayload = JSONArray()
        val perUser = linkedMapOf<String, Map<String, JsonObject>>()

        for (slot in slots) {
            val selected = if (slot.canViewAllWarehouses && slot.warehousePermissions.isEmpty()) {
                warehouses.map { warehouse ->
                    WarehousePermission(
                        warehouseId = warehouse.id, canView = true,
                        canInward = slot.canInward, canDisburse = slot.canDisburse,
                        canTransfer = false, canExcludeSerialUnits = false, canAdjust = slot.canEditInventory,
                        canReports = true, canEdit = slot.canEditDelete,
                        canEditInventory = slot.canEditInventory, canDeleteItem = slot.canDeleteItem,
                        canAddItem = slot.canAddItems, canDeleteWarehouse = false
                    )
                }
            } else slot.warehousePermissions.map { it.withVisibilityForGrantedActions() }
                .filter { it.canView && remoteWarehouseMap.containsKey(it.warehouseId) }
                .map { grant ->
                    val isPersonnelWarehouse = warehouses.firstOrNull { it.id == grant.warehouseId }
                        ?.name?.trim()?.equals("البشرية", ignoreCase = true) == true
                    if (!isPersonnelWarehouse) grant else grant.copy(
                        canRestoreExcludedItems = false,
                        canDeleteExcludedItems = false,
                        canRestoreDeletedItems = false,
                        canDeleteDeletedItems = false,
                        canRestoreDeletedExcludedItems = false,
                        canDeleteDeletedExcludedItems = false
                    )
                }
            if (selected.isEmpty()) {
                // An empty selection is an explicit revocation of every prior warehouse grant.
                // Do not skip it: save_warehouse_permissions replaces the member's previous set.
                perUser[slot.id] = emptyMap()
                grantsPayload.put(
                    JSONObject()
                        .put("user", slot.id)
                        .put("warehouses", JSONArray())
                )
                continue
            }
            val cloudGrants = linkedMapOf<String, JsonObject>()
            selected.forEach { grant ->
                val cloudId = remoteWarehouseMap[grant.warehouseId]?.warehouseId
                    ?: throw IllegalStateException("المخزن المحلي ${grant.warehouseId} غير مرتبط بسجل Supabase")
                val permissionJson = JSONObject()
                    .put("canView", grant.canView).put("canInward", grant.canInward)
                    .put("canDisburse", grant.canDisburse).put("canTransfer", false)
                    .put("canExcludeSerialUnits", grant.canExcludeSerialUnits)
                    .put("canRestoreExcludedItems", grant.canRestoreExcludedItems)
                    .put("canDeleteExcludedItems", grant.canDeleteExcludedItems)
                    .put("canRestoreDeletedItems", grant.canRestoreDeletedItems)
                    .put("canDeleteDeletedItems", grant.canDeleteDeletedItems)
                    .put("canRestoreDeletedExcludedItems", grant.canRestoreDeletedExcludedItems)
                    .put("canDeleteDeletedExcludedItems", grant.canDeleteDeletedExcludedItems)
                    .put("canAdjust", grant.canAdjust).put("canReports", grant.canReports)
                    .put("canEdit", grant.canEdit).put("canEditInventory", grant.canEditInventory)
                    .put("canDeleteItem", grant.canDeleteItem).put("canAddItem", grant.canAddItem)
                    .put("canEditIssueVoucher", grant.canEditIssueVoucher)
                    .put("canDeleteIssueVoucher", grant.canDeleteIssueVoucher)
                    .put("canEditSupplyVoucher", grant.canEditSupplyVoucher)
                    .put("canDeleteSupplyVoucher", grant.canDeleteSupplyVoucher)
                    .put("canDeleteWarehouse", grant.canDeleteWarehouse)
                    .put("canAddPersonnel", grant.canAddPersonnel)
                    .put("canEditPersonnelArming", grant.canEditPersonnelArming)
                    .put("canCorrectPersonnelExcel", grant.canCorrectPersonnelExcel)
                    .put("canCorrectPersonnelArmingExcel", grant.canCorrectPersonnelArmingExcel)
                    .put("canSavePersonnelReports", grant.canSavePersonnelReports)
                    .put("canSavePersonnelArmingReports", grant.canSavePersonnelArmingReports)
                    .put("restrictItemCategories", grant.restrictItemCategories)
                    .put("visibleItemCategories", JSONArray(grant.visibleItemCategories))
                    .put("restrictPersonnelMainUnits", grant.restrictPersonnelMainUnits)
                    .put("visiblePersonnelMainUnits", JSONArray(grant.visiblePersonnelMainUnits))
                    .put("showPersonnelStatusInCards", grant.showPersonnelStatusInCards)
                    .put("showPersonnelNotesInCards", grant.showPersonnelNotesInCards)
                    .put("showPersonnelStatusInReports", grant.showPersonnelStatusInReports)
                    .put("showPersonnelNotesInReports", grant.showPersonnelNotesInReports)
                    .put("showPersonnelArmedStatusInCards", grant.showPersonnelArmedStatusInCards)
                    .put("showPersonnelWeaponNumberInCards", grant.showPersonnelWeaponNumberInCards)
                    .put("showPersonnelWeaponNoteInCards", grant.showPersonnelWeaponNoteInCards)
                    .put("showPersonnelArmedStatusInEditor", grant.showPersonnelArmedStatusInEditor)
                    .put("showPersonnelWeaponNumberInEditor", grant.showPersonnelWeaponNumberInEditor)
                    .put("showPersonnelWeaponNoteInEditor", grant.showPersonnelWeaponNoteInEditor)
                    .put("showPersonnelArmedStatusInReports", grant.showPersonnelArmedStatusInReports)
                    .put("showPersonnelWeaponNumberInReports", grant.showPersonnelWeaponNumberInReports)
                    .put("showPersonnelWeaponNoteInReports", grant.showPersonnelWeaponNoteInReports)
                    .put("showPersonnelOutsideRateOnDashboard", grant.showPersonnelOutsideRateOnDashboard)
                    .put("showPersonnelHomeOnlyToggle", grant.showPersonnelHomeOnlyToggle)
                    .put("canViewPrivateReportTemplates", grant.canViewPrivateReportTemplates)
                    .put("canViewPersonnelDetailedModel", grant.canViewPersonnelDetailedModel)
                    .put("canTransferMainOwnership", grant.canTransferMainOwnership)
                    // Keep owner-delegated administration settings when normal owner sync
                    // republishes warehouse grants. Omitting these fields reset the delegate
                    // switch and its selected sub-user scope to false/empty on the next sync.
                    .put("canManageSubDevicePermissions", grant.canManageSubDevicePermissions)
                    .put("manageableSubUserIds", JSONArray(grant.manageableSubUserIds))
                    .put("manageableItemCategories", JSONArray(grant.manageableItemCategories))
                    .put("canDeleteCatalogItem", slot.canDeleteItem).put("canAddCatalogItem", slot.canAddItems)
                    .put("canEditCatalogItems", slot.canEditCatalogItems).put("canBackup", slot.canBackup)
                    .put("requireInternetForModifications", slot.requireInternetForModifications)
                cloudGrants[cloudId] = Json.parseToJsonElement(permissionJson.toString()).jsonObject
                grantsPayload.put(JSONObject().put("user", slot.id).put("warehouse", cloudId).put("permissions", permissionJson))
            }
            perUser[slot.id] = cloudGrants
        }
        if (perUser.isEmpty()) return
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(grantsPayload.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val hashFile = File(appContext.noBackupFilesDir, "supabase-warehouse-grants-$workspaceId.sha256")
        if (hashFile.exists() && hashFile.readText().trim() == hash) return
        var allGrantsSaved = true
        perUser.forEach { (userId, grants) ->
            runCatching { cloud.saveWarehousePermissions(workspaceId, userId, grants) }
                .onFailure { allGrantsSaved = false }
        }
        // Do not block stock sync for an unrelated legacy slot or a transient grant error.
        // Keep the hash stale so this migration is retried on the next owner sync.
        if (!allGrantsSaved) return
        val temp = File(hashFile.parentFile, hashFile.name + ".tmp")
        temp.writeText(hash)
        if (!temp.renameTo(hashFile)) { hashFile.writeText(hash); temp.delete() }
    }

    private suspend fun uploadMainInventorySnapshot(
        workspaceId: String,
        deviceId: String,
        remoteWarehouseMap: Map<Long, com.example.data.cloud.SupabaseWarehouseMapRow>,
        force: Boolean = false
    ) {
        val exported = repository.exportAllEntitiesForCloud()
            .sortedWith(compareBy({ it.entityType }, { it.docId }))
        if (exported.isEmpty()) return

        fun localWarehouseId(value: Any?): Long? = when (value) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        }

        val voucherRecordsById = exported.asSequence()
            .filter { it.entityType == "voucher" }
            .associateBy { it.localId }
        val recordsJson = JSONArray()
        exported.forEach { record ->
            val localScopeIds: List<Long> = when (record.entityType) {
                "warehouse" -> listOf(record.localId)
                "association", "adjustment", "serial", "personnel", "personnel_option" ->
                    listOfNotNull(localWarehouseId(record.payload["warehouseId"]))
                "voucher" -> listOfNotNull(
                    localWarehouseId(record.payload["sourceWarehouseId"]),
                    localWarehouseId(record.payload["destinationWarehouseId"])
                ).distinct()
                "voucher_item" -> {
                    val voucherId = localWarehouseId(record.payload["voucherId"])
                    val voucher = voucherId?.let(voucherRecordsById::get)
                    if (voucher == null) emptyList() else listOfNotNull(
                        localWarehouseId(voucher.payload["sourceWarehouseId"]),
                        localWarehouseId(voucher.payload["destinationWarehouseId"])
                    ).distinct()
                }
                else -> emptyList()
            }

            // Ignore orphaned local records that still point to a warehouse no longer
            // registered in this workspace. They are cleaned by the dedicated warehouse
            // deletion path and must not block publishing the remaining owner snapshot.
            if (localScopeIds.any { it !in remoteWarehouseMap }) return@forEach

            val scopeIds: List<String?> = if (localScopeIds.isEmpty()) listOf(null)
                else localScopeIds.map { localId ->
                    remoteWarehouseMap[localId]?.warehouseId
                        ?: throw IllegalStateException("المخزن المحلي $localId غير مرتبط بسجل Supabase")
                }

            scopeIds.distinct().forEach { scopeId ->
                recordsJson.put(
                    JSONObject()
                        .put("document_id", record.docId)
                        .put("entity_type", record.entityType)
                        .put("local_id", record.localId)
                        .put("warehouse_id", scopeId ?: JSONObject.NULL)
                        .put("payload", JSONObject(record.payload))
                        .put("is_deleted", record.isDeleted)
                )
            }
        }

        if (recordsJson.length() == 0) return

        val snapshotText = recordsJson.toString()
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(snapshotText.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val hashFile = File(appContext.noBackupFilesDir, "supabase-bootstrap-$workspaceId.sha256")
        if (!force && hashFile.exists() && hashFile.readText().trim() == hash) return

        val warehouseIds = remoteWarehouseMap.values.map { it.warehouseId }.distinct()
        val jsonRecords = Json.parseToJsonElement(snapshotText).jsonArray
        cloud.pushCloudEntitySnapshot(
            workspaceId = workspaceId,
            deviceId = deviceId,
            clientOperationId = UUID.randomUUID().toString(),
            warehouseIds = warehouseIds,
            records = jsonRecords
        )
        val temp = File(hashFile.parentFile, hashFile.name + ".tmp")
        temp.writeText(hash)
        if (!temp.renameTo(hashFile)) {
            hashFile.writeText(hash)
            temp.delete()
        }
    }

    private fun personnelWarehouseAliasFile(workspaceId: String): File =
        File(appContext.noBackupFilesDir, "supabase-personnel-warehouse-$workspaceId.json")

    private fun readPersonnelWarehouseAliases(workspaceId: String): Pair<Long, Set<Long>>? {
        val file = personnelWarehouseAliasFile(workspaceId)
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(file.readText())
            val canonicalId = json.optLong("canonicalWarehouseId", 0L)
            val ids = json.optJSONArray("warehouseIds") ?: JSONArray()
            val aliases = buildSet {
                for (index in 0 until ids.length()) {
                    val id = ids.optLong(index, 0L)
                    if (id > 0L) add(id)
                }
                if (canonicalId > 0L) add(canonicalId)
            }
            if (canonicalId > 0L && aliases.isNotEmpty()) canonicalId to aliases else null
        }.getOrNull()
    }

    private fun cloudJsonPayload(row: com.example.data.cloud.SupabaseCloudEntityRow): Map<String, Any?> =
        row.payload.mapValues { (_, value) ->
            when {
                value is JsonPrimitive && value.isString -> value.content
                value is JsonPrimitive -> value.booleanOrNull
                    ?: value.longOrNull
                    ?: value.doubleOrNull
                    ?: value.content
                else -> value.toString()
            }
        }

    private fun cloudRowUpdatedAt(row: com.example.data.cloud.SupabaseCloudEntityRow): Long {
        val payloadTimestamp = when (val value = row.payload["updatedAt"]) {
            is JsonPrimitive -> value.longOrNull
                ?: value.contentOrNull?.toLongOrNull()
            else -> null
        }
        return payloadTimestamp
            ?: row.updatedAt?.let { value ->
                runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
            }
            ?: 0L
    }

    /**
     * Repairs the main device when an older build already acknowledged personnel
     * snapshot receipts without importing their rows. It reads only warehouse,
     * personnel and personnel_option records and consolidates duplicate copies of
     * the reserved "البشرية" warehouse by latest person update timestamp.
     */
    private suspend fun importMainPersonnelBaselineIfNeeded(workspaceId: String) {
        val configFile = personnelWarehouseAliasFile(workspaceId)
        if (configFile.exists()) return
        if (outboxMutex.withLock { readQueue().length() > 0 }) return

        val warehouseRows = cloud.listCloudEntityRecordsByType(workspaceId, "warehouse")
            .filter { !it.isDeleted &&
                (it.payload["name"] as? JsonPrimitive)?.contentOrNull
                    ?.trim()?.equals("البشرية", ignoreCase = true) == true
            }
        if (warehouseRows.isEmpty()) return

        val warehouseIds = warehouseRows.map { it.localId }.toSet()
        val people = cloud.listCloudEntityRecordsByType(workspaceId, "personnel")
            .filter { !it.isDeleted &&
                ((it.payload["warehouseId"] as? JsonPrimitive)?.longOrNull ?: 0L) in warehouseIds
            }
        val options = cloud.listCloudEntityRecordsByType(workspaceId, "personnel_option")
            .filter { !it.isDeleted &&
                ((it.payload["warehouseId"] as? JsonPrimitive)?.longOrNull ?: 0L) in warehouseIds
            }
        if (people.isEmpty() && options.isEmpty()) return

        val peopleCountByWarehouse = warehouseIds.associateWith { warehouseId ->
            people.asSequence()
                .filter { (it.payload["warehouseId"] as? JsonPrimitive)?.longOrNull == warehouseId }
                .mapNotNull { (it.payload["personNumber"] as? JsonPrimitive)?.contentOrNull }
                .map { it.trim().uppercase() }
                .filter { it.isNotBlank() }
                .toSet()
                .size
        }
        val optionCountByWarehouse = warehouseIds.associateWith { warehouseId ->
            options.count { (it.payload["warehouseId"] as? JsonPrimitive)?.longOrNull == warehouseId }
        }
        val canonicalWarehouseId = warehouseIds.maxWithOrNull(
            compareBy<Long>(
                { peopleCountByWarehouse[it] ?: 0 },
                { optionCountByWarehouse[it] ?: 0 },
                { it }
            )
        ) ?: return

        val selectedPeople = people
            .filter { (it.payload["personNumber"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true }
            .groupBy { (it.payload["personNumber"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().uppercase() }
            .values
            .mapNotNull { versions ->
                versions.maxWithOrNull(
                    compareBy<com.example.data.cloud.SupabaseCloudEntityRow>(
                        { cloudRowUpdatedAt(it) },
                        { if ((it.payload["warehouseId"] as? JsonPrimitive)?.longOrNull == canonicalWarehouseId) 1 else 0 }
                    )
                )
            }
            .groupBy { it.localId }
            .values
            .mapNotNull { versions -> versions.maxByOrNull(::cloudRowUpdatedAt) }

        val selectedOptions = options
            .groupBy {
                val type = (it.payload["optionType"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().uppercase()
                val name = (it.payload["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().uppercase()
                "$type|$name"
            }
            .values
            .mapNotNull { versions ->
                versions.maxWithOrNull(
                    compareBy<com.example.data.cloud.SupabaseCloudEntityRow>(
                        { (it.payload["createdAt"] as? JsonPrimitive)?.longOrNull ?: cloudRowUpdatedAt(it) },
                        { if ((it.payload["warehouseId"] as? JsonPrimitive)?.longOrNull == canonicalWarehouseId) 1 else 0 }
                    )
                )
            }
            .groupBy { it.localId }
            .values
            .mapNotNull { versions -> versions.maxByOrNull(::cloudRowUpdatedAt) }

        val canonicalWarehouse = warehouseRows
            .filter { it.localId == canonicalWarehouseId }
            .maxByOrNull(::cloudRowUpdatedAt)
            ?: return
        val records = buildList {
            add(
                CloudEntityRecord(
                    id = canonicalWarehouse.documentId,
                    workspaceId = canonicalWarehouse.workspaceId,
                    entityType = "warehouse",
                    localId = canonicalWarehouse.localId,
                    payload = cloudJsonPayload(canonicalWarehouse),
                    isDeleted = false
                )
            )
            selectedPeople.forEach { row ->
                val payload = cloudJsonPayload(row).toMutableMap()
                payload["warehouseId"] = canonicalWarehouseId
                add(
                    CloudEntityRecord(
                        id = row.documentId,
                        workspaceId = row.workspaceId,
                        entityType = row.entityType,
                        localId = row.localId,
                        payload = payload
                    )
                )
            }
            selectedOptions.forEach { row ->
                val payload = cloudJsonPayload(row).toMutableMap()
                payload["warehouseId"] = canonicalWarehouseId
                add(
                    CloudEntityRecord(
                        id = row.documentId,
                        workspaceId = row.workspaceId,
                        entityType = row.entityType,
                        localId = row.localId,
                        payload = payload
                    )
                )
            }
        }

        repository.mergeDatabaseFromCloudEntities(records)
        val config = JSONObject()
            .put("canonicalWarehouseId", canonicalWarehouseId)
            .put("warehouseIds", JSONArray().also { array ->
                warehouseIds.sorted().forEach { array.put(it) }
            })
        val temp = File(configFile.parentFile, configFile.name + ".tmp")
        temp.writeText(config.toString())
        if (!temp.renameTo(configFile)) {
            configFile.writeText(config.toString())
            temp.delete()
        }
    }

    /**
     * Hydrates entity snapshot receipts from only the records changed by that upload.
     * Rows are deduplicated by entity identity; person data from legacy duplicate
     * "البشرية" warehouse IDs is redirected to the canonical populated local warehouse.
     */
    private suspend fun mergeChangedCloudEntityRows(
        workspaceId: String,
        events: List<com.example.data.cloud.SupabasePendingStockOperation>,
        role: DeviceRole
    ) {
        val oldestOperationAt = events.mapNotNull { event ->
            runCatching { Instant.parse(event.createdAt) }.getOrNull()
        }.minOrNull() ?: throw IllegalStateException("تاريخ عملية المزامنة غير صالح")
        val updatedAfter = oldestOperationAt.minusSeconds(5).toString()
        val affectedWarehouseIds = events
            .flatMap { it.warehouseIds }
            .filter { it.isNotBlank() }
            .distinct()
        val rows = cloud.listCloudEntityRecordsUpdatedSince(
            workspaceId = workspaceId,
            updatedAfter = updatedAfter,
            warehouseIds = affectedWarehouseIds
        )
        if (rows.isEmpty() && events.any { (it.payload["entity_record_count"] as? JsonPrimitive)?.intOrNull?.let { count -> count > 0 } == true }) {
            throw IllegalStateException("وصل إيصال تحديث البيانات دون سجلات سحابية قابلة للقراءة؛ لم يتم تأكيد استلامه.")
        }

        val personnelAliases = if (role == DeviceRole.MAIN) {
            readPersonnelWarehouseAliases(workspaceId)
        } else null

        val normalizedRows = rows.map { row ->
            val payload = cloudJsonPayload(row).toMutableMap()
            if (row.entityType == "personnel" || row.entityType == "personnel_option") {
                val sourceWarehouseId = when (val value = payload["warehouseId"]) {
                    is Number -> value.toLong()
                    is String -> value.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val (canonicalId, aliases) = personnelAliases ?: (0L to emptySet())
                if (canonicalId > 0L && sourceWarehouseId in aliases) {
                    payload["warehouseId"] = canonicalId
                }
            }
            row to payload
        }

        val grouped = normalizedRows.groupBy { it.first.entityType to it.first.localId }
        val records = buildList {
            grouped.values.forEach { versions ->
                // Preserve tombstones so a deletion in any legacy scope wins over a stale copy.
                versions.filter { it.first.isDeleted }.forEach { (row, payload) ->
                    add(
                        CloudEntityRecord(
                            id = row.documentId,
                            workspaceId = row.workspaceId,
                            entityType = row.entityType,
                            localId = row.localId,
                            payload = payload,
                            isDeleted = true
                        )
                    )
                }
                val newestLive = versions.filterNot { it.first.isDeleted }
                    .maxByOrNull { cloudRowUpdatedAt(it.first) }
                if (newestLive != null) {
                    val (row, payload) = newestLive
                    add(
                        CloudEntityRecord(
                            id = row.documentId,
                            workspaceId = row.workspaceId,
                            entityType = row.entityType,
                            localId = row.localId,
                            payload = payload
                        )
                    )
                }
            }
        }

        // If two IDs represent the same employee number in legacy warehouse copies,
        // keep the newest version, then let Room update the one canonical record.
        val normalizedRecords = records.filter { it.entityType != "personnel" }
            .toMutableList()
        records.filter { it.entityType == "personnel" }
            .groupBy {
                (it.payload["personNumber"] as? String)?.trim()?.uppercase().orEmpty()
            }
            .values
            .forEach { versions ->
                val newest = versions.maxByOrNull {
                    (it.payload["updatedAt"] as? Number)?.toLong()
                        ?: (it.payload["updatedAt"] as? String)?.toLongOrNull()
                        ?: 0L
                }
                if (newest != null && (newest.payload["personNumber"] as? String).orEmpty().isNotBlank()) {
                    normalizedRecords += newest
                }
            }

        if (normalizedRecords.isNotEmpty()) {
            repository.mergeDatabaseFromCloudEntities(normalizedRecords)
        }
    }

    private suspend fun importInitialSubDeviceSnapshot(
        workspaceId: String,
        requireSnapshot: Boolean = false
    ) {
        val remoteRows = cloud.listCloudEntityRecords(workspaceId)
        val warehouseCount = remoteRows.count { it.entityType == "warehouse" && !it.isDeleted }
        if (warehouseCount == 0) {
            check(!requireSnapshot) {
                "لم تصل نسخة المخزون الرئيسية إلى Supabase بعد. حدّث مزامنة الجهاز الرئيسي ثم أعد المحاولة."
            }
            return
        }

        val records = remoteRows.map { row ->
            CloudEntityRecord(
                id = row.documentId,
                workspaceId = row.workspaceId,
                entityType = row.entityType,
                localId = row.localId,
                payload = row.payload.mapValues { (_, value) ->
                    when {
                        value is JsonPrimitive && value.isString -> value.content
                        value is JsonPrimitive -> value.booleanOrNull
                            ?: value.longOrNull
                            ?: value.doubleOrNull
                            ?: value.content
                        else -> value.toString()
                    }
                },
                isDeleted = row.isDeleted
            )
        }
        val result = repository.replaceDatabaseFromCloudEntitiesSafely(records)
        check(result.isSuccess) {
            result.exceptionOrNull()?.message ?: "تعذر تحميل بيانات المخازن إلى الجهاز الفرعي"
        }
    }

    private suspend fun refreshSubDevicePermissions(workspaceId: String) {
        val rows = cloud.getMyWarehousePermissions(workspaceId)
        // Permission rows are the server-authoritative list of warehouses granted to
        // this device. Older linked installations can have a valid membership row but
        // be missing the corresponding local warehouse entity (notably "البشرية").
        // Recreate only those missing warehouse cards from the safe name/ID returned
        // with the grant; normal canView filtering below still controls their visibility.
        val knownWarehouseIds = repository.allWarehouses.first().mapTo(mutableSetOf()) { it.id }
        val missingGrantedWarehouses = rows.filter { it.localId > 0L && it.localId !in knownWarehouseIds }
            .map { row ->
                CloudEntityRecord(
                    entityType = "warehouse",
                    localId = row.localId,
                    payload = mapOf("id" to row.localId, "name" to row.warehouseName)
                )
            }
        if (missingGrantedWarehouses.isNotEmpty()) {
            repository.mergeDatabaseFromCloudEntities(missingGrantedWarehouses)
        }
        fun flag(row: com.example.data.cloud.SupabaseWarehousePermissionRow, key: String, default: Boolean = false): Boolean =
            row.permissions[key]?.toString()?.trim('"')?.toBooleanStrictOrNull() ?: default
        fun stringList(row: com.example.data.cloud.SupabaseWarehousePermissionRow, key: String): List<String> =
            (row.permissions[key] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { value -> value.isNotBlank() } }
                .orEmpty()
        val grants = rows.map { row ->
            val isPersonnelWarehouse = row.warehouseName.trim().equals("البشرية", ignoreCase = true)
            WarehousePermission(
                warehouseId = row.localId,
                canView = flag(row, "canView", true),
                canInward = flag(row, "canInward"),
                canDisburse = flag(row, "canDisburse"),
                canTransfer = false,
                canExcludeSerialUnits = flag(row, "canExcludeSerialUnits"),
                canRestoreExcludedItems = !isPersonnelWarehouse && flag(row, "canRestoreExcludedItems"),
                canDeleteExcludedItems = !isPersonnelWarehouse && flag(row, "canDeleteExcludedItems"),
                canRestoreDeletedItems = !isPersonnelWarehouse && flag(row, "canRestoreDeletedItems"),
                canDeleteDeletedItems = !isPersonnelWarehouse && flag(row, "canDeleteDeletedItems"),
                canRestoreDeletedExcludedItems = !isPersonnelWarehouse && flag(row, "canRestoreDeletedExcludedItems"),
                canDeleteDeletedExcludedItems = !isPersonnelWarehouse && flag(row, "canDeleteDeletedExcludedItems"),
                canAdjust = flag(row, "canAdjust"),
                canReports = flag(row, "canReports"),
                canEdit = flag(row, "canEdit"),
                canEditInventory = flag(row, "canEditInventory"),
                canDeleteItem = flag(row, "canDeleteItem"),
                canEditIssueVoucher = flag(row, "canEditIssueVoucher"),
                canDeleteIssueVoucher = flag(row, "canDeleteIssueVoucher"),
                canEditSupplyVoucher = flag(row, "canEditSupplyVoucher"),
                canDeleteSupplyVoucher = flag(row, "canDeleteSupplyVoucher"),
                canAddItem = flag(row, "canAddItem", flag(row, "canAddItems")),
                canDeleteWarehouse = flag(row, "canDeleteWarehouse"),
                canAddPersonnel = flag(row, "canAddPersonnel"),
                canEditPersonnelArming = flag(row, "canEditPersonnelArming"),
                canCorrectPersonnelExcel = flag(row, "canCorrectPersonnelExcel"),
                canCorrectPersonnelArmingExcel = flag(row, "canCorrectPersonnelArmingExcel"),
                canSavePersonnelReports = flag(row, "canSavePersonnelReports"),
                canSavePersonnelArmingReports = flag(row, "canSavePersonnelArmingReports"),
                restrictItemCategories = flag(row, "restrictItemCategories"),
                visibleItemCategories = stringList(row, "visibleItemCategories"),
                restrictPersonnelMainUnits = flag(row, "restrictPersonnelMainUnits"),
                visiblePersonnelMainUnits = stringList(row, "visiblePersonnelMainUnits"),
                showPersonnelStatusInCards = flag(row, "showPersonnelStatusInCards", true),
                showPersonnelNotesInCards = flag(row, "showPersonnelNotesInCards", true),
                showPersonnelStatusInReports = flag(row, "showPersonnelStatusInReports", true),
                showPersonnelNotesInReports = flag(row, "showPersonnelNotesInReports", true),
                showPersonnelArmedStatusInCards = flag(row, "showPersonnelArmedStatusInCards", true),
                showPersonnelWeaponNumberInCards = flag(row, "showPersonnelWeaponNumberInCards", true),
                showPersonnelWeaponNoteInCards = flag(row, "showPersonnelWeaponNoteInCards", true),
                showPersonnelArmedStatusInEditor = flag(row, "showPersonnelArmedStatusInEditor", true),
                showPersonnelWeaponNumberInEditor = flag(row, "showPersonnelWeaponNumberInEditor", true),
                showPersonnelWeaponNoteInEditor = flag(row, "showPersonnelWeaponNoteInEditor", true),
                showPersonnelArmedStatusInReports = flag(row, "showPersonnelArmedStatusInReports", true),
                showPersonnelWeaponNumberInReports = flag(row, "showPersonnelWeaponNumberInReports", true),
                showPersonnelWeaponNoteInReports = flag(row, "showPersonnelWeaponNoteInReports", true),
                showPersonnelOutsideRateOnDashboard = flag(row, "showPersonnelOutsideRateOnDashboard", true),
                showPersonnelHomeOnlyToggle = flag(row, "showPersonnelHomeOnlyToggle", true),
                canViewPrivateReportTemplates = flag(row, "canViewPrivateReportTemplates"),
                canViewPersonnelDetailedModel = flag(row, "canViewPersonnelDetailedModel"),
                canTransferMainOwnership = flag(row, "canTransferMainOwnership"),
                canManageSubDevicePermissions = flag(row, "canManageSubDevicePermissions"),
                requireInternetForModifications = flag(row, "requireInternetForModifications"),
                manageableSubUserIds = stringList(row, "manageableSubUserIds")
            )
        }
        preferences.updateSubDevicePermissions(
            DevicePermissions(
                isMainDevice = false,
                canAddItems = rows.any { row ->
                    val key = if (row.permissions.containsKey("canAddCatalogItem")) "canAddCatalogItem" else "canAddItems"
                    flag(row, key)
                },
                canInward = rows.any { flag(it, "canInward") },
                canDisburse = rows.any { flag(it, "canDisburse") },
                canEditDelete = rows.any { flag(it, "canEdit") },
                canEditInventory = rows.any { flag(it, "canEditInventory") },
                canDeleteItem = rows.any { row ->
                    val key = if (row.permissions.containsKey("canDeleteCatalogItem")) "canDeleteCatalogItem" else "canDeleteItem"
                    flag(row, key)
                },
                // Voucher history controls are warehouse-scoped and intentionally not global.
                canEditIssueVoucher = false,
                canDeleteIssueVoucher = false,
                canEditSupplyVoucher = false,
                canDeleteSupplyVoucher = false,
                canEditCatalogItems = rows.any { flag(it, "canEditCatalogItems") },
                canManageUnitsAndCategories = rows.any { flag(it, "canManageUnitsAndCategories") },
                canImportItemUnits = rows.any { flag(it, "canImportItemUnits") },
                canBackup = rows.any { flag(it, "canBackup") },
                requireInternetForModifications = rows.any { flag(it, "requireInternetForModifications") },
                canViewAllWarehouses = false,
                warehousePermissions = grants
            )
        )
        hydrateGrantedSubPersonnelData(workspaceId, rows, grants)
    }

    /**
     * Restores Human Resources rows only from cloud warehouse scopes explicitly
     * granted to this linked device. Older installations may have imported the
     * warehouse card but missed its personnel snapshot.
     */
    private suspend fun hydrateGrantedSubPersonnelData(
        workspaceId: String,
        permissionRows: List<com.example.data.cloud.SupabaseWarehousePermissionRow>,
        grants: List<WarehousePermission>
    ) {
        val allowedPersonnelRows = permissionRows.filter { row ->
            row.warehouseName.trim().equals("البشرية", ignoreCase = true) &&
                grants.any { it.warehouseId == row.localId && it.canView }
        }
        if (allowedPersonnelRows.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastSubPersonnelHydrationAt < 120_000L) return
        lastSubPersonnelHydrationAt = now

        val remoteWarehouseIds = allowedPersonnelRows.map { it.warehouseId }.distinct()
        val fetched = cloud.listCloudEntityRecordsForWarehouses(
            workspaceId = workspaceId,
            warehouseIds = remoteWarehouseIds,
            entityTypes = listOf("personnel", "personnel_option")
        ).filterNot { it.isDeleted }
        if (fetched.isEmpty()) return

        // Legacy workspaces can have multiple "البشرية" mappings. Consolidate
        // only copies the current user can view, choosing the most complete
        // permitted mapping as the destination for these personnel rows.
        val localIdByRemoteId = allowedPersonnelRows.associate { it.warehouseId to it.localId }
        val peopleCounts = fetched.filter { it.entityType == "personnel" }
            .groupingBy { it.warehouseId.orEmpty() }.eachCount()
        val optionCounts = fetched.filter { it.entityType == "personnel_option" }
            .groupingBy { it.warehouseId.orEmpty() }.eachCount()
        val canonicalRemoteId = allowedPersonnelRows.maxWithOrNull(
            compareBy<com.example.data.cloud.SupabaseWarehousePermissionRow>(
                { peopleCounts[it.warehouseId] ?: 0 },
                { optionCounts[it.warehouseId] ?: 0 },
                { it.localId }
            )
        )?.warehouseId ?: return
        val canonicalLocalId = localIdByRemoteId[canonicalRemoteId] ?: return

        fun updatedAt(row: com.example.data.cloud.SupabaseCloudEntityRow): Long = cloudRowUpdatedAt(row)
        val people = fetched.asSequence()
            .filter { it.entityType == "personnel" }
            .map { row ->
                val payload = cloudJsonPayload(row).toMutableMap()
                payload["warehouseId"] = canonicalLocalId
                row to payload
            }
            .filter { (row, payload) -> (payload["personNumber"] as? String).orEmpty().isNotBlank() }
            .groupBy { (_, payload) ->
                (payload["personNumber"] as? String).orEmpty().trim().uppercase()
            }
            .values
            .mapNotNull { versions -> versions.maxByOrNull { updatedAt(it.first) } }
            .map { (row, payload) ->
                CloudEntityRecord(
                    id = row.documentId,
                    workspaceId = row.workspaceId,
                    entityType = "personnel",
                    localId = row.localId,
                    payload = payload
                )
            }

        val options = fetched.asSequence()
            .filter { it.entityType == "personnel_option" }
            .map { row ->
                val payload = cloudJsonPayload(row).toMutableMap()
                payload["warehouseId"] = canonicalLocalId
                row to payload
            }
            .filter { (_, payload) ->
                (payload["optionType"] as? String).orEmpty().isNotBlank() &&
                    (payload["name"] as? String).orEmpty().isNotBlank()
            }
            .groupBy { (_, payload) ->
                "${(payload["optionType"] as? String).orEmpty().trim().uppercase()}|${(payload["name"] as? String).orEmpty().trim().uppercase()}"
            }
            .values
            .mapNotNull { versions -> versions.maxByOrNull { updatedAt(it.first) } }
            .map { (row, payload) ->
                CloudEntityRecord(
                    id = row.documentId,
                    workspaceId = row.workspaceId,
                    entityType = "personnel_option",
                    localId = row.localId,
                    payload = payload
                )
            }

        val repairRows = people + options
        if (repairRows.isNotEmpty()) {
            repository.mergeDatabaseFromCloudEntities(repairRows)
        }
    }

    private suspend fun applyIncomingEvent(event: com.example.data.cloud.SupabasePendingStockOperation) {
        val payload = event.payload
        val kind = (payload["kind"] as? JsonPrimitive)?.contentOrNull
        when (kind) {
            "VOUCHER_UPSERT" -> {
                val voucherJson = JSONObject(payload["voucher"].toString())
                val voucher = voucherFromJson(voucherJson)
                val itemsJson = JSONArray(payload["items"].toString())
                val items = (0 until itemsJson.length()).map { voucherItemFromJson(itemsJson.getJSONObject(it)) }
                repository.applyRemoteVoucherSnapshot(voucher, items)
            }
            "VOUCHER_DELETE" -> {
                val voucherId = (payload["voucherId"] as? JsonPrimitive)?.longOrNull
                    ?: throw IllegalStateException("حدث حذف سند غير صالح")
                val preserveStock = (payload["preserveStock"] as? JsonPrimitive)?.booleanOrNull == true
                if (preserveStock) {
                    val baselines = (payload["stockBaselines"] as? JsonArray).orEmpty().mapNotNull { element ->
                        val row = element as? JsonObject ?: return@mapNotNull null
                        StockAdjustmentLog(
                            id = row["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                            warehouseId = row["warehouseId"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                            itemId = row["itemId"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                            oldQuantity = row["oldQuantity"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
                            newQuantity = row["newQuantity"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
                            reasonNote = row["reasonNote"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            adjustedAt = row["adjustedAt"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                        )
                    }
                    val currentVoucher = repository.getVoucherWithItemsById(voucherId)
                    if (currentVoucher != null) {
                        check(baselines.isNotEmpty() || currentVoucher.voucher.isStockAdjustment) {
                            "حدث حذف دون عكس المخزون لا يحتوي على أرصدة مرجعية"
                        }
                        repository.deleteVoucherPreservingStock(voucherId, baselines)
                    }
                    // A missing voucher means this delete was already applied locally.
                    // Acknowledge the duplicate instead of retrying forever.
                } else if (repository.getVoucherWithItemsById(voucherId) != null) {
                    repository.deleteVoucher(voucherId)
                }
            }
            "AUDIT_LOG_DELETE" -> {
                val operationIds = (payload["operationIds"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .toSet()
                val auditIds = (payload["auditIds"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .toSet()
                val fingerprints = (payload["fingerprints"] as? JsonArray).orEmpty().mapNotNull { value ->
                    val row = value as? JsonObject ?: return@mapNotNull null
                    OperationAuditLog(
                        timestamp = row["timestamp"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                        actorName = row["actorName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        deviceName = row["deviceName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        operationType = row["operationType"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        title = row["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        details = row["details"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    )
                }
                check(operationIds.isNotEmpty() || auditIds.isNotEmpty() || fingerprints.isNotEmpty()) {
                    "حدث حذف سجل عمليات بلا معرفات أو بيانات تعريف"
                }
                repository.deleteOperationLogsByCloudReferences(operationIds, auditIds, fingerprints)
            }
            "ENTITY_DELETIONS" -> {
                val deletedRows = payload["deleted_records"] as? JsonArray
                    ?: throw IllegalStateException("حدث الحذف السحابي بلا قائمة سجلات")
                val deletionRecords = deletedRows.mapNotNull { value ->
                    val row = value as? JsonObject ?: return@mapNotNull null
                    val entityType = (row["entity_type"] as? JsonPrimitive)?.contentOrNull
                        ?: return@mapNotNull null
                    val localId = (row["local_id"] as? JsonPrimitive)?.longOrNull
                        ?: return@mapNotNull null
                    val documentId = (row["document_id"] as? JsonPrimitive)?.contentOrNull
                        ?: "${entityType}_$localId"
                    CloudEntityRecord(
                        id = documentId,
                        workspaceId = event.workspaceId,
                        entityType = entityType,
                        localId = localId,
                        isDeleted = true
                    )
                }
                check(deletionRecords.isNotEmpty()) { "قائمة الحذف السحابي فارغة أو غير صالحة" }
                repository.mergeDatabaseFromCloudEntities(deletionRecords)

                val deletedWarehouseIds = deletionRecords
                    .filter { it.entityType == "warehouse" }
                    .map { it.localId }
                    .toSet()
                if (deletedWarehouseIds.isNotEmpty()) {
                    val slots = preferences.getLinkedSubDevicesSnapshot()
                    preferences.saveLinkedSubDevices(
                        slots.map { slot ->
                            val remainingGrants = slot.warehousePermissions
                                .filterNot { it.warehouseId in deletedWarehouseIds }
                            if (remainingGrants.size == slot.warehousePermissions.size) slot
                            else slot.copy(
                                warehousePermissions = remainingGrants,
                                updatedAt = System.currentTimeMillis()
                            )
                        }
                    )
                }
            }
            "AUDIT_LOG" -> Unit // The mutation was already applied locally by the sender; deliver its shared activity record.
            null -> {
                // push_cloud_entity_snapshot stores only a records hash/count in stock_operations.
                // Its cloud_entity_records were merged immediately before this receipt batch,
                // so this receipt is safely acknowledged here instead of blocking later vouchers/audit logs.
                check(payload.containsKey("records_hash") || payload.containsKey("entity_record_count")) {
                    "حدث Supabase وارد بلا نوع أو بيانات لقطة صالحة"
                }
            }
            else -> throw IllegalStateException("نوع عملية Supabase غير مدعوم: $kind")
        }

        // Snapshot receipts are transport acknowledgements only: their row data
        // was merged from cloud_entity_records above, and the matching AUDIT_LOG
        // receipt carries the user-facing activity entry separately.
        if (kind == null) return

        fun payloadText(key: String): String? =
            (payload[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val timestamp = (payload["timestamp"] as? JsonPrimitive)?.longOrNull
            ?: runCatching { Instant.parse(event.createdAt).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        val marker = "[cloud-operation:${event.operationId}]"
        val title = payloadText("auditTitle") ?: "عملية مخزنية واردة"
        val details = payloadText("auditDetails").orEmpty()
        val auditDetails = listOf(details, marker).filter { it.isNotBlank() }.joinToString(" • ")
        val isSilentReconciliation =
            event.operationType.equals("SERIAL_RECONCILIATION", ignoreCase = true) ||
                (event.operationType.equals("EDIT_SERIALS", ignoreCase = true) &&
                    title.contains("مراجعة تسوية ترقيم الصنف", ignoreCase = true))
        val alreadyLogged = repository.operationAuditLogs.first().any { marker in it.details }
        if (!isSilentReconciliation && !alreadyLogged) {
            val actorName = payloadText("actorName") ?: event.actorUserId
            val actorDevice = payloadText("deviceName") ?: "جهاز مرتبط"
            repository.recordOperation(
                OperationAuditLog(
                    timestamp = timestamp,
                    actorName = actorName,
                    deviceName = actorDevice,
                    operationType = event.operationType,
                    title = title,
                    details = auditDetails
                )
            )
            // The sync worker may run while the UI/ViewModel is not alive, so post the
            // notification here after the incoming event is durably applied and logged.
            val notifyOnRemote = (payload["notifyOnRemote"] as? JsonPrimitive)?.booleanOrNull ?: true
            if (event.receiptId != "historical-import" && notifyOnRemote) {
                notificationManager.notifyOperation(
                    title = "$title • $actorDevice",
                    details = "بواسطة $actorName • $details",
                    isRemoteSubDeviceAlert = true
                )
            }
        }
    }

    /**
     * Serialize local serial saves against cloud snapshot application without
     * holding the network-sync lock. A save can therefore enter the durable outbox
     * while another sync is waiting on Supabase, and that sync will skip stale pulls.
     */
    suspend fun <T> withLocalSerialMutation(block: suspend () -> T): T =
        localSerialMutationMutex.withLock { block() }

    private suspend fun appendQueueEvent(event: JSONObject): JSONArray =
        withContext(Dispatchers.IO) {
            outboxMutex.withLock {
                val current = readQueue()
                current.put(event)
                writeQueue(current)
                JSONArray(current.toString())
            }
        }

    /**
     * Replace only events that were present in the supplied base snapshot. Any outbox
     * events appended while network I/O was in progress are kept at the tail.
     */
    private suspend fun replaceQueuePreservingConcurrentEvents(
        baseQueue: JSONArray,
        replacementQueue: JSONArray
    ): JSONArray = outboxMutex.withLock {
        val baseIds = buildSet {
            for (index in 0 until baseQueue.length()) {
                baseQueue.optJSONObject(index)?.optString("clientOperationId")
                    ?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        val currentQueue = readQueue()
        val concurrentEvents = (0 until currentQueue.length()).mapNotNull { index ->
            currentQueue.optJSONObject(index)
        }.filter { event ->
            event.optString("clientOperationId").let { it.isBlank() || it !in baseIds }
        }
        val merged = JSONArray()
        for (index in 0 until replacementQueue.length()) {
            replacementQueue.optJSONObject(index)?.let(merged::put)
        }
        val retainedIds = buildSet {
            for (index in 0 until merged.length()) {
                merged.optJSONObject(index)?.optString("clientOperationId")
                    ?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        concurrentEvents.forEach { event ->
            val id = event.optString("clientOperationId")
            if (id.isBlank() || id !in retainedIds) merged.put(event)
        }
        writeQueue(merged)
        JSONArray(merged.toString())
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
        .put("itemStatus", v.itemStatus)
        .put("serialSubUnit", v.serialSubUnit).put("serialStatusDate", v.serialStatusDate)
        .put("serialFuelTypeOverride", v.serialFuelTypeOverride)
        .put("serialFuelTankCapacityOverride", v.serialFuelTankCapacityOverride ?: JSONObject.NULL)
        .put("itemReceiverName", v.itemReceiverName)
        .put("attachmentType", v.attachmentType ?: JSONObject.NULL)
        .put("sourceSerialRecordId", v.sourceSerialRecordId ?: JSONObject.NULL)
        .put("sourceUnitIndex", v.sourceUnitIndex ?: JSONObject.NULL)

    private fun JSONObject.longOrNull(key: String): Long? =
        if (isNull(key) || !has(key)) null else optLong(key)

    private fun JSONObject.intOrNull(key: String): Int? =
        if (isNull(key) || !has(key)) null else optInt(key)

    private fun JSONObject.doubleOrNull(key: String): Double? =
        if (isNull(key) || !has(key)) null else optDouble(key).takeIf { it.isFinite() }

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
        serialSubUnit = j.optString("serialSubUnit"),
        serialStatusDate = j.optString("serialStatusDate"),
        serialFuelTypeOverride = j.optString("serialFuelTypeOverride"),
        serialFuelTankCapacityOverride = j.doubleOrNull("serialFuelTankCapacityOverride"),
        itemReceiverName = j.optString("itemReceiverName"),
        attachmentUri = null,
        attachmentType = j.stringOrNull("attachmentType"),
        sourceSerialRecordId = j.longOrNull("sourceSerialRecordId"),
        sourceUnitIndex = j.intOrNull("sourceUnitIndex")
    )
}
