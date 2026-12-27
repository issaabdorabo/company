package com.example.ui.screens

import com.example.data.model.PERSONNEL_WAREHOUSE_NAME

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.AppNavigationGuard
import com.example.data.dao.VoucherWithItems
import com.example.data.model.Item
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.AmmunitionSubUnitCount
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemStock
import com.example.data.repository.StockSnapshot
import com.example.ui.components.DeviceRoleStatusChip
import com.example.ui.components.SimpleConfirmDialog
import com.example.ui.components.SubDeviceRestrictedDialog
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningOrange
import com.example.ui.viewmodel.DeviceAction
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.ReportGenerator
import com.example.util.ReportHeaderSettingsStore
import com.example.ui.components.ReportHeaderSettingsEditor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun normalizeWarehouseSmartSearch(value: String): String = buildString {
    value.lowercase(Locale.ROOT).forEach { char ->
        when (char) {
            'أ', 'إ', 'آ' -> append('ا')
            'ى' -> append('ي')
            'ة' -> append('ه')
            'ـ' -> Unit
            in '٠'..'٩' -> append(('0'.code + char.code - '٠'.code).toChar())
            in '۰'..'۹' -> append(('0'.code + char.code - '۰'.code).toChar())
            in '\u064B'..'\u065F' -> Unit
            '\u0670' -> Unit
            else -> append(char)
        }
    }
}.trim()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarehouseDetailsScreen(
    warehouse: Warehouse,
    viewModel: InventoryViewModel,
    snapshot: StockSnapshot?,
    onBack: () -> Unit,
    onNavigationGuardChanged: (AppNavigationGuard?) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val draftSerialUpdates = remember(warehouse.id) { mutableStateMapOf<Long, ItemUnitSerialRecord>() }
    var showUnsavedChangesDialog by remember(warehouse.id) { mutableStateOf(false) }
    var pendingExternalNavigation by remember(warehouse.id) { mutableStateOf<(() -> Unit)?>(null) }
    var isSavingPendingSerialChanges by remember(warehouse.id) { mutableStateOf(false) }
    val hasPendingSerialChanges = draftSerialUpdates.isNotEmpty()

    fun continueRequestedWarehouseExit() {
        val pending = pendingExternalNavigation
        pendingExternalNavigation = null
        if (pending != null) pending() else onBack()
    }

    fun savePendingSerialChanges(onSaved: () -> Unit = {}) {
        if (isSavingPendingSerialChanges) return
        val pending = draftSerialUpdates.values.toList()
        if (pending.isEmpty()) {
            onSaved()
            return
        }
        isSavingPendingSerialChanges = true
        viewModel.saveSerials(
            serials = pending,
            onFailure = { isSavingPendingSerialChanges = false },
            onDone = {
                isSavingPendingSerialChanges = false
                draftSerialUpdates.clear()
                onSaved()
            }
        )
    }

    fun requestWarehouseExit() {
        if (hasPendingSerialChanges) showUnsavedChangesDialog = true else onBack()
    }

    val externalNavigationGuard: AppNavigationGuard = remember(hasPendingSerialChanges) {
        { continueNavigation: () -> Unit ->
            if (hasPendingSerialChanges) {
                pendingExternalNavigation = continueNavigation
                showUnsavedChangesDialog = true
            } else {
                continueNavigation()
            }
        }
    }
    SideEffect { onNavigationGuardChanged(externalNavigationGuard) }
    DisposableEffect(Unit) {
        onDispose { onNavigationGuardChanged(null) }
    }
    BackHandler {
        if (showUnsavedChangesDialog) {
            showUnsavedChangesDialog = false
            pendingExternalNavigation = null
        } else requestWarehouseExit()
    }

    val appUserName by viewModel.userName.collectAsState()
    val orgName by viewModel.orgName.collectAsState()
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val catalogueCategories by viewModel.categories.collectAsState()

    val allowedCategoriesByWarehouse = remember(devicePermissions, isMainDevice) {
        if (isMainDevice || devicePermissions.isMainDevice) emptyMap()
        else devicePermissions.warehousePermissions
            .filter { it.canView && it.restrictItemCategories }
            .associate { it.warehouseId to it.visibleItemCategories.toSet() }
    }
    val warehouseGrant = remember(devicePermissions, warehouse.id) {
        devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouse.id }
    }
    val isWarehouseOwner = isMainDevice || devicePermissions.isMainDevice
    val isPersonnelWarehouse = warehouse.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)
    val canExcludeSerialUnits = isWarehouseOwner ||
        (warehouseGrant?.canView == true && warehouseGrant.canExcludeSerialUnits)
    val canRestoreExcludedItems = isWarehouseOwner ||
        (!isPersonnelWarehouse && warehouseGrant?.canView == true && warehouseGrant.canRestoreExcludedItems)
    val canShowExcludedTab = isWarehouseOwner || (warehouseGrant?.canView == true && (
        warehouseGrant.canExcludeSerialUnits ||
            (!isPersonnelWarehouse && (
                warehouseGrant.canRestoreExcludedItems ||
                    warehouseGrant.canDeleteExcludedItems ||
                    warehouseGrant.canRestoreDeletedItems ||
                    warehouseGrant.canDeleteDeletedItems
            ))
        ))
    val canEditInventory = isWarehouseOwner ||
        (warehouseGrant?.canView == true && warehouseGrant.canEditInventory)
    val canDeleteActualItems = isWarehouseOwner ||
        (warehouseGrant?.canView == true && warehouseGrant.canDeleteItem)
    val canAddItemToWarehouse = isWarehouseOwner ||
        (warehouseGrant?.canView == true && warehouseGrant.canAddItem)
    val canDisburseFromWarehouse = isWarehouseOwner ||
        (warehouseGrant?.canView == true && warehouseGrant.canDisburse)
    val canDeleteExcludedItems = isWarehouseOwner ||
        (!isPersonnelWarehouse && warehouseGrant?.canView == true && warehouseGrant.canDeleteExcludedItems)
    val restrictCategories = !isMainDevice && !devicePermissions.isMainDevice &&
        warehouseGrant?.restrictItemCategories == true
    val visibleCategories = remember(warehouseGrant) {
        warehouseGrant?.visibleItemCategories.orEmpty()
            .map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    var searchQuery by remember { mutableStateOf("") }
    var showExcludedSection by remember { mutableStateOf(false) }
    var serialScreenShowsExcluded by remember { mutableStateOf(false) }
    LaunchedEffect(canShowExcludedTab) {
        if (!canShowExcludedTab) {
            showExcludedSection = false
            serialScreenShowsExcluded = false
        }
    }
    val warehouseAmmunitionListState = rememberLazyListState()
    val warehouseTableScrollState = rememberLazyListState()
    var showItemsReturnToTop by remember { mutableStateOf(false) }
    LaunchedEffect(warehouseAmmunitionListState, warehouseTableScrollState) {
        snapshotFlow {
            warehouseAmmunitionListState.firstVisibleItemIndex > 0 ||
                warehouseAmmunitionListState.firstVisibleItemScrollOffset > 0 ||
                warehouseTableScrollState.firstVisibleItemIndex > 0 ||
                warehouseTableScrollState.firstVisibleItemScrollOffset > 0
        }.collectLatest { showItemsReturnToTop = it }
    }
    var sortByStock by remember { mutableStateOf(false) } // false = alphabetical, true = by stock descending
    var selectedCategoryFilter by remember(warehouse.id) { mutableStateOf<String?>(null) }

    var showAddItemDialog by remember { mutableStateOf(false) }
    var addItemCategoryFilter by remember { mutableStateOf<String?>(null) }
    var showDisbursementDialog by remember { mutableStateOf(false) }
    var disbursementCategoryFilter by remember { mutableStateOf<String?>(null) }
    var showTransferDialog by remember { mutableStateOf(false) }
    var showWarehouseReportDialog by remember { mutableStateOf(false) }
    var restrictedActionName by remember { mutableStateOf<String?>(null) }

    // The original edit button opens one combined editor for shared item fields and this warehouse's stock.
    var itemToAdjust by remember { mutableStateOf<WarehouseItemStock?>(null) }
    var pendingBulkDeleteItems by remember { mutableStateOf<List<WarehouseItemStock>>(emptyList()) }
    var pendingWarehouseRowDeletions by remember(warehouse.id) {
        mutableStateOf<List<WarehouseRowDeletionTarget>>(emptyList())
    }
    var pendingWarehouseRowRestores by remember(warehouse.id) {
        mutableStateOf<List<ItemUnitSerialRecord>>(emptyList())
    }
    var showAddAmmunitionItemDialog by remember { mutableStateOf(false) }
    var selectedAmmunitionCatalogItemId by remember { mutableStateOf<Long?>(null) }

    // Sub-screen for unit repetition & serial number tracking
    var selectedItemForSerials by remember { mutableStateOf<WarehouseItemStock?>(null) }
    var preselectedLineItemsForDisbursement by remember { mutableStateOf<List<VoucherItem>>(emptyList()) }
    var preselectedLineItemsForTransfer by remember { mutableStateOf<List<VoucherItem>>(emptyList()) }

    var retainedWarehouseCategoryTabs by remember(warehouse.id) { mutableStateOf(emptySet<String>()) }

    val allCatalogItemsRaw = snapshot?.items ?: emptyList()
    val categoryByItemId = remember(allCatalogItemsRaw) {
        allCatalogItemsRaw.associate { it.id to it.category.ifBlank { "عام" } }
    }

    fun performPendingWarehouseItemDeletion(index: Int = 0) {
        val queued = pendingBulkDeleteItems
        if (index >= queued.size) {
            pendingBulkDeleteItems = emptyList()
            return
        }
        val target = queued[index]
        val category = categoryByItemId[target.itemId] ?: target.category
        val next = { performPendingWarehouseItemDeletion(index + 1) }
        when {
            showExcludedSection -> viewModel.deleteExcludedSerialUnitsForItem(
                warehouseId = warehouse.id,
                itemId = target.itemId,
                onDone = next
            )
            isMachineryWarehouseCategory(category) ||
                isMachineryWarehouseCategory(selectedCategoryFilter.orEmpty()) ||
                isAmmunitionWarehouseCategory(category) ||
                isAmmunitionWarehouseCategory(selectedCategoryFilter.orEmpty()) ->
                viewModel.permanentlyDeleteItemFromWarehouse(
                    warehouseId = warehouse.id,
                    itemId = target.itemId,
                    onDone = next
                )
            else -> viewModel.removeItemFromWarehouse(
                warehouseId = warehouse.id,
                itemId = target.itemId,
                onDone = next
            )
        }
    }

    fun performPendingWarehouseRowDeletion() {
        val targets = pendingWarehouseRowDeletions
        pendingWarehouseRowDeletions = emptyList()
        val groups = targets.groupBy { it.itemId }.entries.toList()

        fun deleteGroup(index: Int) {
            if (index >= groups.size) return
            val (itemId, selectedRows) = groups[index]
            val selectedIds = selectedRows.mapTo(mutableSetOf()) { it.serialRecordId }
            val next: () -> Unit = { deleteGroup(index + 1) }
            if (selectedRows.first().isExcluded) {
                viewModel.deleteExcludedSerialUnitsForItem(
                    warehouseId = warehouse.id,
                    itemId = itemId,
                    onDone = next,
                    serialRecordIds = selectedIds
                )
            } else {
                viewModel.deleteSerialUnits(
                    warehouseId = warehouse.id,
                    itemId = itemId,
                    serialRecordIds = selectedIds,
                    onDone = { next() }
                )
            }
        }

        deleteGroup(0)
    }

    val allCatalogItems = remember(allCatalogItemsRaw, restrictCategories, visibleCategories) {
        if (!restrictCategories) allCatalogItemsRaw
        else allCatalogItemsRaw.filter { (it.category.ifBlank { "عام" }) in visibleCategories }
    }
    val rawItemsInWarehouse = remember(snapshot?.warehouseItemStocks, categoryByItemId, restrictCategories, visibleCategories) {
        (snapshot?.warehouseItemStocks ?: emptyList()).filter { stock ->
            stock.warehouseId == warehouse.id &&
                (!restrictCategories || (categoryByItemId[stock.itemId] ?: "عام") in visibleCategories)
        }
    }
    val allVouchers = remember(snapshot?.vouchers, categoryByItemId, restrictCategories, visibleCategories) {
        val vouchers = snapshot?.vouchers.orEmpty()
        if (!restrictCategories) vouchers
        else vouchers.mapNotNull { voucherWithItems ->
            val visibleLines = voucherWithItems.items.filter { line ->
                (categoryByItemId[line.itemId] ?: "عام") in visibleCategories
            }
            if (visibleLines.isEmpty()) null else voucherWithItems.copy(items = visibleLines)
        }
    }

    val availableCatalogItems = remember(allCatalogItems, rawItemsInWarehouse) {
        allCatalogItems.distinctBy { it.id }.filter { catItem ->
            !isAmmunitionWarehouseCategory(catItem.category) ||
                rawItemsInWarehouse.none { it.itemId == catItem.id }
        }
    }
    val availableAmmunitionCatalogItems = remember(availableCatalogItems) {
        availableCatalogItems.filter { isAmmunitionWarehouseCategory(it.category) }
    }
    val openWarehouseAmmunitionAddItem: () -> Unit = {
        viewModel.checkPermission(
            action = DeviceAction.ADD_ITEM_TO_WAREHOUSE,
            warehouseIds = setOf(warehouse.id),
            onDenied = { restrictedActionName = "إضافة صنف إلى فئة الذخائر" }
        ) {
            selectedAmmunitionCatalogItemId = availableAmmunitionCatalogItems.firstOrNull()?.id
            showAddAmmunitionItemDialog = true
        }
    }
    val beneficiaries by viewModel.beneficiaries.collectAsState()
    val suppliers by viewModel.suppliers.collectAsState()
    val parties by viewModel.parties.collectAsState()
    val warehouseItemSerialSummaries by viewModel.warehouseItemSerialSummaries.collectAsState()
    val permittedAmmunitionItemIds = remember(allCatalogItems) {
        allCatalogItems.asSequence()
            .filter { isAmmunitionWarehouseCategory(it.category) }
            .map { it.id }
            .distinct()
            .toList()
    }
    val ammunitionSummaryFlow = remember(viewModel, warehouse.id, permittedAmmunitionItemIds) {
        viewModel.observeAmmunitionSubUnitCounts(warehouse.id, permittedAmmunitionItemIds)
    }
    val ammunitionSubUnitCounts by ammunitionSummaryFlow.collectAsState(initial = emptyList())

    // Reconcile only the category currently visible. Reconciling every category
    // as soon as a warehouse opens used to allocate a Room row for every unit in
    // every item at once, which could exhaust the main device's heap.
    val editableRowTargets = remember(
        rawItemsInWarehouse, categoryByItemId, selectedCategoryFilter, showExcludedSection
    ) {
        if (showExcludedSection || selectedCategoryFilter == null) emptyList()
        else rawItemsInWarehouse.asSequence()
            .filter { stock ->
                stock.currentStock > 0.0001 &&
                    (categoryByItemId[stock.itemId] ?: stock.category.ifBlank { "عام" }) == selectedCategoryFilter &&
                    !isAmmunitionWarehouseCategory(categoryByItemId[stock.itemId] ?: stock.category)
            }
            .map { it.itemId to it.currentStock.toInt().coerceAtLeast(1) }
            .toList()
    }

    // Compact SQL summaries provide counts for every category without loading
    // excluded/disbursed entity rows into memory just to draw warehouse cards.
    val activeSerialItemIds = remember(warehouseItemSerialSummaries, warehouse.id) {
        warehouseItemSerialSummaries.asSequence()
            .filter { it.warehouseId == warehouse.id && !it.isExcluded && it.totalCount > 0 }
            .map { it.itemId }
            .toSet()
    }
    val excludedCountsByItem = remember(warehouseItemSerialSummaries, warehouse.id) {
        warehouseItemSerialSummaries.asSequence()
            .filter { it.warehouseId == warehouse.id && it.isExcluded && it.totalCount > 0 }
            .groupingBy { it.itemId }
            .fold(0) { total, row -> total + row.totalCount }
    }
    val excludedItemIds = remember(excludedCountsByItem) { excludedCountsByItem.keys }
    // Construct excluded cards from compact counts. Don't keep one Kotlin object per ammo unit.
    val excludedWarehouseItems = remember(
        excludedCountsByItem, rawItemsInWarehouse, allCatalogItems, warehouse.id, warehouse.name
    ) {
        excludedCountsByItem.mapNotNull { (itemId, count) ->
            val activeCard = rawItemsInWarehouse.firstOrNull { it.itemId == itemId }
            val catalogItem = allCatalogItems.firstOrNull { it.id == itemId }
            val base = activeCard ?: catalogItem?.let { item ->
                WarehouseItemStock(
                    warehouseId = warehouse.id,
                    warehouseName = warehouse.name,
                    itemId = item.id,
                    itemName = item.name,
                    itemUnit = item.unit,
                    packageUnit = item.packageUnit,
                    unitsPerPackage = item.totalSmallPerLargeEffective(),
                    currentStock = 0.0,
                    minStockLevel = 0.0,
                    purchasePrice = item.purchasePrice,
                    attachmentUri = item.attachmentUri,
                    attachmentType = item.attachmentType,
                    isLowStock = false,
                    isOutOfStock = false,
                    hasSerialNumbers = item.hasSerialNumbers,
                    hasMediumUnit = item.hasMediumUnit,
                    mediumUnit = item.mediumUnit,
                    mediumUnitsPerLarge = item.mediumUnitsPerLarge,
                    smallUnitsPerMedium = item.smallPerMediumEffective(),
                    category = item.category,
                    fuelType = item.fuelType,
                    fuelTankCapacity = item.fuelTankCapacity
                )
            } ?: return@mapNotNull null
            base.copy(
                currentStock = count.toDouble(),
                minStockLevel = 0.0,
                isLowStock = false,
                isOutOfStock = false
            )
        }
    }
    val selectedSectionItemIds = remember(
        rawItemsInWarehouse, excludedWarehouseItems, categoryByItemId,
        selectedCategoryFilter, showExcludedSection
    ) {
        if (selectedCategoryFilter == null) emptyList()
        else {
            val source = if (showExcludedSection) excludedWarehouseItems else rawItemsInWarehouse
            source.asSequence()
                .filter { (categoryByItemId[it.itemId] ?: it.category.ifBlank { "عام" }) == selectedCategoryFilter }
                .filterNot { isAmmunitionWarehouseCategory(categoryByItemId[it.itemId] ?: it.category) }
                .map { it.itemId }
                .distinct()
                .toList()
        }
    }
    val warehouseSerialRecordsFlow = remember(
        viewModel, warehouse.id, selectedSectionItemIds, showExcludedSection
    ) {
        viewModel.observeSerialRecordsForWarehouse(
            warehouseId = warehouse.id,
            itemIds = selectedSectionItemIds,
            isExcluded = showExcludedSection
        )
    }
    // Only live rows from the selected category/section are kept in memory.
    // The complete unit history remains safely stored in Room.
    val warehouseSerialRecords by warehouseSerialRecordsFlow.collectAsState(initial = emptyList())

    var lastSerialReconciliationSignature by remember(warehouse.id) {
        mutableStateOf<String?>(null)
    }
    val serialReconciliationSignature = remember(
        warehouse.id, selectedCategoryFilter, showExcludedSection, editableRowTargets
    ) {
        "${warehouse.id}|$selectedCategoryFilter|$showExcludedSection|$editableRowTargets"
    }
    LaunchedEffect(serialReconciliationSignature, warehouseSerialRecords) {
        if (showExcludedSection || selectedCategoryFilter == null ||
            editableRowTargets.isEmpty() ||
            lastSerialReconciliationSignature == serialReconciliationSignature
        ) return@LaunchedEffect

        lastSerialReconciliationSignature = serialReconciliationSignature
        val existingCountByItem = warehouseSerialRecords.groupingBy { it.itemId }.eachCount()
        var remainingBudget = 1_200
        val safeTargets = mutableListOf<Pair<Long, Int>>()
        editableRowTargets.forEach { (itemId, expectedCount) ->
            val existingCount = existingCountByItem[itemId] ?: 0
            val missingRows = (expectedCount - existingCount).coerceAtLeast(0)
            // Do not materialize a massive batch of unit objects during navigation.
            // Items that exceed the budget keep their current Room rows and are not
            // truncated or deleted; they can be reconciled by a targeted stock edit.
            if (expectedCount <= 1_200 && existingCount <= 1_200 && missingRows <= remainingBudget) {
                safeTargets += itemId to expectedCount
                remainingBudget -= missingRows
            }
        }
        if (safeTargets.isNotEmpty()) {
            viewModel.ensureSerialUnitsForWarehouseStock(
                warehouseId = warehouse.id,
                expectedCounts = safeTargets
            )
        }
    }

    val categoryCounts = remember(
        rawItemsInWarehouse, excludedWarehouseItems, categoryByItemId, showExcludedSection,
        excludedItemIds, activeSerialItemIds
    ) {
        val source = if (showExcludedSection) excludedWarehouseItems
        else rawItemsInWarehouse.filter { !it.hasSerialNumbers || it.itemId !in excludedItemIds || it.itemId in activeSerialItemIds }
        source.groupingBy { categoryByItemId[it.itemId] ?: it.category.ifBlank { "عام" } }
            .eachCount().toSortedMap()
    }
    LaunchedEffect(categoryCounts.keys) {
        if (categoryCounts.isNotEmpty()) {
            retainedWarehouseCategoryTabs = retainedWarehouseCategoryTabs + categoryCounts.keys
        }
    }
    val warehouseCategoryTabNames = remember(
        categoryCounts.keys, retainedWarehouseCategoryTabs, restrictCategories,
        visibleCategories, catalogueCategories, isWarehouseOwner, isPersonnelWarehouse
    ) {
        val mainDeviceCatalogueCategories = if (isWarehouseOwner && !isPersonnelWarehouse) {
            catalogueCategories.map { it.name.trim() }.filter { it.isNotBlank() }
        } else emptyList()
        (categoryCounts.keys + retainedWarehouseCategoryTabs + mainDeviceCatalogueCategories)
            .distinct()
            .filter { !restrictCategories || it in visibleCategories }
            .sorted()
    }
    LaunchedEffect(warehouse.id, warehouseCategoryTabNames) {
        if (selectedCategoryFilter == null || selectedCategoryFilter !in warehouseCategoryTabNames) {
            selectedCategoryFilter = warehouseCategoryTabNames.firstOrNull(::isMachineryWarehouseCategory)
                ?: warehouseCategoryTabNames.firstOrNull()
        }
    }
    val filteredItems = remember(
        rawItemsInWarehouse, excludedWarehouseItems, searchQuery, sortByStock, selectedCategoryFilter,
        categoryByItemId, warehouseSerialRecords, warehouse.id, showExcludedSection,
        excludedItemIds, activeSerialItemIds
    ) {
        val sourceItems = if (showExcludedSection) excludedWarehouseItems else rawItemsInWarehouse
        val byCategory = if (selectedCategoryFilter == null) sourceItems
            else sourceItems.filter {
                (categoryByItemId[it.itemId] ?: it.category.ifBlank { "عام" }) == selectedCategoryFilter
            }
        val query = normalizeWarehouseSmartSearch(searchQuery)
        fun matchesSearch(value: String): Boolean =
            normalizeWarehouseSmartSearch(value).contains(query)

        val sectionItems = if (showExcludedSection) byCategory
            else byCategory.filter { !it.hasSerialNumbers || it.itemId !in excludedItemIds || it.itemId in activeSerialItemIds }
        val list = if (query.isBlank()) sectionItems
        else sectionItems.filter { itemStock ->
            matchesSearch(itemStock.itemName) ||
                warehouseSerialRecords.any { unit ->
                        unit.itemId == itemStock.itemId &&
                        unit.disbursedVoucherId == null &&
                        unit.isExcluded == showExcludedSection &&
                        listOf(
                            unit.serialNumber,
                            unit.unitIndex.toString(),
                            unit.notes,
                            unit.subUnit,
                            unit.status,
                            unit.statusDate
                        ).any(::matchesSearch)
                }
        }

        if (sortByStock) {
            list.sortedByDescending { it.currentStock }
        } else {
            list.sortedBy { it.itemName.lowercase(Locale.getDefault()) }
        }
    }

    // Keep the selected category's table visible when its last row has been removed.
    val keepSelectedEmptyCategoryTable = filteredItems.isEmpty() &&
        selectedCategoryFilter != null &&
        selectedCategoryFilter in warehouseCategoryTabNames &&
        searchQuery.isBlank()

    fun beginWarehouseItemDeletion(items: List<WarehouseItemStock>) {
        val uniqueItems = items.distinctBy { it.itemId }
        val selectedIds = uniqueItems.mapTo(mutableSetOf()) { it.itemId }
        val deletedCategories = uniqueItems.map {
            categoryByItemId[it.itemId] ?: it.category.ifBlank { "عام" }
        }.distinct()
        retainedWarehouseCategoryTabs = retainedWarehouseCategoryTabs + deletedCategories

        // If the user was looking at the complete table and this removes its final
        // rows from one category, keep that category selected and show its empty grid.
        val categoryBeingEmptied = deletedCategories.singleOrNull()
        val rowsInThatCategory = categoryBeingEmptied?.let { category ->
            filteredItems.filter {
                (categoryByItemId[it.itemId] ?: it.category.ifBlank { "عام" }) == category
            }
        }.orEmpty()
        if (selectedCategoryFilter == null &&
            searchQuery.isBlank() &&
            categoryBeingEmptied != null &&
            rowsInThatCategory.isNotEmpty() &&
            rowsInThatCategory.all { it.itemId in selectedIds }
        ) {
            selectedCategoryFilter = categoryBeingEmptied
        }
        pendingBulkDeleteItems = uniqueItems
    }

    fun cancelWarehouseItemDeletion() {
        pendingBulkDeleteItems = emptyList()
    }

    val openWarehouseAddItem: () -> Unit = {
        viewModel.checkPermission(
            action = DeviceAction.ADD_ITEM_TO_WAREHOUSE,
            warehouseIds = setOf(warehouse.id),
            onDenied = { restrictedActionName = "إضافة صنف إلى هذا المخزن" }
        ) {
            val categoriesInCurrentTable = filteredItems.map {
                categoryByItemId[it.itemId] ?: it.category.ifBlank { "عام" }
            }.distinct()
            addItemCategoryFilter = selectedCategoryFilter ?: categoriesInCurrentTable.singleOrNull()
            showAddItemDialog = true
        }
    }
    val openWarehouseDisbursement: () -> Unit = {
        viewModel.checkPermission(
            action = DeviceAction.DISBURSEMENT,
            warehouseIds = setOf(warehouse.id),
            onDenied = { restrictedActionName = "الصرف من المخزن" }
        ) {
            preselectedLineItemsForDisbursement = emptyList()
            showDisbursementDialog = true
        }
    }
    val openWarehouseTransfer: () -> Unit = {
        viewModel.checkPermission(
            action = DeviceAction.TRANSFER,
            warehouseIds = setOf(warehouse.id),
            onDenied = { restrictedActionName = "تحويل الأصناف من هذا المخزن" }
        ) {
            preselectedLineItemsForTransfer = emptyList()
            showTransferDialog = true
        }
    }
    val openWarehouseReport: () -> Unit = { showWarehouseReportDialog = true }

    // If unit serial tracking screen is active, display it full screen
    if (selectedItemForSerials != null) {
        val currentTargetItem = selectedItemForSerials!!
        ItemUnitSerialTrackingScreen(
            warehouse = warehouse,
            itemStock = currentTargetItem,
            viewModel = viewModel,
            initiallyExcluded = serialScreenShowsExcluded,
            onBack = { selectedItemForSerials = null },
            onNavigationGuardChanged = onNavigationGuardChanged,
            onDisburseSelected = { selectedRecords ->
                preselectedLineItemsForDisbursement = selectedRecords.map { rec ->
                    VoucherItem(
                        voucherId = 0L,
                        itemId = currentTargetItem.itemId,
                        itemName = currentTargetItem.itemName,
                        itemUnit = currentTargetItem.itemUnit,
                        packageUnit = currentTargetItem.itemUnit,
                        packageQuantity = 0.0,
                        singleQuantity = 1.0,
                        unitsPerPackage = 1.0,
                        quantity = 1.0,
                        unitPrice = currentTargetItem.purchasePrice,
                        serialNumber = rec.serialNumber.trim(),
                        itemStatus = rec.status,
                        serialSubUnit = rec.subUnit,
                        serialStatusDate = rec.statusDate,
                        serialFuelTypeOverride = rec.fuelTypeOverride,
                        serialFuelTankCapacityOverride = rec.fuelTankCapacityOverride,
                        itemReceiverName = "",
                        notes = rec.notes,
                        sourceSerialRecordId = rec.id.takeIf { it > 0L },
                        sourceUnitIndex = rec.unitIndex
                    )
                }
                selectedItemForSerials = null
                showDisbursementDialog = true
            },
            onTransferSelected = { selectedRecords ->
                preselectedLineItemsForTransfer = selectedRecords.map { rec ->
                    VoucherItem(
                        voucherId = 0L,
                        itemId = currentTargetItem.itemId,
                        itemName = currentTargetItem.itemName,
                        itemUnit = currentTargetItem.itemUnit,
                        packageUnit = currentTargetItem.itemUnit,
                        quantity = 1.0,
                        singleQuantity = 1.0,
                        unitsPerPackage = 1.0,
                        unitPrice = currentTargetItem.purchasePrice,
                        serialNumber = rec.serialNumber.trim(),
                        itemStatus = rec.status,
                        serialSubUnit = rec.subUnit,
                        serialStatusDate = rec.statusDate,
                        serialFuelTypeOverride = rec.fuelTypeOverride,
                        serialFuelTankCapacityOverride = rec.fuelTankCapacityOverride,
                        notes = rec.notes,
                        sourceSerialRecordId = rec.id.takeIf { it > 0L },
                        sourceUnitIndex = rec.unitIndex
                    )
                }
                selectedItemForSerials = null
                showTransferDialog = true
            }
        )
        return
    }

    Scaffold(
        floatingActionButton = {
            if (showItemsReturnToTop) {
                FloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            warehouseAmmunitionListState.animateScrollToItem(0)
                            warehouseTableScrollState.animateScrollToItem(0)
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("warehouse_return_to_top_btn")
                ) { Icon(Icons.Default.ArrowUpward, contentDescription = "العودة إلى أول سطر في الجدول") }
            }
        },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = warehouse.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "أمين المخزن: ${warehouse.managerName.ifBlank { "غير محدد" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { requestWarehouseExit() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { savePendingSerialChanges() },
                        enabled = hasPendingSerialChanges && !isSavingPendingSerialChanges
                    ) {
                        Icon(
                            Icons.Default.Save,
                            contentDescription = "حفظ تعديلات الجدول",
                            tint = if (hasPendingSerialChanges) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            // Responsive action layout: two rows on narrow phones, one row on wider screens.
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            ) {
                val compactActions = maxWidth < 560.dp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canAddItemToWarehouse && !showExcludedSection) {
                        WarehouseHeaderActionButton(
                            label = "إضافة صنف",
                            icon = Icons.Default.Add,
                            containerColor = MaterialTheme.colorScheme.primary,
                            testTag = "warehouse_add_item_btn",
                            compact = true,
                            modifier = Modifier.weight(1f),
                            onClick = openWarehouseAddItem
                        )
                    }
                    if (!showExcludedSection && canDisburseFromWarehouse &&
                        selectedCategoryFilter.equals("ذخائر", ignoreCase = true)) {
                        WarehouseHeaderActionButton(
                            label = "أمر الصرف",
                            icon = Icons.Default.ArrowUpward,
                            containerColor = WarningOrange,
                            testTag = "warehouse_ammunition_disbursement_btn",
                            compact = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                disbursementCategoryFilter = "ذخائر"
                                openWarehouseDisbursement()
                            }
                        )
                    }
                }
            }

            TabRow(selectedTabIndex = if (showExcludedSection && canShowExcludedTab) 1 else 0) {
                Tab(
                    selected = !showExcludedSection,
                    onClick = { showExcludedSection = false; serialScreenShowsExcluded = false },
                    text = { Text("الفعلي") }
                )
                if (canShowExcludedTab) {
                    Tab(
                        selected = showExcludedSection,
                        onClick = { showExcludedSection = true; serialScreenShowsExcluded = true },
                        text = { Text("المستبعد") }
                    )
                }
            }
            LaunchedEffect(showExcludedSection) {
                warehouseAmmunitionListState.scrollToItem(0)
                warehouseTableScrollState.scrollToItem(0)
            }
            // Search Bar & Sort Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("بحث ذكي: اسم الصنف أو رقم الوحدة أو الرقم المميز أو أي كلمة في الملاحظة...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("warehouse_items_search_input"),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )

                FilterChip(
                    selected = sortByStock,
                    onClick = { sortByStock = !sortByStock },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(if (sortByStock) "حسب المخزون" else "أبجدياً (أ-ي)", fontSize = 11.sp)
                    }
                )
            }

            // Warehouse inventory can be narrowed by the catalogue category.
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(warehouseCategoryTabNames) { category ->
                    FilterChip(
                        selected = selectedCategoryFilter == category,
                        onClick = { selectedCategoryFilter = category },
                        label = { Text("$category (${categoryCounts[category] ?: 0})") },
                        modifier = Modifier.testTag("warehouse_category_filter_$category")
                    )
                }
            }

            Spacer(modifier = Modifier.height(3.dp))

            if (filteredItems.isEmpty() && !keepSelectedEmptyCategoryTable) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (searchQuery.isEmpty()) "لا توجد أصناف في هذا المخزن بعد. اضغط \"إضافة صنف\"."
                            else "لا توجد نتائج تطابق بحثك",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                val standardCategoryItems = filteredItems.filterNot {
                    isAmmunitionWarehouseCategory(categoryByItemId[it.itemId] ?: it.category)
                }
                val ammunitionItems = filteredItems.filter {
                    isAmmunitionWarehouseCategory(categoryByItemId[it.itemId] ?: it.category)
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    val showEmptyMachineryOrStandardTable = keepSelectedEmptyCategoryTable &&
                        !selectedCategoryFilter.equals("ذخائر", ignoreCase = true)
                    val showEmptyAmmunitionTable = keepSelectedEmptyCategoryTable &&
                        selectedCategoryFilter.equals("ذخائر", ignoreCase = true)

                    if (standardCategoryItems.isNotEmpty() || showEmptyMachineryOrStandardTable) {
                        WarehouseInventorySpreadsheet(
                            items = standardCategoryItems,
                            modifier = if (ammunitionItems.isNotEmpty()) Modifier.heightIn(max = 420.dp) else Modifier.weight(1f),
                            warehouseId = warehouse.id,
                            serialRecords = warehouseSerialRecords,
                            vouchers = allVouchers,
                            isExcluded = showExcludedSection,
                            verticalScrollState = warehouseTableScrollState,
                            itemStatuses = viewModel.itemStatuses.collectAsState().value.map { it.name },
                            subUnits = viewModel.serialSubUnits.collectAsState().value.map { it.name },
                            draftSerialUpdates = draftSerialUpdates.toMap(),
                            canEditInventory = canEditInventory,
                            canExcludeRows = canExcludeSerialUnits,
                            onDraftSerial = { record ->
                                viewModel.checkPermission(
                                    action = DeviceAction.EDIT_SERIALS,
                                    warehouseIds = setOf(warehouse.id),
                                    onDenied = { restrictedActionName = "تعديل بيانات وحدات المخزون" }
                                ) {
                                    draftSerialUpdates[record.id] = record
                                }
                            },
                            onEditVoucherItemField = { voucherId, voucherItemId, field, value ->
                                viewModel.updateVoucherItemField(voucherId, voucherItemId, field, value)
                            },
                            onEditItemName = { _, _ -> },
                            isMachineryCategory = selectedCategoryFilter?.let(::isMachineryWarehouseCategory) == true ||
                                (standardCategoryItems.isNotEmpty() && standardCategoryItems.all {
                                    isMachineryWarehouseCategory(categoryByItemId[it.itemId] ?: it.category)
                                }),
                            showAddItemButton = false,
                            canDeleteRows = if (showExcludedSection) canDeleteExcludedItems else canDeleteActualItems,
                            canRestoreRows = showExcludedSection && canRestoreExcludedItems,
                            onAddItem = openWarehouseAddItem,
                            onDeleteSelection = { selectedRows ->
                                val selectedTargets = selectedRows.mapNotNull { row ->
                                    row.serial
                                        ?.takeIf { it.id > 0L }
                                        ?.let { serial ->
                                            WarehouseRowDeletionTarget(
                                                itemId = row.stock.itemId,
                                                serialRecordId = serial.id,
                                                isExcluded = serial.isExcluded
                                            )
                                        }
                                }.distinctBy { it.serialRecordId }

                                if (selectedTargets.isNotEmpty()) {
                                    viewModel.checkPermission(
                                        action = if (showExcludedSection) DeviceAction.DELETE_EXCLUDED_ITEMS else DeviceAction.REMOVE_ITEM_FROM_WAREHOUSE,
                                        warehouseIds = setOf(warehouse.id),
                                        onDenied = {
                                            restrictedActionName = if (showExcludedSection) {
                                                "حذف الصفوف المحددة من المستبعدات"
                                            } else {
                                                "حذف الصفوف المحددة من جدول المخزن"
                                            }
                                        }
                                    ) {
                                        pendingWarehouseRowDeletions = selectedTargets
                                    }
                                }
                            },
                            onRestoreSelection = { selectedRows ->
                                pendingWarehouseRowRestores = selectedRows.mapNotNull { it.serial }
                                    .filter { it.isExcluded && it.id > 0L }
                                    .distinctBy { it.id }
                            },
                            onExcludeSelection = { rows, exclusionDate, exclusionNote ->
                                viewModel.checkPermission(
                                    action = DeviceAction.EXCLUDE_SERIAL_UNITS,
                                    warehouseIds = setOf(warehouse.id),
                                    onDenied = { restrictedActionName = "نقل الوحدات إلى المستبعدات" }
                                ) {
                                    rows.groupBy { it.itemId }.forEach { (itemId, selectedRows) ->
                                        viewModel.excludeSerialUnits(
                                            warehouseId = warehouse.id,
                                            itemId = itemId,
                                            serialRecordIds = selectedRows.map { it.id }.toSet(),
                                            exclusionDate = exclusionDate,
                                            exclusionReason = exclusionNote,
                                            attachmentsJson = "[]"
                                        )
                                    }
                                }
                            },
                        )
                    }
                    if (ammunitionItems.isNotEmpty() || showEmptyAmmunitionTable) {
                        if (standardCategoryItems.isNotEmpty()) {
                            Text(
                                "فئة الذخائر",
                                modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        WarehouseAmmunitionSpreadsheet(
                            items = ammunitionItems,
                            groupedCounts = ammunitionSubUnitCounts.filter { it.isExcluded == showExcludedSection },
                            warehouseId = warehouse.id,
                            isExcluded = showExcludedSection,
                            configuredSubUnits = viewModel.serialSubUnits.collectAsState().value.map { it.name },
                            columnSummaryItems = (if (showExcludedSection) excludedWarehouseItems else rawItemsInWarehouse)
                                .filter { isAmmunitionWarehouseCategory(categoryByItemId[it.itemId] ?: it.category) },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalScrollState = warehouseAmmunitionListState,
                            canManageColumns = !showExcludedSection && canEditInventory,
                            canEditItemData = !showExcludedSection && canEditInventory,
                            canAddItems = !showExcludedSection && canAddItemToWarehouse,
                            canDeleteItems = if (showExcludedSection) canDeleteExcludedItems else canDeleteActualItems,
                            canRestoreItems = showExcludedSection && canRestoreExcludedItems,
                            onAddItem = openWarehouseAmmunitionAddItem,
                            onDeleteItems = { selectedItems -> beginWarehouseItemDeletion(selectedItems) },
                            onRestoreItems = { selectedItems ->
                                viewModel.loadExcludedAmmunitionSerials(warehouse.id, selectedItems.map { it.itemId }) { rows ->
                                    pendingWarehouseRowRestores = rows.distinctBy { it.id }
                                }
                            },
                            onLoadSubUnitRecords = { subUnit, excluded, onLoaded ->
                                viewModel.loadAmmunitionSubUnitRecords(
                                    warehouseId = warehouse.id,
                                    itemIds = permittedAmmunitionItemIds,
                                    subUnit = subUnit,
                                    isExcluded = excluded,
                                    onLoaded = onLoaded
                                )
                            },
                            onDeleteSubUnitColumn = { subUnit, records, onDone ->
                                val groups = records.groupBy { it.itemId }.entries.toList()
                                fun deleteColumnGroup(index: Int) {
                                    if (index >= groups.size) {
                                        onDone()
                                        return
                                    }
                                    val (itemId, units) = groups[index]
                                    val ids = units.mapTo(mutableSetOf()) { it.id }
                                    val next = { deleteColumnGroup(index + 1) }
                                    if (showExcludedSection) {
                                        viewModel.deleteExcludedSerialUnitsForItem(
                                            warehouseId = warehouse.id,
                                            itemId = itemId,
                                            onDone = next,
                                            serialRecordIds = ids,
                                            operationContext = "حذف عمود الوحدة الفرعية ($subUnit)"
                                        )
                                    } else {
                                        viewModel.deleteSerialUnits(
                                            warehouseId = warehouse.id,
                                            itemId = itemId,
                                            serialRecordIds = ids,
                                            onDone = { next() },
                                            operationContext = "حذف عمود الوحدة الفرعية ($subUnit)"
                                        )
                                    }
                                }
                                if (groups.isEmpty()) {
                                    onDone()
                                } else {
                                    viewModel.checkPermission(
                                        action = if (showExcludedSection) DeviceAction.DELETE_EXCLUDED_ITEMS else DeviceAction.ADJUST_STOCK,
                                        warehouseIds = setOf(warehouse.id),
                                        onDenied = { restrictedActionName = "حذف عمود الوحدة الفرعية ($subUnit)" }
                                    ) {
                                        deleteColumnGroup(0)
                                    }
                                }
                            },
                            onUpdateCount = { stock, subUnit, newCount, onComplete ->
                                viewModel.updateAmmunitionSubUnitCount(
                                    warehouseId = warehouse.id,
                                    itemId = stock.itemId,
                                    subUnit = subUnit,
                                    newCount = newCount,
                                    onComplete = onComplete
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    if (showUnsavedChangesDialog) {
        AlertDialog(
            onDismissRequest = {
                showUnsavedChangesDialog = false
                pendingExternalNavigation = null
            },
            title = { Text("توجد تعديلات غير محفوظة") },
            text = { Text("تم تعديل بيانات في جدول المخزن ولم تحفظها بعد. هل تريد حفظها قبل الرجوع أو الانتقال إلى شاشة أخرى؟") },
            confirmButton = {
                Button(
                    enabled = !isSavingPendingSerialChanges,
                    onClick = {
                        savePendingSerialChanges {
                            showUnsavedChangesDialog = false
                            continueRequestedWarehouseExit()
                        }
                    }
                ) { Text(if (isSavingPendingSerialChanges) "جارٍ الحفظ..." else "حفظ والمتابعة") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !isSavingPendingSerialChanges,
                        onClick = {
                            draftSerialUpdates.clear()
                            showUnsavedChangesDialog = false
                            continueRequestedWarehouseExit()
                        }
                    ) { Text("متابعة دون حفظ") }
                    TextButton(
                        enabled = !isSavingPendingSerialChanges,
                        onClick = {
                            showUnsavedChangesDialog = false
                            pendingExternalNavigation = null
                        }
                    ) { Text("متابعة التعديل") }
                }
            }
        )
    }

    if (restrictedActionName != null) {
        SubDeviceRestrictedDialog(
            actionName = restrictedActionName!!,
            onDismiss = { restrictedActionName = null }
        )
    }

    // Add Item Directly To Warehouse Dialog (showing only items not already in warehouse)
    if (showAddItemDialog) {
        AddItemToWarehouseDialog(
            catalogItems = addItemCategoryFilter?.let { category ->
                availableCatalogItems.filter {
                    it.category.trim().equals(category.trim(), ignoreCase = true)
                }
            } ?: availableCatalogItems,
            onDismiss = {
                showAddItemDialog = false
                addItemCategoryFilter = null
            },
            onAdd = { itemId, quantity ->
                val selectedCatItem = allCatalogItems.find { it.id == itemId }
                val defaultMin = selectedCatItem?.minStockLevel ?: 5.0
                viewModel.addItemDirectlyToWarehouse(warehouse.id, itemId, quantity, defaultMin) {
                    showAddItemDialog = false
                    addItemCategoryFilter = null
                }
            }
        )
    }

    if (showAddAmmunitionItemDialog) {
        var dropdownExpanded by remember { mutableStateOf(false) }
        val selectedAmmunitionItem = availableAmmunitionCatalogItems.firstOrNull {
            it.id == selectedAmmunitionCatalogItemId
        } ?: availableAmmunitionCatalogItems.firstOrNull()
        AlertDialog(
            onDismissRequest = { showAddAmmunitionItemDialog = false },
            title = { Text("إضافة صنف إلى جدول الذخائر") },
            text = {
                if (availableAmmunitionCatalogItems.isEmpty()) {
                    Text("لا توجد أصناف متاحة من فئة الذخائر لإضافتها إلى هذا المخزن.")
                } else {
                    ExposedDropdownMenuBox(
                        expanded = dropdownExpanded,
                        onExpandedChange = { dropdownExpanded = !dropdownExpanded }
                    ) {
                        OutlinedTextField(
                            value = selectedAmmunitionItem?.name.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("اختر صنفاً من فئة الذخائر") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dropdownExpanded) },
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = dropdownExpanded,
                            onDismissRequest = { dropdownExpanded = false }
                        ) {
                            availableAmmunitionCatalogItems.forEach { item ->
                                DropdownMenuItem(
                                    text = { Text(item.name) },
                                    onClick = {
                                        selectedAmmunitionCatalogItemId = item.id
                                        dropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = selectedAmmunitionItem != null,
                    onClick = {
                        val item = selectedAmmunitionItem ?: return@Button
                        viewModel.addItemDirectlyToWarehouse(
                            warehouseId = warehouse.id,
                            itemId = item.id,
                            quantity = 0.0,
                            minStockAlert = item.minStockLevel
                        ) {
                            showAddAmmunitionItemDialog = false
                            selectedAmmunitionCatalogItemId = null
                        }
                    }
                ) { Text("إضافة إلى جدول الذخائر") }
            },
            dismissButton = {
                TextButton(onClick = { showAddAmmunitionItemDialog = false }) { Text("إلغاء") }
            }
        )
    }

    // Main and sub users use the same warehouse-only quantity/minimum/reason editor.
    itemToAdjust?.let { targetStock ->
        AdjustStockQuantityDialog(
            itemStock = targetStock,
            onDismiss = { itemToAdjust = null },
            onConfirm = { newQty, newMinStock, reasonNote ->
                val quantityChanged = newQty != targetStock.currentStock.toInt().toDouble()
                val minimumChanged = newMinStock != targetStock.minStockLevel
                when {
                    quantityChanged -> viewModel.adjustWarehouseStock(
                        warehouseId = warehouse.id,
                        itemId = targetStock.itemId,
                        newQuantity = newQty,
                        reasonNote = reasonNote
                    ) {
                        if (minimumChanged) {
                            viewModel.updateWarehouseItemMinStock(
                                warehouseId = warehouse.id,
                                itemId = targetStock.itemId,
                                customMinStock = newMinStock
                            ) { itemToAdjust = null }
                        } else {
                            itemToAdjust = null
                        }
                    }
                    minimumChanged -> viewModel.updateWarehouseItemMinStock(
                        warehouseId = warehouse.id,
                        itemId = targetStock.itemId,
                        customMinStock = newMinStock
                    ) { itemToAdjust = null }
                    else -> itemToAdjust = null
                }
            }
        )
    }

    if (pendingWarehouseRowRestores.isNotEmpty()) {
        val restoreRows = pendingWarehouseRowRestores
        val restoreQuantity = restoreRows.sumOf { it.quantity.coerceAtLeast(0) }
        AlertDialog(
            onDismissRequest = { pendingWarehouseRowRestores = emptyList() },
            title = { Text("تأكيد إعادة الوحدات إلى المخزون الفعلي") },
            text = {
                Text("سيتم إعادة $restoreQuantity وحدة من المستبعدات إلى المخزون الفعلي وزيادة رصيد الصنف بالعدد نفسه. هل تريد المتابعة؟")
            },
            confirmButton = {
                Button(onClick = {
                    pendingWarehouseRowRestores = emptyList()
                    restoreRows.groupBy { it.itemId }.forEach { (itemId, serials) ->
                        viewModel.restoreExcludedSerialUnits(
                            warehouseId = warehouse.id,
                            itemId = itemId,
                            serialRecordIds = serials.mapTo(mutableSetOf()) { it.id }
                        )
                    }
                }) { Text("تأكيد الإعادة") }
            },
            dismissButton = {
                TextButton(onClick = { pendingWarehouseRowRestores = emptyList() }) { Text("إلغاء") }
            }
        )
    }

    if (pendingWarehouseRowDeletions.isNotEmpty()) {
        val selectedCount = pendingWarehouseRowDeletions.size
        val deletingExcludedRows = pendingWarehouseRowDeletions.all { it.isExcluded }
        SimpleConfirmDialog(
            title = if (deletingExcludedRows) {
                "تأكيد حذف الصفوف المحددة من المستبعدات"
            } else {
                "تأكيد حذف الصفوف المحددة"
            },
            message = if (deletingExcludedRows) {
                "سيتم حذف $selectedCount وحدة محددة فقط من قائمة المستبعدات. لن يتغير الرصيد الفعلي، وستبقى بقية البيانات كما هي."
            } else {
                "سيتم حذف $selectedCount وحدة محددة فقط وخفض الرصيد بالعدد نفسه. لن تُحذف بقية دفعات الصنف."
            },
            confirmButtonText = "تأكيد الحذف",
            isDestructive = true,
            onConfirm = { performPendingWarehouseRowDeletion() },
            onDismiss = { pendingWarehouseRowDeletions = emptyList() }
        )
    }

    if (pendingBulkDeleteItems.isNotEmpty()) {
        val permanentCount = pendingBulkDeleteItems.count { stock ->
            val category = categoryByItemId[stock.itemId] ?: stock.category
            isMachineryWarehouseCategory(category) || isAmmunitionWarehouseCategory(category)
        }
        val nonPermanentCount = pendingBulkDeleteItems.size - permanentCount
        val allPermanent = permanentCount == pendingBulkDeleteItems.size
        val excludedMessage = "سيتم حذف الوحدات المحددة من قائمة المستبعدات فقط. لن يتغير رصيد المخزن الفعلي."
        val activeMessage = when {
            allPermanent ->
                "سيتم حذف بيانات صفوف الأصناف المحددة من فئتي الآليات والذخائر ووحداتها نهائياً وتصفير أرصدتها. عند إضافة الصنف لاحقاً سيبدأ ببيانات جديدة دون استعادة الكميات أو الوحدات المحذوفة."
            permanentCount > 0 ->
                "سيتم حذف $permanentCount صنفاً من فئتي الآليات والذخائر نهائياً وتصفير أرصدتها، وإخفاء $nonPermanentCount صنفاً من الفئات الأخرى مع الاحتفاظ ببياناتها."
            else ->
                "سيتم إخفاء الأصناف المحددة من جدول هذا المخزن فقط مع الاحتفاظ بالأرصدة والوحدات والبيانات السابقة."
        }
        SimpleConfirmDialog(
            title = when {
                showExcludedSection -> "تأكيد حذف الوحدات المستبعدة"
                allPermanent -> "حذف أصناف الآليات والذخائر نهائياً"
                else -> "تأكيد حذف الأصناف المحددة"
            },
            message = if (showExcludedSection) excludedMessage else activeMessage,
            confirmButtonText = if (showExcludedSection || allPermanent) "تأكيد الحذف" else "تأكيد",
            isDestructive = showExcludedSection || permanentCount > 0,
            onConfirm = { performPendingWarehouseItemDeletion() },
            onDismiss = { cancelWarehouseItemDeletion() }
        )
    }

    // Disbursement Voucher Dialog with Fixed Warehouse
    if (showDisbursementDialog) {
        var autoVoucherNumber by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            autoVoucherNumber = viewModel.getNextVoucherNumber(VoucherType.DISBURSEMENT)
        }

        if (autoVoucherNumber.isNotBlank()) {
            VoucherFormDialog(
                voucherType = VoucherType.DISBURSEMENT,
                initialVoucherWithItems = null,
                preselectedLineItems = if (preselectedLineItemsForDisbursement.isNotEmpty()) preselectedLineItemsForDisbursement else null,
                fixedSourceWarehouseId = warehouse.id,
                fixedVoucherNumber = autoVoucherNumber,
                warehouses = listOf(warehouse),
                items = disbursementCategoryFilter?.let { category ->
                    allCatalogItems.filter { it.category.trim().equals(category, ignoreCase = true) }
                } ?: allCatalogItems,
                beneficiaries = beneficiaries,
                suppliers = suppliers,
                parties = parties,
                stockMap = snapshot?.stockMap ?: emptyMap(),
                allowedCategoriesByWarehouse = allowedCategoriesByWarehouse,
                serialRecords = warehouseSerialRecords,
                ammunitionSubUnitCountsByWarehouse = mapOf(warehouse.id to ammunitionSubUnitCounts),
                configuredSubUnits = viewModel.serialSubUnits.collectAsState().value.map { it.name },
                onAddNewBeneficiary = { ben, onDone ->
                    viewModel.saveBeneficiary(ben, onDone)
                },
                onAddNewSupplier = { supp, onDone ->
                    viewModel.saveSupplier(supp, onDone)
                },
                onAddNewParty = { pty, onDone ->
                    viewModel.saveParty(pty, onDone)
                },
                onUpdateSupplier = { oldName, newName -> viewModel.updateSupplierName(oldName, newName) },
                onDeleteSupplier = { supp, onResult -> viewModel.deleteSupplier(supp, onResult) },
                checkSupplierHasTransactions = { name -> viewModel.checkSupplierHasTransactions(name) },
                onUpdateParty = { oldName, newName -> viewModel.updatePartyName(oldName, newName) },
                onDeleteParty = { pty, onResult -> viewModel.deleteParty(pty, onResult) },
                checkPartyHasTransactions = { name -> viewModel.checkPartyHasTransactions(name) },
                onDismiss = {
                    preselectedLineItemsForDisbursement = emptyList()
                    disbursementCategoryFilter = null
                    showDisbursementDialog = false
                },
                onSave = { voucher, lineItems ->
                    viewModel.saveVoucher(voucher, lineItems) {
                        preselectedLineItemsForDisbursement = emptyList()
                        disbursementCategoryFilter = null
                        showDisbursementDialog = false
                    }
                }
            )
        }
    }

    if (showTransferDialog) {
        var autoTransferNumber by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            autoTransferNumber = viewModel.getNextVoucherNumber(VoucherType.TRANSFER)
        }
        if (autoTransferNumber.isNotBlank()) {
            VoucherFormDialog(
                voucherType = VoucherType.TRANSFER,
                initialVoucherWithItems = null,
                preselectedLineItems = if (preselectedLineItemsForTransfer.isNotEmpty()) preselectedLineItemsForTransfer else null,
                fixedSourceWarehouseId = warehouse.id,
                fixedVoucherNumber = autoTransferNumber,
                warehouses = snapshot?.warehouses ?: listOf(warehouse),
                items = allCatalogItems,
                beneficiaries = beneficiaries,
                suppliers = suppliers,
                parties = parties,
                stockMap = snapshot?.stockMap ?: emptyMap(),
                allowedCategoriesByWarehouse = allowedCategoriesByWarehouse,
                serialRecords = warehouseSerialRecords,
                configuredSubUnits = viewModel.serialSubUnits.collectAsState().value.map { it.name },
                onAddNewBeneficiary = { ben, onDone -> viewModel.saveBeneficiary(ben, onDone) },
                onAddNewSupplier = { supp, onDone -> viewModel.saveSupplier(supp, onDone) },
                onAddNewParty = { pty, onDone -> viewModel.saveParty(pty, onDone) },
                onUpdateSupplier = { oldName, newName -> viewModel.updateSupplierName(oldName, newName) },
                onDeleteSupplier = { supp, onResult -> viewModel.deleteSupplier(supp, onResult) },
                checkSupplierHasTransactions = { name -> viewModel.checkSupplierHasTransactions(name) },
                onUpdateParty = { oldName, newName -> viewModel.updatePartyName(oldName, newName) },
                onDeleteParty = { pty, onResult -> viewModel.deleteParty(pty, onResult) },
                checkPartyHasTransactions = { name -> viewModel.checkPartyHasTransactions(name) },
                onDismiss = {
                    preselectedLineItemsForTransfer = emptyList()
                    showTransferDialog = false
                },
                onSave = { voucher, lineItems ->
                    viewModel.saveVoucher(voucher, lineItems) {
                        preselectedLineItemsForTransfer = emptyList()
                        showTransferDialog = false
                    }
                }
            )
        }
    }

    // Warehouse Report Export Dialog (PDF/Excel, Summary vs Detailed, Item/Status filters, Column selection)
    if (showWarehouseReportDialog) {
        WarehouseReportExportDialog(
            warehouse = warehouse,
            itemsInWarehouse = rawItemsInWarehouse,
            itemCategoryById = categoryByItemId,
            appUserName = appUserName,
            orgName = orgName,
            viewModel = viewModel,
            onDismiss = { showWarehouseReportDialog = false }
        )
    }
}

@Composable
private fun WarehouseHeaderActionButton(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    testTag: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).testTag(testTag),
        colors = ButtonDefaults.buttonColors(containerColor = containerColor),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(
            horizontal = if (compact) 8.dp else 10.dp,
            vertical = 8.dp
        )
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = if (compact) 11.sp else 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class WarehouseRowDeletionTarget(
    val itemId: Long,
    val serialRecordId: Long,
    val isExcluded: Boolean
)

private data class WarehouseSpreadsheetRow(
    val stock: WarehouseItemStock,
    val serial: ItemUnitSerialRecord?,
    val selectionKey: String,
    val sequence: Int,
    val receiverName: String,
    val fallbackStatus: String,
    val fallbackSubUnit: String,
    val fallbackStatusDate: String,
    val fallbackNotes: String,
    val fuelType: String,
    val tankCapacity: String,
    val latestVoucherId: Long? = null,
    val latestVoucherItemId: Long? = null,
    val receiverVoucherId: Long? = null,
    val receiverVoucherItemId: Long? = null
)

private fun isAmmunitionWarehouseCategory(category: String): Boolean {
    val normalized = category.trim().lowercase(Locale.ROOT)
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي')
        .replace("ـ", "")
        .filterNot { it.isWhitespace() || it in '\u064B'..'\u065F' }
    return normalized == "ذخائر" || normalized == "الذخائر" || normalized.contains("ذخائر")
}

private fun isMachineryWarehouseCategory(category: String): Boolean {
    val normalized = category.trim().lowercase(Locale.ROOT)
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي')
        .replace("ـ", "")
        .filterNot { it.isWhitespace() || it in '\u064B'..'\u065F' }
    return normalized == "الاليات" || normalized == "اليات" ||
        normalized.contains("الاليات") || normalized.contains("اليات")
}

private fun normalizeWarehouseCountDigits(value: String): String = buildString(value.length) {
    value.forEach { ch ->
        append(
            when (ch) {
                in '٠'..'٩' -> '0' + (ch - '٠')
                in '۰'..'۹' -> '0' + (ch - '۰')
                in '０'..'９' -> '0' + (ch - '０')
                else -> ch
            }
        )
    }
}

private data class AmmunitionCountEdit(
    val stock: WarehouseItemStock,
    val subUnit: String,
    val currentCount: Int
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun WarehouseInventorySpreadsheet(
    items: List<WarehouseItemStock>,
    modifier: Modifier = Modifier,
    warehouseId: Long,
    serialRecords: List<ItemUnitSerialRecord>,
    vouchers: List<VoucherWithItems>,
    isExcluded: Boolean,
    verticalScrollState: androidx.compose.foundation.lazy.LazyListState,
    itemStatuses: List<String>,
    subUnits: List<String>,
    draftSerialUpdates: Map<Long, ItemUnitSerialRecord>,
    canEditInventory: Boolean = true,
    onDraftSerial: (ItemUnitSerialRecord) -> Unit,
    onEditVoucherItemField: (Long, Long, String, String) -> Unit,
    onEditItemName: (Long, String) -> Unit,
    showAddItemButton: Boolean = true,
    isMachineryCategory: Boolean = false,
    canDeleteRows: Boolean = true,
    canExcludeRows: Boolean = true,
    canRestoreRows: Boolean = false,
    onAddItem: () -> Unit,
    onDeleteSelection: (List<WarehouseSpreadsheetRow>) -> Unit,
    onRestoreSelection: (List<WarehouseSpreadsheetRow>) -> Unit = {},
    onExcludeSelection: (List<ItemUnitSerialRecord>, String, String) -> Unit
) {
    var sortKey by remember { mutableStateOf("sequence") }
    var ascending by remember { mutableStateOf(true) }
    var filterColumn by remember { mutableStateOf<String?>(null) }
    var filterValue by remember { mutableStateOf<String?>(null) }
    val selectedRowKeys = remember { mutableStateListOf<String>() }
    var editingRecord by remember { mutableStateOf<ItemUnitSerialRecord?>(null) }
    var editingField by remember { mutableStateOf<String?>(null) }
    var editorValue by remember { mutableStateOf("") }
    var editorDropdownExpanded by remember { mutableStateOf(false) }
    var pendingExcludeRows by remember { mutableStateOf<List<ItemUnitSerialRecord>>(emptyList()) }
    var exclusionBatchDate by remember { mutableStateOf(SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date())) }
    var exclusionBatchNote by remember { mutableStateOf("") }
    var showExclusionBatchDatePicker by remember { mutableStateOf(false) }
    var showExclusionNoteError by remember { mutableStateOf(false) }

    val rows = remember(items, serialRecords, vouchers, warehouseId, isExcluded, draftSerialUpdates) {
        buildList {
            // Build indexes once. Filtering every voucher/serial list for every item and
            // scanning every voucher line for every unit made the old builder quadratic.
            val warehouseVouchers = vouchers.filter { wrapper ->
                wrapper.voucher.sourceWarehouseId == warehouseId ||
                    wrapper.voucher.destinationWarehouseId == warehouseId
            }
            val voucherLinesByItem = warehouseVouchers
                .flatMap { wrapper -> wrapper.items.map { wrapper to it } }
                .groupBy { it.second.itemId }
            val latestLineByItem = voucherLinesByItem.mapValues { (_, lines) ->
                lines.maxByOrNull { it.first.voucher.date }
            }
            val receiverCandidates = voucherLinesByItem.values.asSequence()
                .flatten()
                .filter { it.second.itemReceiverName.isNotBlank() }
                .toList()
            val receiverBySerialId = receiverCandidates
                .mapNotNull { candidate ->
                    candidate.second.sourceSerialRecordId?.let { it to candidate }
                }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, candidates) -> candidates.maxByOrNull { it.first.voucher.date }!! }
            val receiverByUnitIdentity = receiverCandidates
                .mapNotNull { candidate ->
                    val line = candidate.second
                    val unitIndex = line.sourceUnitIndex ?: return@mapNotNull null
                    Triple(line.itemId, unitIndex, line.serialNumber) to candidate
                }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, candidates) -> candidates.maxByOrNull { it.first.voucher.date }!! }
            val serialRecordsByItem = serialRecords.asSequence()
                .filter {
                    it.warehouseId == warehouseId &&
                        it.isExcluded == isExcluded &&
                        it.disbursedVoucherId == null
                }
                .groupBy { it.itemId }

            items.distinctBy { it.itemId }.forEach { stock ->
                val latestLine = latestLineByItem[stock.itemId]
                val latestVoucher = latestLine?.first?.voucher
                val latestVoucherItem = latestLine?.second
                val matchingSerials = serialRecordsByItem[stock.itemId].orEmpty()
                    .map { draftSerialUpdates[it.id] ?: it }
                    .sortedBy { it.unitIndex }
                val isAmmunition = isAmmunitionWarehouseCategory(stock.category)

                if (matchingSerials.isNotEmpty() && (!isAmmunition || stock.hasSerialNumbers)) {
                    // Ammunition is represented by a single quantity row, never one row per round.
                    val visibleSerials = if (isAmmunition) matchingSerials.take(1) else matchingSerials
                    visibleSerials.forEach { serial ->
                        val receiverLine = receiverBySerialId[serial.id]
                            ?: receiverByUnitIdentity[Triple(stock.itemId, serial.unitIndex, serial.serialNumber)]
                            ?: latestLine
                        add(
                            WarehouseSpreadsheetRow(
                                stock = stock,
                                serial = serial,
                                selectionKey = "serial:${serial.id}",
                                sequence = serial.unitIndex,
                                receiverName = serial.receiverNameOverride?.trim()
                                    ?.takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }
                                    ?: receiverLine?.second?.itemReceiverName?.trim()
                                        ?.takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }.orEmpty(),
                                fallbackStatus = "",
                                fallbackSubUnit = "",
                                fallbackStatusDate = "",
                                fallbackNotes = "",
                                fuelType = serial.fuelTypeOverride.ifBlank { stock.fuelType.ifBlank { "—" } },
                                tankCapacity = (serial.fuelTankCapacityOverride ?: stock.fuelTankCapacity)
                                    .takeIf { it > 0.0 }?.toString().orEmpty(),
                                latestVoucherId = latestVoucher?.id,
                                latestVoucherItemId = latestVoucherItem?.id,
                                receiverVoucherId = receiverLine?.first?.voucher?.id,
                                receiverVoucherItemId = receiverLine?.second?.id
                            )
                        )
                    }
                } else {
                    // Missing unit rows are generated asynchronously from the stock balance.
                    // Do not allocate one temporary object per stock unit while Room catches up:
                    // a large balance could otherwise allocate hundreds of thousands of rows.
                    val receiverLine = latestLine
                    add(
                        WarehouseSpreadsheetRow(
                            stock = stock,
                            serial = null,
                            selectionKey = "item:${stock.itemId}:pending",
                            sequence = 1,
                            receiverName = latestVoucherItem?.itemReceiverName?.trim()
                                ?.takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }.orEmpty(),
                            fallbackStatus = latestVoucherItem?.itemStatus.orEmpty(),
                            fallbackSubUnit = latestVoucherItem?.serialSubUnit.orEmpty(),
                            fallbackStatusDate = latestVoucherItem?.serialStatusDate.orEmpty(),
                            fallbackNotes = latestVoucherItem?.notes.orEmpty(),
                            fuelType = stock.fuelType.ifBlank { "—" },
                            tankCapacity = stock.fuelTankCapacity.takeIf { it > 0.0 }?.toString().orEmpty(),
                            latestVoucherId = latestVoucher?.id,
                            latestVoucherItemId = latestVoucherItem?.id,
                            receiverVoucherId = receiverLine?.first?.voucher?.id,
                            receiverVoucherItemId = receiverLine?.second?.id
                        )
                    )
                }
            }
        }
    }
    val showFuelColumns = remember(items) {
        items.any { it.fuelType.isNotBlank() || it.fuelTankCapacity > 0.0 }
    }
    val columns = buildList {
        add("sequence"); add("item"); add("serial"); add("subUnit")
        add("status"); add("date"); add("notes"); add("receiver")
        if (showFuelColumns) { add("fuel"); add("capacity") }
    }
    fun value(row: WarehouseSpreadsheetRow, key: String): String = when (key) {
        "sequence" -> row.sequence.toString()
        "item" -> row.stock.itemName
        "serial" -> row.serial?.serialNumber.orEmpty()
        "subUnit" -> row.serial?.subUnit ?: row.fallbackSubUnit
        "status" -> row.serial?.status ?: row.fallbackStatus
        "date" -> row.serial?.statusDate ?: row.fallbackStatusDate
        "notes" -> row.serial?.notes ?: row.fallbackNotes
        "receiver" -> row.serial?.receiverNameOverride?.trim()
            ?.takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }
            ?: row.receiverName.trim().takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }.orEmpty()
        "fuel" -> row.fuelType
        "capacity" -> row.tankCapacity
        else -> ""
    }
    val columnTitles = mapOf(
        "sequence" to "م", "item" to "الصنف", "serial" to "الرقم المميز",
        "subUnit" to "الوحدة الفرعية", "status" to "الحالة", "date" to "تاريخ الحالة",
        "notes" to "الملاحظة", "receiver" to "مستلم العهدة",
        "fuel" to "نوع الوقود", "capacity" to "سعة الخزان"
    )
    var editingVoucherId by remember { mutableStateOf<Long?>(null) }
    var editingVoucherItemId by remember { mutableStateOf<Long?>(null) }
    var editingCatalogItemId by remember { mutableStateOf<Long?>(null) }

    fun beginCellEdit(row: WarehouseSpreadsheetRow, key: String) {
        editingRecord = null
        editingVoucherId = null
        editingVoucherItemId = null
        editingCatalogItemId = null
        editingField = key
        editorDropdownExpanded = false
        editorValue = value(row, key)
        when {
            row.serial != null && key in setOf("serial", "subUnit", "status", "date", "notes", "fuel", "capacity", "receiver") ->
                editingRecord = row.serial
            key == "receiver" && row.receiverVoucherId != null && row.receiverVoucherItemId != null -> {
                editingVoucherId = row.receiverVoucherId
                editingVoucherItemId = row.receiverVoucherItemId
            }
            row.latestVoucherId != null && row.latestVoucherItemId != null &&
                key in setOf("serial", "subUnit", "status", "date", "notes", "fuel", "capacity", "receiver") -> {
                editingVoucherId = row.latestVoucherId
                editingVoucherItemId = row.latestVoucherItemId
            }
            else -> editingField = null
        }
    }

    val filterableColumns = columns.filterNot { it in setOf("item", "serial", "notes", "sequence") }
    val filterOptions = filterColumn?.let { key ->
        rows.map { value(it, key) }.filter { it.isNotBlank() && it != "—" }.distinct().sorted()
    }.orEmpty()
    val visibleRows = remember(rows, columns, sortKey, ascending, filterColumn, filterValue) {
        val matching = rows.filter { row ->
            filterColumn == null || filterValue == null || value(row, filterColumn!!) == filterValue
        }
        matching.sortedWith { first, second ->
            val left = value(first, sortKey)
            val right = value(second, sortKey)
            val numeric = left.toDoubleOrNull()?.let { a -> right.toDoubleOrNull()?.let { b -> a.compareTo(b) } }
            val comparison = numeric ?: left.compareTo(right, ignoreCase = true)
            if (ascending) comparison else -comparison
        }
    }
    val selectedRows = visibleRows.filter { it.selectionKey in selectedRowKeys }
    // All non-ammunition rows have persistent unit records, even when the item
    // does not expose a user-entered serial number. Keep only real IDs; synthetic
    // fallback rows are not eligible for destructive operations.
    val selectedSerials = selectedRows
        .mapNotNull { row -> row.serial?.takeIf { it.id > 0L } }
        .distinctBy { it.id }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(visibleRows.size.toString() + " صف", style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canDeleteRows) OutlinedButton(
                enabled = selectedSerials.isNotEmpty(),
                onClick = {
                    onDeleteSelection(selectedRows.filter { row ->
                        row.serial?.id?.let { it > 0L } == true
                    })
                    selectedRowKeys.clear()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                colors = if (isMachineryCategory) {
                    ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                        disabledContentColor = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.45f)
                    )
                } else {
                    ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                },
                modifier = Modifier.testTag("warehouse_delete_selected_row_btn")
            ) {
                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("حذف الصفوف المحددة", fontSize = 11.sp)
            }
            if (canRestoreRows && isExcluded) OutlinedButton(
                enabled = selectedSerials.isNotEmpty(),
                onClick = {
                    onRestoreSelection(selectedRows.filter { row ->
                        row.serial?.let { it.id > 0L && it.isExcluded } == true
                    })
                    selectedRowKeys.clear()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.testTag("warehouse_restore_excluded_rows_btn")
            ) {
                Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("إعادة إلى الفعلي", fontSize = 11.sp)
            }
            if (canExcludeRows && !isExcluded) OutlinedButton(
                enabled = selectedSerials.isNotEmpty(),
                onClick = {
                    pendingExcludeRows = selectedSerials
                    exclusionBatchDate = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date())
                    exclusionBatchNote = ""
                    selectedRowKeys.clear()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            ) { Icon(Icons.Default.SwapHoriz, contentDescription = null); Text("للمستبعدات", fontSize = 11.sp) }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            FilterChip(
                selected = filterColumn == null,
                onClick = { filterColumn = null; filterValue = null },
                label = { Text("كل الأعمدة", fontSize = 10.sp) }
            )
            filterableColumns.forEach { key ->
                FilterChip(
                    selected = filterColumn == key,
                    onClick = {
                        if (filterColumn == key) {
                            filterColumn = null
                            filterValue = null
                        } else {
                            filterColumn = key
                            filterValue = null
                        }
                    },
                    label = { Text(columnTitles[key] ?: key, fontSize = 10.sp) }
                )
            }
        }
        if (filterColumn != null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                filterOptions.forEach { option ->
                    FilterChip(
                        selected = filterValue == option,
                        onClick = { filterValue = if (filterValue == option) null else option },
                        label = { Text(option, fontSize = 10.sp) }
                    )
                }
            }
        }
        if (visibleRows.isEmpty()) {
            val tableBorder = MaterialTheme.colorScheme.outlineVariant
            fun emptyColumnWidth(key: String) = when (key) {
                "sequence" -> 55.dp; "item" -> 150.dp; "serial" -> 120.dp
                "subUnit" -> 120.dp; "status" -> 100.dp; "date" -> 105.dp
                "notes" -> 170.dp; "receiver" -> 130.dp; "fuel" -> 100.dp
                else -> 100.dp
            }
            Column(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    columns.forEach { key ->
                        Box(
                            modifier = Modifier.width(emptyColumnWidth(key)).heightIn(min = 42.dp)
                                .border(1.dp, tableBorder).padding(5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                columnTitles[key] ?: key,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    columns.forEach { key ->
                        Box(
                            modifier = Modifier.width(emptyColumnWidth(key)).heightIn(min = 48.dp)
                                .border(1.dp, tableBorder).padding(5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (key == "item") "لا توجد صفوف في هذه الفئة" else "—",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                maxLines = 2
                            )
                        }
                    }
                }
            }
        } else {
            val tableBorder = MaterialTheme.colorScheme.outlineVariant
            fun columnWidth(key: String) = when (key) {
                "sequence" -> 55.dp; "item" -> 150.dp; "serial" -> 120.dp
                "subUnit" -> 120.dp; "status" -> 100.dp; "date" -> 105.dp
                "notes" -> 170.dp; "receiver" -> 130.dp; "fuel" -> 100.dp
                else -> 100.dp
            }
            Column(modifier = Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    columns.forEach { key ->
                        Box(
                            modifier = Modifier.width(columnWidth(key)).heightIn(min = 42.dp)
                                .border(1.dp, tableBorder)
                                .clickable {
                                    if (sortKey == key) ascending = !ascending
                                    else { sortKey = key; ascending = true }
                                }
                                .padding(5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                (columnTitles[key] ?: key) + if (sortKey == key) if (ascending) " ↑" else " ↓" else "",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    state = verticalScrollState
                ) {
                    itemsIndexed(
                        items = visibleRows,
                        key = { _, row -> row.selectionKey }
                    ) { visibleIndex, row ->
                        val selected = row.selectionKey in selectedRowKeys
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            columns.forEach { key ->
                                val rawCellText = if (key == "sequence") (visibleIndex + 1).toString() else value(row, key)
                                val cellText = if (key == "receiver") rawCellText else rawCellText.ifBlank { "—" }
                                val editable = canEditInventory && when (key) {
                                    "item", "sequence" -> false
                                    "receiver" -> row.serial != null ||
                                        (row.receiverVoucherId != null && row.receiverVoucherItemId != null) ||
                                        (row.latestVoucherId != null && row.latestVoucherItemId != null)
                                    else -> (row.serial != null && key in setOf("serial", "subUnit", "status", "date", "notes", "fuel", "capacity", "receiver")) ||
                                        (row.latestVoucherId != null && row.latestVoucherItemId != null &&
                                            key in setOf("serial", "subUnit", "status", "date", "notes", "fuel", "capacity"))
                                }
                                Box(
                                    modifier = Modifier.width(columnWidth(key)).heightIn(min = 40.dp)
                                        .border(1.dp, tableBorder)
                                        .combinedClickable(
                                            onClick = { if (editable) beginCellEdit(row, key) },
                                            onLongClick = {
                                                if (key == "item") {
                                                    if (row.selectionKey in selectedRowKeys) selectedRowKeys.remove(row.selectionKey)
                                                    else selectedRowKeys.add(row.selectionKey)
                                                } else if (editable) beginCellEdit(row, key)
                                            }
                                        )
                                        .padding(horizontal = 5.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        cellText,
                                        fontSize = 10.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        fontWeight = if (key == "item") FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingExcludeRows.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = {
                pendingExcludeRows = emptyList()
                showExclusionBatchDatePicker = false
                showExclusionNoteError = false
            },
            title = { Text("نقل الوحدات إلى المستبعدات") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("سيتم نقل ${pendingExcludeRows.size} وحدة من الفعلي إلى المستبعدات. أدخل تاريخ الاستبعاد وملاحظة النقل.")
                    OutlinedTextField(
                        value = exclusionBatchDate,
                        onValueChange = { exclusionBatchDate = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("تاريخ الاستبعاد") },
                        trailingIcon = {
                            IconButton(onClick = { showExclusionBatchDatePicker = true }) {
                                Icon(Icons.Default.CalendarMonth, contentDescription = "اختيار تاريخ الاستبعاد")
                            }
                        }
                    )
                    OutlinedTextField(
                        value = exclusionBatchNote,
                        onValueChange = {
                            exclusionBatchNote = it
                            if (it.isNotBlank()) showExclusionNoteError = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        isError = showExclusionNoteError && exclusionBatchNote.isBlank(),
                        label = { Text("سبب الاستبعاد") },
                        supportingText = {
                            if (showExclusionNoteError && exclusionBatchNote.isBlank()) {
                                Text("سبب الاستبعاد مطلوب ولا يمكن إتمام النقل بدونه.", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    )
                    if (showExclusionBatchDatePicker) {
                        val initialMillis = remember(exclusionBatchDate) {
                            runCatching {
                                SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).apply {
                                    isLenient = false
                                    timeZone = TimeZone.getTimeZone("UTC")
                                }.parse(exclusionBatchDate)?.time
                            }.getOrNull() ?: System.currentTimeMillis()
                        }
                        val dateState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
                        DatePickerDialog(
                            onDismissRequest = { showExclusionBatchDatePicker = false },
                            confirmButton = {
                                TextButton(onClick = {
                                    dateState.selectedDateMillis?.let { millis ->
                                        exclusionBatchDate = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).apply {
                                            timeZone = TimeZone.getTimeZone("UTC")
                                        }.format(Date(millis))
                                    }
                                    showExclusionBatchDatePicker = false
                                }) { Text("تأكيد") }
                            },
                            dismissButton = {
                                TextButton(onClick = { showExclusionBatchDatePicker = false }) { Text("إلغاء") }
                            }
                        ) { DatePicker(state = dateState) }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = exclusionBatchDate.isNotBlank(),
                    onClick = {
                        if (exclusionBatchNote.isBlank()) {
                            showExclusionNoteError = true
                            return@Button
                        }
                        val selected = pendingExcludeRows
                        pendingExcludeRows = emptyList()
                        showExclusionNoteError = false
                        onExcludeSelection(selected, exclusionBatchDate.trim(), exclusionBatchNote.trim())
                    }
                ) { Text("تأكيد النقل") }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    pendingExcludeRows = emptyList()
                    showExclusionNoteError = false
                }) { Text("إلغاء") }
            }
        )
    }

    val currentEditingRecord = editingRecord
    val currentEditingField = editingField
    if (currentEditingField != null &&
        (currentEditingRecord != null || editingVoucherId != null || editingCatalogItemId != null)
    ) {
        val dropdownOptions = when (currentEditingField) {
            "status" -> itemStatuses
            "subUnit" -> listOf("بدون وحدة") + subUnits
            "fuel" -> listOf("حسب الصنف", "بترول", "ديزل")
            else -> emptyList()
        }
        AlertDialog(
            onDismissRequest = {
                editingRecord = null
                editingVoucherId = null
                editingVoucherItemId = null
                editingCatalogItemId = null
                editingField = null
            },
            title = { Text("تعديل " + (columnTitles[currentEditingField] ?: "")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (dropdownOptions.isNotEmpty()) {
                        ExposedDropdownMenuBox(
                            expanded = editorDropdownExpanded,
                            onExpandedChange = { editorDropdownExpanded = !editorDropdownExpanded }
                        ) {
                            OutlinedTextField(
                                value = editorValue,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(columnTitles[currentEditingField] ?: "") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = editorDropdownExpanded) },
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = editorDropdownExpanded,
                                onDismissRequest = { editorDropdownExpanded = false }
                            ) {
                                dropdownOptions.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option) },
                                        onClick = {
                                            editorValue = option
                                            editorDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    } else if (currentEditingField == "date") {
                        var showStatusDatePicker by remember(currentEditingRecord?.id, editingVoucherItemId) { mutableStateOf(false) }
                        val initialDateMillis = remember(editorValue) {
                            runCatching {
                                SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).apply {
                                    isLenient = false
                                    timeZone = TimeZone.getTimeZone("UTC")
                                }.parse(editorValue)?.time
                            }.getOrNull() ?: System.currentTimeMillis()
                        }
                        OutlinedTextField(
                            value = editorValue,
                            onValueChange = { editorValue = it },
                            label = { Text(columnTitles[currentEditingField] ?: "") },
                            trailingIcon = {
                                IconButton(onClick = { showStatusDatePicker = true }) {
                                    Icon(Icons.Default.CalendarMonth, contentDescription = "اختيار التاريخ")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (showStatusDatePicker) {
                            val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialDateMillis)
                            DatePickerDialog(
                                onDismissRequest = { showStatusDatePicker = false },
                                confirmButton = {
                                    TextButton(onClick = {
                                        pickerState.selectedDateMillis?.let { millis ->
                                            editorValue = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).apply {
                                                timeZone = TimeZone.getTimeZone("UTC")
                                            }.format(Date(millis))
                                        }
                                        showStatusDatePicker = false
                                    }) { Text("تأكيد") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showStatusDatePicker = false }) { Text("إلغاء") }
                                }
                            ) { DatePicker(state = pickerState) }
                        }
                    } else {
                        OutlinedTextField(
                            value = editorValue,
                            onValueChange = {
                                editorValue = if (currentEditingField == "serial" || currentEditingField == "capacity") {
                                    it.filter { ch -> ch.isDigit() || ch == '.' }
                                } else it
                            },
                            label = { Text(columnTitles[currentEditingField] ?: "") },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (currentEditingField == "serial" || currentEditingField == "capacity") KeyboardType.Number else KeyboardType.Text
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    when {
                        currentEditingField == "item" && editingCatalogItemId != null -> {
                            if (editorValue.isNotBlank()) onEditItemName(editingCatalogItemId!!, editorValue.trim())
                        }
                        currentEditingRecord != null -> {
                            val updated = when (currentEditingField) {
                                "serial" -> currentEditingRecord.copy(serialNumber = editorValue.filter(Char::isDigit))
                                "subUnit" -> currentEditingRecord.copy(subUnit = if (editorValue == "بدون وحدة") "" else editorValue)
                                "status" -> currentEditingRecord.copy(status = editorValue)
                                "date" -> currentEditingRecord.copy(statusDate = editorValue)
                                "notes" -> currentEditingRecord.copy(notes = editorValue)
                                "fuel" -> currentEditingRecord.copy(fuelTypeOverride = if (editorValue == "حسب الصنف") "" else editorValue)
                                "capacity" -> currentEditingRecord.copy(fuelTankCapacityOverride = editorValue.toDoubleOrNull())
                                "receiver" -> currentEditingRecord.copy(receiverNameOverride = editorValue)
                                else -> currentEditingRecord
                            }
                            onDraftSerial(updated)
                        }
                        editingVoucherId != null && editingVoucherItemId != null -> {
                            onEditVoucherItemField(editingVoucherId!!, editingVoucherItemId!!, currentEditingField, editorValue)
                        }
                    }
                    editingRecord = null
                    editingVoucherId = null
                    editingVoucherItemId = null
                    editingCatalogItemId = null
                    editingField = null
                }) { Text("حفظ") }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    editingRecord = null
                    editingVoucherId = null
                    editingVoucherItemId = null
                    editingCatalogItemId = null
                    editingField = null
                }) { Text("إلغاء") }
            }
        )
    }
}


@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun WarehouseAmmunitionSpreadsheet(
    items: List<WarehouseItemStock>,
    groupedCounts: List<AmmunitionSubUnitCount>,
    warehouseId: Long,
    isExcluded: Boolean,
    configuredSubUnits: List<String>,
    columnSummaryItems: List<WarehouseItemStock> = items,
    modifier: Modifier = Modifier,
    verticalScrollState: androidx.compose.foundation.lazy.LazyListState,
    onAddItem: () -> Unit = {},
    canManageColumns: Boolean = true,
    canEditItemData: Boolean = true,
    canAddItems: Boolean = true,
    canDeleteItems: Boolean = true,
    canRestoreItems: Boolean = false,
    onDeleteItems: (List<WarehouseItemStock>) -> Unit = {},
    onRestoreItems: (List<WarehouseItemStock>) -> Unit = {},
    onLoadSubUnitRecords: (String, Boolean, (List<ItemUnitSerialRecord>) -> Unit) -> Unit = { _, _, loaded -> loaded(emptyList()) },
    onDeleteSubUnitColumn: (String, List<ItemUnitSerialRecord>, () -> Unit) -> Unit = { _, _, done -> done() },
    onUpdateCount: (WarehouseItemStock, String, Int, (Boolean) -> Unit) -> Unit = { _, _, _, onComplete -> onComplete(false) }
) {
    // Room has already aggregated every ammunition unit into one row per item/sub-unit.
    // No ItemUnitSerialRecord list is retained by this table while the user scrolls.
    val ammunitionCountsByItemAndSubUnit = remember(items, groupedCounts, isExcluded) {
        val visibleItemIds = items.mapTo(mutableSetOf()) { it.itemId }
        groupedCounts.asSequence()
            .filter { it.isExcluded == isExcluded && it.itemId in visibleItemIds }
            .associate { summary ->
                val subUnitKey = summary.subUnit.trim().takeUnless {
                    it.isBlank() || it.equals("بدون وحدة", ignoreCase = true)
                }.orEmpty()
                (summary.itemId to subUnitKey) to summary.totalCount
            }
    }
    val ammunitionTotalsBySubUnit = remember(ammunitionCountsByItemAndSubUnit) {
        val totals = mutableMapOf<String, Int>()
        ammunitionCountsByItemAndSubUnit.forEach { (key, count) ->
            totals[key.second] = (totals[key.second] ?: 0) + count
        }
        totals
    }
    val context = LocalContext.current
    val hiddenSubUnitsPreferences = remember(context, warehouseId, isExcluded) {
        context.getSharedPreferences("ammunition_hidden_columns", android.content.Context.MODE_PRIVATE)
    }
    val hiddenSubUnitsPreferenceKey = remember(warehouseId, isExcluded) {
        "warehouse_${warehouseId}_${if (isExcluded) "excluded" else "active"}"
    }
    var hiddenSubUnits by remember(hiddenSubUnitsPreferences, hiddenSubUnitsPreferenceKey) {
        mutableStateOf(
            hiddenSubUnitsPreferences.getStringSet(hiddenSubUnitsPreferenceKey, emptySet())
                .orEmpty().toSet()
        )
    }
    LaunchedEffect(hiddenSubUnitsPreferences, hiddenSubUnitsPreferenceKey, hiddenSubUnits) {
        hiddenSubUnitsPreferences.edit()
            .putStringSet(hiddenSubUnitsPreferenceKey, hiddenSubUnits.toSet())
            .apply()
    }
    val recordSubUnits = remember(groupedCounts, isExcluded) {
        groupedCounts.asSequence()
            .filter { it.isExcluded == isExcluded }
            .map { it.subUnit.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
            .toList()
    }
    val subUnits = remember(recordSubUnits, configuredSubUnits, hiddenSubUnits) {
        (configuredSubUnits.asSequence() + recordSubUnits.asSequence() + hiddenSubUnits.asSequence())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
            .toList()
            .ifEmpty { listOf("بدون وحدة") }
    }
    var sortAscending by remember { mutableStateOf(true) }
    val selectedAmmunitionItemIds = remember { mutableStateListOf<Long>() }
    var showAddSubUnitDialog by remember { mutableStateOf(false) }
    var selectedNewSubUnit by remember { mutableStateOf("") }
    var addSubUnitDropdownExpanded by remember { mutableStateOf(false) }
    var pendingSubUnitDeletion by remember { mutableStateOf<Pair<String, List<ItemUnitSerialRecord>>?>(null) }
    var isLoadingColumnRecords by remember { mutableStateOf(false) }
    var editingCount by remember { mutableStateOf<AmmunitionCountEdit?>(null) }
    var editingCountText by remember { mutableStateOf("") }
    var isSavingCount by remember { mutableStateOf(false) }

    val visibleSubUnits = subUnits.filterNot { it in hiddenSubUnits }
    val availableColumnOptions = remember(
        configuredSubUnits, recordSubUnits, hiddenSubUnits, visibleSubUnits
    ) {
        (configuredSubUnits.asSequence() + recordSubUnits.asSequence() + hiddenSubUnits.asSequence())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .filterNot { candidate -> visibleSubUnits.any { it.equals(candidate, ignoreCase = true) } }
            .sorted()
            .toList()
    }
    val cellWidths = remember(visibleSubUnits) { listOf(54.dp, 160.dp) + visibleSubUnits.map { 112.dp } }
    val orderedItems = remember(items, sortAscending) {
        items.distinctBy { it.itemId }.let { unique ->
            if (sortAscending) unique.sortedBy { it.itemName.lowercase(Locale.ROOT) }
            else unique.sortedByDescending { it.itemName.lowercase(Locale.ROOT) }
        }
    }
    val tableBorder = MaterialTheme.colorScheme.outlineVariant
    val headerFill = MaterialTheme.colorScheme.primaryContainer
    val totalFill = MaterialTheme.colorScheme.secondaryContainer

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = sortAscending,
                onClick = { sortAscending = !sortAscending },
                label = { Text(if (sortAscending) "تصاعدي ↑" else "تنازلي ↓", fontSize = 10.sp) },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canRestoreItems) OutlinedButton(
                enabled = selectedAmmunitionItemIds.isNotEmpty(),
                onClick = {
                    val selectedItems = orderedItems.filter { it.itemId in selectedAmmunitionItemIds }
                    selectedAmmunitionItemIds.clear()
                    onRestoreItems(selectedItems)
                },
                modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(3.dp))
                Text("إعادة للفعلي", fontSize = 10.sp, maxLines = 1)
            }
            if (canAddItems) OutlinedButton(
                onClick = onAddItem,
                modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(3.dp))
                Text("إضافة صنف", fontSize = 10.sp, maxLines = 1)
            }
            if (canDeleteItems) OutlinedButton(
                enabled = selectedAmmunitionItemIds.isNotEmpty(),
                onClick = {
                    val selectedItems = orderedItems.filter { it.itemId in selectedAmmunitionItemIds }
                    selectedAmmunitionItemIds.clear()
                    onDeleteItems(selectedItems)
                },
                modifier = Modifier.weight(1.15f).heightIn(min = 40.dp),
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    disabledContainerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                    disabledContentColor = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.45f)
                )
            ) {
                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(3.dp))
                Text("حذف المحدد", fontSize = 10.sp, maxLines = 1)
            }
            if (canManageColumns) OutlinedButton(
                enabled = availableColumnOptions.isNotEmpty(),
                onClick = {
                    selectedNewSubUnit = availableColumnOptions.firstOrNull().orEmpty()
                    showAddSubUnitDialog = true
                },
                modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(3.dp))
                Text("إضافة عمود", fontSize = 10.sp, maxLines = 1)
            }
            if (canManageColumns && visibleSubUnits.isNotEmpty()) {
                var removeMenuExpanded by remember { mutableStateOf(false) }
                Box(modifier = Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { removeMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("حذف عمود", fontSize = 10.sp, maxLines = 1)
                    }
                    DropdownMenu(
                        expanded = removeMenuExpanded,
                        onDismissRequest = { removeMenuExpanded = false }
                    ) {
                        visibleSubUnits.forEach { subUnit ->
                            DropdownMenuItem(
                                text = { Text(subUnit) },
                                onClick = {
                                    removeMenuExpanded = false
                                    isLoadingColumnRecords = true
                                    onLoadSubUnitRecords(subUnit, isExcluded) { columnRows ->
                                        isLoadingColumnRecords = false
                                        pendingSubUnitDeletion = subUnit to columnRows
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
        if (isLoadingColumnRecords) {
            Text(
                "جارٍ تحميل بيانات العمود...",
                modifier = Modifier.align(Alignment.Start),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (hiddenSubUnits.isNotEmpty()) {
            TextButton(
                onClick = { hiddenSubUnits = emptySet() },
                modifier = Modifier.align(Alignment.Start)
            ) { Text("إظهار الأعمدة المخفية", fontSize = 10.sp) }
        }
        Column(
            modifier = Modifier.horizontalScroll(rememberScrollState()).weight(1f)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf("م", "الصنف").plus(visibleSubUnits).forEachIndexed { index, title ->
                    Box(
                        modifier = Modifier.width(cellWidths[index]).heightIn(min = 42.dp)
                            .background(headerFill).border(1.dp, tableBorder).padding(6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            title,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            maxLines = 2
                        )
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                state = verticalScrollState
            ) {
                if (orderedItems.isEmpty()) {
                    item(key = "empty-ammunition-table") {
                        Row(
                            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier.width(cellWidths[0]).heightIn(min = 46.dp)
                                    .border(1.dp, tableBorder).padding(5.dp),
                                contentAlignment = Alignment.Center
                            ) { Text("—", fontSize = 10.sp) }
                            Box(
                                modifier = Modifier.width(cellWidths[1]).heightIn(min = 46.dp)
                                    .border(1.dp, tableBorder).padding(5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "لا توجد أصناف في هذه الفئة",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                            visibleSubUnits.forEach { _ ->
                                Box(
                                    modifier = Modifier.width(112.dp).heightIn(min = 46.dp)
                                        .border(1.dp, tableBorder).padding(5.dp),
                                    contentAlignment = Alignment.Center
                                ) { Text("—", fontSize = 10.sp) }
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = orderedItems,
                        key = { _, stock -> stock.itemId }
                    ) { index, stock ->
                        val selected = stock.itemId in selectedAmmunitionItemIds
                        Row(
                            modifier = Modifier.background(
                                if (selected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surface
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier.width(cellWidths[0]).heightIn(min = 38.dp)
                                    .border(1.dp, tableBorder).padding(4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    (index + 1).toString(),
                                    fontSize = 11.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                            Box(
                                modifier = Modifier.width(cellWidths[1]).heightIn(min = 38.dp)
                                    .border(1.dp, tableBorder)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            if (stock.itemId in selectedAmmunitionItemIds) {
                                                selectedAmmunitionItemIds.remove(stock.itemId)
                                            } else {
                                                selectedAmmunitionItemIds.add(stock.itemId)
                                            }
                                        }
                                    )
                                    .padding(6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    stock.itemName,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    maxLines = 2
                                )
                            }
                            visibleSubUnits.forEachIndexed { subIndex, subUnit ->
                                val normalizedSubUnit = subUnit.trim().takeUnless {
                                    it.isBlank() || it.equals("بدون وحدة", ignoreCase = true)
                                }.orEmpty()
                                val unitsForColumn =
                                    ammunitionCountsByItemAndSubUnit[stock.itemId to normalizedSubUnit] ?: 0
                                Box(
                                    modifier = Modifier.width(cellWidths[subIndex + 2]).heightIn(min = 38.dp)
                                        .border(1.dp, tableBorder)
                                        .clickable(enabled = !isExcluded && canEditItemData) {
                                            isSavingCount = false
                                            editingCount = AmmunitionCountEdit(
                                                stock = stock,
                                                subUnit = subUnit,
                                                currentCount = unitsForColumn
                                            )
                                            editingCountText = unitsForColumn.toString()
                                        }
                                        .padding(6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        unitsForColumn.toString(),
                                        fontSize = 11.sp,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        color = if (isExcluded) MaterialTheme.colorScheme.onSurfaceVariant
                                            else MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            item(key = "ammunition-total-row") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.width(cellWidths[0] + cellWidths[1]).heightIn(min = 40.dp)
                            .background(totalFill).border(1.dp, tableBorder).padding(6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("الإجمالي", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    visibleSubUnits.forEach { subUnit ->
                        val normalizedSubUnit = subUnit.trim().takeUnless {
                            it.isBlank() || it.equals("بدون وحدة", ignoreCase = true)
                        }.orEmpty()
                        val count = ammunitionTotalsBySubUnit[normalizedSubUnit] ?: 0
                        Box(
                            modifier = Modifier.width(112.dp).heightIn(min = 40.dp)
                                .background(totalFill).border(1.dp, tableBorder).padding(6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                count.toString(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
            }
            }
        }
    }
    pendingSubUnitDeletion?.let { (subUnit, columnRows) ->
        val countsByItem = columnRows.groupingBy { it.itemId }.eachCount()
        val quantitiesByItem = columnSummaryItems.mapNotNull { stock ->
            countsByItem[stock.itemId]?.takeIf { it > 0 }?.let { stock.itemName to it }
        }
        val details = if (quantitiesByItem.isEmpty()) {
            "لا توجد كميات حالية في هذا العمود. سيتم حذف العمود من العرض فقط."
        } else {
            "سيتم حذف الكميات التالية نهائياً وخفض أرصدة الأصناف بها:\n" +
                quantitiesByItem.joinToString("\n") { (name, quantity) -> "• $name: $quantity" } +
                "\n\nلن تعود هذه الكميات عند إعادة إضافة العمود بالاسم نفسه."
        }
        AlertDialog(
            onDismissRequest = { pendingSubUnitDeletion = null },
            title = { Text("تأكيد حذف عمود: $subUnit") },
            text = { Text(details) },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSubUnitColumn(subUnit, columnRows) {
                            hiddenSubUnits = hiddenSubUnits + subUnit
                            pendingSubUnitDeletion = null
                        }
                    }
                ) { Text("حذف العمود والكميات") }
            },
            dismissButton = { TextButton(onClick = { pendingSubUnitDeletion = null }) { Text("إلغاء") } }
        )
    }
    if (showAddSubUnitDialog) {
        AlertDialog(
            onDismissRequest = { showAddSubUnitDialog = false },
            title = { Text("إضافة عمود لوحدة فرعية محفوظة") },
            text = {
                if (availableColumnOptions.isEmpty()) {
                    Text("تمت إضافة جميع الوحدات الفرعية المحفوظة إلى الجدول بالفعل.")
                } else {
                    ExposedDropdownMenuBox(
                        expanded = addSubUnitDropdownExpanded,
                        onExpandedChange = { addSubUnitDropdownExpanded = !addSubUnitDropdownExpanded }
                    ) {
                        OutlinedTextField(
                            value = selectedNewSubUnit,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("اختر وحدة فرعية") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = addSubUnitDropdownExpanded) },
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = addSubUnitDropdownExpanded,
                            onDismissRequest = { addSubUnitDropdownExpanded = false }
                        ) {
                            availableColumnOptions.forEach { subUnit ->
                                DropdownMenuItem(
                                    text = { Text(subUnit) },
                                    onClick = {
                                        selectedNewSubUnit = subUnit
                                        addSubUnitDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = selectedNewSubUnit.isNotBlank() &&
                        availableColumnOptions.any { it.equals(selectedNewSubUnit, ignoreCase = true) },
                    onClick = {
                        hiddenSubUnits = hiddenSubUnits - selectedNewSubUnit
                        showAddSubUnitDialog = false
                    }
                ) { Text("إضافة العمود") }
            },
            dismissButton = {
                TextButton(onClick = { showAddSubUnitDialog = false }) { Text("إلغاء") }
            }
        )
    }
    editingCount?.let { edit ->
        val parsedCount = editingCountText.toIntOrNull()
        AlertDialog(
            onDismissRequest = { if (!isSavingCount) editingCount = null },
            title = { Text("تعديل عدد ${edit.subUnit} — ${edit.stock.itemName}") },
            text = {
                OutlinedTextField(
                    value = editingCountText,
                    onValueChange = { editingCountText = normalizeWarehouseCountDigits(it).filter(Char::isDigit) },
                    label = { Text("العدد") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    enabled = !isSavingCount,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = parsedCount != null && parsedCount >= 0 && !isSavingCount,
                    onClick = {
                        val count = editingCountText.toIntOrNull() ?: return@Button
                        isSavingCount = true
                        onUpdateCount(edit.stock, edit.subUnit, count) { success ->
                            isSavingCount = false
                            if (success) editingCount = null
                        }
                    }
                ) { Text(if (isSavingCount) "جارٍ الحفظ..." else "حفظ العدد") }
            },
            dismissButton = {
                TextButton(
                    enabled = !isSavingCount,
                    onClick = { editingCount = null }
                ) { Text("إلغاء") }
            }
        )
    }
}

/**
 * Warehouse Item Card with expandable last 3 operations, edit button, unit repetition button, and delete button
 */
@Composable
private fun WarehouseItemCard(
    itemStock: WarehouseItemStock,
    warehouseId: Long,
    isExcluded: Boolean = false,
    allVouchers: List<VoucherWithItems>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSerialTracking: () -> Unit
) {
    var isExpanded by remember { mutableStateOf(false) }

    val isOutOfStock = !isExcluded && itemStock.isOutOfStock
    val isLowStock = !isExcluded && itemStock.isLowStock

    val badgeColor = when {
        isExcluded -> InfoBlue
        isOutOfStock -> DangerRed
        isLowStock -> WarningOrange
        else -> SuccessGreen
    }

    val badgeText = when {
        isExcluded -> "مستبعد"
        isOutOfStock -> "نفدت الكمية"
        isLowStock -> "بحاجة طلب"
        else -> "متوفر"
    }

    // Retrieve last 3 operations for this item in this warehouse
    val last3Operations = remember(allVouchers, warehouseId, itemStock.itemId) {
        val matches = mutableListOf<Triple<String, Double, VoucherWithItems>>()
        for (vWithItems in allVouchers) {
            val v = vWithItems.voucher
            val isRelWarehouse = v.sourceWarehouseId == warehouseId || v.destinationWarehouseId == warehouseId
            if (isRelWarehouse) {
                val line = vWithItems.items.find { it.itemId == itemStock.itemId }
                if (line != null) {
                    val opType = when (v.voucherType) {
                        VoucherType.INWARD -> "توريد وارد"
                        VoucherType.TRANSFER -> if (v.destinationWarehouseId == warehouseId) "تحويل مستلم (+)" else "تحويل صادر (-)"
                        VoucherType.DISBURSEMENT -> "صرف لجهة مستفيدة"
                    }
                    matches.add(Triple(opType, line.quantity, vWithItems))
                }
            }
        }
        matches.sortedByDescending { it.third.voucher.date }.take(3)
    }

    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { isExpanded = !isExpanded }
            .testTag("warehouse_item_card_${itemStock.itemId}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = badgeColor.copy(alpha = 0.15f),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isOutOfStock || isLowStock) Icons.Default.Warning else Icons.Default.Inventory2,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = itemStock.itemName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = badgeColor.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = badgeText,
                                    color = badgeColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            if (itemStock.hasMediumUnit && itemStock.mediumUnit.isNotBlank()) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "(1 ${itemStock.packageUnit} = ${itemStock.mediumUnitsPerLarge.toInt()} ${itemStock.mediumUnit} • ${itemStock.smallUnitsPerMedium.toInt()} ${itemStock.itemUnit}/${itemStock.mediumUnit})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (itemStock.unitsPerPackage > 1.0) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "(${itemStock.unitsPerPackage.toInt()} ${itemStock.itemUnit} لكل ${itemStock.packageUnit})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!isExcluded) {
                        IconButton(onClick = onEdit) {
                            Icon(Icons.Default.Edit, contentDescription = "تعديل بيانات الصنف ورصيد المخزن", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = if (isExcluded) "حذف من المستبعدات فقط" else "حذف نهائي من المخزن",
                            tint = DangerRed
                        )
                    }
                    IconButton(onClick = { isExpanded = !isExpanded }) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "عرض آخر العمليات",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Stock Details
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .padding(8.dp),
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (isExcluded) "عدد الوحدات المستبعدة" else "الرصيد الفعلي",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val totalInt = itemStock.currentStock.toInt()
                    val formattedQty = if (itemStock.hasMediumUnit && itemStock.mediumUnit.isNotBlank() && itemStock.unitsPerPackage > 1.0 && totalInt > 0) {
                        val largePer = itemStock.unitsPerPackage.toInt().coerceAtLeast(1)
                        val medPer = itemStock.smallUnitsPerMedium.toInt().coerceAtLeast(1)
                        val boxes = totalInt / largePer
                        val rem = totalInt % largePer
                        val packs = rem / medPer
                        val pieces = rem % medPer
                        val parts = buildList {
                            if (boxes > 0) add("$boxes ${itemStock.packageUnit}")
                            if (packs > 0) add("$packs ${itemStock.mediumUnit}")
                            if (pieces > 0) add("$pieces ${itemStock.itemUnit}")
                        }
                        if (parts.isEmpty() || (parts.size == 1 && boxes == 0 && packs == 0)) {
                            "$totalInt ${itemStock.itemUnit}"
                        } else {
                            "${parts.joinToString(" + ")} ($totalInt ${itemStock.itemUnit})"
                        }
                    } else if (itemStock.unitsPerPackage > 1.0 && itemStock.currentStock >= itemStock.unitsPerPackage) {
                        val boxes = (itemStock.currentStock / itemStock.unitsPerPackage).toInt()
                        val remPieces = (itemStock.currentStock % itemStock.unitsPerPackage).toInt()
                        if (remPieces > 0) "$boxes ${itemStock.packageUnit} + $remPieces ${itemStock.itemUnit}"
                        else "$boxes ${itemStock.packageUnit} ($totalInt ${itemStock.itemUnit})"
                    } else {
                        "$totalInt ${itemStock.itemUnit}"
                    }
                    Text(formattedQty, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = badgeColor)
                }

                if (!isExcluded) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("حد إعادة الطلب", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${itemStock.minStockLevel.toInt()} ${itemStock.itemUnit}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("سعر الوحدة", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("%.2f $".format(itemStock.purchasePrice), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }

            // Expandable Last 3 Operations Section
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "تفاصيل آخر 3 عمليات لهذا الصنف في هذا المخزن:",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    if (last3Operations.isEmpty()) {
                        Text(
                            text = "لا توجد عمليات سابقة مسجلة لهذا الصنف في هذا المخزن.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        last3Operations.forEachIndexed { idx, op ->
                            val v = op.third.voucher
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "${idx + 1}. ${op.first} (${v.voucherNumber})",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val partyText = when (v.voucherType) {
                                        VoucherType.INWARD -> "المورد: ${v.supplierName.ifBlank { "غير محدد" }}"
                                        VoucherType.DISBURSEMENT -> "الجهة: ${v.beneficiaryName.ifBlank { "غير محددة" }}"
                                        VoucherType.TRANSFER -> "القائم بالتحويل: ${v.disburserName.ifBlank { "أمين المخزن" }}"
                                    }
                                    Text(
                                        text = "$partyText | ${dateFormat.format(Date(v.date))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${op.second.toInt()} ${itemStock.itemUnit}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (v.voucherType == VoucherType.INWARD) SuccessGreen else WarningOrange
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddItemToWarehouseDialog(
    catalogItems: List<Item>,
    onDismiss: () -> Unit,
    onAdd: (Long, Double) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var selectedItem by remember { mutableStateOf(catalogItems.firstOrNull()) }
    var quantityText by remember { mutableStateOf("1") }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إضافة صنف داخل المخزن", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            if (catalogItems.isEmpty()) {
                Text(
                    text = "لا توجد أصناف متاحة للإضافة أو التكرار في هذه الفئة.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ExposedDropdownMenuBox(
                        expanded = expanded,
                        onExpandedChange = { expanded = !expanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = selectedItem?.name ?: "اختر الصنف من القائمة",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("اختر الصنف *") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            for (itm in catalogItems) {
                                DropdownMenuItem(
                                    text = { Text("${itm.name} (${itm.unit})") },
                                    onClick = {
                                        selectedItem = itm
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = quantityText,
                        onValueChange = {
                            quantityText = it.filter { char -> char.isDigit() }
                            error = ""
                        },
                        label = { Text("الكمية (${selectedItem?.unit ?: "حبة"}) *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    if (error.isNotBlank()) {
                        Text(error, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (catalogItems.isNotEmpty()) {
                Button(
                    onClick = {
                        val itm = selectedItem
                        if (itm == null) {
                            error = "يرجى اختيار صنف"
                            return@Button
                        }
                        val qty = quantityText.toDoubleOrNull() ?: 0.0
                        if (qty <= 0) {
                            error = "يرجى إدخال كمية صحيحة أكبر من صفر"
                            return@Button
                        }
                        onAdd(itm.id, qty)
                    }
                ) {
                    Text("إضافة للمخزن")
                }
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

@Composable
private fun AdjustStockQuantityDialog(
    itemStock: WarehouseItemStock,
    onDismiss: () -> Unit,
    onConfirm: (Double, Double, String) -> Unit
) {
    var newQtyText by remember(itemStock.warehouseId, itemStock.itemId) {
        mutableStateOf(itemStock.currentStock.toInt().toString())
    }
    var customMinStockText by remember(itemStock.warehouseId, itemStock.itemId) {
        mutableStateOf(itemStock.minStockLevel.toInt().toString())
    }
    var reasonNote by remember(itemStock.warehouseId, itemStock.itemId) { mutableStateOf("") }
    var error by remember(itemStock.warehouseId, itemStock.itemId) { mutableStateOf("") }

    val currentQty = itemStock.currentStock.toInt()
    val enteredQty = newQtyText.toIntOrNull() ?: currentQty
    val isStockChanged = enteredQty.toDouble() != itemStock.currentStock

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "تعديل بيانات ورصيد: ${itemStock.itemName}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "الرصيد الفعلي الحالي: ${itemStock.currentStock.toInt()} ${itemStock.itemUnit}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = newQtyText,
                    onValueChange = {
                        newQtyText = it.filter(Char::isDigit)
                        error = ""
                    },
                    label = { Text("الكمية الفعلية الجديدة *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = customMinStockText,
                    onValueChange = {
                        customMinStockText = it.filter(Char::isDigit)
                        error = ""
                    },
                    label = { Text("حد إعادة الطلب الخاص بالمخزن *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = reasonNote,
                    onValueChange = {
                        reasonNote = it
                        error = ""
                    },
                    label = {
                        Text(
                            if (isStockChanged) "سبب تعديل المخزون (إجباري) *"
                            else "سبب التعديل / ملاحظات (اختياري)"
                        )
                    },
                    placeholder = {
                        Text(
                            if (isStockChanged) "مثال: تسوية جردية، تصحيح إدخال سابق، تلف..."
                            else "ملاحظات إضافية..."
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    isError = error.isNotBlank()
                )
                if (error.isNotBlank()) {
                    Text(error, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val qty = newQtyText.toDoubleOrNull()
                    if (qty == null || qty < 0.0) {
                        error = "يرجى إدخال كمية صحيحة"
                        return@Button
                    }
                    val minStock = customMinStockText.toDoubleOrNull()
                    if (minStock == null || minStock < 0.0) {
                        error = "يرجى إدخال حد إعادة طلب صحيح"
                        return@Button
                    }
                    if (itemStock.hasSerialNumbers && qty + 0.0001 < itemStock.currentStock) {
                        error = "لا يمكن تقليل رصيد الصنف الذي يحتوي على أرقام تسلسلية. احذف الوحدات المحددة من شاشة الترقيم أولاً."
                        return@Button
                    }
                    if (isStockChanged && reasonNote.isBlank()) {
                        error = "إضافة سبب تعديل المخزون إجباري عند تعديل كمية الرصيد!"
                        return@Button
                    }
                    val finalReason = if (reasonNote.isBlank()) "تعديل حد إعادة الطلب" else reasonNote.trim()
                    onConfirm(qty, minStock, finalReason)
                }
            ) {
                Text("تأكيد التعديل")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

/**
 * Warehouse Report Export Dialog:
 * Supports:
 * - Summary Quantity report or Detailed serial/unit report
 * - Column selection & hiding
 * - Alphabetical ordering
 * - Multi-selection of items and statuses
 * - Direct preview, export PDF, export Excel
 */
/**
 * Warehouse Report Export Dialog:
 * Supports:
 * - Summary Quantity report or Detailed serial/unit report
 * - Eliminates warehouse column from report
 * - Custom columns & renaming: "رقم الصنف" after "اسم الصنف", "حالة الصنف", "الملاحظات"
 * - Multi-selection of items
 * - All saved statuses in status filter
 * - Live preview table right inside the modal
 * - Direct preview, export PDF, export Excel
 */
@Composable
private fun WarehouseReportExportDialog(
    warehouse: Warehouse,
    itemsInWarehouse: List<WarehouseItemStock>,
    itemCategoryById: Map<Long, String>,
    appUserName: String,
    orgName: String,
    viewModel: InventoryViewModel,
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
                    error.localizedMessage ?: "تعذر إنشاء التقرير",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                isGeneratingReport = false
            }
        }
    }
    var reportHeaderSettings by remember(context) {
        mutableStateOf(ReportHeaderSettingsStore.load(context))
    }

    var reportMode by remember { mutableStateOf("SUMMARY") } // "SUMMARY" or "DETAILED"
    var reportSortKey by remember { mutableStateOf("itemName") }
    var reportSortAscending by remember { mutableStateOf(true) }

    // Multi-selected item IDs and categories
    val selectedItemIds = remember { mutableStateListOf<Long>() }
    val selectedCategories = remember { mutableStateListOf<String>() }
    val availableCategories = remember(itemCategoryById, itemsInWarehouse) {
        itemsInWarehouse.map { item -> itemCategoryById[item.itemId]?.ifBlank { "عام" } ?: "عام" }
            .distinct().sorted()
    }

    // Multi-selected statuses for detailed mode
    val selectedStatuses = remember { mutableStateListOf<String>() }

    var allSerialsList by remember { mutableStateOf<List<ItemUnitSerialRecord>>(emptyList()) }

    LaunchedEffect(warehouse.id) {
        // Detailed inventory reports intentionally exclude ammunition. Fetch only the
        // serial rows needed by detailed non-ammunition templates.
        allSerialsList = viewModel.getNonAmmunitionSerialsForWarehouse(warehouse.id)
    }

    val allAvailableStatuses = remember(allSerialsList) {
        val base = listOf("موجود", "مفقود", "مدمر", "عاطل")
        val fromSerials = allSerialsList.map { it.status }
        (base + fromSerials).filter { it.isNotBlank() }.distinct()
    }

    // Columns selection for summary mode (Warehouse column eliminated)
    val showItemName = remember { mutableStateOf(true) }
    val showUnit = remember { mutableStateOf(true) }
    val showStock = remember { mutableStateOf(true) }
    val showMinStock = remember { mutableStateOf(true) }
    val showPrice = remember { mutableStateOf(true) }
    val showTotalValue = remember { mutableStateOf(true) }

    // Columns selection for detailed mode (Warehouse column eliminated)
    val showItemNameDetailed = remember { mutableStateOf(true) }
    val showSerialNumDetailed = remember { mutableStateOf(true) } // "رقم الصنف"
    val showStatusDetailed = remember { mutableStateOf(true) } // "حالة الصنف"
    val showNotesDetailed = remember { mutableStateOf(true) } // "الملاحظات"

    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()) }
    val dateStr = dateFormat.format(Date())

    val sortedItems = remember(itemsInWarehouse) {
        itemsInWarehouse.sortedBy { it.itemName.lowercase(Locale.getDefault()) }
    }

    val activeItems = remember(sortedItems, selectedItemIds.toList(), selectedCategories.toList(), itemCategoryById) {
        sortedItems.filter { item ->
            (selectedItemIds.isEmpty() || item.itemId in selectedItemIds) &&
                (selectedCategories.isEmpty() || (itemCategoryById[item.itemId] ?: "عام") in selectedCategories)
        }
    }

    // Prepare table rows based on mode and filters
    val rowsData = remember(reportMode, activeItems, selectedStatuses.toList(), allSerialsList) {
        if (reportMode == "SUMMARY") {
            activeItems.map { itm ->
                ReportGenerator.ReportRowData(
                    voucherNumber = "-",
                    warehouseName = warehouse.name,
                    itemName = itm.itemName,
                    itemUnit = itm.itemUnit,
                    beneficiaryName = "-",
                    receiverName = "-",
                    disburserName = "-",
                    voucherDate = dateStr,
                    quantity = itm.currentStock,
                    totalQuantity = itm.currentStock,
                    minStockLevel = itm.minStockLevel,
                    unitPrice = itm.purchasePrice,
                    totalValue = itm.currentStock * itm.purchasePrice
                )
            }
        } else {
            val rows = mutableListOf<ReportGenerator.ReportRowData>()
            val detailedItems = activeItems.filterNot { item ->
                isAmmunitionWarehouseCategory(itemCategoryById[item.itemId] ?: item.category)
            }
            val serialsMap = allSerialsList.groupBy { it.itemId }

            detailedItems.forEach { itm ->
                val itemSerials = serialsMap[itm.itemId].orEmpty()
                if (itemSerials.isEmpty()) {
                    // Do not synthesize one UI row per stock unit when there are no
                    // physical serial records. A large ammunition/general balance could
                    // otherwise allocate tens of thousands of report rows at once.
                    val status = "موجود"
                    if (selectedStatuses.isEmpty() || selectedStatuses.contains(status)) {
                        rows.add(
                            ReportGenerator.ReportRowData(
                                voucherNumber = "-",
                                warehouseName = warehouse.name,
                                itemName = itm.itemName,
                                itemUnit = itm.itemUnit,
                                beneficiaryName = status,
                                receiverName = "-",
                                disburserName = "-",
                                voucherDate = dateStr,
                                quantity = itm.currentStock,
                                totalQuantity = itm.currentStock,
                                minStockLevel = 0.0,
                                unitPrice = itm.purchasePrice,
                                totalValue = itm.currentStock * itm.purchasePrice
                            )
                        )
                    }
                } else {
                    itemSerials.forEach { rec ->
                        val status = rec.status.ifBlank { "موجود" }
                        if (selectedStatuses.isEmpty() || selectedStatuses.contains(status)) {
                            rows.add(
                                ReportGenerator.ReportRowData(
                                    voucherNumber = rec.serialNumber,
                                    warehouseName = warehouse.name,
                                    itemName = itm.itemName,
                                    itemUnit = itm.itemUnit,
                                    beneficiaryName = status, // maps to "حالة الصنف"
                                    receiverName = rec.notes, // maps to "الملاحظات"
                                    disburserName = "-",
                                    voucherDate = dateStr,
                                    quantity = 1.0,
                                    totalQuantity = 1.0,
                                    minStockLevel = 0.0,
                                    unitPrice = itm.purchasePrice,
                                    totalValue = itm.purchasePrice
                                )
                            )
                        }
                    }
                }
            }
            rows
        }
    }

    val sortedReportRows = remember(rowsData, reportSortKey, reportSortAscending) {
        rowsData.sortedWith(Comparator { left, right ->
            val comparison = when (reportSortKey) {
                "serialNumber" -> left.voucherNumber.compareTo(right.voucherNumber, ignoreCase = true)
                "status" -> left.beneficiaryName.compareTo(right.beneficiaryName, ignoreCase = true)
                else -> left.itemName.compareTo(right.itemName, ignoreCase = true)
            }
            if (reportSortAscending) comparison else -comparison
        })
    }

    val summarySelectedColumns = remember(
        showItemName.value, showUnit.value, showStock.value,
        showMinStock.value, showPrice.value, showTotalValue.value
    ) {
        mutableSetOf(ReportGenerator.ReportColumn.SERIAL).apply {
            if (showItemName.value) add(ReportGenerator.ReportColumn.ITEM_NAME)
            if (showUnit.value) add(ReportGenerator.ReportColumn.ITEM_UNIT)
            if (showStock.value) add(ReportGenerator.ReportColumn.TOTAL_QUANTITY)
            if (showMinStock.value) add(ReportGenerator.ReportColumn.MIN_STOCK)
            if (showPrice.value) add(ReportGenerator.ReportColumn.PURCHASE_PRICE)
            if (showTotalValue.value) add(ReportGenerator.ReportColumn.TOTAL_VALUE)
        }
    }

    val detailedSelectedColumns = remember(
        showItemNameDetailed.value, showSerialNumDetailed.value,
        showStatusDetailed.value, showNotesDetailed.value
    ) {
        mutableSetOf(ReportGenerator.ReportColumn.SERIAL).apply {
            if (showItemNameDetailed.value) add(ReportGenerator.ReportColumn.ITEM_NAME)
            if (showSerialNumDetailed.value) add(ReportGenerator.ReportColumn.VOUCHER_NUMBER)
            if (showStatusDetailed.value) add(ReportGenerator.ReportColumn.BENEFICIARY)
            if (showNotesDetailed.value) add(ReportGenerator.ReportColumn.RECEIVER)
        }
    }

    val detailedColumnOrder = listOf(
        ReportGenerator.ReportColumn.SERIAL,
        ReportGenerator.ReportColumn.ITEM_NAME,
        ReportGenerator.ReportColumn.VOUCHER_NUMBER,
        ReportGenerator.ReportColumn.BENEFICIARY,
        ReportGenerator.ReportColumn.RECEIVER
    )

    val detailedCustomTitles = mapOf(
        ReportGenerator.ReportColumn.VOUCHER_NUMBER to "رقم الصنف",
        ReportGenerator.ReportColumn.BENEFICIARY to "حالة الصنف",
        ReportGenerator.ReportColumn.RECEIVER to "الملاحظات"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "تصدير ومعاينة تقرير مخزن: ${warehouse.name}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val liveReportTitle = if (reportMode == "SUMMARY") {
                    "تقرير ملخص مخزون: ${warehouse.name}"
                } else {
                    "تقرير تفصيلي لوحدات مخزن: ${warehouse.name}"
                }
                ReportHeaderSettingsEditor(
                    settings = reportHeaderSettings,
                    onSettingsChange = { reportHeaderSettings = it },
                    organizationName = orgName,
                    reportTitle = liveReportTitle,
                )

                // Report Mode Tabs
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = reportMode == "SUMMARY",
                        onClick = { reportMode = "SUMMARY" },
                        label = { Text("تقرير ملخص بالكميات") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = reportMode == "DETAILED",
                        onClick = { reportMode = "DETAILED" },
                        label = { Text("تقرير تفصيلي أرقام") },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Multi-Item Filter Section
                Text("تصفية الأصناف (اختياري - افتراضياً الكل):", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val allItemsSelected = selectedItemIds.isEmpty()
                    FilterChip(
                        selected = allItemsSelected,
                        onClick = { selectedItemIds.clear() },
                        label = { Text("جميع الأصناف (${sortedItems.size})", fontSize = 11.sp) }
                    )
                    for (itm in sortedItems) {
                        val isSelected = selectedItemIds.contains(itm.itemId)
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                if (isSelected) selectedItemIds.remove(itm.itemId)
                                else selectedItemIds.add(itm.itemId)
                            },
                            label = { Text(itm.itemName, fontSize = 11.sp) }
                        )
                    }
                }

                // Multi-category filter for the warehouse report.
                Text("تصفية حسب الفئة (يمكن اختيار أكثر من فئة):", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedCategories.isEmpty(),
                        onClick = { selectedCategories.clear() },
                        label = { Text("جميع الفئات", fontSize = 10.sp) }
                    )
                    availableCategories.forEach { category ->
                        val selected = category in selectedCategories
                        FilterChip(
                            selected = selected,
                            onClick = {
                                if (selected) selectedCategories.remove(category)
                                else selectedCategories.add(category)
                            },
                            label = { Text(category, fontSize = 10.sp) }
                        )
                    }
                }

                // Columns Customization Checkboxes
                Text("تخصيص أعمدة التقرير:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                if (reportMode == "SUMMARY") {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showItemName.value, onCheckedChange = { showItemName.value = it })
                            Text("اسم الصنف", style = MaterialTheme.typography.labelSmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showUnit.value, onCheckedChange = { showUnit.value = it })
                            Text("الوحدة", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showStock.value, onCheckedChange = { showStock.value = it })
                            Text("الرصيد المتوفر", style = MaterialTheme.typography.labelSmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showMinStock.value, onCheckedChange = { showMinStock.value = it })
                            Text("حد الطلب", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showPrice.value, onCheckedChange = { showPrice.value = it })
                            Text("سعر الوحدة", style = MaterialTheme.typography.labelSmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showTotalValue.value, onCheckedChange = { showTotalValue.value = it })
                            Text("إجمالي القيمة", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showItemNameDetailed.value, onCheckedChange = { showItemNameDetailed.value = it })
                            Text("اسم الصنف", style = MaterialTheme.typography.labelSmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showSerialNumDetailed.value, onCheckedChange = { showSerialNumDetailed.value = it })
                            Text("رقم الصنف", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showStatusDetailed.value, onCheckedChange = { showStatusDetailed.value = it })
                            Text("حالة الصنف", style = MaterialTheme.typography.labelSmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(checked = showNotesDetailed.value, onCheckedChange = { showNotesDetailed.value = it })
                            Text("الملاحظات", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    // Status filter for detailed mode with ALL saved statuses
                    Text("تصفية بحسب الحالة (اختياري):", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val allStSelected = selectedStatuses.isEmpty()
                        FilterChip(
                            selected = allStSelected,
                            onClick = { selectedStatuses.clear() },
                            label = { Text("جميع الحالات", fontSize = 10.sp) }
                        )
                        for (st in allAvailableStatuses) {
                            val isStSelected = selectedStatuses.contains(st)
                            FilterChip(
                                selected = isStSelected,
                                onClick = {
                                    if (isStSelected) selectedStatuses.remove(st)
                                    else selectedStatuses.add(st)
                                },
                                label = { Text(st, fontSize = 10.sp) }
                            )
                        }
                    }
                }

                Text("ترتيب التقرير حسب:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = reportSortKey == "itemName",
                        onClick = { reportSortKey = "itemName" },
                        label = { Text("اسم الصنف", fontSize = 10.sp) }
                    )
                    FilterChip(
                        selected = reportSortKey == "serialNumber",
                        onClick = { reportSortKey = "serialNumber" },
                        label = { Text("رقم الصنف", fontSize = 10.sp) }
                    )
                    FilterChip(
                        selected = reportSortKey == "status",
                        onClick = { reportSortKey = "status" },
                        label = { Text("الحالة", fontSize = 10.sp) }
                    )
                    FilterChip(
                        selected = reportSortAscending,
                        onClick = { reportSortAscending = !reportSortAscending },
                        label = { Text(if (reportSortAscending) "تصاعدي ↑" else "تنازلي ↓", fontSize = 10.sp) }
                    )
                }

                // Live Preview Table inside modal dialog
                Text(
                    text = "معاينة الجدول (${rowsData.size} سجل):",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                            .horizontalScroll(rememberScrollState())
                            .verticalScroll(rememberScrollState())
                    ) {
                        // Header Row
                        Row(
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                                .padding(vertical = 4.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("م", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(26.dp))
                            Text("اسم الصنف", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(130.dp))
                            if (reportMode == "SUMMARY") {
                                if (showUnit.value) Text("الوحدة", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(50.dp))
                                if (showStock.value) Text("الرصيد", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(55.dp))
                                if (showMinStock.value) Text("حد الطلب", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(55.dp))
                                if (showPrice.value) Text("السعر", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(60.dp))
                                if (showTotalValue.value) Text("الإجمالي", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(65.dp))
                            } else {
                                if (showSerialNumDetailed.value) Text("رقم الصنف", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(80.dp))
                                if (showStatusDetailed.value) Text("حالة الصنف", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(70.dp))
                                if (showNotesDetailed.value) Text("الملاحظات", fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = Modifier.width(100.dp))
                            }
                        }

                        // Data Rows
                        sortedReportRows.forEachIndexed { idx, r ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${idx + 1}", fontSize = 9.sp, modifier = Modifier.width(26.dp))
                                Text(r.itemName, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(130.dp), softWrap = true)
                                if (reportMode == "SUMMARY") {
                                    if (showUnit.value) Text(r.itemUnit, fontSize = 9.sp, modifier = Modifier.width(50.dp))
                                    if (showStock.value) Text("%.0f".format(r.quantity), fontSize = 9.sp, modifier = Modifier.width(55.dp))
                                    if (showMinStock.value) Text("%.0f".format(r.minStockLevel), fontSize = 9.sp, modifier = Modifier.width(55.dp))
                                    if (showPrice.value) Text("%.1f".format(r.unitPrice), fontSize = 9.sp, modifier = Modifier.width(60.dp))
                                    if (showTotalValue.value) Text("%.1f".format(r.totalValue), fontSize = 9.sp, modifier = Modifier.width(65.dp))
                                } else {
                                    if (showSerialNumDetailed.value) Text(r.voucherNumber, fontSize = 9.sp, modifier = Modifier.width(80.dp))
                                    if (showStatusDetailed.value) Text(r.beneficiaryName, fontSize = 9.sp, modifier = Modifier.width(70.dp))
                                    if (showNotesDetailed.value) Text(r.receiverName.ifBlank { "-" }, fontSize = 9.sp, modifier = Modifier.width(100.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val title = if (reportMode == "SUMMARY") "تقرير ملخص مخزون: ${warehouse.name}" else "تقرير تفصيلي لوحدات مخزن: ${warehouse.name}"
            val activeCols = if (reportMode == "SUMMARY") summarySelectedColumns else detailedSelectedColumns
            val activeOrder = if (reportMode == "SUMMARY") null else detailedColumnOrder
            val customTitles = if (reportMode == "SUMMARY") emptyMap() else detailedCustomTitles

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = {
                        val exportRows = sortedReportRows.toList()
                        val exportColumns = activeCols.toSet()
                        val exportTitles = customTitles.toMap()
                        val exportOrder = activeOrder?.toList()
                        val exportHeader = reportHeaderSettings
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generatePdf(
                                    context = context,
                                    title = title,
                                    warehouseName = warehouse.name,
                                    appUserName = appUserName,
                                    orgName = orgName,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    columnOrder = exportOrder,
                                    headerSettings = exportHeader
                                )
                            },
                            onCreated = { pdf ->
                                ReportGenerator.viewFile(context, pdf, "application/pdf")
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) { Text("معاينة", fontSize = 11.sp) }

                Button(
                    onClick = {
                        val exportRows = sortedReportRows.toList()
                        val exportColumns = activeCols.toSet()
                        val exportTitles = customTitles.toMap()
                        val exportOrder = activeOrder?.toList()
                        val exportHeader = reportHeaderSettings
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generatePdf(
                                    context = context,
                                    title = title,
                                    warehouseName = warehouse.name,
                                    appUserName = appUserName,
                                    orgName = orgName,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    columnOrder = exportOrder,
                                    headerSettings = exportHeader
                                )
                            },
                            onCreated = { pdf ->
                                ReportGenerator.shareFile(context, pdf, "application/pdf", "مشاركة تقرير المخزن PDF")
                                onDismiss()
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                ) { Text("PDF", fontSize = 11.sp) }

                Button(
                    onClick = {
                        val exportRows = sortedReportRows.toList()
                        val exportColumns = activeCols.toSet()
                        val exportTitles = customTitles.toMap()
                        val exportOrder = activeOrder?.toList()
                        val exportHeader = reportHeaderSettings
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generateExcel(
                                    context = context,
                                    title = title,
                                    warehouseName = warehouse.name,
                                    appUserName = appUserName,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    columnOrder = exportOrder,
                                    orgName = orgName,
                                    headerSettings = exportHeader
                                )
                            },
                            onCreated = { excel ->
                                ReportGenerator.shareFile(context, excel, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "مشاركة تقرير المخزن Excel")
                                onDismiss()
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen)
                ) { Text("Excel", fontSize = 11.sp) }
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}
