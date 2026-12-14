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

    @Test
    fun prioritizesOfflineSerialDeletionBeforeOlderQueuedSerialEdit() {
        val order = prioritizeSerialDeletionOrder(
            activeSerialEvents = listOf(false, true, false),
            serialTombstoneEvents = listOf(false, false, true)
        )
        assertEquals(listOf(0, 2, 1), order)
    }

    @Test
    fun keepsAlreadyOrderedDeletionAndSerialEditEventsStable() {
        val order = prioritizeSerialDeletionOrder(
            activeSerialEvents = listOf(false, true, false),
            serialTombstoneEvents = listOf(true, false, false)
        )
        assertEquals(listOf(0, 1, 2), order)
    }

    @Test
    fun doesNotReorderEventsWhenThereIsNoActiveSerialUpsert() {
        val order = prioritizeSerialDeletionOrder(
            activeSerialEvents = listOf(false, false),
            serialTombstoneEvents = listOf(true, false)
        )
        assertEquals(listOf(0, 1), order)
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
