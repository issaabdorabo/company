package com.example.data.cloud

import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import com.example.data.preferences.UserPreferencesManager
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.security.SecureRandom
import kotlinx.coroutines.delay

/**
 * Durable, idempotent operation transport for the local-first inventory database.
 *
 * Room remains the source of truth for inventory. This repository stores only operation
 * envelopes/metadata in Supabase; it never uploads a full inventory snapshot.
 */
@Serializable
data class SupabaseStockOperation(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("client_operation_id") val clientOperationId: String,
    @SerialName("actor_user_id") val actorUserId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("operation_type") val operationType: String,
    @SerialName("warehouse_ids") val warehouseIds: List<String>,
    val payload: JsonObject,
    val status: String,
    @SerialName("created_at") val createdAt: String
)

@Serializable
data class SupabaseOperationAudit(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("operation_id") val operationId: String? = null,
    @SerialName("actor_user_id") val actorUserId: String,
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("operation_type") val operationType: String,
    val title: String,
    val details: String = "",
    @SerialName("created_at") val createdAt: String
)

data class SupabaseDeviceIdentity(
    val userId: String,
    val workspaceId: String,
    val deviceId: String
)

data class SecurityEventSummary(
    val eventType: String,
    val severity: String,
    val summary: String,
    val occurredAt: String,
    val source: String
)

data class SecurityDashboardSnapshot(
    val windowHours: Int = 24,
    val totalEvents: Int = 0,
    val criticalEvents: Int = 0,
    val highEvents: Int = 0,
    val warningEvents: Int = 0,
    val appCrashes: Int = 0,
    val appAnrs: Int = 0,
    val syncFailures: Int = 0,
    val permissionDenials: Int = 0,
    val authSessionFailures: Int = 0,
    val authAuditEvents: Int = 0,
    val authLoginEvents: Int = 0,
    val hasAuthAuditRows: Boolean = false,
    val hourlyCounts: List<Int> = emptyList(),
    val recentEvents: List<SecurityEventSummary> = emptyList()
)

data class SupabasePairingInvite(
    val code: String,
    val expiresAt: String,
    val workspaceId: String,
    val deviceSlotId: String
)

@Serializable
data class SupabasePairingRedemption(
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("workspace_name") val workspaceName: String,
    @SerialName("main_device_id") val mainDeviceId: String,
    @SerialName("device_slot_id") val deviceSlotId: String,
    @SerialName("session_token") val sessionToken: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("expires_at") val expiresAt: String
)

/**
 * Uses authenticated RPCs and table RLS. A stable clientOperationId must be generated
 * locally once and retained in the local outbox until the server accepts the event.
 */

@Serializable
data class SupabasePendingStockOperation(
    @SerialName("operation_id") val operationId: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("client_operation_id") val clientOperationId: String,
    @SerialName("actor_user_id") val actorUserId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("operation_type") val operationType: String,
    @SerialName("warehouse_ids") val warehouseIds: List<String>,
    val payload: JsonObject,
    val status: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("receipt_id") val receiptId: String
)

@Serializable
data class SupabaseWarehouseMapRow(
    @SerialName("warehouse_id") val warehouseId: String,
    @SerialName("local_id") val localId: Long,
    @SerialName("warehouse_name") val warehouseName: String
)

@Serializable
data class SupabaseWorkspaceDevicePresenceRow(
    val id: String,
    @SerialName("device_fingerprint") val deviceFingerprint: String,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    @SerialName("is_revoked") val isRevoked: Boolean = false
)

@Serializable
data class SupabaseCloudEntityRow(
    @SerialName("document_id") val documentId: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("entity_type") val entityType: String,
    @SerialName("local_id") val localId: Long,
    val payload: JsonObject,
    @SerialName("is_deleted") val isDeleted: Boolean = false,
    @SerialName("warehouse_id") val warehouseId: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
)

@Serializable
data class SupabaseWarehousePermissionRow(
    @SerialName("warehouse_id") val warehouseId: String,
    @SerialName("local_id") val localId: Long,
    @SerialName("warehouse_name") val warehouseName: String,
    val permissions: JsonObject
)

class SupabaseOperationRepository {
    private val client get() = SupabaseAuthClient.client

