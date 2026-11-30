package com.example.data.cloud

import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.JsonPrimitive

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

/**
 * Uses authenticated RPCs and table RLS. A stable clientOperationId must be generated
 * locally once and retained in the local outbox until the server accepts the event.
 */
class SupabaseOperationRepository {
    private val client get() = SupabaseAuthClient.client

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
    suspend fun listOperations(workspaceId: String): List<SupabaseStockOperation> =
        client.postgrest["stock_operations"].select {
            filter { eq("workspace_id", workspaceId) }
        }.decodeList<SupabaseStockOperation>().sortedWith(
            compareBy<SupabaseStockOperation> { it.createdAt }.thenBy { it.id }
        )

    suspend fun listAudit(workspaceId: String): List<SupabaseOperationAudit> =
        client.postgrest["operation_audit_logs"].select {
            filter { eq("workspace_id", workspaceId) }
        }.decodeList<SupabaseOperationAudit>().sortedBy { it.createdAt }
}
