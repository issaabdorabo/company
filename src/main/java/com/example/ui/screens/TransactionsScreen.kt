package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.dao.VoucherWithItems
import com.example.data.model.VoucherType
import com.example.data.model.Voucher
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.AmmunitionSubUnitCount
import com.example.data.model.OperationAuditLog
import org.json.JSONObject
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemStock
import com.example.data.repository.StockSnapshot
import com.example.ui.components.SimpleConfirmDialog
import com.example.ui.components.SubDeviceRestrictedDialog
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningOrange
import com.example.ui.viewmodel.DeviceAction
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.ReportGenerator
import com.example.util.AmmunitionVoucherLineSummary
import com.example.util.buildAmmunitionVoucherLineSummaries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun compactVoucherNumber(voucherNumber: String): String =
    voucherNumber.substringAfterLast('-').ifBlank { voucherNumber }

@Composable
fun TransactionsScreen(
    viewModel: InventoryViewModel,
    snapshot: StockSnapshot?,
    initialTypeFilter: VoucherType? = null
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val transactionListState = rememberLazyListState()

    var selectedTypeFilter by remember { mutableStateOf<VoucherType?>(initialTypeFilter) }
    var selectedSpecialTab by remember { mutableStateOf<String?>(null) }
    val selectedArchiveIds = remember { mutableStateListOf<Long>() }
    val selectedExcludedSerialIds = remember { mutableStateListOf<Long>() }
    var pendingArchiveRestoreLogs by remember { mutableStateOf<List<OperationAuditLog>>(emptyList()) }
    var pendingArchiveDeleteIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var pendingArchiveDeleteAction by remember { mutableStateOf<DeviceAction?>(null) }
    var pendingExcludedDeleteRows by remember { mutableStateOf<List<ItemUnitSerialRecord>>(emptyList()) }
    var pendingExcludedRestoreRows by remember { mutableStateOf<List<ItemUnitSerialRecord>>(emptyList()) }
    var selectedWarehouseFilterId by remember { mutableStateOf<Long?>(null) }
    var selectedDeviceFilter by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    // Dialog states for creation
    var activeVoucherTypeForCreate by remember { mutableStateOf<VoucherType?>(null) }
    var nextVoucherNumForCreate by remember { mutableStateOf("") }
    var voucherToEdit by remember { mutableStateOf<VoucherWithItems?>(null) }

    // Deletion states
    var voucherToDelete by remember { mutableStateOf<VoucherWithItems?>(null) }
    var attachmentToDeleteVoucher by remember { mutableStateOf<VoucherWithItems?>(null) }

    // Voucher Export & Preview Dialog
    var voucherToExport by remember { mutableStateOf<VoucherWithItems?>(null) }
    var voucherToExportAmmunitionDetails by remember { mutableStateOf<List<AmmunitionVoucherLineSummary>>(emptyList()) }
    var restrictedActionName by remember { mutableStateOf<String?>(null) }

    // Read vouchers from the dedicated permission-scoped live flow so both the
    // owner and linked devices render the same shared transaction stream.
    val vouchers by viewModel.vouchers.collectAsState()
    val serialRecords by viewModel.serialRecords.collectAsState()
    val operationAuditLogs by viewModel.operationAuditLogs.collectAsState()
    val configuredSubUnits by viewModel.serialSubUnits.collectAsState()
    val warehouses = snapshot?.warehouses ?: emptyList()
    val items = snapshot?.items ?: emptyList()
    // Live ammunition stock grouped by warehouse and subunit, so the operation
    // voucher editor always shows the actual available quantity for its source.
    val ammunitionItemIds = remember(items) {
        items.filter { it.category.trim().equals("ذخائر", ignoreCase = true) }
            .map { it.id }
            .distinct()
    }
    val ammunitionSummarySources = remember(viewModel, warehouses, ammunitionItemIds) {
        if (ammunitionItemIds.isEmpty()) emptyList()
        else warehouses.map { warehouse ->
            warehouse.id to viewModel.observeAmmunitionSubUnitCounts(warehouse.id, ammunitionItemIds)
        }
    }
    val ammunitionSummaryFlow = remember(ammunitionSummarySources) {
        if (ammunitionSummarySources.isEmpty()) {
            flowOf(emptyMap<Long, List<AmmunitionSubUnitCount>>())
        } else {
            combine(ammunitionSummarySources.map { it.second }) { summaries ->
                ammunitionSummarySources.mapIndexed { index, source ->
                    source.first to summaries[index]
                }.toMap()
            }
        }
    }
    val ammunitionSubUnitCountsByWarehouse by ammunitionSummaryFlow.collectAsState(
        initial = emptyMap()
    )
    val beneficiaries by viewModel.beneficiaries.collectAsState()
    val suppliers by viewModel.suppliers.collectAsState()
    val parties by viewModel.parties.collectAsState()
    val appUserName by viewModel.userName.collectAsState()
    val orgName by viewModel.orgName.collectAsState()
    val linkedDevices by viewModel.linkedSubDevices.collectAsState()
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val currentDeviceName by viewModel.deviceName.collectAsState()

    val allowedCategoriesByWarehouse = remember(devicePermissions, isMainDevice) {
        if (isMainDevice || devicePermissions.isMainDevice) emptyMap()
        else devicePermissions.warehousePermissions
            .filter { it.canView && it.restrictItemCategories }
            .associate { it.warehouseId to it.visibleItemCategories.toSet() }
    }
    val categoryByItemId = remember(items) { items.associate { it.id to it.category.ifBlank { "عام" } } }
    val isTransactionOwner = isMainDevice || devicePermissions.isMainDevice
    val hasLegacyGlobalWarehouseAccess = devicePermissions.canViewAllWarehouses &&
        devicePermissions.warehousePermissions.isEmpty()
    val transactionGrantsByWarehouse = remember(devicePermissions) {
        devicePermissions.warehousePermissions.associateBy { it.warehouseId }
    }
    val warehouseItemIdsByWarehouse = remember(snapshot?.warehouseItemStocks, serialRecords) {
        buildMap<Long, Set<Long>> {
            val grouped = linkedMapOf<Long, MutableSet<Long>>()
            snapshot?.warehouseItemStocks.orEmpty().forEach { row ->
                grouped.getOrPut(row.warehouseId) { linkedSetOf() }.add(row.itemId)
            }
            serialRecords.forEach { row ->
                grouped.getOrPut(row.warehouseId) { linkedSetOf() }.add(row.itemId)
            }
            grouped.forEach { (warehouseId, ids) -> put(warehouseId, ids.toSet()) }
        }
    }
    fun normalizeTransactionCategory(value: String): String =
        value.trim().replace("ـ", "").replace("الذخائر", "ذخائر", ignoreCase = true)

    val warehouseCategoriesByWarehouse = remember(warehouseItemIdsByWarehouse, categoryByItemId) {
        warehouseItemIdsByWarehouse.mapValues { (_, itemIds) ->
            itemIds.mapNotNull { categoryByItemId[it] }
                .map { normalizeTransactionCategory(it) }
                .toSet()
        }
    }
    fun canViewTransactionItemInWarehouse(warehouseId: Long, itemId: Long): Boolean {
        if (isTransactionOwner) return true
        val category = categoryByItemId[itemId] ?: "عام"
        if (itemId !in warehouseItemIdsByWarehouse[warehouseId].orEmpty()) return false
        if (hasLegacyGlobalWarehouseAccess) return true
        val grant = transactionGrantsByWarehouse[warehouseId] ?: return false
        return grant.canView && (
            !grant.restrictItemCategories || grant.visibleItemCategories.any {
                normalizeTransactionCategory(it).equals(normalizeTransactionCategory(category), ignoreCase = true)
            }
        )
    }
    val activeTransactionDeviceNames = linkedDevices
        .filter { it.isClaimed && !it.isKicked }
        .map { it.deviceName.trim() }
        .filter { it.isNotBlank() }
        .distinct()
    fun resolveTransactionDeviceName(rawName: String): String {
        val clean = rawName.trim()
        return when {
            clean.isBlank() -> "الجهاز الرئيسي"
            clean.equals("جهاز فرعي", true) ||
                clean.equals("جهاز فرعي مجهول", true) ||
                clean.equals("جهاز Android فرعي", true) ||
                clean.equals("جهاز Android", true) ->
                activeTransactionDeviceNames.singleOrNull() ?: "جهاز قديم غير منسوب"
            else -> clean
        }
    }
    fun archiveWarehouseId(log: OperationAuditLog): Long? {
        val payload = runCatching { JSONObject(log.details) }.getOrNull()
        val encodedId = payload?.let {
            it.optLong(
                "warehouseId",
                it.optLong("warehouseIdOverride", it.optLong("warehouseLocalId", -1L))
            )
        } ?: -1L
        if (encodedId > 0L) return encodedId
        return warehouses.firstOrNull { warehouse ->
            warehouse.name.isNotBlank() &&
                (log.title.contains(warehouse.name, ignoreCase = true) ||
                    log.details.contains(warehouse.name, ignoreCase = true))
        }?.id
    }
    fun isPersonnelWarehouse(warehouseId: Long): Boolean =
        warehouses.any { it.id == warehouseId && it.name.trim().equals("البشرية", ignoreCase = true) }
    fun normalizePersonnelUnit(value: String): String =
        value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    fun personnelUnitsFromTransactionLog(log: OperationAuditLog): Set<String> {
        val match = Regex("(?:الوحدة الرئيسية|الوحدات الرئيسية)\\s*[:：]\\s*([^•\\n]+)")
            .find(log.details) ?: return emptySet()
        return match.groupValues[1].split(Regex("[،,؛;]"))
            .map(::normalizePersonnelUnit).filter { it.isNotBlank() }.toSet()
    }

    fun canViewTransactionLog(log: OperationAuditLog): Boolean {
        if (isTransactionOwner) return true
        val warehouseId = archiveWarehouseId(log) ?: return false
        val grant = transactionGrantsByWarehouse[warehouseId]
        if (grant?.canView != true && !hasLegacyGlobalWarehouseAccess) return false
        val searchableText = log.title + " " + log.details
        if (isPersonnelWarehouse(warehouseId) &&
            (log.operationType.contains("PERSONNEL", true) || searchableText.contains("البشرية", true))
        ) {
            if (grant?.restrictPersonnelMainUnits != true) return true
            val units = personnelUnitsFromTransactionLog(log)
            val allowedUnits = grant.visiblePersonnelMainUnits
                .map(::normalizePersonnelUnit).filter { it.isNotBlank() }.toSet()
            return units.isNotEmpty() && units.all { it in allowedUnits }
        }

        val referencedItems = items.filter { item ->
            item.name.isNotBlank() && searchableText.contains(item.name, ignoreCase = true)
        }
        val referencedCategories = linkedSetOf<String>().apply {
            referencedItems.mapTo(this) { it.category.trim().ifBlank { "عام" } }
            items.map { it.category.trim().ifBlank { "عام" } }
                .distinct()
                .filterTo(this) { category ->
                    category.isNotBlank() && searchableText.contains(category, ignoreCase = true)
                }
            if (searchableText.contains("ذخائر", ignoreCase = true)) add("ذخائر")
        }

        if (referencedItems.isNotEmpty()) {
            return referencedItems.all { item ->
                canViewTransactionItemInWarehouse(warehouseId, item.id)
            }
        }
        if (referencedCategories.isNotEmpty()) {
            return referencedCategories.all { category ->
                normalizeTransactionCategory(category) in warehouseCategoriesByWarehouse[warehouseId].orEmpty() &&
                    (hasLegacyGlobalWarehouseAccess || grant?.let { permission ->
                        !permission.restrictItemCategories || permission.visibleItemCategories.any {
                            normalizeTransactionCategory(it).equals(normalizeTransactionCategory(category), true)
                        }
                    } == true)
            }
        }
        return grant?.restrictItemCategories != true || hasLegacyGlobalWarehouseAccess
    }

    fun canRestoreExcludedWarehouse(warehouseId: Long): Boolean {
        if (isMainDevice || devicePermissions.isMainDevice) return true
        if (isPersonnelWarehouse(warehouseId)) return false
        val grant = devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
        return grant?.canView == true && grant.canRestoreExcludedItems
    }
    fun canDeleteExcludedWarehouse(warehouseId: Long): Boolean {
        if (isMainDevice || devicePermissions.isMainDevice) return true
        if (isPersonnelWarehouse(warehouseId)) return false
        val grant = devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
        return grant?.canView == true && grant.canDeleteExcludedItems
    }
    fun canRestoreDeletedArchive(log: OperationAuditLog): Boolean {
        if (isMainDevice || devicePermissions.isMainDevice) return true
        val warehouseId = archiveWarehouseId(log) ?: return false
        if (isPersonnelWarehouse(warehouseId)) return false
        val grant = devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
        return grant?.canView == true && grant.canRestoreDeletedItems
    }
    fun canManageVoucherAction(voucher: Voucher, editing: Boolean): Boolean {
        if (isMainDevice || devicePermissions.isMainDevice) return true
        val warehouseIds = setOfNotNull(voucher.sourceWarehouseId, voucher.destinationWarehouseId)
        if (warehouseIds.isEmpty()) return false
        val action = when {
            voucher.isStockAdjustment -> DeviceAction.ADJUST_STOCK
            voucher.voucherType == VoucherType.INWARD ->
                if (editing) DeviceAction.EDIT_SUPPLY_VOUCHER else DeviceAction.DELETE_SUPPLY_VOUCHER
            voucher.voucherType == VoucherType.TRANSFER -> DeviceAction.EDIT_OR_DELETE
            else -> if (editing) DeviceAction.EDIT_ISSUE_VOUCHER else DeviceAction.DELETE_ISSUE_VOUCHER
        }
        return warehouseIds.all { warehouseId ->
            val grant = devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
            grant?.canView == true && when (action) {
                DeviceAction.EDIT_SUPPLY_VOUCHER -> grant.canEditSupplyVoucher
                DeviceAction.DELETE_SUPPLY_VOUCHER -> grant.canDeleteSupplyVoucher
                DeviceAction.EDIT_ISSUE_VOUCHER -> grant.canEditIssueVoucher
                DeviceAction.DELETE_ISSUE_VOUCHER -> grant.canDeleteIssueVoucher
                DeviceAction.EDIT_OR_DELETE, DeviceAction.ADJUST_STOCK -> grant.canEditInventory
                else -> false
            }
        }
    }
    fun canDeleteDeletedArchive(log: OperationAuditLog): Boolean {
        if (isMainDevice || devicePermissions.isMainDevice) return true
        val warehouseId = archiveWarehouseId(log) ?: return false
        if (isPersonnelWarehouse(warehouseId)) return false
        val grant = devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouseId }
        return grant?.canView == true && grant.canDeleteDeletedItems
    }
    val transactionDeviceNames = remember(vouchers, activeTransactionDeviceNames) {
        (listOf("الجهاز الرئيسي") + activeTransactionDeviceNames +
            vouchers.map { resolveTransactionDeviceName(it.voucher.deviceName) })
            .filter { it.isNotBlank() }.distinct().sorted()
    }

    // Map of Pair(warehouseId, itemId) -> stock
    val stockMap = remember(snapshot) {
        val map = mutableMapOf<Pair<Long, Long>, Double>()
        snapshot?.warehouseItemStocks?.forEach {
            map[Pair(it.warehouseId, it.itemId)] = it.currentStock
        }
        map
    }

    val filteredVouchers = remember(
        vouchers, selectedTypeFilter, selectedWarehouseFilterId, selectedDeviceFilter,
        searchQuery, isMainDevice, currentDeviceName, devicePermissions,
        allowedCategoriesByWarehouse, categoryByItemId, selectedSpecialTab,
        warehouseItemIdsByWarehouse, transactionGrantsByWarehouse, serialRecords
    ) {
        if (selectedSpecialTab != null) return@remember emptyList()
        vouchers.mapNotNull { original ->
            val voucher = original.voucher
            val requiredWarehouseIds = when {
                voucher.isStockAdjustment -> listOfNotNull(
                    voucher.destinationWarehouseId,
                    voucher.sourceWarehouseId
                ).distinct()
                voucher.voucherType == VoucherType.INWARD -> listOfNotNull(voucher.destinationWarehouseId)
                voucher.voucherType == VoucherType.DISBURSEMENT -> listOfNotNull(voucher.sourceWarehouseId)
                else -> listOfNotNull(voucher.sourceWarehouseId, voucher.destinationWarehouseId).distinct()
            }
            val matchesSelectedWarehouse = selectedWarehouseFilterId == null ||
                selectedWarehouseFilterId in requiredWarehouseIds
            val warehouseScopeAllowed = isTransactionOwner || hasLegacyGlobalWarehouseAccess ||
                (requiredWarehouseIds.isNotEmpty() && requiredWarehouseIds.all { warehouseId ->
                    transactionGrantsByWarehouse[warehouseId]?.canView == true
                })
            val visibleLines = if (!matchesSelectedWarehouse || !warehouseScopeAllowed) {
                emptyList()
            } else {
                original.items.filter { line ->
                    isTransactionOwner || requiredWarehouseIds.isNotEmpty() &&
                        requiredWarehouseIds.all { warehouseId ->
                            canViewTransactionItemInWarehouse(warehouseId, line.itemId)
                        }
                }
            }
            val isAmmunitionStockAdjustment = voucher.isStockAdjustment &&
                visibleLines.any { line ->
                    (categoryByItemId[line.itemId] ?: "عام").trim()
                        .contains("ذخائر", ignoreCase = true)
                }
            val isExcelSerialImportAdjustment = voucher.isStockAdjustment &&
                voucher.notes.contains("استيراد تفاصيل الوحدات من ملف Excel", ignoreCase = true)
            // Import adjustments remain in the database and sync outbox, but are
            // represented by one batch card below instead of one card per item.
            // Ammunition quantity adjustments are also shown through operation logs.
            if (visibleLines.isEmpty() || isAmmunitionStockAdjustment || isExcelSerialImportAdjustment) null
            else original.copy(items = visibleLines)
        }.filter { vWithItems ->
            val v = vWithItems.voucher
            val isExcludedStockAdjustment = v.isStockAdjustment && v.supplierName == "استبعاد إلى المستبعدات"
            val matchesType = selectedTypeFilter == null || (
                v.voucherType == selectedTypeFilter &&
                    !(selectedTypeFilter == VoucherType.INWARD && isExcludedStockAdjustment)
            )
            val matchesWarehouse = selectedWarehouseFilterId == null ||
                v.sourceWarehouseId == selectedWarehouseFilterId ||
                v.destinationWarehouseId == selectedWarehouseFilterId
            val matchesDevice = selectedDeviceFilter == null ||
                resolveTransactionDeviceName(v.deviceName) == selectedDeviceFilter

            val matchesSearch = searchQuery.isBlank() ||
                v.voucherNumber.contains(searchQuery, ignoreCase = true) ||
                v.supplierName.contains(searchQuery, ignoreCase = true) ||
                v.beneficiaryName.contains(searchQuery, ignoreCase = true) ||
                v.notes.contains(searchQuery, ignoreCase = true) ||
                vWithItems.items.any { it.itemName.contains(searchQuery, ignoreCase = true) }

            matchesType && matchesWarehouse && (if (isMainDevice) matchesDevice else true) && matchesSearch
        }.sortedByDescending { it.voucher.createdAt }.let { visibleVouchers ->
            visibleVouchers.groupBy { entry ->
                val voucher = entry.voucher
                val deletionMetadata = entry.items.mapNotNull { parseWarehouseItemDeletionMetadata(it.notes) }
                val deletionNames = deletionMetadata.flatMap { it.itemNames }.distinct().sorted()
                val deletionBatchId = deletionMetadata.firstOrNull { it.deletionBatchId.isNotBlank() }
                    ?.deletionBatchId.orEmpty()
                val isBatchDeletion = voucher.isStockAdjustment &&
                    (voucher.supplierName == "حذف صنف من المخزن" || deletionMetadata.isNotEmpty()) &&
                    (deletionBatchId.isNotBlank() || deletionNames.size > 1)
                if (isBatchDeletion) {
                    val warehouseId = voucher.destinationWarehouseId?.takeIf { it > 0L }
                        ?: voucher.sourceWarehouseId ?: -1L
                    if (deletionBatchId.isNotBlank()) {
                        "deletion:$warehouseId:${voucher.createdBy}:$deletionBatchId"
                    } else {
                        "deletion:$warehouseId:${voucher.createdBy}:${voucher.createdAt / 60_000L}:${deletionNames.joinToString("|")}"
                    }
                } else "voucher:${voucher.id}"
            }.values.map { group ->
                if (group.size > 1) {
                    val latest = group.maxByOrNull { it.voucher.createdAt }!!
                    latest.copy(items = group.flatMap { it.items })
                } else group.first()
            }.sortedByDescending { it.voucher.createdAt }
        }
    }

    val filteredExcelImportLogs = remember(
        operationAuditLogs, selectedSpecialTab, selectedTypeFilter, selectedWarehouseFilterId,
        selectedDeviceFilter, searchQuery, warehouses
    ) {
        if (selectedSpecialTab != null || selectedTypeFilter != null) {
            emptyList()
        } else {
            val selectedWarehouseName = selectedWarehouseFilterId?.let { id ->
                warehouses.firstOrNull { it.id == id }?.name
            }
            operationAuditLogs.filter { log ->
                canViewTransactionLog(log) &&
                    log.operationType.equals("EXCEL_IMPORT", ignoreCase = true) &&
                    (selectedWarehouseFilterId == null ||
                        (!selectedWarehouseName.isNullOrBlank() && log.details.contains(selectedWarehouseName, true))) &&
                    (selectedDeviceFilter == null || resolveTransactionDeviceName(log.deviceName) == selectedDeviceFilter) &&
                    (searchQuery.isBlank() || log.title.contains(searchQuery, true) || log.details.contains(searchQuery, true))
            }.sortedByDescending { it.timestamp }
        }
    }

    // Keep the newest operation visible automatically whenever a voucher or import arrives.
    LaunchedEffect(
        vouchers.firstOrNull()?.voucher?.id,
        filteredVouchers.size,
        filteredExcelImportLogs.firstOrNull()?.id,
        filteredExcelImportLogs.size
    ) {
        if (filteredVouchers.isNotEmpty() || filteredExcelImportLogs.isNotEmpty()) {
            transactionListState.animateScrollToItem(0)
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            // Quick Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        viewModel.checkPermission(
                            action = DeviceAction.INWARD,
                            warehouseIds = selectedWarehouseFilterId?.let { setOf(it) } ?: emptySet(),
                            onDenied = { restrictedActionName = "تسجيل فواتير الوارد والتوريد" }
                        ) {
                            coroutineScope.launch {
                                nextVoucherNumForCreate = viewModel.getNextVoucherNumber(VoucherType.INWARD, selectedWarehouseFilterId)
                                activeVoucherTypeForCreate = VoucherType.INWARD
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                    modifier = Modifier.weight(1f).testTag("new_inward_btn"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.ArrowDownward, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("وارد جديد", fontSize = 12.sp)
                }

                Button(
                    onClick = {
                        viewModel.checkPermission(
                            action = DeviceAction.DISBURSEMENT,
                            warehouseIds = selectedWarehouseFilterId?.let { setOf(it) } ?: emptySet(),
                            onDenied = { restrictedActionName = "صرف الأصناف للجهات المستفيدة" }
                        ) {
                            coroutineScope.launch {
                                nextVoucherNumForCreate = viewModel.getNextVoucherNumber(VoucherType.DISBURSEMENT, selectedWarehouseFilterId)
                                activeVoucherTypeForCreate = VoucherType.DISBURSEMENT
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WarningOrange),
                    modifier = Modifier.weight(1f).testTag("new_disbursement_btn"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("صرف ذخائر", fontSize = 12.sp)
                }


            }

            // Search input
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("بحث برقم السند، المورد، الجهة المستفيدة، أو الصنف...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().testTag("vouchers_search_input"),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Filter Chips by Voucher Type
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item {
                    FilterChip(
                        selected = selectedTypeFilter == null && selectedSpecialTab == null,
                        onClick = { selectedTypeFilter = null; selectedSpecialTab = null },
                        label = { Text("الكل (${filteredVouchers.size})") }
                    )
                }
                item {
                    FilterChip(
                        selected = selectedTypeFilter == VoucherType.INWARD && selectedSpecialTab == null,
                        onClick = { selectedSpecialTab = null; selectedTypeFilter = VoucherType.INWARD },
                        label = { Text("أوامر التوريد") }
                    )
                }
                item {
                    FilterChip(
                        selected = selectedTypeFilter == VoucherType.DISBURSEMENT && selectedSpecialTab == null,
                        onClick = { selectedSpecialTab = null; selectedTypeFilter = VoucherType.DISBURSEMENT },
                        label = { Text("صرف الجهات المستفيدة") }
                    )
                }
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item {
                    FilterChip(
                        selected = selectedSpecialTab == "DELETED",
                        onClick = { selectedSpecialTab = "DELETED"; selectedTypeFilter = null },
                        label = { Text("المحذوفات") }
                    )
                }
                item {
                    FilterChip(
                        selected = selectedSpecialTab == "EXCLUDED",
                        onClick = { selectedSpecialTab = "EXCLUDED"; selectedTypeFilter = null },
                        label = { Text("المستبعدات") }
                    )
                }
            }

            if (isMainDevice) {
                Spacer(modifier = Modifier.height(6.dp))
                Text("فلترة حسب المستخدمين والأجهزة المرتبطة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    item {
                        FilterChip(selected = selectedDeviceFilter == null, onClick = { selectedDeviceFilter = null }, label = { Text("كل المستخدمين") })
                    }
                    items(transactionDeviceNames) { device ->
                        FilterChip(selected = selectedDeviceFilter == device, onClick = { selectedDeviceFilter = if (selectedDeviceFilter == device) null else device }, label = { Text(device) })
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (selectedSpecialTab != null) {
                val canViewAllSpecialWarehouses = devicePermissions.canViewAllWarehouses &&
                    devicePermissions.warehousePermissions.isEmpty()
                val specialVisibleWarehouses = warehouses.filter { warehouse ->
                    isMainDevice || devicePermissions.isMainDevice || canViewAllSpecialWarehouses ||
                        devicePermissions.warehousePermissions.any { it.warehouseId == warehouse.id && it.canView }
                }
                val specialVisibleWarehouseIds = specialVisibleWarehouses.map { it.id }.toSet()
                val specialVisibleWarehouseNames = specialVisibleWarehouses.map { it.name }
                val excludedRows = serialRecords
                    .filter { it.warehouseId in specialVisibleWarehouseIds }
                    .filter { canViewTransactionItemInWarehouse(it.warehouseId, it.itemId) }
                    .filter { it.isExcluded && it.disbursedVoucherId == null }
                    .filter { selectedWarehouseFilterId == null || it.warehouseId == selectedWarehouseFilterId }
                    .filter { searchQuery.isBlank() || it.serialNumber.contains(searchQuery, true) ||
                        (items.firstOrNull { item -> item.id == it.itemId }?.name.orEmpty().contains(searchQuery, true)) }
                    .sortedWith(compareBy({ it.warehouseId }, { it.itemId }, { it.unitIndex }))
                val deletedLogs = operationAuditLogs.filter { log ->
                    val logWarehouseId = archiveWarehouseId(log)
                    val belongsToVisibleWarehouse = canViewTransactionLog(log) &&
                        (isTransactionOwner || canViewAllSpecialWarehouses ||
                            logWarehouseId in specialVisibleWarehouseIds)
                    val matchesSelectedWarehouse = selectedWarehouseFilterId == null ||
                        logWarehouseId == selectedWarehouseFilterId ||
                        specialVisibleWarehouseNames.any { name ->
                            log.details.contains(name, true) || log.title.contains(name, true)
                        }
                    selectedSpecialTab == "DELETED" && (log.operationType in setOf(
                        "DELETED_WAREHOUSE_ITEM_ROW", "DELETED_WAREHOUSE_SERIAL_ROWS", "DELETE_ITEM", "REMOVE_ITEM_FROM_WAREHOUSE"
                    ) || log.title.contains("حذف نهائي لصنف", true) ||
                        log.title.contains("إخفاء صنف من جدول مخزن", true) ||
                        log.title.contains("حذف الصنف:", true)) && belongsToVisibleWarehouse && matchesSelectedWarehouse &&
                        (selectedDeviceFilter == null || resolveTransactionDeviceName(log.deviceName) == selectedDeviceFilter) &&
                        (searchQuery.isBlank() || log.title.contains(searchQuery, true) || log.details.contains(searchQuery, true))
                }.sortedByDescending { it.timestamp }
                if (selectedSpecialTab == "EXCLUDED" && excludedRows.isNotEmpty()) {
                    val selectedRows = excludedRows.filter { it.id in selectedExcludedSerialIds }
                    val restorableRows = selectedRows.filter { canRestoreExcludedWarehouse(it.warehouseId) }
                    val deletableRows = selectedRows.filter { canDeleteExcludedWarehouse(it.warehouseId) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${selectedExcludedSerialIds.size} محدد", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = {
                            selectedExcludedSerialIds.clear()
                            selectedExcludedSerialIds.addAll(excludedRows.map { it.id })
                        }) { Text("تحديد الكل") }
                        TextButton(onClick = { selectedExcludedSerialIds.clear() }) { Text("إلغاء") }
                        if (restorableRows.isNotEmpty()) Button(
                            onClick = { pendingExcludedRestoreRows = restorableRows }
                        ) { Text("إعادة للفعلي") }
                        if (deletableRows.isNotEmpty()) Button(
                            onClick = { pendingExcludedDeleteRows = deletableRows },
                            colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                        ) { Text("حذف") }
                    }
                }
                if (selectedSpecialTab != "EXCLUDED" && deletedLogs.isNotEmpty()) {
                    val selectedLogs = deletedLogs.filter { it.id in selectedArchiveIds }
                    val selectedRestorableLogs = selectedLogs.filter { log ->
                        val archiveType = runCatching { JSONObject(log.details).optString("archiveType") }.getOrDefault("")
                        archiveType in setOf("DELETED_WAREHOUSE_ITEM_ROW", "DELETED_WAREHOUSE_SERIAL_ROWS") &&
                            canRestoreDeletedArchive(log)
                    }
                    val selectedDeletableLogs = selectedLogs.filter(::canDeleteDeletedArchive)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${selectedArchiveIds.size} محدد", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = {
                            selectedArchiveIds.clear()
                            selectedArchiveIds.addAll(deletedLogs.map { it.id })
                        }) { Text("تحديد الكل") }
                        TextButton(onClick = { selectedArchiveIds.clear() }) { Text("إلغاء") }
                        if (selectedRestorableLogs.isNotEmpty()) {
                            Button(onClick = { pendingArchiveRestoreLogs = selectedRestorableLogs }) { Text("إعادة الصفوف") }
                        }
                        if (selectedDeletableLogs.isNotEmpty()) {
                            Button(
                                onClick = {
                                    pendingArchiveDeleteIds = selectedDeletableLogs.map { it.id }
                                    pendingArchiveDeleteAction = DeviceAction.DELETE_DELETED_ROWS
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                            ) { Text("حذف العمليات") }
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    when (selectedSpecialTab) {
                        "EXCLUDED" -> {
                            if (excludedRows.isEmpty()) {
                                item { Text("لا توجد وحدات مستبعدة مطابقة للفلاتر.", modifier = Modifier.padding(18.dp)) }
                            } else {
                                val excludedItemGroups = excludedRows
                                    .groupBy { it.warehouseId to it.itemId }
                                    .toList()
                                    .sortedWith(compareBy({ it.first.first }, { it.first.second }))
                                items(
                                    excludedItemGroups,
                                    key = { "excluded-item-${it.first.first}-${it.first.second}" }
                                ) { (key, unitRows) ->
                                    val warehouseId = key.first
                                    val itemId = key.second
                                    val itemName = items.firstOrNull { it.id == itemId }?.name ?: "صنف محذوف"
                                    val warehouseName = warehouses.firstOrNull { it.id == warehouseId }?.name ?: "مخزن غير معروف"
                                    val selectedCount = unitRows.count { it.id in selectedExcludedSerialIds }
                                    val allGroupSelected = selectedCount == unitRows.size
                                    val distinctReasons = unitRows.map { it.exclusionReason.trim() }
                                        .filter { it.isNotBlank() }.distinct()
                                    val latestExclusionDate = unitRows.map { it.exclusionDate.trim() }
                                        .filter { it.isNotBlank() }.maxOrNull().orEmpty()
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(
                                                    checked = allGroupSelected,
                                                    onCheckedChange = { checked ->
                                                        if (checked) {
                                                            unitRows.forEach { row ->
                                                                if (row.id !in selectedExcludedSerialIds) selectedExcludedSerialIds.add(row.id)
                                                            }
                                                        } else {
                                                            selectedExcludedSerialIds.removeAll(unitRows.map { it.id }.toSet())
                                                        }
                                                    }
                                                )
                                                if (canDeleteExcludedWarehouse(warehouseId)) {
                                                    Icon(Icons.Default.Delete, contentDescription = null, tint = WarningOrange)
                                                }
                                                Text(itemName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                                Text(
                                                    "${unitRows.size} وحدة",
                                                    fontWeight = FontWeight.Bold,
                                                    color = WarningOrange
                                                )
                                            }
                                            Text("المخزن: $warehouseName")
                                            Text("الوحدات المستبعدة: ${unitRows.size} • المحدد: $selectedCount")
                                            if (distinctReasons.isNotEmpty()) {
                                                Text("سبب الاستبعاد: ${distinctReasons.joinToString("، ")}")
                                            }
                                            if (latestExclusionDate.isNotBlank()) {
                                                Text("تاريخ الاستبعاد: $latestExclusionDate", style = MaterialTheme.typography.labelSmall)
                                            }
                                            unitRows.sortedBy { it.unitIndex }.forEach { serial ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Checkbox(
                                                        checked = serial.id in selectedExcludedSerialIds,
                                                        onCheckedChange = { checked ->
                                                            if (checked) {
                                                                if (serial.id !in selectedExcludedSerialIds) selectedExcludedSerialIds.add(serial.id)
                                                            } else selectedExcludedSerialIds.remove(serial.id)
                                                        }
                                                    )
                                                    Text(
                                                        "الوحدة ${serial.unitIndex} • الرقم المميز: ${serial.serialNumber.ifBlank { "غير محدد" }} • الحالة: ${serial.status.ifBlank { "غير محددة" }}",
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                            }
                                            if (canRestoreExcludedWarehouse(warehouseId) || canDeleteExcludedWarehouse(warehouseId)) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (canRestoreExcludedWarehouse(warehouseId)) {
                                                        TextButton(onClick = { pendingExcludedRestoreRows = unitRows }) {
                                                            Text("إعادة الصنف إلى المخزون الفعلي")
                                                        }
                                                    }
                                                    if (canDeleteExcludedWarehouse(warehouseId)) {
                                                        TextButton(onClick = { pendingExcludedDeleteRows = unitRows }) {
                                                            Text("حذف نهائياً", color = DangerRed)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            if (deletedLogs.isEmpty()) {
                                item { Text("لا توجد سجلات حذف مطابقة للفلاتر.", modifier = Modifier.padding(18.dp)) }
                            } else items(deletedLogs, key = { "deleted-log-${it.id}" }) { log ->
                                val archive = runCatching { JSONObject(log.details) }.getOrNull()
                                val archiveType = archive?.optString("archiveType").orEmpty()
                                val isRecoverable = archiveType == "DELETED_WAREHOUSE_ITEM_ROW" ||
                                    archiveType == "DELETED_WAREHOUSE_SERIAL_ROWS"
                                val rowArray = archive?.optJSONArray("rows")
                                val archivedItemId = archive?.optLong("itemId", -1L) ?: -1L
                                val archivedItemName = archive?.optString("itemName")
                                    ?.takeIf { it.isNotBlank() }
                                    ?: items.firstOrNull { it.id == archivedItemId }?.name.orEmpty()
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = log.id in selectedArchiveIds,
                                                onCheckedChange = { checked ->
                                                    if (checked) {
                                                        if (log.id !in selectedArchiveIds) selectedArchiveIds.add(log.id)
                                                    } else selectedArchiveIds.remove(log.id)
                                                }
                                            )
                                            if (canDeleteDeletedArchive(log)) {
                                                Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                            }
                                            Text(log.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        }
                                        Text("معرّف السجل: ${log.id}", style = MaterialTheme.typography.labelSmall)
                                        Text("الجهاز: ${resolveTransactionDeviceName(log.deviceName)}")
                                        Text("تاريخ ووقت الحذف: ${SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault()).format(Date(log.timestamp))}", style = MaterialTheme.typography.labelSmall)
                                        if (archivedItemName.isNotBlank()) {
                                            Text("الصنف المحذوف: $archivedItemName", fontWeight = FontWeight.SemiBold)
                                        }
                                        Text(archive?.optString("message")?.takeIf { it.isNotBlank() } ?: log.details, style = MaterialTheme.typography.bodySmall)
                                        if (rowArray != null) {
                                            Text("عدد الصفوف المحذوفة: ${rowArray.length()}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                                            repeat(rowArray.length()) { rowIndex ->
                                                val row = rowArray.optJSONObject(rowIndex)
                                                if (row != null) {
                                                    val receiver = row.optString("receiverNameOverride").ifBlank { "غير محدد" }
                                                    val capacity = if (row.isNull("fuelTankCapacityOverride")) "غير محددة" else row.optString("fuelTankCapacityOverride")
                                                    Text(
                                                        "الرقم المميز: ${row.optString("serialNumber").ifBlank { "غير محدد" }}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Text(
                                                        "الوحدة الفرعية: ${row.optString("subUnit").ifBlank { "غير محددة" }} • الحالة: ${row.optString("status").ifBlank { "غير محددة" }} • تاريخ الحالة: ${row.optString("statusDate").ifBlank { "غير محدد" }}",
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                    Text(
                                                        "ملاحظة: ${row.optString("notes").ifBlank { "لا توجد" }} • مستلم العهدة: $receiver",
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                    Text(
                                                        "نوع الوقود: ${row.optString("fuelTypeOverride").ifBlank { "غير محدد" }} • سعة الخزان: $capacity",
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                            }
                                        }
                                        val canRestoreThisLog = isRecoverable && canRestoreDeletedArchive(log)
                                        val canDeleteThisLog = canDeleteDeletedArchive(log)
                                        if (canRestoreThisLog || canDeleteThisLog) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (canRestoreThisLog) {
                                                    TextButton(onClick = { pendingArchiveRestoreLogs = listOf(log) }) {
                                                        Text("إعادة الصفوف")
                                                    }
                                                }
                                                if (canDeleteThisLog) {
                                                    TextButton(
                                                        onClick = {
                                                            pendingArchiveDeleteIds = listOf(log.id)
                                                            pendingArchiveDeleteAction = DeviceAction.DELETE_DELETED_ROWS
                                                        }
                                                    ) { Text("حذف العملية دون إعادة", color = DangerRed) }
                                                }
                                            }
                                        }
                                        if (!isRecoverable) {
                                            Text("سجل قديم لا يحتوي على نسخة بيانات الصفوف، لذلك لا يمكن استعادته.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                        }
                                        Text(SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(log.timestamp)), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (filteredVouchers.isEmpty() && filteredExcelImportLogs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isEmpty()) "لا توجد حركات مسجلة بهذا الفلتر" else "لا توجد نتائج مطابقة للبحث",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val dateFormat = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
                LazyColumn(
                    state = transactionListState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(filteredExcelImportLogs, key = { "excel-import-${it.id}" }) { log ->
                        ExcelImportOperationCard(log)
                    }
                    items(filteredVouchers, key = { it.voucher.id }) { vWithItems ->
                        val ammunitionDetails = remember(
                            vWithItems, categoryByItemId, serialRecords, vouchers
                        ) {
                            val isAmmunitionVoucher = !vWithItems.voucher.isStockAdjustment &&
                                vWithItems.voucher.voucherType != VoucherType.TRANSFER &&
                                vWithItems.items.isNotEmpty() &&
                                vWithItems.items.all { line ->
                                    categoryByItemId[line.itemId].orEmpty().contains("ذخائر", ignoreCase = true)
                                }
                            if (isAmmunitionVoucher) {
                                buildAmmunitionVoucherLineSummaries(
                                    voucher = vWithItems.voucher,
                                    lineItems = vWithItems.items,
                                    serialRecords = serialRecords,
                                    allVouchers = vouchers
                                )
                            } else emptyList()
                        }
                        ExpandableVoucherCard(
                            vWithItems = vWithItems,
                            ammunitionDetails = ammunitionDetails,
                            warehouses = warehouses,
                            dateFormat = dateFormat,
                            deviceNameResolver = { rawName -> resolveTransactionDeviceName(rawName) },
                            // Buttons are available to both roles. The dedicated warehouse action
                            // matrix below decides whether this account may edit/delete this voucher.
                            canEdit = canManageVoucherAction(vWithItems.voucher, editing = true),
                            canDelete = canManageVoucherAction(vWithItems.voucher, editing = false),
                            isMainDevice = isMainDevice,
                            onEdit = {
                                val voucher = vWithItems.voucher
                                val requiredAction = when {
                                    voucher.isStockAdjustment -> DeviceAction.ADJUST_STOCK
                                    voucher.voucherType == VoucherType.INWARD -> DeviceAction.EDIT_SUPPLY_VOUCHER
                                    voucher.voucherType == VoucherType.TRANSFER -> DeviceAction.EDIT_OR_DELETE
                                    else -> DeviceAction.EDIT_ISSUE_VOUCHER
                                }
                                viewModel.checkPermission(
                                    action = requiredAction,
                                    warehouseIds = setOfNotNull(voucher.sourceWarehouseId, voucher.destinationWarehouseId),
                                    onDenied = { restrictedActionName = "تعديل العملية: تحقق من صلاحية المخزن" }
                                ) {
                                    coroutineScope.launch {
                                        voucherToEdit = viewModel.prepareVoucherForEditing(vWithItems)
                                    }
                                }
                            },
                            onDelete = {
                                val voucher = vWithItems.voucher
                                val requiredAction = when {
                                    voucher.isStockAdjustment -> DeviceAction.ADJUST_STOCK
                                    voucher.voucherType == VoucherType.INWARD -> DeviceAction.DELETE_SUPPLY_VOUCHER
                                    voucher.voucherType == VoucherType.TRANSFER -> DeviceAction.EDIT_OR_DELETE
                                    else -> DeviceAction.DELETE_ISSUE_VOUCHER
                                }
                                viewModel.checkPermission(
                                    action = requiredAction,
                                    warehouseIds = setOfNotNull(voucher.sourceWarehouseId, voucher.destinationWarehouseId),
                                    onDenied = { restrictedActionName = "حذف العملية: تحقق من صلاحية المخزن" }
                                ) { voucherToDelete = vWithItems }
                            },
                            onExport = {
                                voucherToExport = vWithItems
                                voucherToExportAmmunitionDetails = ammunitionDetails
                            },
                            onDeleteAttachment = {
                                viewModel.checkPermission(
                                    action = DeviceAction.EDIT_OR_DELETE,
                                    warehouseIds = setOfNotNull(vWithItems.voucher.sourceWarehouseId, vWithItems.voucher.destinationWarehouseId),
                                    onDenied = { restrictedActionName = "حذف مرفقات السندات" }
                                ) {
                                    attachmentToDeleteVoucher = vWithItems
                                }
                            },
                            onViewAttachment = { path, type ->
                                val file = File(path)
                                if (file.exists()) {
                                    val mime = if (type == "IMAGE") "image/*" else "application/pdf"
                                    ReportGenerator.viewFile(context, file, mime)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (restrictedActionName != null) {
        SubDeviceRestrictedDialog(
            actionName = restrictedActionName!!,
            onDismiss = { restrictedActionName = null }
        )
    }

    // Dialog for creating new voucher
    if (activeVoucherTypeForCreate != null) {
        VoucherFormDialog(
            voucherType = activeVoucherTypeForCreate!!,
            initialVoucherWithItems = null,
            fixedVoucherNumber = nextVoucherNumForCreate,
            warehouses = warehouses,
            items = items,
            beneficiaries = beneficiaries,
            suppliers = suppliers,
            parties = parties,
            stockMap = stockMap,
            allowedCategoriesByWarehouse = allowedCategoriesByWarehouse,
            serialRecords = serialRecords,
            ammunitionSubUnitCountsByWarehouse = ammunitionSubUnitCountsByWarehouse,
            configuredSubUnits = configuredSubUnits.map { it.name },
            onAddNewBeneficiary = { ben, onDone -> viewModel.saveBeneficiary(ben, onDone) },
            onAddNewSupplier = { supp, onDone -> viewModel.saveSupplier(supp, onDone) },
            onAddNewParty = { pty, onDone -> viewModel.saveParty(pty, onDone) },
            onUpdateSupplier = { oldName, newName -> viewModel.updateSupplierName(oldName, newName) },
            onDeleteSupplier = { supp, onResult -> viewModel.deleteSupplier(supp, onResult) },
            checkSupplierHasTransactions = { name -> viewModel.checkSupplierHasTransactions(name) },
            onUpdateParty = { oldName, newName -> viewModel.updatePartyName(oldName, newName) },
            onDeleteParty = { pty, onResult -> viewModel.deleteParty(pty, onResult) },
            checkPartyHasTransactions = { name -> viewModel.checkPartyHasTransactions(name) },
            onDismiss = { activeVoucherTypeForCreate = null },
            onSave = { voucher, lineItems ->
                viewModel.saveVoucher(voucher, lineItems) {
                    activeVoucherTypeForCreate = null
                }
            }
        )
    }

    // Dialog for editing existing voucher
    if (voucherToEdit != null) {
        VoucherFormDialog(
            voucherType = voucherToEdit!!.voucher.voucherType,
            initialVoucherWithItems = voucherToEdit,
            fixedVoucherNumber = voucherToEdit!!.voucher.voucherNumber,
            warehouses = warehouses,
            items = items,
            beneficiaries = beneficiaries,
            suppliers = suppliers,
            parties = parties,
            stockMap = stockMap,
            allowedCategoriesByWarehouse = allowedCategoriesByWarehouse,
            serialRecords = serialRecords,
            ammunitionSubUnitCountsByWarehouse = ammunitionSubUnitCountsByWarehouse,
            configuredSubUnits = configuredSubUnits.map { it.name },
            onAddNewBeneficiary = { ben, onDone -> viewModel.saveBeneficiary(ben, onDone) },
            onAddNewSupplier = { supp, onDone -> viewModel.saveSupplier(supp, onDone) },
            onAddNewParty = { pty, onDone -> viewModel.saveParty(pty, onDone) },
            onUpdateSupplier = { oldName, newName -> viewModel.updateSupplierName(oldName, newName) },
            onDeleteSupplier = { supp, onResult -> viewModel.deleteSupplier(supp, onResult) },
            checkSupplierHasTransactions = { name -> viewModel.checkSupplierHasTransactions(name) },
            onUpdateParty = { oldName, newName -> viewModel.updatePartyName(oldName, newName) },
            onDeleteParty = { pty, onResult -> viewModel.deleteParty(pty, onResult) },
            checkPartyHasTransactions = { name -> viewModel.checkPartyHasTransactions(name) },
            onDismiss = { voucherToEdit = null },
            onSave = { voucher, lineItems ->
                viewModel.saveVoucher(voucher, lineItems) {
                    voucherToEdit = null
                }
            }
        )
    }

    // Single Voucher Export & Column Selection Dialog
    if (voucherToExport != null) {
        SingleVoucherExportDialog(
            voucherWithItems = voucherToExport!!,
            ammunitionDetails = voucherToExportAmmunitionDetails,
            warehouses = warehouses,
            appUserName = appUserName,
            orgName = orgName,
            onDismiss = {
                voucherToExport = null
                voucherToExportAmmunitionDetails = emptyList()
            }
        )
    }

    // Main user may choose whether a voucher deletion should preserve stock.
    // A sub-user only receives the normal reversal action.
    if (voucherToDelete != null) {
        val v = voucherToDelete!!.voucher
        val actionTitle = if (v.isStockAdjustment) "حذف بطاقة تعديل الرصيد" else when (v.voucherType) {
            VoucherType.INWARD -> "حذف أمر التوريد"
            VoucherType.TRANSFER -> "حذف التحويل المخزني"
            VoucherType.DISBURSEMENT -> "حذف أمر الصرف"
        }
        val message = when {
            v.isStockAdjustment -> "اختر طريقة الحذف: إعادة المخزون تحذف سجل التسوية وتعيد احتساب الرصيد من السجلات السابقة والحركات اللاحقة. حذف البطاقة فقط يبقي سجل الرصيد المعتمد والكمية الحالية كما هما."
            v.voucherType == VoucherType.DISBURSEMENT -> "اختر طريقة الحذف. إعادة المخزون تعيد الكميات والوحدات المصروفة إلى الرصيد. إبقاء المخزون يحذف البطاقة مع الإبقاء على الكمية الحالية."
            else -> "اختر طريقة الحذف. إعادة المخزون تعكس حركة السند. إبقاء المخزون يحذف البطاقة مع تثبيت الكميات الحالية دون تغيير."
        }
        AlertDialog(
            onDismissRequest = { voucherToDelete = null },
            title = { Text(actionTitle, fontWeight = FontWeight.Bold) },
            text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = {
                            val target = voucherToDelete!!.voucher
                            viewModel.deleteVoucher(
                                target.id,
                                setOfNotNull(target.sourceWarehouseId, target.destinationWarehouseId),
                                target.voucherType,
                                preserveStock = false
                            )
                            voucherToDelete = null
                        }
                    ) {
                        Text(if (isMainDevice) "حذف مع إعادة المخزون" else "حذف وإعادة المخزون")
                    }
                    if (isMainDevice) {
                        TextButton(
                            onClick = {
                                val target = voucherToDelete!!.voucher
                                viewModel.deleteVoucher(
                                    target.id,
                                    setOfNotNull(target.sourceWarehouseId, target.destinationWarehouseId),
                                    target.voucherType,
                                    preserveStock = true
                                )
                                voucherToDelete = null
                            }
                        ) {
                            Text(
                                if (v.isStockAdjustment) "حذف البطاقة والإبقاء على الرصيد" else "حذف دون إعادة المخزون",
                                color = DangerRed
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { voucherToDelete = null }) { Text("إلغاء") }
            }
        )
    }

    if (pendingArchiveDeleteIds.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = {
                pendingArchiveDeleteIds = emptyList()
                pendingArchiveDeleteAction = null
            },
            title = { Text("تأكيد حذف العملية") },
            text = {
                Text("سيتم حذف ${pendingArchiveDeleteIds.size} سجل من سجلات الحذف نهائياً دون استعادة أي صف ودون إعادة المخزون. هل تريد المتابعة؟")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val ids = pendingArchiveDeleteIds.toList()
                        val action = pendingArchiveDeleteAction
                        val targetWarehouseIds = ids.mapNotNull { id ->
                            operationAuditLogs.firstOrNull { it.id == id }?.let(::archiveWarehouseId)
                        }.toSet()
                        if (action != null) {
                            viewModel.deleteOperationLogs(
                                ids = ids,
                                requiredAction = action,
                                warehouseIds = targetWarehouseIds
                            )
                        } else {
                            viewModel.deleteOperationLogs(ids)
                        }
                        selectedArchiveIds.removeAll(ids.toSet())
                        pendingArchiveDeleteIds = emptyList()
                        pendingArchiveDeleteAction = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                ) { Text("تأكيد الحذف") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingArchiveDeleteIds = emptyList()
                    pendingArchiveDeleteAction = null
                }) { Text("إلغاء") }
            }
        )
    }
    if (pendingArchiveRestoreLogs.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pendingArchiveRestoreLogs = emptyList() },
            title = { Text("تأكيد إعادة الصفوف") },
            text = {
                Text("ستتم إعادة الصفوف المحفوظة إلى المخزن الفعلي أو إلى المستبعدات بحسب السجل. يمنع التطبيق الاستعادة تلقائياً عند وجود الصنف نفسه والرقم المميز نفسه بالفعل.")
            },
            confirmButton = {
                Button(onClick = {
                    val targets = pendingArchiveRestoreLogs.toList()
                    pendingArchiveRestoreLogs = emptyList()
                    selectedArchiveIds.removeAll(targets.map { it.id }.toSet())
                    targets.forEach { log -> viewModel.restoreDeletedSerialArchive(log) }
                }) { Text("تأكيد الاستعادة") }
            },
            dismissButton = { TextButton(onClick = { pendingArchiveRestoreLogs = emptyList() }) { Text("إلغاء") } }
        )
    }
    if (pendingExcludedDeleteRows.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pendingExcludedDeleteRows = emptyList() },
            title = { Text("تأكيد حذف الوحدات المستبعدة") },
            text = {
                val deleteQuantity = pendingExcludedDeleteRows.sumOf { it.quantity.coerceAtLeast(0) }
                Text("سيتم حذف $deleteQuantity وحدة من قائمة المستبعدات نهائياً، دون تغيير رصيد المخزون الفعلي.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingExcludedDeleteRows.groupBy { it.warehouseId to it.itemId }.forEach { (key, rows) ->
                            viewModel.deleteExcludedSerialUnitsForItem(
                                warehouseId = key.first,
                                itemId = key.second,
                                serialRecordIds = rows.map { it.id }.toSet(),
                                operationContext = "حذف من شاشة العمليات"
                            )
                        }
                        selectedExcludedSerialIds.removeAll(pendingExcludedDeleteRows.map { it.id }.toSet())
                        pendingExcludedDeleteRows = emptyList()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                ) { Text("تأكيد الحذف") }
            },
            dismissButton = { TextButton(onClick = { pendingExcludedDeleteRows = emptyList() }) { Text("إلغاء") } }
        )
    }
    if (pendingExcludedRestoreRows.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pendingExcludedRestoreRows = emptyList() },
            title = { Text("تأكيد إعادة الوحدات للفعلي") },
            text = {
                val restoreQuantity = pendingExcludedRestoreRows.sumOf { it.quantity.coerceAtLeast(0) }
                Text("سيتم إعادة $restoreQuantity وحدة من المستبعدات إلى المخزون الفعلي مع زيادة الرصيد. سيرفض التطبيق الإعادة إذا كان الرقم المميز نفسه مستخدماً بالفعل.")
            },
            confirmButton = {
                Button(onClick = {
                    pendingExcludedRestoreRows.groupBy { it.warehouseId to it.itemId }.forEach { (key, rows) ->
                        viewModel.restoreExcludedSerialUnits(
                            warehouseId = key.first,
                            itemId = key.second,
                            serialRecordIds = rows.map { it.id }.toSet()
                        )
                    }
                    selectedExcludedSerialIds.removeAll(pendingExcludedRestoreRows.map { it.id }.toSet())
                    pendingExcludedRestoreRows = emptyList()
                }) { Text("تأكيد الإعادة") }
            },
            dismissButton = { TextButton(onClick = { pendingExcludedRestoreRows = emptyList() }) { Text("إلغاء") } }
        )
    }

    // Confirm Attachment Deletion Dialog
    if (attachmentToDeleteVoucher != null) {
        SimpleConfirmDialog(
            title = "تأكيد حذف المرفق",
            message = "هل أنت متأكد من حذف الملف المرفق مع هذا السند؟",
            confirmButtonText = "نعم، احذف المرفق",
            isDestructive = true,
            onConfirm = {
                val targetVoucher = attachmentToDeleteVoucher!!.voucher
                viewModel.removeAttachment(
                    targetVoucher.id,
                    setOfNotNull(targetVoucher.sourceWarehouseId, targetVoucher.destinationWarehouseId)
                )
                attachmentToDeleteVoucher = null
            },
            onDismiss = { attachmentToDeleteVoucher = null }
        )
    }
}

/**
 * Expandable Voucher Card: clicking the card toggles an expandable view
 * showing all item lines and full transaction details, with action buttons to Export PDF & Excel!
 */
private data class WarehouseItemDeletionMetadata(
    val deletedQuantity: Double,
    val remainingQuantity: Double,
    val itemNames: List<String>,
    val deletionBatchId: String
)

private fun parseWarehouseItemDeletionMetadata(notes: String): WarehouseItemDeletionMetadata? =
    runCatching {
        val json = JSONObject(notes)
        if (json.optString("kind") != "WAREHOUSE_ITEM_DELETION") return@runCatching null
        val names = json.optJSONArray("itemNames")
        WarehouseItemDeletionMetadata(
            deletedQuantity = json.optDouble("deletedQuantity", 0.0),
            remainingQuantity = json.optDouble("remainingQuantity", 0.0),
            itemNames = buildList {
                if (names != null) {
                    for (index in 0 until names.length()) {
                        names.optString(index).trim().takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            },
            deletionBatchId = json.optString("deletionBatchId").trim()
        )
    }.getOrNull()

private fun displayVoucherItemNote(rawNotes: String, isDeletion: Boolean): String {
    if (!isDeletion) return rawNotes.trim().ifBlank { "—" }
    val metadata = parseWarehouseItemDeletionMetadata(rawNotes)
    val details = buildList {
        add("حذف صنف من المخزن")
        metadata?.let {
            add("الكمية المحذوفة: ${it.deletedQuantity.toInt()}")
            add("المتبقي: ${it.remainingQuantity.toInt()}")
        }
    }
    return details.joinToString("؛ ")
}

@Composable
private fun ExpandableVoucherCard(
    vWithItems: VoucherWithItems,
    ammunitionDetails: List<AmmunitionVoucherLineSummary>,
    warehouses: List<Warehouse>,
    dateFormat: SimpleDateFormat,
    deviceNameResolver: (String) -> String,
    canEdit: Boolean,
    canDelete: Boolean,
    isMainDevice: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onDeleteAttachment: () -> Unit,
    onViewAttachment: (String, String) -> Unit
) {
    val v = vWithItems.voucher
    var isExpanded by remember { mutableStateOf(false) }

    val isWarehouseItemDeletion = v.isStockAdjustment && (
        v.supplierName == "حذف صنف من المخزن" ||
            vWithItems.items.any { parseWarehouseItemDeletionMetadata(it.notes) != null } ||
            v.notes.contains("حذف نهائي لبيانات الصنف من جدول المخزن", ignoreCase = true)
        )
    val isWarehouseItemAddition = v.isStockAdjustment && v.supplierName == "توريد إلى المخزن"
    val isExcludedStockAdjustment = v.isStockAdjustment && v.supplierName == "استبعاد إلى المستبعدات"
    val isExcludedRestoreVoucher = v.isStockAdjustment && v.supplierName == "توريد من المستبعدات"
    val badgeColor = when {
        isWarehouseItemDeletion -> MaterialTheme.colorScheme.error
        isWarehouseItemAddition -> SuccessGreen
        isExcludedStockAdjustment -> WarningOrange
        isExcludedRestoreVoucher -> SuccessGreen
        v.isStockAdjustment -> InfoBlue
        else -> when (v.voucherType) {
            VoucherType.INWARD -> SuccessGreen
            VoucherType.TRANSFER -> InfoBlue
            VoucherType.DISBURSEMENT -> WarningOrange
        }
    }
    val typeIcon = when {
        isWarehouseItemDeletion -> Icons.Default.Delete
        isWarehouseItemAddition -> Icons.Default.ArrowDownward
        isExcludedStockAdjustment -> Icons.Default.Inventory2
        isExcludedRestoreVoucher -> Icons.Default.ArrowDownward
        v.isStockAdjustment -> Icons.Default.Edit
        else -> when (v.voucherType) {
            VoucherType.INWARD -> Icons.Default.ArrowDownward
            VoucherType.TRANSFER -> Icons.Default.SwapHoriz
            VoucherType.DISBURSEMENT -> Icons.Default.ArrowUpward
        }
    }

    val srcWarehouse = warehouses.find { it.id == v.sourceWarehouseId }?.name ?: "مخزن غير محدد"
    val destWarehouse = warehouses.find { it.id == v.destinationWarehouseId }?.name ?: "مخزن غير محدد"

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { isExpanded = !isExpanded }
            .testTag("voucher_card_${v.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Top Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = badgeColor.copy(alpha = 0.15f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(typeIcon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = compactVoucherNumber(v.voucherNumber),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = badgeColor.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = when {
                                        isWarehouseItemDeletion -> "حذف صنف من المخزن"
                                        isWarehouseItemAddition -> "إضافة صنف إلى المخزن"
                                        isExcludedStockAdjustment -> "استبعاد إلى المستبعدات"
                                        isExcludedRestoreVoucher -> "أمر توريد من المستبعدات"
                                        v.isStockAdjustment -> "تعديل رصيد المخزون"
                                        else -> v.voucherType.titleAr
                                    },
                                    color = badgeColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = dateFormat.format(Date(v.date)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = onExport, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = "تصدير ومعاينة", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = { isExpanded = !isExpanded }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "تفاصيل العملية",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (ammunitionDetails.isEmpty()) {
                // Parties & Warehouses Overview
                if (v.isStockAdjustment) {
                    val line = vWithItems.items.firstOrNull()
                    val actionLabel = when {
                        isWarehouseItemDeletion -> "الكمية المحذوفة"
                        isWarehouseItemAddition -> "الرصيد بعد الإضافة"
                        isExcludedStockAdjustment -> "تم استبعاد وحدات من الصنف"
                        isExcludedRestoreVoucher -> "تم توريد وحدات من المستبعدات"
                        else -> "الرصيد المعتمد"
                    }
                    val isInwardVoucher = !v.isStockAdjustment && v.voucherType == VoucherType.INWARD
                    if (isWarehouseItemDeletion || isWarehouseItemAddition || isInwardVoucher) {
                        Text(
                            text = "المخزن: $destWarehouse",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isWarehouseItemDeletion) MaterialTheme.colorScheme.error else SuccessGreen
                        )
                        if (isInwardVoucher) {
                            Text("المورد: ${v.supplierName.ifBlank { "غير محدد" }}", style = MaterialTheme.typography.labelSmall)
                        }
                        vWithItems.items.forEach { stockItem ->
                            val metadata = parseWarehouseItemDeletionMetadata(stockItem.notes)
                            val quantityLabel = when {
                                isWarehouseItemDeletion -> "الكمية المحذوفة"
                                isInwardVoucher -> "الكمية الواردة"
                                else -> "الكمية"
                            }
                            val balanceText = metadata?.remainingQuantity?.toInt()
                            Text(
                                text = "الصنف: ${stockItem.itemName} | $quantityLabel: ${stockItem.quantity.toInt()} ${stockItem.itemUnit}" +
                                    if (isWarehouseItemDeletion) " | المتبقي بعد الحذف: ${balanceText ?: 0} ${stockItem.itemUnit}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isWarehouseItemDeletion) MaterialTheme.colorScheme.error else SuccessGreen,
                                softWrap = true
                            )
                        }
                    } else {
                        Text(
                            text = "المخزن: $destWarehouse | الصنف: ${line?.itemName ?: "غير محدد"} | $actionLabel: ${line?.quantity?.toInt() ?: 0} ${line?.itemUnit.orEmpty()}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isExcludedRestoreVoucher) SuccessGreen
                                else if (isExcludedStockAdjustment) WarningOrange else MaterialTheme.colorScheme.primary,
                            softWrap = true
                        )
                    }
                    if (isExcludedStockAdjustment || isExcludedRestoreVoucher) {
                        Text(
                            text = "تفاصيل الحركة: ${v.notes.removePrefix("تعديل رصيد:").trim()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else when (v.voucherType) {
                    VoucherType.INWARD -> {
                        Text(
                            text = "المخزن: $destWarehouse | المورد: ${v.supplierName.ifBlank { "غير محدد" }}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            softWrap = true
                        )
                    }
                    VoucherType.TRANSFER -> {
                        Text(
                            text = "من: $srcWarehouse ⬅️ إلى: $destWarehouse",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            softWrap = true
                        )
                    }
                    VoucherType.DISBURSEMENT -> {
                        Text(
                            text = "مخزن الصرف: $srcWarehouse | الجهة المستفيدة: ${v.beneficiaryName.ifBlank { "غير محددة" }}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            softWrap = true
                        )
                    }
                }
    
                if (!v.isStockAdjustment && v.voucherType == VoucherType.DISBURSEMENT) {
                    val itemRecipients = vWithItems.items
                        .filter { it.itemReceiverName.isNotBlank() }
                        .joinToString(" • ") { "${it.itemName}: ${it.itemReceiverName}" }
                    if (itemRecipients.isNotBlank()) {
                        Text(
                            text = "مستلمو الأصناف: $itemRecipients",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
    
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text("المستخدم: ${v.createdBy.ifBlank { "غير محدد" }}", modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text("الجهاز: ${deviceNameResolver(v.deviceName)}", modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    text = "التاريخ والوقت: ${SimpleDateFormat("yyyy/MM/dd • HH:mm:ss", Locale.getDefault()).format(Date(v.createdAt))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
    
                // Summary of line items count
                Text(
                    text = if (v.isStockAdjustment) {
                        if (isWarehouseItemDeletion) "إجمالي الكمية المحذوفة: ${vWithItems.items.sumOf { it.quantity }.toInt()} ${vWithItems.items.firstOrNull()?.itemUnit.orEmpty()}"
                        else if (isWarehouseItemAddition) "الرصيد بعد الإضافة: ${vWithItems.items.sumOf { it.quantity }.toInt()} ${vWithItems.items.firstOrNull()?.itemUnit.orEmpty()}"
                        else if (isExcludedStockAdjustment) "الرصيد بعد الاستبعاد: ${vWithItems.items.sumOf { it.quantity }.toInt()} ${vWithItems.items.firstOrNull()?.itemUnit.orEmpty()}"
                        else if (isExcludedRestoreVoucher) "الرصيد بعد التوريد: ${vWithItems.items.sumOf { it.quantity }.toInt()} ${vWithItems.items.firstOrNull()?.itemUnit.orEmpty()}"
                        else "رصيد الصنف بعد التسوية: ${vWithItems.items.sumOf { it.quantity }.toInt()} ${vWithItems.items.firstOrNull()?.itemUnit.orEmpty()}"
                    } else {
                        "عدد الأصناف: ${vWithItems.items.size} | إجمالي الكمية: ${vWithItems.items.sumOf { it.quantity }.toInt()} حبة"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
    
    
            }

            if ((canEdit || canDelete) && (!v.isStockAdjustment || isMainDevice)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canEdit && !v.isStockAdjustment) OutlinedButton(
                        onClick = onEdit,
                        modifier = Modifier.weight(1f).testTag("voucher_edit_button_${v.id}"),
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("تعديل العملية")
                    }
                    if (canDelete) OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.weight(1f).testTag("voucher_delete_button_${v.id}"),
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("حذف العملية")
                    }
                }
            }

            // Expandable Detailed Section
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    if (ammunitionDetails.isNotEmpty()) {
                        val isInward = v.voucherType == VoucherType.INWARD
                        val subUnitTitle = if (isInward) "الوحدة الفرعية الوارد إليها" else "الوحدة الفرعية المنصرف منها"
                        val transactionTitle = if (isInward) "الوارد" else "المنصرف"
                        val finalTitle = if (isInward) "الإجمالي" else "المتبقي"
                        Text(
                            text = if (isInward) "تفاصيل أمر التوريد للذخائر" else "تفاصيل أمر الصرف للذخائر",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(5.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer).padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("م", Modifier.width(34.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text("الصنف", Modifier.width(125.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text(subUnitTitle, Modifier.width(125.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text("الكمية السابقة", Modifier.width(88.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text(transactionTitle, Modifier.width(78.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text(finalTitle, Modifier.width(78.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text("الملاحظة", Modifier.width(130.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                            ammunitionDetails.forEachIndexed { index, detail ->
                                Row(modifier = Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text((index + 1).toString(), Modifier.width(34.dp), fontSize = 11.sp)
                                    Text(detail.itemName, Modifier.width(125.dp), fontSize = 11.sp)
                                    Text(detail.subUnit, Modifier.width(125.dp), fontSize = 11.sp)
                                    Text(detail.previousQuantity.toInt().toString(), Modifier.width(88.dp), fontSize = 11.sp)
                                    Text(detail.transactionQuantity.toInt().toString(), Modifier.width(78.dp), fontSize = 11.sp)
                                    Text(detail.resultingQuantity.toInt().toString(), Modifier.width(78.dp), fontSize = 11.sp)
                                    Text(detail.notes.ifBlank { "—" }, Modifier.width(130.dp), fontSize = 11.sp)
                                }
                            }
                        }
                    } else {
                        Text(
                            text = if (isWarehouseItemDeletion) "تفاصيل حذف الأصناف والكميات:" else "تفاصيل الأصناف والكميات بالعملية:",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
    
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            vWithItems.items.forEachIndexed { idx, itm ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${idx + 1}. ${itm.itemName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            softWrap = true
                                        )
                                        val pkgDetail = buildList {
                                            if (itm.packageQuantity > 0) add("${itm.packageQuantity.toInt()} ${itm.packageUnit}")
                                            if (itm.mediumQuantity > 0 && itm.mediumUnit.isNotBlank()) add("${itm.mediumQuantity.toInt()} ${itm.mediumUnit}")
                                            if (itm.singleQuantity > 0 || (itm.packageQuantity == 0.0 && itm.mediumQuantity == 0.0)) {
                                                val qtyVal = if (itm.singleQuantity > 0) itm.singleQuantity else itm.quantity
                                                add("${qtyVal.toInt()} ${itm.itemUnit}")
                                            }
                                        }.joinToString(" + ")
                                        if (isWarehouseItemDeletion) {
                                            val metadata = parseWarehouseItemDeletionMetadata(itm.notes)
                                            val deletionValues = listOf(
                                                "الكمية المحذوفة: ${itm.quantity.toInt()} ${itm.itemUnit}",
                                                "المتبقي بعد الحذف: ${metadata?.remainingQuantity?.toInt() ?: 0} ${itm.itemUnit}"
                                            )
                                            if (deletionValues.isNotEmpty()) Text(
                                                text = deletionValues.joinToString(" | "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        } else {
                                            Text(
                                                text = "الكمية: $pkgDetail (المجموع: ${itm.quantity.toInt()} ${itm.itemUnit})",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = badgeColor
                                            )
                                        }
                                        val unitMeta = listOfNotNull(
                                            itm.itemReceiverName.takeIf { it.isNotBlank() }?.let { "المستلم للصنف: $it" },
                                            itm.serialNumber.takeIf { it.isNotBlank() }?.let { "الرقم المميز: $it" },
                                            itm.itemStatus.takeIf { it.isNotBlank() }?.let { "الحالة: $it" },
                                            itm.notes.takeIf { it.isNotBlank() && !isWarehouseItemDeletion }?.let { "ملاحظة: $it" }
                                        ).joinToString(" | ")
                                        if (unitMeta.isNotBlank()) {
                                            Text(
                                                text = unitMeta,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                softWrap = true
                                            )
                                        }
                                    }
                                    if (itm.unitPrice > 0) {
                                        Text(
                                            text = "%.2f $".format(itm.quantity * itm.unitPrice),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
    
                        // Parties Details in expanded view
                        Spacer(modifier = Modifier.height(6.dp))
                        if (isWarehouseItemDeletion) {
                            Text("القائم بالصرف: ${v.disburserName.ifBlank { "غير محدد" }}", style = MaterialTheme.typography.labelSmall)
                            Text("المستلم: ${v.receiverName.ifBlank { "غير محدد" }}", style = MaterialTheme.typography.labelSmall)
                            Text("ملاحظات: ${v.notes.ifBlank { "لا توجد ملاحظات" }}", style = MaterialTheme.typography.labelSmall, softWrap = true)
                        } else {
                            if (v.receiverName.isNotBlank() || v.disburserName.isNotBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (v.disburserName.isNotBlank()) Text("القائم بالصرف: ${v.disburserName}", style = MaterialTheme.typography.labelSmall)
                                    if (v.receiverName.isNotBlank()) Text("المستلم: ${v.receiverName}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (v.notes.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("ملاحظات: ${v.notes}", style = MaterialTheme.typography.labelSmall, softWrap = true)
                            }
                        }
    
    
                    }

                    // Export voucher button inside expanded view
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onExport,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("معاينة وتصدير السند (PDF / Excel)", fontSize = 12.sp)
                    }
                }
            }

            // Attachment view / delete bar
            if (!v.attachmentUri.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable {
                            onViewAttachment(v.attachmentUri, v.attachmentType ?: "IMAGE")
                        }
                    ) {
                        Icon(
                            imageVector = if (v.attachmentType == "PDF") Icons.Default.Description else Icons.Default.Image,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "مرفق (${if (v.attachmentType == "PDF") "مستند PDF" else "صورة"}) - انقر للمعاينة",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    IconButton(
                        onClick = onDeleteAttachment,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "حذف المرفق",
                            tint = DangerRed,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Single Voucher Export & Preview Dialog with column selection checkboxes
 */
@Composable
private fun SingleVoucherExportDialog(
    voucherWithItems: VoucherWithItems,
    ammunitionDetails: List<AmmunitionVoucherLineSummary>,
    warehouses: List<Warehouse>,
    appUserName: String,
    orgName: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val reportScope = rememberCoroutineScope()
    var isGeneratingReport by remember { mutableStateOf(false) }
    fun generateReportInBackground(createFile: () -> File, onCreated: (File) -> Unit) {
        if (isGeneratingReport) return
        isGeneratingReport = true
        reportScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { createFile() }
                onCreated(file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(
                    context,
                    error.localizedMessage ?: "تعذر إنشاء ملف السند",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                isGeneratingReport = false
            }
        }
    }
    val v = voucherWithItems.voucher
    val isAmmunitionVoucher = ammunitionDetails.isNotEmpty()
    val isWarehouseItemDeletion = v.isStockAdjustment && (
        v.supplierName == "حذف صنف من المخزن" ||
            voucherWithItems.items.any { parseWarehouseItemDeletionMetadata(it.notes) != null } ||
            v.notes.contains("حذف نهائي لبيانات الصنف من جدول المخزن", ignoreCase = true)
        )
    val isWarehouseItemAddition = v.isStockAdjustment && v.supplierName == "توريد إلى المخزن"
    val showRemainingQuantity = remember(v.id) { mutableStateOf(true) }

    // Optional export columns start enabled only when the voucher actually contains their data.
    val hasVoucherNumber = v.voucherNumber.isNotBlank()
    val hasItemNameValues = voucherWithItems.items.any { it.itemName.isNotBlank() }
    val hasItemUnitValues = voucherWithItems.items.any { it.itemUnit.isNotBlank() }
    val hasItemQuantityValues = voucherWithItems.items.isNotEmpty()
    val hasUnitPriceValues = voucherWithItems.items.any { it.unitPrice > 0.0 }
    val hasTotalPriceValues = voucherWithItems.items.any { it.quantity * it.unitPrice > 0.0 }
    val showVoucherNum = remember(v.id, hasVoucherNumber) { mutableStateOf(hasVoucherNumber) }
    val showItemName = remember(v.id, hasItemNameValues) { mutableStateOf(hasItemNameValues) }
    val showUnit = remember(v.id, hasItemUnitValues) { mutableStateOf(hasItemUnitValues) }
    val showWarehouse = remember(v.id, v.sourceWarehouseId, v.destinationWarehouseId) { mutableStateOf(true) }
    val showVoucherDate = remember(v.id, v.date) { mutableStateOf(v.date > 0L) }
    val showDisburser = remember(v.id, v.disburserName) { mutableStateOf(v.disburserName.isNotBlank()) }
    val showBeneficiary = remember(v.id, v.beneficiaryName) { mutableStateOf(v.beneficiaryName.isNotBlank()) }
    val showTotalPieces = remember(v.id, hasItemQuantityValues) { mutableStateOf(hasItemQuantityValues) }
    val showUnitPrice = remember(v.id, hasUnitPriceValues) { mutableStateOf(hasUnitPriceValues) }
    val showTotalPrice = remember(v.id, hasTotalPriceValues) { mutableStateOf(hasTotalPriceValues) }
    val hasItemReceiverValues = remember(voucherWithItems.items) {
        voucherWithItems.items.any { it.itemReceiverName.isNotBlank() && !it.itemReceiverName.equals("null", ignoreCase = true) }
    }
    val hasItemNotesValues = remember(voucherWithItems.items) {
        voucherWithItems.items.any { it.notes.isNotBlank() }
    }
    val showItemReceiver = remember(voucherWithItems.voucher.id, hasItemReceiverValues) {
        mutableStateOf(v.voucherType == VoucherType.DISBURSEMENT && hasItemReceiverValues)
    }
    val showItemNotes = remember(voucherWithItems.voucher.id, hasItemNotesValues) {
        mutableStateOf(hasItemNotesValues)
    }

    val destWarehouse = warehouses.find { it.id == v.destinationWarehouseId }?.name ?: ""
    val srcWarehouse = warehouses.find { it.id == v.sourceWarehouseId }?.name ?: ""
    val warehouseName = when (v.voucherType) {
        VoucherType.INWARD -> destWarehouse
        VoucherType.TRANSFER -> "من $srcWarehouse إلى $destWarehouse"
        VoucherType.DISBURSEMENT -> srcWarehouse
    }

    val dateFormat = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "معاينة وتصدير السند رقم: ${compactVoucherNumber(v.voucherNumber)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isAmmunitionVoucher) {
                    val isInward = v.voucherType == VoucherType.INWARD
                    val subUnitTitle = if (isInward) "الوحدة الفرعية الوارد إليها" else "الوحدة الفرعية المنصرف منها"
                    val transactionTitle = if (isInward) "الوارد" else "المنصرف"
                    val finalTitle = if (isInward) "الإجمالي" else "المتبقي"
                    Text(
                        text = if (isInward) "تفاصيل أمر التوريد للذخائر" else "تفاصيل أمر الصرف للذخائر",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "تاريخ العملية: ${dateFormat.format(Date(v.date))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Column {
                            Row(modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer).padding(6.dp)) {
                                Text("م", Modifier.width(34.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text("الصنف", Modifier.width(125.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text(subUnitTitle, Modifier.width(125.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text("الكمية السابقة", Modifier.width(88.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text(transactionTitle, Modifier.width(78.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text(finalTitle, Modifier.width(78.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                Text("الملاحظة", Modifier.width(130.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                            ammunitionDetails.forEachIndexed { index, detail ->
                                Row(modifier = Modifier.padding(6.dp)) {
                                    Text((index + 1).toString(), Modifier.width(34.dp), fontSize = 11.sp)
                                    Text(detail.itemName, Modifier.width(125.dp), fontSize = 11.sp)
                                    Text(detail.subUnit, Modifier.width(125.dp), fontSize = 11.sp)
                                    Text(detail.previousQuantity.toInt().toString(), Modifier.width(88.dp), fontSize = 11.sp)
                                    Text(detail.transactionQuantity.toInt().toString(), Modifier.width(78.dp), fontSize = 11.sp)
                                    Text(detail.resultingQuantity.toInt().toString(), Modifier.width(78.dp), fontSize = 11.sp)
                                    Text(detail.notes.ifBlank { "—" }, Modifier.width(130.dp), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                } else {
                    // Header details
                    Text(
                        text = when {
                            isWarehouseItemDeletion -> "حذف صنف من المخزن - $warehouseName"
                            isWarehouseItemAddition -> "توريد وارد - $warehouseName"
                            else -> "${v.voucherType.titleAr} - $warehouseName"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "المستخدم: $appUserName",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
    
                    Spacer(modifier = Modifier.height(4.dp))
    
                    // Column Selection Checkboxes
                    Text("تخصيص أعمدة المعاينة والتصدير:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    if (hasVoucherNumber || hasItemNameValues) Row(modifier = Modifier.fillMaxWidth()) {
                        if (hasVoucherNumber) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showVoucherNum.value, onCheckedChange = { showVoucherNum.value = it })
                            Text("رقم الحركة", style = MaterialTheme.typography.labelSmall)
                        }
                        if (hasItemNameValues) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showItemName.value, onCheckedChange = { showItemName.value = it })
                            Text("اسم الصنف", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (warehouseName.isNotBlank() || hasItemUnitValues) Row(modifier = Modifier.fillMaxWidth()) {
                        if (warehouseName.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showWarehouse.value, onCheckedChange = { showWarehouse.value = it })
                            Text(
                                if (v.voucherType == VoucherType.DISBURSEMENT) "مخزن الصرف" else "المخزن",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (hasItemUnitValues) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showUnit.value, onCheckedChange = { showUnit.value = it })
                            Text("الوحدة", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (hasItemQuantityValues || hasUnitPriceValues || isWarehouseItemDeletion) Row(modifier = Modifier.fillMaxWidth()) {
                        if (hasItemQuantityValues) {
                            if (isWarehouseItemDeletion) {
                                Text("الكمية المحذوفة", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                            } else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Checkbox(checked = showTotalPieces.value, onCheckedChange = { showTotalPieces.value = it })
                                Text("إجمالي الكمية", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (isWarehouseItemDeletion) {
                            Text("الكمية المتبقية بعد الحذف", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                        }
                        if (hasUnitPriceValues) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showUnitPrice.value, onCheckedChange = { showUnitPrice.value = it })
                            Text("السعر", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (hasTotalPriceValues || v.beneficiaryName.isNotBlank()) Row(modifier = Modifier.fillMaxWidth()) {
                        if (hasTotalPriceValues) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showTotalPrice.value, onCheckedChange = { showTotalPrice.value = it })
                            Text("الإجمالي", style = MaterialTheme.typography.labelSmall)
                        }
                        if (v.beneficiaryName.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Checkbox(checked = showBeneficiary.value, onCheckedChange = { showBeneficiary.value = it })
                                Text("الجهة المستفيدة", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (v.date > 0L || v.disburserName.isNotBlank()) Row(modifier = Modifier.fillMaxWidth()) {
                        if (v.date > 0L) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Checkbox(checked = showVoucherDate.value, onCheckedChange = { showVoucherDate.value = it })
                                Text("تاريخ الحركة", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (v.disburserName.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Checkbox(checked = showDisburser.value, onCheckedChange = { showDisburser.value = it })
                                Text("القائم بالصرف", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        if (v.voucherType == VoucherType.DISBURSEMENT && hasItemReceiverValues) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Checkbox(checked = showItemReceiver.value, onCheckedChange = { showItemReceiver.value = it })
                                Text("اسم المستلم للصنف", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (hasItemNotesValues) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Checkbox(checked = showItemNotes.value, onCheckedChange = { showItemNotes.value = it })
                                Text("الملاحظة", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
    
                    Spacer(modifier = Modifier.height(6.dp))
    
                    // Preview Table
                    val scrollState = rememberScrollState()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(scrollState)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Column {
                            // Header
                            Row(modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer).padding(6.dp)) {
                                Text("م", modifier = Modifier.width(36.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showVoucherNum.value) Text("رقم الحركة", modifier = Modifier.width(90.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showVoucherDate.value) Text("تاريخ الحركة", modifier = Modifier.width(90.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showItemName.value) Text("الصنف", modifier = Modifier.width(130.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showUnit.value) Text("الوحدة", modifier = Modifier.width(60.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showWarehouse.value) Text(if (v.voucherType == VoucherType.DISBURSEMENT) "مخزن الصرف" else "المخزن", modifier = Modifier.width(110.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showBeneficiary.value && v.beneficiaryName.isNotBlank()) Text("الجهة المستفيدة", modifier = Modifier.width(125.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showDisburser.value && v.disburserName.isNotBlank()) Text("القائم بالصرف", modifier = Modifier.width(115.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showTotalPieces.value) Text(
                                    if (isWarehouseItemDeletion) "الكمية المحذوفة" else "الكمية",
                                    modifier = Modifier.width(if (isWarehouseItemDeletion) 112.dp else 80.dp),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                                if (isWarehouseItemDeletion && showRemainingQuantity.value) Text(
                                    "الكمية المتبقية بعد الحذف",
                                    modifier = Modifier.width(125.dp),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                                if (showUnitPrice.value) Text("السعر", modifier = Modifier.width(60.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showTotalPrice.value) Text("الإجمالي", modifier = Modifier.width(70.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (v.voucherType == VoucherType.DISBURSEMENT && showItemReceiver.value) Text("اسم المستلم للصنف", modifier = Modifier.width(135.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (showItemNotes.value) Text("الملاحظة", modifier = Modifier.width(130.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
    
                            // Rows
                            voucherWithItems.items.forEachIndexed { idx, itm ->
                                Row(modifier = Modifier.padding(6.dp)) {
                                    Text("${idx + 1}", modifier = Modifier.width(36.dp), fontSize = 11.sp)
                                    if (showVoucherNum.value) Text(compactVoucherNumber(v.voucherNumber), modifier = Modifier.width(90.dp), fontSize = 11.sp)
                                    if (showVoucherDate.value) Text(dateFormat.format(Date(v.date)), modifier = Modifier.width(90.dp), fontSize = 11.sp)
                                    if (showItemName.value) Text(itm.itemName, modifier = Modifier.width(130.dp), fontSize = 11.sp)
                                    if (showUnit.value) Text(itm.itemUnit, modifier = Modifier.width(60.dp), fontSize = 11.sp)
                                    if (showWarehouse.value) Text(warehouseName, modifier = Modifier.width(110.dp), fontSize = 11.sp)
                                    if (showBeneficiary.value && v.beneficiaryName.isNotBlank()) Text(v.beneficiaryName, modifier = Modifier.width(125.dp), fontSize = 11.sp)
                                    if (showDisburser.value && v.disburserName.isNotBlank()) Text(v.disburserName, modifier = Modifier.width(115.dp), fontSize = 11.sp)
                                    if (showTotalPieces.value) Text(
                                        "${itm.quantity.toInt()} ${itm.itemUnit}",
                                        modifier = Modifier.width(if (isWarehouseItemDeletion) 112.dp else 80.dp),
                                        fontSize = 11.sp
                                    )
                                    if (isWarehouseItemDeletion && showRemainingQuantity.value) {
                                        val remaining = parseWarehouseItemDeletionMetadata(itm.notes)?.remainingQuantity ?: 0.0
                                        Text(
                                            "${remaining.toInt()} ${itm.itemUnit}",
                                            modifier = Modifier.width(125.dp),
                                            fontSize = 11.sp
                                        )
                                    }
                                    if (showUnitPrice.value) Text("%.1f".format(itm.unitPrice), modifier = Modifier.width(60.dp), fontSize = 11.sp)
                                    if (showTotalPrice.value) Text("%.1f".format(itm.quantity * itm.unitPrice), modifier = Modifier.width(70.dp), fontSize = 11.sp)
                                    if (v.voucherType == VoucherType.DISBURSEMENT && showItemReceiver.value) Text(itm.itemReceiverName.ifBlank { "—" }, modifier = Modifier.width(135.dp), fontSize = 11.sp)
                                    if (showItemNotes.value) Text(displayVoucherItemNote(itm.notes, isWarehouseItemDeletion), modifier = Modifier.width(130.dp), fontSize = 11.sp, softWrap = true)
                                }
                            }
                        }
                    }
    
                }
            }
        },
        confirmButton = {
            val buildSelectedColumns = {
                if (isAmmunitionVoucher) {
                    setOf(
                        ReportGenerator.ReportColumn.SERIAL,
                        ReportGenerator.ReportColumn.ITEM_NAME,
                        ReportGenerator.ReportColumn.SUB_UNIT,
                        ReportGenerator.ReportColumn.CURRENT_STOCK,
                        ReportGenerator.ReportColumn.TOTAL_QUANTITY,
                        ReportGenerator.ReportColumn.MIN_STOCK,
                        ReportGenerator.ReportColumn.ITEM_STATUS
                    )
                } else {
                    mutableSetOf(ReportGenerator.ReportColumn.SERIAL).apply {
                        if (showVoucherNum.value) add(ReportGenerator.ReportColumn.VOUCHER_NUMBER)
                        if (showItemName.value) add(ReportGenerator.ReportColumn.ITEM_NAME)
                        if (showVoucherDate.value) add(ReportGenerator.ReportColumn.VOUCHER_DATE)
                        if (showUnit.value) add(ReportGenerator.ReportColumn.ITEM_UNIT)
                        if (showWarehouse.value) add(ReportGenerator.ReportColumn.WAREHOUSE)
                        if (showBeneficiary.value && v.beneficiaryName.isNotBlank()) add(ReportGenerator.ReportColumn.BENEFICIARY)
                        if (showDisburser.value && v.disburserName.isNotBlank()) add(ReportGenerator.ReportColumn.DISBURSER)
                        if (showTotalPieces.value) add(ReportGenerator.ReportColumn.TOTAL_QUANTITY)
                        if (isWarehouseItemDeletion && showRemainingQuantity.value) add(ReportGenerator.ReportColumn.MIN_STOCK)
                        if (showUnitPrice.value) add(ReportGenerator.ReportColumn.PURCHASE_PRICE)
                        if (showTotalPrice.value) add(ReportGenerator.ReportColumn.TOTAL_VALUE)
                        if (v.voucherType == VoucherType.DISBURSEMENT && showItemReceiver.value) add(ReportGenerator.ReportColumn.RECEIVER)
                        if (showItemNotes.value) add(ReportGenerator.ReportColumn.ITEM_STATUS)
                    }
                }
            }
            val reportRows = if (isAmmunitionVoucher) {
                ammunitionDetails.map { detail ->
                    ReportGenerator.ReportRowData(
                        itemName = detail.itemName,
                        itemUnit = detail.itemUnit,
                        subUnit = detail.subUnit,
                        quantity = detail.previousQuantity,
                        totalQuantity = detail.transactionQuantity,
                        minStockLevel = detail.resultingQuantity,
                        itemStatus = detail.notes
                    )
                }
            } else {
                voucherWithItems.items.map { vi ->
                    ReportGenerator.ReportRowData(
                        voucherNumber = compactVoucherNumber(v.voucherNumber),
                        warehouseName = warehouseName,
                        itemName = vi.itemName,
                        itemUnit = vi.itemUnit,
                        beneficiaryName = v.beneficiaryName,
                        receiverName = vi.itemReceiverName,
                        disburserName = v.disburserName,
                        itemStatus = displayVoucherItemNote(vi.notes, isWarehouseItemDeletion),
                        voucherDate = dateFormat.format(Date(v.date)),
                        quantity = vi.quantity,
                        totalQuantity = vi.quantity,
                        minStockLevel = if (isWarehouseItemDeletion) {
                            parseWarehouseItemDeletionMetadata(vi.notes)?.remainingQuantity ?: 0.0
                        } else 0.0,
                        unitPrice = vi.unitPrice,
                        totalValue = vi.quantity * vi.unitPrice
                    )
                }
            }
            val exportColumnOrder = if (isAmmunitionVoucher) {
                listOf(
                    ReportGenerator.ReportColumn.SERIAL,
                    ReportGenerator.ReportColumn.ITEM_NAME,
                    ReportGenerator.ReportColumn.SUB_UNIT,
                    ReportGenerator.ReportColumn.CURRENT_STOCK,
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY,
                    ReportGenerator.ReportColumn.MIN_STOCK,
                    ReportGenerator.ReportColumn.ITEM_STATUS
                )
            } else {
                listOf(
                    ReportGenerator.ReportColumn.SERIAL,
                    ReportGenerator.ReportColumn.VOUCHER_NUMBER,
                    ReportGenerator.ReportColumn.VOUCHER_DATE,
                    ReportGenerator.ReportColumn.ITEM_NAME,
                    ReportGenerator.ReportColumn.ITEM_UNIT,
                    ReportGenerator.ReportColumn.WAREHOUSE,
                    ReportGenerator.ReportColumn.BENEFICIARY,
                    ReportGenerator.ReportColumn.DISBURSER,
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY,
                    ReportGenerator.ReportColumn.MIN_STOCK,
                    ReportGenerator.ReportColumn.PURCHASE_PRICE,
                    ReportGenerator.ReportColumn.TOTAL_VALUE,
                    ReportGenerator.ReportColumn.RECEIVER,
                    ReportGenerator.ReportColumn.ITEM_STATUS
                )
            }
            val customTitles = if (isAmmunitionVoucher) {
                mapOf(
                    ReportGenerator.ReportColumn.SUB_UNIT to if (v.voucherType == VoucherType.INWARD) "الوحدة الفرعية الوارد إليها" else "الوحدة الفرعية المنصرف منها",
                    ReportGenerator.ReportColumn.CURRENT_STOCK to "الكمية السابقة",
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY to if (v.voucherType == VoucherType.INWARD) "الوارد" else "المنصرف",
                    ReportGenerator.ReportColumn.MIN_STOCK to if (v.voucherType == VoucherType.INWARD) "الإجمالي" else "المتبقي",
                    ReportGenerator.ReportColumn.ITEM_STATUS to "الملاحظة"
                )
            } else {
                mapOf(
                    ReportGenerator.ReportColumn.VOUCHER_DATE to "تاريخ الحركة",
                    ReportGenerator.ReportColumn.WAREHOUSE to if (v.voucherType == VoucherType.DISBURSEMENT) "مخزن الصرف" else "المخزن",
                    ReportGenerator.ReportColumn.BENEFICIARY to "الجهة المستفيدة",
                    ReportGenerator.ReportColumn.DISBURSER to "القائم بالصرف",
                    ReportGenerator.ReportColumn.RECEIVER to "اسم المستلم للصنف",
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY to if (isWarehouseItemDeletion) "الكمية المحذوفة" else "الكمية",
                    ReportGenerator.ReportColumn.MIN_STOCK to if (isWarehouseItemDeletion) "الكمية المتبقية بعد الحذف" else "حد الطلب",
                    ReportGenerator.ReportColumn.ITEM_STATUS to "الملاحظة"
                )
            }
            val title = when {
                isWarehouseItemDeletion -> "حذف صنف من المخزن - ${compactVoucherNumber(v.voucherNumber)}"
                isWarehouseItemAddition -> "توريد وارد - ${compactVoucherNumber(v.voucherNumber)}"
                else -> "${v.voucherType.titleAr} - ${compactVoucherNumber(v.voucherNumber)}"
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = {
                        val exportRows = reportRows.toList()
                        val exportColumns = buildSelectedColumns().toSet()
                        val exportTitles = customTitles.toMap()
                        val exportOrder = exportColumnOrder.toList()
                        val exportTitle = title
                        val exportWarehouse = warehouseName
                        val exportUser = appUserName
                        val exportOrg = orgName
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generatePdf(
                                    context = context,
                                    title = exportTitle,
                                    warehouseName = exportWarehouse,
                                    appUserName = exportUser,
                                    orgName = exportOrg,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    columnOrder = exportOrder
                                )
                            },
                            onCreated = { pdf -> ReportGenerator.viewFile(context, pdf, "application/pdf") }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) { Text("معاينة PDF", fontSize = 11.sp) }
                Button(
                    onClick = {
                        val exportRows = reportRows.toList()
                        val exportColumns = buildSelectedColumns().toSet()
                        val exportTitles = customTitles.toMap()
                        val exportOrder = exportColumnOrder.toList()
                        val exportTitle = title
                        val exportWarehouse = warehouseName
                        val exportUser = appUserName
                        val exportOrg = orgName
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generatePdf(
                                    context = context,
                                    title = exportTitle,
                                    warehouseName = exportWarehouse,
                                    appUserName = exportUser,
                                    orgName = exportOrg,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    columnOrder = exportOrder
                                )
                            },
                            onCreated = { pdf ->
                                ReportGenerator.shareFile(context, pdf, "application/pdf", "مشاركة السند PDF")
                                onDismiss()
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                ) { Text("مشاركة PDF", fontSize = 11.sp) }
                Button(
                    onClick = {
                        val exportRows = reportRows.toList()
                        val exportColumns = buildSelectedColumns().toSet()
                        val exportTitles = customTitles.toMap()
                        val exportOrder = exportColumnOrder.toList()
                        val exportTitle = title
                        val exportWarehouse = warehouseName
                        val exportUser = appUserName
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generateExcel(
                                    context = context,
                                    title = exportTitle,
                                    warehouseName = exportWarehouse,
                                    appUserName = exportUser,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    columnOrder = exportOrder
                                )
                            },
                            onCreated = { excel ->
                                ReportGenerator.shareFile(
                                    context,
                                    excel,
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "مشاركة السند Excel"
                                )
                                onDismiss()
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen)
                ) { Text("مشاركة Excel", fontSize = 11.sp) }
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إغلاق") }
        }
    )
}

@Composable
private fun ExcelImportOperationCard(log: OperationAuditLog) {
    var expanded by remember(log.id) { mutableStateOf(true) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("excel_import_operation_card_${log.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.TableChart,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("استيراد ملف Excel", fontWeight = FontWeight.Bold)
                    Text(
                        SimpleDateFormat("yyyy/MM/dd • HH:mm:ss", Locale.getDefault()).format(Date(log.timestamp)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "إخفاء التفاصيل" else "عرض التفاصيل")
                }
            }
            Text(log.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                log.details.ifBlank { "اكتمل استيراد ملف Excel دون تفاصيل إضافية." },
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "المستخدم: ${log.actorName.ifBlank { "مستخدم غير محدد" }} • الجهاز: ${log.deviceName.ifBlank { "غير محدد" }}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

