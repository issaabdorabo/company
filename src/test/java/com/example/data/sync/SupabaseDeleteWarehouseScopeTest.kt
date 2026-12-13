package com.example.data.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class SupabaseDeleteWarehouseScopeTest {

    @Test
    fun usesCurrentCloudMappingsForDeleteWhenLocalIdsAreValid() {
        val result = resolveOwnerGlobalDeleteWarehouseIds(
            localWarehouseIds = listOf(1L, 2L),
            remoteWarehouseIdsByLocalId = mapOf(1L to "cloud-1", 2L to "cloud-2")
        )

        assertEquals(listOf("cloud-1", "cloud-2"), result)
    }

    @Test
    fun fallsBackToCurrentWarehouseWhenQueuedDeleteHasNoLocalScope() {
        val result = resolveOwnerGlobalDeleteWarehouseIds(
            localWarehouseIds = emptyList(),
            remoteWarehouseIdsByLocalId = mapOf(4L to "cloud-current")
        )

        assertEquals(listOf("cloud-current"), result)
    }

    @Test
    fun ignoresStaleDeletedWarehouseIdsAndUsesCurrentMapping() {
        val result = resolveOwnerGlobalDeleteWarehouseIds(
            localWarehouseIds = listOf(88L),
            remoteWarehouseIdsByLocalId = mapOf(4L to "cloud-current")
        )

        assertEquals(listOf("cloud-current"), result)
    }

    private fun event(
        id: String,
        operationType: String,
        records: List<Pair<Long, Boolean>>
    ) = org.json.JSONObject()
        .put("clientOperationId", id)
        .put("operationType", operationType)
        .put(
            "payload",
            org.json.JSONObject()
                .put("kind", "ENTITY_SNAPSHOT")
                .put("records", org.json.JSONArray().also { array ->
                    records.forEach { (localId, deleted) ->
                        array.put(
                            org.json.JSONObject()
                                .put("document_id", "serial_$localId")
                                .put("entity_type", "serial")
                                .put("local_id", localId)
                                .put("is_deleted", deleted)
                        )
                    }
                })
        )

    @Test
    fun prioritizesOfflineSerialDeletionBeforeOlderQueuedSerialEdit() {
        val unrelated = event("other", "EDIT_CATALOG_ITEMS", emptyList())
        val olderEdit = event("edit-old", "EDIT_SERIALS", listOf(10L to false))
        val deletion = event("delete-old", "ADJUST_STOCK", listOf(10L to true))
        val queue = org.json.JSONArray().put(unrelated).put(olderEdit).put(deletion)

        val result = prioritizeSerialDeletionSnapshots(queue)

        assertEquals("other", result.getJSONObject(0).getString("clientOperationId"))
        assertEquals("delete-old", result.getJSONObject(1).getString("clientOperationId"))
        assertEquals("edit-old", result.getJSONObject(2).getString("clientOperationId"))
    }

    @Test
    fun keepsAlreadyOrderedDeletionAndSerialEditEventsStable() {
        val deletion = event("delete-first", "ADJUST_STOCK", listOf(10L to true))
        val edit = event("edit-second", "EDIT_SERIALS", listOf(11L to false))
        val unrelated = event("other-third", "EDIT_CATALOG_ITEMS", emptyList())
        val queue = org.json.JSONArray().put(deletion).put(edit).put(unrelated)

        val result = prioritizeSerialDeletionSnapshots(queue)

        assertEquals("delete-first", result.getJSONObject(0).getString("clientOperationId"))
        assertEquals("edit-second", result.getJSONObject(1).getString("clientOperationId"))
        assertEquals("other-third", result.getJSONObject(2).getString("clientOperationId"))
    }

    @Test
    fun doesNotReorderEventsWhenThereIsNoActiveSerialUpsert() {
        val first = event("delete-first", "ADJUST_STOCK", listOf(10L to true))
        val second = event("other-second", "EDIT_CATALOG_ITEMS", emptyList())
        val queue = org.json.JSONArray().put(first).put(second)

        val result = prioritizeSerialDeletionSnapshots(queue)

        assertEquals("delete-first", result.getJSONObject(0).getString("clientOperationId"))
        assertEquals("other-second", result.getJSONObject(1).getString("clientOperationId"))
    }

    @Test
    fun allowsOwnerGlobalDeleteWithoutWarehouseWhenWorkspaceHasNoWarehouses() {
        val result = resolveOwnerGlobalDeleteWarehouseIds(
            localWarehouseIds = emptyList(),
            remoteWarehouseIdsByLocalId = emptyMap()
        )

        assertEquals(emptyList<String>(), result)
    }
}