    suspend fun registerDevicePushToken(
        workspaceId: String,
        deviceId: String,
        fcmToken: String
    ): Boolean {
        require(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية مساحة العمل أو الجهاز غير مكتملة لتسجيل الإشعارات"
        }
        require(fcmToken.length in 50..4096) { "رمز إشعارات الجهاز غير صالح" }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device", JsonPrimitive(deviceId))
            put("p_fcm_token", JsonPrimitive(fcmToken))
        }
        return client.postgrest.rpc("register_device_push_token", args).decodeAs<Boolean>()
    }

    /**
     * Creates or restores the authenticated owner's workspace and registers this
     * installation as a cloud device. Both RPCs are idempotent for the same user
     * and installation fingerprint; no inventory rows or snapshots are uploaded.
     */
    suspend fun ensureMainDeviceIdentity(
        preferences: UserPreferencesManager,
        workspaceName: String,
        deviceName: String
    ): SupabaseDeviceIdentity {
        SupabaseAuthClient.awaitInitialization()
        val userId = SupabaseAuthClient.currentUserIdOrNull()
            ?: throw IllegalStateException("جلسة Supabase غير موجودة؛ سجّل الدخول بحساب Google أولاً")

        val cleanWorkspaceName = workspaceName.trim().ifBlank { "مخزني الذكي" }
        val workspaceArgs = buildJsonObject {
            put("p_name", JsonPrimitive(cleanWorkspaceName))
        }
        val workspaceId = client.postgrest.rpc("create_workspace", workspaceArgs)
            .decodeAs<String>()
            .trim()
        require(workspaceId.isNotBlank()) { "لم يُرجع Supabase هوية مساحة العمل" }

        val installationId = preferences.getOrCreateInstallationId()
        val cleanDeviceName = deviceName.trim().ifBlank { "جهاز Android" }
        val deviceArgs = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device_name", JsonPrimitive(cleanDeviceName))
            put("p_device_fingerprint", JsonPrimitive(installationId))
        }
        val deviceId = client.postgrest.rpc("register_cloud_device", deviceArgs)
            .decodeAs<String>()
            .trim()
        require(deviceId.isNotBlank()) { "لم يُرجع Supabase هوية الجهاز" }

        preferences.saveSupabaseIdentity(userId, workspaceId, deviceId)
        return SupabaseDeviceIdentity(userId, workspaceId, deviceId)
    }

    /**
     * Creates a short-lived, single-use Supabase QR pairing code for a slot that
     * already belongs to the main device. The raw code is returned only to the
     * caller so the existing QR UI can display it; only its hash is stored server-side.
     */
    suspend fun createDevicePairingInvite(
        preferences: UserPreferencesManager,
        deviceSlotId: String,
        ttlSeconds: Int = 1800
    ): SupabasePairingInvite {
        val workspaceId = preferences.getSupabaseWorkspaceId()
        val mainDeviceId = preferences.getSupabaseDeviceId()
        require(workspaceId.isNotBlank() && mainDeviceId.isNotBlank()) {
            "يجب إنشاء هوية مساحة العمل والجهاز الرئيسي أولاً"
        }
        require(deviceSlotId.isNotBlank()) { "معرّف خانة الجهاز الفرعي غير موجود" }
        require(ttlSeconds in 60..1800) { "مدة صلاحية دعوة الربط غير صالحة" }

        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val random = SecureRandom()
        val code = buildString(20) {
            repeat(20) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_main_device", JsonPrimitive(mainDeviceId))
            put("p_slot", JsonPrimitive(deviceSlotId))
            put("p_code", JsonPrimitive(code))
            put("p_ttl_seconds", JsonPrimitive(ttlSeconds))
        }
        val response = client.postgrest.rpc("create_device_pairing_invite", args)
            .decodeAs<JsonObject>()
        val expiresAt = response["expires_at"]?.toString()?.trim('"').orEmpty()
        require(expiresAt.isNotBlank()) { "لم يُرجع Supabase تاريخ انتهاء دعوة الربط" }
        return SupabasePairingInvite(code, expiresAt, workspaceId, deviceSlotId)
    }

    /**
     * Redeems a single-use pairing code for the currently authenticated Google/Supabase
     * account and persists the returned workspace/device identity locally.
     */
    suspend fun redeemDevicePairingInvite(
        preferences: UserPreferencesManager,
        code: String,
        deviceName: String
    ): SupabasePairingRedemption {
        SupabaseAuthClient.awaitInitialization()
        val userId = SupabaseAuthClient.currentUserIdOrNull()
            ?: throw IllegalStateException("سجّل الدخول بحساب Google أولاً")
        val cleanCode = code.trim().uppercase()
        val cleanName = deviceName.trim().ifBlank { "جهاز Android فرعي" }
        require(cleanCode.matches(Regex("^[A-HJ-NP-Z2-9]{20}$"))) {
            "رمز الربط غير صالح"
        }
        val args = buildJsonObject {
            put("p_code", JsonPrimitive(cleanCode))
            put("p_device_name", JsonPrimitive(cleanName))
            put("p_device_fingerprint", JsonPrimitive(preferences.getOrCreateInstallationId()))
        }
        val result = client.postgrest.rpc("redeem_device_pairing_invite", args)
            .decodeAs<SupabasePairingRedemption>()
        require(result.workspaceId.isNotBlank() && result.deviceId.isNotBlank()) {
            "لم يُرجع Supabase هوية مساحة العمل والجهاز"
        }
        preferences.saveSupabaseIdentity(userId, result.workspaceId, result.deviceId)
        preferences.setCanonicalWorkspaceCode(result.workspaceId)
        return result
    }


    @Serializable
    data class DeviceJoinRequestRow(
        val id: String,
        @SerialName("requester_user_id") val requesterUserId: String,
        @SerialName("requester_email") val requesterEmail: String,
        @SerialName("requester_display_name") val requesterDisplayName: String,
        @SerialName("device_name") val deviceName: String,
        @SerialName("device_fingerprint") val deviceFingerprint: String,
        @SerialName("created_at") val createdAt: String
    )

    @Serializable
    data class DeviceJoinStatusRow(
        @SerialName("request_id") val requestId: String,
        @SerialName("workspace_id") val workspaceId: String,
        val status: String,
        @SerialName("device_id") val deviceId: String? = null,
        @SerialName("workspace_name") val workspaceName: String? = null
    )

    suspend fun submitDeviceJoinRequest(
        preferences: UserPreferencesManager,
        ownerEmail: String,
        deviceName: String
    ): JsonObject {
        SupabaseAuthClient.awaitInitialization()
        require(!SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) {
            "سجّل الدخول بحساب Google أولاً"
        }
        val args = buildJsonObject {
            put("p_owner_email", JsonPrimitive(ownerEmail.trim().lowercase()))
            put("p_device_name", JsonPrimitive(deviceName.trim().ifBlank { "جهاز فرعي" }))
            put("p_device_fingerprint", JsonPrimitive(preferences.getOrCreateInstallationId()))
        }
        return client.postgrest.rpc("submit_device_join_request", args).decodeAs<JsonObject>()
    }

    suspend fun listPendingDeviceJoinRequests(workspaceId: String): List<DeviceJoinRequestRow> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val args = buildJsonObject { put("p_workspace", JsonPrimitive(workspaceId)) }
        return client.postgrest.rpc("list_pending_device_join_requests", args)
            .decodeList<DeviceJoinRequestRow>()
    }

    suspend fun approveDeviceJoinRequest(requestId: String): JsonObject {
        require(requestId.isNotBlank()) { "رقم طلب الانضمام غير موجود" }
        val args = buildJsonObject { put("p_request_id", JsonPrimitive(requestId)) }
        return client.postgrest.rpc("approve_device_join_request", args).decodeAs<JsonObject>()
    }

    /**
     * Atomically approve a join request and persist its warehouse grants.
     * The server rolls back the approval if any grant is invalid or cannot be saved.
     * Repeating the same call for an already-approved active request safely repairs
     * a previous client interruption instead of failing with JOIN_REQUEST_ALREADY_REVIEWED.
     */
    suspend fun approveDeviceJoinRequestWithPermissions(
        requestId: String,
        grants: Map<String, JsonObject>
    ): JsonObject {
        require(requestId.isNotBlank()) { "رقم طلب الانضمام غير موجود" }
        val args = buildJsonObject {
            put("p_request_id", JsonPrimitive(requestId))
            putJsonArray("p_grants") {
                grants.toSortedMap().forEach { (warehouseId, permissions) ->
                    add(buildJsonObject {
                        put("warehouse_id", JsonPrimitive(warehouseId))
                        put("permissions", permissions)
                    })
                }
            }
        }
        return client.postgrest.rpc("approve_device_join_request_with_permissions", args)
            .decodeAs<JsonObject>()
    }

    suspend fun rejectDeviceJoinRequest(requestId: String): JsonObject {
        require(requestId.isNotBlank()) { "رقم طلب الانضمام غير موجود" }
        val args = buildJsonObject { put("p_request_id", JsonPrimitive(requestId)) }
        return client.postgrest.rpc("reject_device_join_request", args).decodeAs<JsonObject>()
    }

    suspend fun getMyDeviceJoinRequestStatus(): DeviceJoinStatusRow? =
        client.postgrest.rpc("get_my_device_join_request_status")
            .decodeList<DeviceJoinStatusRow>()
            .firstOrNull()

    suspend fun submitOperation(
        workspaceId: String,
        clientOperationId: String,
        deviceId: String,
        operationType: String,
        warehouseIds: Set<String>,
        payload: JsonObject,
        title: String,
        details: String = ""
    ): SupabaseStockOperation {
        require(workspaceId.isNotBlank()) { "معرّف مساحة العمل غير موجود" }
        require(clientOperationId.isNotBlank()) { "معرّف العملية غير موجود" }
        require(deviceId.isNotBlank()) { "معرّف الجهاز غير موجود" }
        require(operationType.isNotBlank()) { "نوع العملية غير محدد" }
        require(warehouseIds.isNotEmpty()) { "يجب تحديد مخزن واحد على الأقل" }

        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_client_operation_id", JsonPrimitive(clientOperationId))
            put("p_device", JsonPrimitive(deviceId))
            put("p_operation_type", JsonPrimitive(operationType))
            putJsonArray("p_warehouse_ids") {
                warehouseIds.sorted().forEach { add(JsonPrimitive(it)) }
            }
            put("p_payload", payload)
            put("p_title", JsonPrimitive(title))
            put("p_details", JsonPrimitive(details))
        }
        return client.postgrest.rpc("submit_stock_operation", args)
            .decodeAs<SupabaseStockOperation>()
    }

    /**
     * RLS restricts rows to the owner or members granted access to at least one
     * warehouse in the operation. The caller must still apply the event to Room
     * transactionally and record its local acknowledgement before advancing a cursor.
     */
    /**
     * Read every visible operation in stable chronological pages. PostgREST may cap a
     * single response at the project's max_rows setting, so history recovery must paginate.
     */
    suspend fun listOperations(workspaceId: String): List<SupabaseStockOperation> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val result = mutableListOf<SupabaseStockOperation>()
        val pageSize = 500L
        var offset = 0L
        while (true) {
            val page = client.postgrest["stock_operations"].select {
                filter { eq("workspace_id", workspaceId) }
                order("created_at", Order.ASCENDING)
                order("id", Order.ASCENDING)
                range(offset, offset + pageSize - 1L)
            }.decodeList<SupabaseStockOperation>()
            result += page
            if (page.size.toLong() < pageSize) break
            offset += page.size.toLong()
        }
        return result
    }

    /** Read every RLS-authorized audit entry, in stable timestamp/id order. */
    suspend fun listAudit(workspaceId: String): List<SupabaseOperationAudit> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val result = mutableListOf<SupabaseOperationAudit>()
        val pageSize = 500L
        var offset = 0L
        while (true) {
            val page = client.postgrest["operation_audit_logs"].select {
                filter { eq("workspace_id", workspaceId) }
                order("created_at", Order.ASCENDING)
                order("id", Order.ASCENDING)
                range(offset, offset + pageSize - 1L)
            }.decodeList<SupabaseOperationAudit>()
            result += page
            if (page.size.toLong() < pageSize) break
            offset += page.size.toLong()
        }
        return result
    }

    /** Map a local Room warehouse ID to its stable Supabase UUID without uploading stock data. */
    suspend fun ensureCloudWarehouse(
        workspaceId: String,
        localWarehouseId: Long,
        warehouseName: String
    ): String {
        require(workspaceId.isNotBlank() && localWarehouseId > 0L) { "بيانات المخزن غير مكتملة" }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_local_id", JsonPrimitive(localWarehouseId))
            put("p_name", JsonPrimitive(warehouseName))
            put("p_data", buildJsonObject { })
        }
        return client.postgrest.rpc("ensure_cloud_warehouse", args).decodeAs<String>().trim()
    }

    /** Persist the owner's per-warehouse grants in Supabase, replacing the member's prior grants. */
    suspend fun saveWarehousePermissions(
        workspaceId: String,
        userId: String,
        grants: Map<String, JsonObject>,
        delegatedManager: Boolean = false
    ): Int {
        require(workspaceId.isNotBlank() && userId.isNotBlank()) { "هوية مساحة العمل أو المستخدم غير موجودة" }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_user", JsonPrimitive(userId))
            putJsonArray("p_grants") {
                grants.toSortedMap().forEach { (warehouseId, permissions) ->
                    add(buildJsonObject {
                        put("warehouse_id", JsonPrimitive(warehouseId))
                        put("permissions", permissions)
                    })
                }
            }
        }
        val rpcName = if (delegatedManager) {
            "save_delegated_warehouse_permissions"
        } else {
            "save_warehouse_permissions"
        }
        return client.postgrest.rpc(rpcName, args).decodeAs<Int>()
    }

    /** Read only the signed-in member's grants; local warehouse IDs are returned for Room mapping. */
    suspend fun getMyWarehousePermissions(workspaceId: String): List<SupabaseWarehousePermissionRow> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val args = buildJsonObject { put("p_workspace", JsonPrimitive(workspaceId)) }
        return client.postgrest.rpc("get_my_warehouse_permissions", args)
            .decodeList<SupabaseWarehousePermissionRow>()
    }

    /**
     * Lists only active sub-users whose permissions the current owner/delegated
     * permission manager is authorized to administer.
     */
    suspend fun listManageableWorkspaceMembers(workspaceId: String): List<ManagedSubDeviceMember> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val args = buildJsonObject { put("p_workspace", JsonPrimitive(workspaceId)) }
        val rows = client.postgrest.rpc("list_manageable_workspace_members", args)
            .decodeList<JsonObject>()

        fun JsonObject.flag(key: String, default: Boolean = false): Boolean =
            this[key]?.jsonPrimitive?.booleanOrNull ?: default
        fun JsonObject.number(key: String, default: Long = 0L): Long =
            this[key]?.jsonPrimitive?.longOrNull ?: default
        fun JsonObject.string(key: String): String =
            this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        fun JsonObject.strings(key: String): List<String> =
            (this[key] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()

        return rows.mapNotNull { member ->
            val userId = member.string("user_id")
            if (userId.isBlank()) return@mapNotNull null
            val grants = (member["grants"] as? JsonArray).orEmpty().mapNotNull { entry ->
                val row = entry as? JsonObject ?: return@mapNotNull null
                val localId = row.number("local_id")
                if (localId <= 0L) return@mapNotNull null
                val permission = row["permissions"] as? JsonObject ?: JsonObject(emptyMap())
                WarehousePermission(
                    warehouseId = localId,
                    canView = permission.flag("canView"),
                    canInward = permission.flag("canInward"),
                    canDisburse = permission.flag("canDisburse"),
                    canTransfer = false,
                    canExcludeSerialUnits = permission.flag("canExcludeSerialUnits"),
                    canRestoreExcludedItems = permission.flag("canRestoreExcludedItems"),
                    canDeleteExcludedItems = permission.flag("canDeleteExcludedItems"),
                    canRestoreDeletedItems = permission.flag("canRestoreDeletedItems"),
                    canDeleteDeletedItems = permission.flag("canDeleteDeletedItems"),
                    canRestoreDeletedExcludedItems = permission.flag("canRestoreDeletedExcludedItems"),
                    canDeleteDeletedExcludedItems = permission.flag("canDeleteDeletedExcludedItems"),
                    canAdjust = permission.flag("canAdjust"),
                    canReports = permission.flag("canReports"),
                    canEdit = permission.flag("canEdit"),
                    canEditInventory = permission.flag("canEditInventory"),
                    canDeleteItem = permission.flag("canDeleteItem"),
                    canEditIssueVoucher = permission.flag("canEditIssueVoucher"),
                    canDeleteIssueVoucher = permission.flag("canDeleteIssueVoucher"),
                    canEditSupplyVoucher = permission.flag("canEditSupplyVoucher"),
                    canDeleteSupplyVoucher = permission.flag("canDeleteSupplyVoucher"),
                    canAddItem = permission.flag("canAddItem"),
                    canDeleteWarehouse = permission.flag("canDeleteWarehouse"),
                    canAddPersonnel = permission.flag("canAddPersonnel"),
                    canEditPersonnelArming = permission.flag("canEditPersonnelArming"),
                    canCorrectPersonnelExcel = permission.flag("canCorrectPersonnelExcel"),
                    canCorrectPersonnelArmingExcel = permission.flag("canCorrectPersonnelArmingExcel"),
                    canSavePersonnelReports = permission.flag("canSavePersonnelReports"),
                    canSavePersonnelArmingReports = permission.flag("canSavePersonnelArmingReports"),
                    restrictItemCategories = permission.flag("restrictItemCategories"),
                    visibleItemCategories = permission.strings("visibleItemCategories"),
                    restrictPersonnelMainUnits = permission.flag("restrictPersonnelMainUnits"),
                    visiblePersonnelMainUnits = permission.strings("visiblePersonnelMainUnits"),
                    showPersonnelStatusInCards = permission.flag("showPersonnelStatusInCards", true),
                    showPersonnelNotesInCards = permission.flag("showPersonnelNotesInCards", true),
                    showPersonnelStatusInReports = permission.flag("showPersonnelStatusInReports", true),
                    showPersonnelNotesInReports = permission.flag("showPersonnelNotesInReports", true),
                    showPersonnelArmedStatusInCards = permission.flag("showPersonnelArmedStatusInCards", true),
                    showPersonnelWeaponNumberInCards = permission.flag("showPersonnelWeaponNumberInCards", true),
                    showPersonnelWeaponNoteInCards = permission.flag("showPersonnelWeaponNoteInCards", true),
                    showPersonnelArmedStatusInEditor = permission.flag("showPersonnelArmedStatusInEditor", true),
                    showPersonnelWeaponNumberInEditor = permission.flag("showPersonnelWeaponNumberInEditor", true),
                    showPersonnelWeaponNoteInEditor = permission.flag("showPersonnelWeaponNoteInEditor", true),
                    showPersonnelArmedStatusInReports = permission.flag("showPersonnelArmedStatusInReports", true),
                    showPersonnelWeaponNumberInReports = permission.flag("showPersonnelWeaponNumberInReports", true),
                    showPersonnelWeaponNoteInReports = permission.flag("showPersonnelWeaponNoteInReports", true),
                    showPersonnelOutsideRateOnDashboard = permission.flag("showPersonnelOutsideRateOnDashboard", true),
                    showPersonnelHomeOnlyToggle = permission.flag("showPersonnelHomeOnlyToggle", true),
                    canViewPrivateReportTemplates = permission.flag("canViewPrivateReportTemplates"),
                    canViewPersonnelDetailedModel = permission.flag("canViewPersonnelDetailedModel"),
                    canTransferMainOwnership = permission.flag("canTransferMainOwnership"),
                    canManageSubDevicePermissions = permission.flag("canManageSubDevicePermissions"),
                    requireInternetForModifications = permission.flag("requireInternetForModifications"),
                    manageableItemCategories = permission.strings("manageableItemCategories"),
                    manageableSubUserIds = permission.strings("manageableSubUserIds")
                )
            }
            val rawGrants = (member["grants"] as? JsonArray).orEmpty()
            fun hasPermission(key: String, fallback: String? = null): Boolean =
                rawGrants.any { entry ->
                    val permission = (entry as? JsonObject)?.get("permissions") as? JsonObject
                        ?: return@any false
                    permission.flag(key, fallback?.let { permission.flag(it) } ?: false)
                }
            ManagedSubDeviceMember(
                userId = userId,
                displayName = member.string("display_name"),
                email = member.string("email"),
                isCurrentUser = userId == SupabaseAuthClient.currentUserIdOrNull(),
                canAddItems = hasPermission("canAddCatalogItem", "canAddItems"),
                canImportItemUnits = hasPermission("canImportItemUnits"),
                canEditDelete = hasPermission("canEdit"),
                canDeleteItem = hasPermission("canDeleteCatalogItem"),
                canEditCatalogItems = hasPermission("canEditCatalogItems"),
                canManageUnitsAndCategories = hasPermission("canManageUnitsAndCategories"),
                canBackup = hasPermission("canBackup"),
                requireInternetForModifications = hasPermission("requireInternetForModifications"),
                warehousePermissions = grants
            )
        }
    }

    /** Read the server-authoritative role for this exact registered device. */
    suspend fun getMyWorkspaceRole(workspaceId: String, deviceId: String): String {
        require(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية مساحة العمل أو الجهاز غير مكتملة"
        }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device", JsonPrimitive(deviceId))
        }
        return client.postgrest.rpc("get_my_workspace_role", args)
            .decodeAs<String>()
            .trim()
            .uppercase()
    }

    /** The database revalidates the transfer grant and changes ownership in one transaction. */
    suspend fun transferWorkspaceOwnership(workspaceId: String, deviceId: String): JsonObject {
        require(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية مساحة العمل أو الجهاز غير مكتملة"
        }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device", JsonPrimitive(deviceId))
        }
        return client.postgrest.rpc("transfer_workspace_ownership", args)
            .decodeAs<JsonObject>()
    }

    /** Queue durable delivery receipts for all other active member devices touching this operation's warehouses. */
    suspend fun enqueueOperationReceipts(operationId: String): Int {
        require(operationId.isNotBlank()) { "معرّف العملية غير موجود" }
        val args = buildJsonObject { put("p_operation_id", JsonPrimitive(operationId)) }
        return client.postgrest.rpc("enqueue_stock_operation_receipts", args).decodeAs<Int>()
    }

    /** Pull pending operations addressed to this exact registered device. */
    suspend fun listPendingOperations(
        deviceId: String,
        after: String = "1970-01-01T00:00:00Z",
        limit: Int = 200
    ): List<SupabasePendingStockOperation> {
        require(deviceId.isNotBlank()) { "هوية الجهاز غير موجودة" }
        val args = buildJsonObject {
            put("p_device", JsonPrimitive(deviceId))
            put("p_after", JsonPrimitive(after))
            put("p_limit", JsonPrimitive(limit.coerceIn(1, 500)))
        }
        return client.postgrest.rpc("list_pending_stock_operations", args)
            .decodeList<SupabasePendingStockOperation>()
    }

    /** Acknowledge receipt only after the event has been applied durably to Room. */
    suspend fun acknowledgeOperationReceived(operationId: String, deviceId: String) {
        require(operationId.isNotBlank() && deviceId.isNotBlank()) { "بيانات تأكيد الاستلام غير مكتملة" }
        val args = buildJsonObject {
            put("p_operation_id", JsonPrimitive(operationId))
            put("p_device", JsonPrimitive(deviceId))
        }
        client.postgrest.rpc("acknowledge_cloud_operation_received", args)
    }

    /**
     * Apply each event locally first, then acknowledge the whole durable batch in one
     * authenticated round trip. The database function delegates to the single-event
     * receipt function so warehouse-delete cleanup and delivery status remain identical.
     */
    suspend fun acknowledgeOperationsReceived(operationIds: List<String>, deviceId: String) {
        require(deviceId.isNotBlank()) { "هوية الجهاز غير موجودة" }
        val ids = operationIds.map(String::trim).filter(String::isNotBlank).distinct()
        if (ids.isEmpty()) return
        require(ids.size <= 500) { "دفعة تأكيد الاستلام تتجاوز الحد المسموح" }
        val args = buildJsonObject {
            put("p_operation_ids", buildJsonArray {
                ids.forEach { add(JsonPrimitive(it)) }
            })
            put("p_device", JsonPrimitive(deviceId))
        }
        client.postgrest.rpc("acknowledge_cloud_operations_received", args)
    }



    /**
     * Uploads a full owner-authored bootstrap snapshot. The database function validates
     * the signed-in workspace member, device ownership, and every warehouse scope.
     */
    suspend fun pushCloudEntitySnapshot(
        workspaceId: String,
        deviceId: String,
        clientOperationId: String,
        warehouseIds: List<String>,
        records: kotlinx.serialization.json.JsonArray,
        operationType: String = "BOOTSTRAP_SYNC",
        title: String = "تحديث بيانات المخزون",
        details: String = "مزامنة بيانات المخازن والأصناف"
    ) {
        require(workspaceId.isNotBlank() && deviceId.isNotBlank() && clientOperationId.isNotBlank()) {
            "بيانات رفع نسخة المخزون غير مكتملة"
        }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device", JsonPrimitive(deviceId))
            put("p_client_operation_id", JsonPrimitive(clientOperationId))
            put("p_operation_type", JsonPrimitive(operationType))
            putJsonArray("p_warehouse_ids") {
                warehouseIds.distinct().sorted().forEach { add(JsonPrimitive(it)) }
            }
            put("p_title", JsonPrimitive(title))
            put("p_details", JsonPrimitive(details))
            put("p_records", records)
        }
        client.postgrest.rpc("push_cloud_entity_snapshot", args).decodeAs<String>()
    }

    /** Owner-readable device heartbeat rows; devices RLS hides other workspaces. */
    suspend fun listWorkspaceDevicePresence(workspaceId: String): List<SupabaseWorkspaceDevicePresenceRow> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        return client.postgrest["devices"].select {
            filter { eq("workspace_id", workspaceId) }
        }.decodeList<SupabaseWorkspaceDevicePresenceRow>()
    }

    /** Reads only rows permitted by cloud_entity_records RLS for the current user. */
    suspend fun listCloudEntityRecords(workspaceId: String): List<SupabaseCloudEntityRow> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val result = mutableListOf<SupabaseCloudEntityRow>()
        val pageSize = 500L
        var offset = 0L
        while (true) {
            val page = client.postgrest["cloud_entity_records"].select {
                filter { eq("workspace_id", workspaceId) }
                order("document_id", Order.ASCENDING)
                order("warehouse_id", Order.ASCENDING)
                range(offset, offset + pageSize - 1L)
            }.decodeList<SupabaseCloudEntityRow>()
            result += page
            if (page.size.toLong() < pageSize) break
            offset += page.size.toLong()
        }
        return result
    }

    /**
     * Reads only entity rows changed at or after a server operation timestamp.
     * Snapshot receipts contain metadata, not the actual entity bodies, so peers
     * must hydrate this small delta before acknowledging those receipts. This
     * avoids downloading the entire serial/ammunition catalogue on every sync.
     */
    suspend fun listCloudEntityRecordsUpdatedSince(
        workspaceId: String,
        updatedAfter: String,
        warehouseIds: Collection<String> = emptyList()
    ): List<SupabaseCloudEntityRow> {
        require(workspaceId.isNotBlank() && updatedAfter.isNotBlank()) {
            "بيانات نطاق مزامنة السجلات غير مكتملة"
        }
        val scopedWarehouseIds = warehouseIds.map(String::trim).filter { it.isNotBlank() }.distinct()
        val result = mutableListOf<SupabaseCloudEntityRow>()
        val pageSize = 500L
        var offset = 0L
        while (true) {
            val page = client.postgrest["cloud_entity_records"].select {
                filter {
                    eq("workspace_id", workspaceId)
                    gte("updated_at", updatedAfter)
                    if (scopedWarehouseIds.isNotEmpty()) {
                        // Preserve global catalogue rows while excluding unrelated warehouses.
                        or {
                            isIn("warehouse_id", scopedWarehouseIds)
                            filter(
                                column = "warehouse_id",
                                operator = FilterOperator.IS,
                                value = null
                            )
                        }
                    }
                }
                order("updated_at", Order.ASCENDING)
                order("document_id", Order.ASCENDING)
                order("warehouse_id", Order.ASCENDING)
                range(offset, offset + pageSize - 1L)
            }.decodeList<SupabaseCloudEntityRow>()
            result += page
            if (page.size.toLong() < pageSize) break
            offset += page.size.toLong()
        }
        return result
    }

    /**
     * Reads selected entity types only from the warehouses explicitly granted
     * to the authenticated user. Used for bounded Human Resources data repair.
     */
    suspend fun listCloudEntityRecordsForWarehouses(
        workspaceId: String,
        warehouseIds: Collection<String>,
        entityTypes: Collection<String>
    ): List<SupabaseCloudEntityRow> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val scopes = warehouseIds.map(String::trim).filter(String::isNotBlank).distinct()
        val types = entityTypes.map(String::trim).filter(String::isNotBlank).distinct()
        if (scopes.isEmpty() || types.isEmpty()) return emptyList()
        val result = mutableListOf<SupabaseCloudEntityRow>()
        val pageSize = 500L
        var offset = 0L
        while (true) {
            val page = client.postgrest["cloud_entity_records"].select {
                filter {
                    eq("workspace_id", workspaceId)
                    isIn("warehouse_id", scopes)
                    isIn("entity_type", types)
                }
                order("updated_at", Order.ASCENDING)
                order("document_id", Order.ASCENDING)
                range(offset, offset + pageSize - 1L)
            }.decodeList<SupabaseCloudEntityRow>()
            result += page
            if (page.size.toLong() < pageSize) break
            offset += page.size.toLong()
        }
        return result
    }

    /** Reads one entity family for a bounded one-time repair/bootstrap. */
    suspend fun listCloudEntityRecordsByType(
        workspaceId: String,
        entityType: String
    ): List<SupabaseCloudEntityRow> {
        require(workspaceId.isNotBlank() && entityType.isNotBlank()) {
            "بيانات نوع السجلات السحابية غير مكتملة"
        }
        val result = mutableListOf<SupabaseCloudEntityRow>()
        val pageSize = 500L
        var offset = 0L
        while (true) {
            val page = client.postgrest["cloud_entity_records"].select {
                filter {
                    eq("workspace_id", workspaceId)
                    eq("entity_type", entityType)
                }
                order("document_id", Order.ASCENDING)
                order("warehouse_id", Order.ASCENDING)
                range(offset, offset + pageSize - 1L)
            }.decodeList<SupabaseCloudEntityRow>()
            result += page
            if (page.size.toLong() < pageSize) break
            offset += page.size.toLong()
        }
        return result
    }

    /**
     * Owner-only server-side revocation. This deactivates the workspace membership
     * and revokes every device for the account while preserving cloud history/grants
     * for a later owner-approved re-link.
     */
    suspend fun revokeWorkspaceMember(workspaceId: String, memberUserId: String): JsonObject {
        require(workspaceId.isNotBlank() && memberUserId.isNotBlank()) {
            "هوية مساحة العمل أو المستخدم الفرعي غير مكتملة"
        }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_user", JsonPrimitive(memberUserId))
        }
        return client.postgrest.rpc("revoke_workspace_member", args).decodeAs<JsonObject>()
    }

    /** True only while this authenticated account's exact cloud device and membership are active. */
    suspend fun isMyWorkspaceDeviceActive(workspaceId: String, deviceId: String): Boolean {
        require(workspaceId.isNotBlank() && deviceId.isNotBlank()) {
            "هوية مساحة العمل أو الجهاز غير مكتملة"
        }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device", JsonPrimitive(deviceId))
        }

        // DNS may briefly fail while Android switches between Wi-Fi and mobile data.
        // Retry transient network failures without changing the configured project URL.
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                return client.postgrest.rpc("is_my_workspace_device_active", args).decodeAs<Boolean>()
            } catch (error: Exception) {
                lastError = error
                val message = (error.message ?: error.toString()).lowercase()
                val transient = listOf(
                    "unable to resolve host",
                    "no address associated with hostname",
                    "unknownhost",
                    "unknown host",
                    "network is unreachable",
                    "connection refused",
                    "failed to connect",
                    "timeout",
                    "timed out"
                ).any(message::contains)
                if (!transient || attempt == 2) throw error
                delay(700L * (attempt + 1))
            }
        }
        throw lastError ?: IllegalStateException("تعذر التحقق من حالة الجهاز")
    }

    suspend fun heartbeatDevice(deviceId: String, appState: String = "FOREGROUND") {
        require(deviceId.isNotBlank()) { "هوية الجهاز غير موجودة" }
        val args = buildJsonObject {
            put("p_device", JsonPrimitive(deviceId))
            put("p_app_state", JsonPrimitive(appState))
        }
        client.postgrest.rpc("heartbeat_device", args)
    }

    suspend fun getMyWorkspaceWarehouseMap(workspaceId: String): List<SupabaseWarehouseMapRow> {
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val args = buildJsonObject { put("p_workspace", JsonPrimitive(workspaceId)) }
        return client.postgrest.rpc("get_my_workspace_warehouse_map", args)
            .decodeList<SupabaseWarehouseMapRow>()
    }

    suspend fun checkCloudWarehouseAccess(
        workspaceId: String,
        deviceId: String,
        operationType: String,
        warehouseIds: Set<String>
    ): Boolean {
        require(workspaceId.isNotBlank() && deviceId.isNotBlank() && warehouseIds.isNotEmpty()) {
            "بيانات التحقق من صلاحية المخزن غير مكتملة"
        }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device", JsonPrimitive(deviceId))
            put("p_operation_type", JsonPrimitive(operationType))
            putJsonArray("p_warehouse_ids") {
                warehouseIds.sorted().forEach { add(JsonPrimitive(it)) }
            }
        }
        return client.postgrest.rpc("check_cloud_warehouse_access", args).decodeAs<Boolean>()
    }

    suspend fun reportAppSecurityEvent(
        preferences: UserPreferencesManager,
        eventType: String,
        severity: String,
        summary: String,
        occurredAtMillis: Long = System.currentTimeMillis()
    ): Boolean {
        SupabaseAuthClient.awaitInitialization()
        if (SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) return false
        val workspaceId = preferences.getSupabaseWorkspaceId()
        val deviceId = preferences.getSupabaseDeviceId()
        if (workspaceId.isBlank() || deviceId.isBlank()) return false

        val safeType = eventType.uppercase().take(40)
        val safeSeverity = severity.uppercase().take(16)
        val safeSummary = summary.trim().take(160).ifBlank { safeType }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_device", JsonPrimitive(deviceId))
            put("p_event_type", JsonPrimitive(safeType))
            put("p_severity", JsonPrimitive(safeSeverity))
            put("p_summary", JsonPrimitive(safeSummary))
            put("p_occurred_at", JsonPrimitive(java.time.Instant.ofEpochMilli(occurredAtMillis).toString()))
            put("p_metadata", buildJsonObject { })
        }
        client.postgrest.rpc("report_app_security_event", args)
        return true
    }

    suspend fun getOwnerSecurityDashboard(
        preferences: UserPreferencesManager,
        windowHours: Int = 24
    ): SecurityDashboardSnapshot {
        SupabaseAuthClient.awaitInitialization()
        check(!SupabaseAuthClient.currentUserIdOrNull().isNullOrBlank()) {
            "يجب تسجيل الدخول لعرض لوحة الأمان"
        }
        val workspaceId = preferences.getSupabaseWorkspaceId()
        require(workspaceId.isNotBlank()) { "هوية مساحة العمل غير موجودة" }
        val args = buildJsonObject {
            put("p_workspace", JsonPrimitive(workspaceId))
            put("p_hours", JsonPrimitive(windowHours.coerceIn(1, 168)))
        }
        val json = client.postgrest.rpc("get_owner_security_dashboard", args).decodeAs<JsonObject>()
        fun int(name: String): Int = json[name]?.jsonPrimitive?.intOrNull ?: 0
        fun bool(name: String): Boolean = json[name]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
        fun string(element: kotlinx.serialization.json.JsonElement?, fallback: String = ""): String =
            element?.jsonPrimitive?.contentOrNull ?: fallback

        val hours = json["hourly_counts"]?.jsonArray?.map { it.jsonPrimitive.intOrNull ?: 0 }.orEmpty()
        val events = json["recent_events"]?.jsonArray?.mapNotNull { element ->
            val item = element.jsonObject
            SecurityEventSummary(
                eventType = string(item["event_type"], "UNKNOWN"),
                severity = string(item["severity"], "INFO"),
                summary = string(item["summary"], "Security event").take(160),
                occurredAt = string(item["occurred_at"]),
                source = string(item["source"], "SERVER")
            )
        }.orEmpty()

        return SecurityDashboardSnapshot(
            windowHours = int("window_hours").takeIf { it > 0 } ?: windowHours,
            totalEvents = int("total_events"),
            criticalEvents = int("critical_events"),
            highEvents = int("high_events"),
            warningEvents = int("warning_events"),
            appCrashes = int("app_crashes"),
            appAnrs = int("app_anrs"),
            syncFailures = int("sync_failures"),
            permissionDenials = int("permission_denials"),
            authSessionFailures = int("auth_session_failures"),
            authAuditEvents = int("auth_audit_events"),
            authLoginEvents = int("auth_login_events"),
            hasAuthAuditRows = bool("has_auth_audit_rows"),
            hourlyCounts = hours,
            recentEvents = events
        )
    }


}
