package com.example.ui.screens

import android.widget.Toast
import com.example.util.makeCenteredToast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import com.google.firebase.auth.FirebaseAuth
import com.example.data.preferences.SavedReportTemplate
import com.example.data.repository.StockSnapshot
import com.example.ui.theme.DangerRed
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningOrange
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.ReportGenerator
import com.example.util.ExcelWorkbookWriter
import com.example.util.PersonnelReportGenerator
import com.example.util.ReportHeaderSettingsStore
import com.example.ui.components.ReportHeaderSettingsEditor
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun normalizeReportStatusKey(value: String): String =
    value.trim()
        .replace("ـ", "")
        .filterNot { it in '\u064B'..'\u065F' || it == '\u0670' || it == '\u200E' || it == '\u200F' }
        .replace(Regex("\\s+"), " ")

internal fun reportStatusMatches(actual: String, selected: String): Boolean =
    normalizeReportStatusKey(actual).equals(normalizeReportStatusKey(selected), ignoreCase = true)

internal fun countReportRowsForStatus(actualStatuses: Iterable<String>, selectedStatus: String): Int =
    actualStatuses.count { reportStatusMatches(it, selectedStatus) }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReportsScreen(
    viewModel: InventoryViewModel,
    snapshot: StockSnapshot?,
    initialPersonnelTab: Boolean = false,
    onOpenPersonnelReports: () -> Unit = {},
    onShowInventoryReports: () -> Unit = {}
) {
    val context = LocalContext.current
    val reportScope = rememberCoroutineScope()
    val appUserName by viewModel.userName.collectAsState()
    val orgName by viewModel.orgName.collectAsState()
    var reportHeaderSettings by remember(context) {
        mutableStateOf(ReportHeaderSettingsStore.load(context))
    }
    val suppliers by viewModel.suppliers.collectAsState()
    val parties by viewModel.parties.collectAsState()
    val beneficiaries by viewModel.beneficiaries.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val itemStatuses by viewModel.itemStatuses.collectAsState()
    val serialSubUnits by viewModel.serialSubUnits.collectAsState()
    val operationAuditLogs by viewModel.operationAuditLogs.collectAsState()

    if (initialPersonnelTab) {
        PersonnelReportsTabScreen(
            viewModel = viewModel,
            snapshotWarehouses = snapshot?.warehouses.orEmpty(),
            onShowInventoryReports = onShowInventoryReports
        )
        return
    }

    // 1. Report Category
    // Options: "ALL_STOCK", "IN_STOCK", "OUT_OF_STOCK", "LOW_STOCK", "INWARD", "DISBURSEMENT", "TRANSFER", "ITEM_FLOW"
    var selectedReportCategory by remember { mutableStateOf("ALL_STOCK") }
    var wasAmmunitionReport by remember { mutableStateOf(false) }

    // 2. Filters State
    var searchVoucherNumber by remember { mutableStateOf("") }

    // Date range filter: from date to date
    var fromDateMillis by remember { mutableStateOf<Long?>(null) }
    var toDateMillis by remember { mutableStateOf<Long?>(null) }

    var showFromDatePicker by remember { mutableStateOf(false) }
    var showToDatePicker by remember { mutableStateOf(false) }

    // Multi-selection sets
    val selectedWarehouseIds = remember { mutableStateListOf<Long>() }
    val selectedSuppliers = remember { mutableStateListOf<String>() }
    val selectedReceivers = remember { mutableStateListOf<String>() }
    val selectedDisbursers = remember { mutableStateListOf<String>() }
    val selectedBeneficiaryEntities = remember { mutableStateListOf<String>() }
    val selectedItemIds = remember { mutableStateListOf<Long>() }
    val selectedItemCategories = remember { mutableStateListOf<String>() }
    val selectedSerialStatuses = remember { mutableStateListOf<String>() }
    val selectedSerialSubUnits = remember { mutableStateListOf<String>() }
    val selectedFuelTypes = remember { mutableStateListOf("بترول", "ديزل") }
    var fuelSortColumn by remember { mutableStateOf("warehouse") }
    var fuelSortAscending by remember { mutableStateOf(true) }
    val fuelColumnTitles = remember {
        linkedMapOf(
            "serial" to "م",
            "item" to "الصنف / الآلية",
            "subUnit" to "الوحدة الفرعية",
            "warehouse" to "المخزن",
            "machineCount" to "عدد الآليات",
            "fuelType" to "نوع الوقود",
            "tankCapacity" to "سعة الخزان (لتر)",
            "petrol" to "بترول (لتر)",
            "diesel" to "ديزل (لتر)"
        )
    }
    val fuelColumnOrder = remember {
        mutableStateListOf("serial", "item", "subUnit", "warehouse", "machineCount", "fuelType", "tankCapacity", "petrol", "diesel")
    }
    val fuelSelectedColumns = remember {
        mutableStateListOf("serial", "item", "subUnit", "warehouse", "machineCount", "fuelType", "tankCapacity", "petrol", "diesel")
    }
    val fuelColumnWidths = remember {
        mutableStateMapOf(
            "serial" to 42, "item" to 150, "subUnit" to 105, "warehouse" to 125,
            "machineCount" to 85, "fuelType" to 82, "tankCapacity" to 100, "petrol" to 100, "diesel" to 100
        )
    }
    var showReportColumnSettings by remember { mutableStateOf(false) }
    val ammunitionColumnWidths = remember {
        mutableStateMapOf<String, Int>("sequence" to 48, "item" to 160)
    }
    val ammunitionColumnOrder = remember { mutableStateListOf("sequence", "item") }
    val ammunitionHiddenColumns = remember { mutableStateListOf<String>() }
    var ammunitionWarehouseDisplayMode by remember { mutableStateOf("VERTICAL") }
    var ammunitionSubUnitDisplayMode by remember { mutableStateOf("VERTICAL") }
    val visibleAmmunitionSubUnits = remember { mutableStateListOf<String>() }
    var fuelPageOrientation by remember { mutableStateOf(ReportGenerator.PageOrientation.LANDSCAPE) }
    var fuelWarehouseDisplayMode by remember { mutableStateOf("HORIZONTAL") }
    var showReportTotals by remember { mutableStateOf(true) }
    var pendingExcelExport by remember { mutableStateOf<File?>(null) }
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
                makeCenteredToast(
                    context,
                    error.localizedMessage ?: "تعذر إنشاء التقرير",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                isGeneratingReport = false
            }
        }
    }
    val excelSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        val source = pendingExcelExport
        if (uri != null && source != null) {
            reportScope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            source.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("تعذر فتح ملف Excel للحفظ")
                    }
                }.onSuccess {
                    makeCenteredToast(context, "تم حفظ ملف Excel", Toast.LENGTH_SHORT).show()
                    runCatching {
                        ReportGenerator.viewFile(context, source, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                    }.onFailure {
                        ReportGenerator.shareFile(
                            context, source,
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "فتح تقرير Excel باستخدام تطبيق"
                        )
                    }
                }.onFailure {
                    makeCenteredToast(context, it.localizedMessage ?: "تعذر حفظ ملف Excel", Toast.LENGTH_LONG).show()
                }
                pendingExcelExport = null
            }
        } else {
            pendingExcelExport = null
        }
    }
    val selectedTotalModes = remember {
        mutableStateMapOf<String, String>().apply {
            listOf(
                ReportGenerator.ReportColumn.CURRENT_STOCK,
                ReportGenerator.ReportColumn.TOTAL_QUANTITY,
                ReportGenerator.ReportColumn.MIN_STOCK,
                ReportGenerator.ReportColumn.PURCHASE_PRICE,
                ReportGenerator.ReportColumn.TOTAL_VALUE,
                ReportGenerator.ReportColumn.WAREHOUSE,
                ReportGenerator.ReportColumn.BENEFICIARY,
                ReportGenerator.ReportColumn.RECEIVER,
                ReportGenerator.ReportColumn.DISBURSER,
                ReportGenerator.ReportColumn.SUB_UNIT
            ).forEach { put(it.id, "SUM") }
        }
    }
    var expandedTotalColumnMenu by remember { mutableStateOf<String?>(null) }
    val totalLabelSpan = 2

    fun setInventoryTotalMode(columnKey: String, mode: String) {
        selectedTotalModes[columnKey] = mode
        expandedTotalColumnMenu = null
    }

    // Multi-entity layout display mode: HORIZONTAL (single unified column) vs VERTICAL (dedicated column per entity)
    var entitiesDisplayMode by remember { mutableStateOf("HORIZONTAL") }

    // Filter Dialogs
    var showWarehouseFilterDialog by remember { mutableStateOf(false) }
    var showSupplierFilterDialog by remember { mutableStateOf(false) }
    var showReceiverFilterDialog by remember { mutableStateOf(false) }
    var showDisburserFilterDialog by remember { mutableStateOf(false) }
    var showBeneficiaryFilterDialog by remember { mutableStateOf(false) }
    var showItemFilterDialog by remember { mutableStateOf(false) }
    var showItemCategoryFilterDialog by remember { mutableStateOf(false) }
    var showSerialStatusFilterDialog by remember { mutableStateOf(false) }
    var showSerialSubUnitFilterDialog by remember { mutableStateOf(false) }
    var reportPageOrientation by remember { mutableStateOf(ReportGenerator.PageOrientation.PORTRAIT) }

    // Selected columns filter
    val columnOrder = remember { mutableStateListOf(*ReportGenerator.ReportColumn.values()) }
    val selectedColumns = remember {
        mutableStateListOf(
            ReportGenerator.ReportColumn.SERIAL,
            ReportGenerator.ReportColumn.VOUCHER_NUMBER,
            ReportGenerator.ReportColumn.ITEM_NAME,
            ReportGenerator.ReportColumn.SERIAL_NUMBER,
            ReportGenerator.ReportColumn.SUB_UNIT,
            ReportGenerator.ReportColumn.ITEM_STATUS,
            ReportGenerator.ReportColumn.ITEM_UNIT,
            ReportGenerator.ReportColumn.WAREHOUSE,
            ReportGenerator.ReportColumn.RECEIVER,
            ReportGenerator.ReportColumn.TOTAL_QUANTITY,
            ReportGenerator.ReportColumn.PURCHASE_PRICE,
            ReportGenerator.ReportColumn.TOTAL_VALUE
        )
    }
    LaunchedEffect(selectedReportCategory) {
        val exclusionColumns = listOf(
            ReportGenerator.ReportColumn.EXCLUSION_DATE,
            ReportGenerator.ReportColumn.EXCLUSION_REASON
        )
        val deletionColumns = listOf(
            ReportGenerator.ReportColumn.VOUCHER_NUMBER,
            ReportGenerator.ReportColumn.ITEM_NAME,
            ReportGenerator.ReportColumn.WAREHOUSE,
            ReportGenerator.ReportColumn.RECEIVER,
            ReportGenerator.ReportColumn.DISBURSER,
            ReportGenerator.ReportColumn.VOUCHER_DATE,
            ReportGenerator.ReportColumn.EXCLUSION_REASON
        )
        when (selectedReportCategory) {
            "EXCLUDED_STOCK" -> {
                exclusionColumns.forEach { column -> if (column !in selectedColumns) selectedColumns.add(column) }
            }
            "DELETED_ITEMS", "DELETED_EXCLUDED" -> {
                deletionColumns.forEach { column -> if (column !in selectedColumns) selectedColumns.add(column) }
                exclusionColumns.forEach { column ->
                    if (column != ReportGenerator.ReportColumn.EXCLUSION_REASON) selectedColumns.remove(column)
                }
            }
            else -> selectedColumns.removeAll(exclusionColumns.toSet())
        }
    }
    val columnWidths = remember {
        mutableStateMapOf<ReportGenerator.ReportColumn, Int>().apply {
            ReportGenerator.ReportColumn.values().forEach { column ->
                put(column, when (column) {
                    ReportGenerator.ReportColumn.SERIAL -> 48
                    ReportGenerator.ReportColumn.VOUCHER_NUMBER -> 110
                    ReportGenerator.ReportColumn.SERIAL_NUMBER -> 125
                    ReportGenerator.ReportColumn.ITEM_STATUS -> 85
                    ReportGenerator.ReportColumn.STATUS_DATE -> 105
                    ReportGenerator.ReportColumn.NOTES -> 170
                    ReportGenerator.ReportColumn.FUEL_TYPE -> 90
                    ReportGenerator.ReportColumn.FUEL_TANK_CAPACITY -> 110
                    ReportGenerator.ReportColumn.SUB_UNIT -> 95
                    ReportGenerator.ReportColumn.ITEM_NAME -> 160
                    ReportGenerator.ReportColumn.ITEM_UNIT -> 65
                    ReportGenerator.ReportColumn.WAREHOUSE -> 130
                    ReportGenerator.ReportColumn.BENEFICIARY -> 130
                    ReportGenerator.ReportColumn.RECEIVER, ReportGenerator.ReportColumn.DISBURSER -> 110
                    ReportGenerator.ReportColumn.VOUCHER_DATE -> 95
                    ReportGenerator.ReportColumn.EXCLUSION_DATE -> 105
                    ReportGenerator.ReportColumn.EXCLUSION_REASON -> 170
                    ReportGenerator.ReportColumn.CURRENT_STOCK -> 80
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY -> 95
                    ReportGenerator.ReportColumn.MIN_STOCK -> 75
                    ReportGenerator.ReportColumn.PURCHASE_PRICE -> 80
                    ReportGenerator.ReportColumn.TOTAL_VALUE -> 90
                })
            }
        }
    }
    var showSaveTemplateDialog by remember { mutableStateOf(false) }
    var showMatrixReportMenu by remember { mutableStateOf(false) }
    var showMatrixReportDialog by remember { mutableStateOf(false) }
    var privateModelsTab by remember { mutableStateOf(0) }
    var showTemplatesDialog by remember { mutableStateOf(false) }
    var templateName by remember { mutableStateOf("") }
    var savedTemplates by remember { mutableStateOf<List<SavedReportTemplate>>(emptyList()) }
    var pendingDeleteTemplate by remember { mutableStateOf<SavedReportTemplate?>(null) }
    val templateOwnerKey = FirebaseAuth.getInstance().currentUser?.uid ?: appUserName.trim().ifBlank { "local" }

    LaunchedEffect(templateOwnerKey) {
        savedTemplates = runCatching { viewModel.getSavedReportTemplates(templateOwnerKey, "inventory") }.getOrDefault(emptyList())
    }

    // The Humanity warehouse stores personnel records, not inventory items.
    val visibleWarehouses = (snapshot?.warehouses ?: emptyList()).filterNot {
        it.name.trim().equals("البشرية", ignoreCase = true)
    }
    val warehouses = if (isMainDevice || devicePermissions.isMainDevice ||
        (devicePermissions.canViewAllWarehouses && devicePermissions.warehousePermissions.isEmpty())
    ) {
        visibleWarehouses
    } else {
        visibleWarehouses.filter { warehouse ->
            devicePermissions.warehousePermissions.any {
                it.warehouseId == warehouse.id && it.canView && it.canReports
            }
        }
    }
    val reportWarehouseIds = warehouses.map { it.id }.toSet()
    val reportSerialRecordsFlow = remember(viewModel, reportWarehouseIds) {
        viewModel.observeSerialRecordsForWarehouses(reportWarehouseIds)
    }
    val reportSerialRecordsSource by reportSerialRecordsFlow.collectAsState(initial = emptyList())
    val globalReportAccess = isMainDevice || devicePermissions.isMainDevice ||
        (devicePermissions.canViewAllWarehouses && devicePermissions.warehousePermissions.isEmpty())
    val canViewPrivateReportTemplates = isMainDevice || devicePermissions.isMainDevice ||
        devicePermissions.warehousePermissions.any { grant ->
            grant.warehouseId in reportWarehouseIds &&
                grant.canView &&
                grant.canReports &&
                grant.canViewPrivateReportTemplates
        }
    // Use the catalogue's current item category as the source of truth; stock snapshot
    // category fields may be stale after an item is reclassified.
    val snapshotCategoryByItemId = (snapshot?.items ?: emptyList()).associate {
        it.id to it.category.ifBlank { "عام" }
    }
    val reportWarehouseItemPairs = (snapshot?.warehouseItemStocks ?: emptyList())
        .asSequence()
        .filter { it.warehouseId in reportWarehouseIds }
        .filter { stock ->
            if (globalReportAccess) {
                true
            } else {
                val grant = devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == stock.warehouseId }
                val actualCategory = snapshotCategoryByItemId[stock.itemId] ?: stock.category.ifBlank { "عام" }
                grant?.canView == true && grant.canReports &&
                    (!grant.restrictItemCategories || actualCategory in grant.visibleItemCategories)
            }
        }
        .map { it.warehouseId to it.itemId }
        .toSet()
    val reportItemIds = reportWarehouseItemPairs.map { it.second }.toSet()
    // Private inventory reports must be based only on items that actually have
    // a row in at least one warehouse table visible to this device.
    // General reports keep every item available to this device; Model One gets only
    // items that are actually associated with a visible warehouse table.
    val allItems = (snapshot?.items ?: emptyList()).filter { globalReportAccess || it.id in reportItemIds }
    val modelOneItems = (snapshot?.items ?: emptyList()).filter { it.id in reportItemIds }
    val itemCategoryById = remember(allItems) {
        allItems.associate { it.id to it.category.ifBlank { "عام" } }
    }
    val allItemCategories = remember(allItems) {
        allItems.map { it.category.ifBlank { "عام" } }.distinct().sorted()
    }
    // Sub-users only see categories granted on report-enabled warehouses.
    // For unrestricted category grants, derive categories from items actually in those warehouses.
    val reportVisibleCategories = remember(
        snapshot, allItems, reportWarehouseIds, globalReportAccess, devicePermissions
    ) {
        if (globalReportAccess) {
            allItemCategories
        } else {
            val reportGrants = devicePermissions.warehousePermissions.filter { grant ->
                grant.warehouseId in reportWarehouseIds && grant.canView && grant.canReports
            }
            val explicitlyGranted = reportGrants
                .filter { it.restrictItemCategories }
                .flatMap { it.visibleItemCategories }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toSet()
            val unrestrictedWarehouseIds = reportGrants
                .filter { !it.restrictItemCategories }
                .map { it.warehouseId }
                .toSet()
            val unrestrictedItemIds = (snapshot?.warehouseItemStocks ?: emptyList())
                .filter { it.warehouseId in unrestrictedWarehouseIds }
                .map { it.itemId }
                .toSet()
            val categoriesFromUnrestrictedWarehouses = (snapshot?.items ?: emptyList())
                .filter { it.id in unrestrictedItemIds }
                .map { it.category.ifBlank { "عام" } }
                .toSet()
            (explicitlyGranted + categoriesFromUnrestrictedWarehouses).distinct().sorted()
        }
    }
    LaunchedEffect(snapshot, warehouses, reportItemIds, reportVisibleCategories) {
        if (snapshot != null) {
            val allowedWarehouseIds = warehouses.map { it.id }.toSet()
            selectedWarehouseIds.retainAll { it in allowedWarehouseIds }
            selectedItemIds.retainAll { it in reportItemIds }
            selectedItemCategories.retainAll { it in reportVisibleCategories }
        }
    }
    LaunchedEffect(selectedReportCategory, allItems) {
        if (selectedReportCategory == "AMMUNITION") {
            val ammunitionIds = allItems
                .filter { it.category.trim().equals("ذخائر", ignoreCase = true) }
                .map { it.id }
                .toSet()
            selectedItemIds.retainAll { it in ammunitionIds }
            wasAmmunitionReport = true
        } else if (wasAmmunitionReport) {
            selectedItemIds.clear()
            wasAmmunitionReport = false
        }
    }
    val ammunitionOnlyCategorySelected = selectedItemCategories.size == 1 &&
        selectedItemCategories.single().trim().contains("ذخائر", ignoreCase = true)
    LaunchedEffect(ammunitionOnlyCategorySelected) {
        // Ammunition reports use quantity batches, not individual readiness states.
        if (ammunitionOnlyCategorySelected) selectedSerialStatuses.clear()
    }
    val serialEnabledItemIds = allItems.filter { it.hasSerialNumbers }.map { it.id }.toSet()
    val reportSerialRecords = remember(reportSerialRecordsSource, reportWarehouseItemPairs) {
        reportSerialRecordsSource.filter { (it.warehouseId to it.itemId) in reportWarehouseItemPairs }
    }
    val reportSerialRecordsByPair = remember(reportSerialRecords) {
        reportSerialRecords.groupBy { it.warehouseId to it.itemId }
    }
    val serialStatusOptions = remember(itemStatuses, reportSerialRecords, ammunitionOnlyCategorySelected) {
        if (ammunitionOnlyCategorySelected) emptyList()
        else (itemStatuses.map { it.name } + reportSerialRecords.map { it.status })
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy(::normalizeReportStatusKey)
            .sorted()
    }
    val serialSubUnitOptions = remember(reportSerialRecords) {
        reportSerialRecords.map { it.subUnit }.map { it.trim() }
            .filter { it.isNotBlank() }.distinct().sorted()
    }
    val serialById = remember(reportSerialRecords) { reportSerialRecords.associateBy { it.id } }
    val serialByPairAndUnitIndex = remember(reportSerialRecords) {
        reportSerialRecords.associateBy { Triple(it.warehouseId, it.itemId, it.unitIndex) }
    }
    val serialByPairAndNumber = remember(reportSerialRecords) {
        reportSerialRecords
            .filter { it.serialNumber.isNotBlank() }
            .associateBy {
                Triple(
                    it.warehouseId,
                    it.itemId,
                    it.serialNumber.trim().uppercase(Locale.ROOT)
                )
            }
    }
    fun findReportSerialRecord(
        warehouseId: Long,
        itemId: Long,
        unitIndex: Int?,
        serialNumber: String
    ): ItemUnitSerialRecord? {
        val byUnit = unitIndex?.let {
            serialByPairAndUnitIndex[Triple(warehouseId, itemId, it)]
        }
        val byNumber = serialNumber.trim().takeIf { it.isNotBlank() }?.let {
            serialByPairAndNumber[Triple(warehouseId, itemId, it.uppercase(Locale.ROOT))]
        }
        // The previous row scan returned the first record in unit-index order
        // matching either identifier. Preserve that result without scanning units.
        return listOfNotNull(byUnit, byNumber).minByOrNull { it.unitIndex }
    }
    val allVouchers = remember(snapshot?.vouchers, reportWarehouseIds) {
        (snapshot?.vouchers ?: emptyList()).filter { voucherWithItems ->
            (voucherWithItems.voucher.sourceWarehouseId == null ||
                voucherWithItems.voucher.sourceWarehouseId in reportWarehouseIds) &&
                (voucherWithItems.voucher.destinationWarehouseId == null ||
                    voucherWithItems.voucher.destinationWarehouseId in reportWarehouseIds)
        }
    }
    val custodianByWarehouseItem = remember(allVouchers) {
        buildMap<Pair<Long, Long>, Pair<Long, String>> {
            allVouchers.forEach { wrapper ->
                val voucher = wrapper.voucher
                val relatedWarehouseIds = listOfNotNull(
                    voucher.sourceWarehouseId,
                    voucher.destinationWarehouseId
                ).distinct()
                wrapper.items.forEach { line ->
                    val receiver = line.itemReceiverName.trim()
                    if (receiver.isNotBlank() && !receiver.equals("null", ignoreCase = true)) {
                        relatedWarehouseIds.forEach { warehouseId ->
                            val key = warehouseId to line.itemId
                            val previous = this[key]
                            if (previous == null || voucher.date > previous.first) {
                                this[key] = voucher.date to receiver
                            }
                        }
                    }
                }
            }
        }
    }
    val custodianBySerialId = remember(allVouchers) {
        buildMap<Triple<Long, Long, Long>, Pair<Long, String>> {
            allVouchers.forEach { wrapper ->
                val voucher = wrapper.voucher
                val relatedWarehouseIds = listOfNotNull(
                    voucher.sourceWarehouseId,
                    voucher.destinationWarehouseId
                ).distinct()
                wrapper.items.forEach { line ->
                    val serialId = line.sourceSerialRecordId
                    val receiver = line.itemReceiverName.trim()
                    if (serialId != null && receiver.isNotBlank() &&
                        !receiver.equals("null", ignoreCase = true)
                    ) {
                        relatedWarehouseIds.forEach { warehouseId ->
                            val key = Triple(warehouseId, line.itemId, serialId)
                            val previous = this[key]
                            if (previous == null || voucher.date > previous.first) {
                                this[key] = voucher.date to receiver
                            }
                        }
                    }
                }
            }
        }
    }
    val custodianByUnitIdentity = remember(allVouchers) {
        buildMap<Triple<Long, Long, Pair<Int, String>>, Pair<Long, String>> {
            allVouchers.forEach { wrapper ->
                val voucher = wrapper.voucher
                val relatedWarehouseIds = listOfNotNull(
                    voucher.sourceWarehouseId,
                    voucher.destinationWarehouseId
                ).distinct()
                wrapper.items.forEach { line ->
                    val unitIndex = line.sourceUnitIndex
                    val receiver = line.itemReceiverName.trim()
                    if (unitIndex != null && receiver.isNotBlank() &&
                        !receiver.equals("null", ignoreCase = true)
                    ) {
                        relatedWarehouseIds.forEach { warehouseId ->
                            val key = Triple(warehouseId, line.itemId, unitIndex to line.serialNumber)
                            val previous = this[key]
                            if (previous == null || voucher.date > previous.first) {
                                this[key] = voucher.date to receiver
                            }
                        }
                    }
                }
            }
        }
    }
    fun itemCustodianName(
        warehouseId: Long,
        itemId: Long,
        serialId: Long? = null,
        unitIndex: Int? = null,
        serialNumber: String = ""
    ): String {
        if (serialId == null) {
            return custodianByWarehouseItem[warehouseId to itemId]?.second.orEmpty()
        }
        val bySerialId = custodianBySerialId[Triple(warehouseId, itemId, serialId)]
        val byLegacyIdentity = unitIndex?.let { index ->
            custodianByUnitIdentity[Triple(warehouseId, itemId, index to serialNumber)]
        }
        return listOfNotNull(bySerialId, byLegacyIdentity)
            .maxByOrNull { it.first }
            ?.second
            .orEmpty()
    }

    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()) }

    // Build Report Data Rows as ReportRowData
    var warehouseDisplayMode by remember { mutableStateOf("HORIZONTAL") }
    var receiverDisplayMode by remember { mutableStateOf("HORIZONTAL") }
    var disburserDisplayMode by remember { mutableStateOf("HORIZONTAL") }
    var subUnitDisplayMode by remember { mutableStateOf("HORIZONTAL") }
    val reportSortOrders = remember { mutableStateListOf<Pair<String, Boolean>>() }
    val sortableReportColumns = listOf(
        "itemName" to "اسم الصنف",
        "serialNumber" to "رقم الصنف",
        "itemStatus" to "حالة الصنف",
        "subUnit" to "الوحدة الفرعية",
        "warehouse" to "المخزن",
        "quantity" to "الكمية",
        "voucherDate" to "تاريخ الحركة",
        "category" to "الفئة"
    )
    fun toggleReportSort(key: String) {
        val index = reportSortOrders.indexOfFirst { it.first == key }
        when {
            index < 0 -> reportSortOrders.add(key to true)
            reportSortOrders[index].second -> reportSortOrders[index] = key to false
            else -> reportSortOrders.removeAt(index)
        }
    }

    fun moveReportColumn(column: ReportGenerator.ReportColumn, direction: Int) {
        val from = columnOrder.indexOf(column)
        val to = (from + direction).coerceIn(0, columnOrder.lastIndex)
        if (from >= 0 && from != to) {
            val moved = columnOrder.removeAt(from)
            columnOrder.add(to, moved)
        }
    }

    fun resizeReportColumn(column: ReportGenerator.ReportColumn, delta: Int) {
        columnWidths[column] = ((columnWidths[column] ?: 110) + delta).coerceIn(48, 280)
    }

    fun buildInventoryTemplatePayload(): String = JSONObject().apply {
        put("reportCategory", selectedReportCategory)
        put("searchVoucherNumber", searchVoucherNumber)
        put("fromDateMillis", fromDateMillis ?: JSONObject.NULL)
        put("toDateMillis", toDateMillis ?: JSONObject.NULL)
        put("selectedWarehouseIds", JSONArray(selectedWarehouseIds.toList()))
        put("selectedSuppliers", JSONArray(selectedSuppliers.toList()))
        put("selectedReceivers", JSONArray(selectedReceivers.toList()))
        put("selectedDisbursers", JSONArray(selectedDisbursers.toList()))
        put("selectedBeneficiaries", JSONArray(selectedBeneficiaryEntities.toList()))
        put("selectedItemIds", JSONArray(selectedItemIds.toList()))
        put("selectedItemCategories", JSONArray(selectedItemCategories.toList()))
        put("selectedSerialStatuses", JSONArray(selectedSerialStatuses.toList()))
        put("selectedSerialSubUnits", JSONArray(selectedSerialSubUnits.toList()))
        put("selectedFuelTypes", JSONArray(selectedFuelTypes.toList()))
        put("fuelSortColumn", fuelSortColumn)
        put("fuelSortAscending", fuelSortAscending)
        put("fuelPageOrientation", fuelPageOrientation.name)
        put("fuelWarehouseDisplayMode", fuelWarehouseDisplayMode)
        put("ammunitionWarehouseDisplayMode", ammunitionWarehouseDisplayMode)
        put("ammunitionSubUnitDisplayMode", ammunitionSubUnitDisplayMode)
        put("ammunitionVisibleSubUnits", JSONArray(visibleAmmunitionSubUnits.toList()))
        put("ammunitionColumnOrder", JSONArray(ammunitionColumnOrder.toList()))
        put("ammunitionHiddenColumns", JSONArray(ammunitionHiddenColumns.toList()))
        put("ammunitionColumnWidths", JSONObject().apply {
            ammunitionColumnWidths.forEach { (key, value) -> put(key, value) }
        })
        put("fuelSelectedColumns", JSONArray(fuelSelectedColumns.toList()))
        put("fuelColumnOrder", JSONArray(fuelColumnOrder.toList()))
        put("fuelColumnWidths", JSONObject().apply { fuelColumnWidths.forEach { (key, value) -> put(key, value) } })
        put("showReportTotals", showReportTotals)
        put("totalColumns", JSONArray(selectedTotalModes.filterValues { it != "HIDDEN" }.keys.toList()))
        put("totalColumnModes", JSONObject().apply {
            selectedTotalModes.forEach { (columnKey, mode) -> put(columnKey, mode) }
        })
        put("totalLabelSpan", 2)
        put("orientation", reportPageOrientation.name)
        put("selectedColumns", JSONArray(selectedColumns.map { it.name }))
        put("columnOrder", JSONArray(columnOrder.map { it.name }))
        put("columnWidths", JSONObject().apply { columnWidths.forEach { (key, value) -> put(key.name, value) } })
        put("entitiesDisplayMode", entitiesDisplayMode)
        put("warehouseDisplayMode", warehouseDisplayMode)
        put("receiverDisplayMode", receiverDisplayMode)
        put("disburserDisplayMode", disburserDisplayMode)
        put("subUnitDisplayMode", subUnitDisplayMode)
        put("headerSettings", JSONObject().apply {
            put("organizationName", reportHeaderSettings.organizationName)
            put("showOrganizationName", reportHeaderSettings.showOrganizationName)
            put("organizationAlignment", reportHeaderSettings.organizationAlignment)
            put("reportTitle", reportHeaderSettings.reportTitle)
            put("showReportTitle", reportHeaderSettings.showReportTitle)
            put("reportTitleAlignment", reportHeaderSettings.reportTitleAlignment)
            put("reportDateTime", reportHeaderSettings.reportDateTime)
            put("showReportDateTime", reportHeaderSettings.showReportDateTime)
            put("reportDateTimeAlignment", reportHeaderSettings.reportDateTimeAlignment)
            put("customizationEnabled", reportHeaderSettings.customizationEnabled)
        })
    }.toString()

    fun applyInventoryTemplatePayload(payload: String) {
        val json = JSONObject(payload)
        selectedReportCategory = json.optString("reportCategory", "ALL_STOCK")
        searchVoucherNumber = json.optString("searchVoucherNumber", "")
        fromDateMillis = if (json.isNull("fromDateMillis")) null else json.optLong("fromDateMillis")
        toDateMillis = if (json.isNull("toDateMillis")) null else json.optLong("toDateMillis")
        fun strings(key: String): List<String> {
            val array = json.optJSONArray(key) ?: JSONArray()
            return (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
        }
        fun longs(key: String): List<Long> {
            val array = json.optJSONArray(key) ?: JSONArray()
            return (0 until array.length()).mapNotNull { array.optLong(it).takeIf { id -> id > 0L } }
        }
        selectedWarehouseIds.clear(); selectedWarehouseIds.addAll(longs("selectedWarehouseIds"))
        selectedSuppliers.clear(); selectedSuppliers.addAll(strings("selectedSuppliers"))
        selectedReceivers.clear(); selectedReceivers.addAll(strings("selectedReceivers"))
        selectedDisbursers.clear(); selectedDisbursers.addAll(strings("selectedDisbursers"))
        selectedBeneficiaryEntities.clear(); selectedBeneficiaryEntities.addAll(strings("selectedBeneficiaries"))
        selectedItemIds.clear(); selectedItemIds.addAll(longs("selectedItemIds"))
        selectedItemCategories.clear(); selectedItemCategories.addAll(strings("selectedItemCategories"))
        selectedSerialStatuses.clear(); selectedSerialStatuses.addAll(strings("selectedSerialStatuses"))
        selectedSerialSubUnits.clear(); selectedSerialSubUnits.addAll(strings("selectedSerialSubUnits"))
        selectedFuelTypes.clear(); selectedFuelTypes.addAll(strings("selectedFuelTypes"))
        fuelSortColumn = json.optString("fuelSortColumn", "warehouse")
        fuelSortAscending = json.optBoolean("fuelSortAscending", true)
        fuelPageOrientation = runCatching {
            ReportGenerator.PageOrientation.valueOf(json.optString("fuelPageOrientation", ReportGenerator.PageOrientation.LANDSCAPE.name))
        }.getOrDefault(ReportGenerator.PageOrientation.LANDSCAPE)
        fuelWarehouseDisplayMode = json.optString("fuelWarehouseDisplayMode", "HORIZONTAL")
        ammunitionWarehouseDisplayMode = json.optString("ammunitionWarehouseDisplayMode", "VERTICAL")
        ammunitionSubUnitDisplayMode = json.optString("ammunitionSubUnitDisplayMode", "VERTICAL")
        visibleAmmunitionSubUnits.clear()
        visibleAmmunitionSubUnits.addAll(strings("ammunitionVisibleSubUnits"))
        val savedAmmunitionOrder = strings("ammunitionColumnOrder")
        if (savedAmmunitionOrder.isNotEmpty()) {
            ammunitionColumnOrder.clear()
            ammunitionColumnOrder.addAll(savedAmmunitionOrder.distinct())
        }
        ammunitionHiddenColumns.clear()
        ammunitionHiddenColumns.addAll(strings("ammunitionHiddenColumns").distinct())
        val savedAmmunitionWidths = json.optJSONObject("ammunitionColumnWidths") ?: JSONObject()
        savedAmmunitionWidths.keys().forEach { key ->
            val width = savedAmmunitionWidths.optInt(key, 0)
            if (width > 0) ammunitionColumnWidths[key] = width.coerceIn(44, 300)
        }
        val savedFuelColumns = strings("fuelSelectedColumns")
        if (savedFuelColumns.isNotEmpty()) {
            fuelSelectedColumns.clear()
            fuelSelectedColumns.addAll(savedFuelColumns.filter { it in fuelColumnTitles.keys }.distinct())
        }
        val savedFuelOrder = strings("fuelColumnOrder")
        if (savedFuelOrder.isNotEmpty()) {
            fuelColumnOrder.clear()
            fuelColumnOrder.addAll((savedFuelOrder.filter { it in fuelColumnTitles.keys } + fuelColumnTitles.keys).distinct())
        }
        val savedFuelWidths = json.optJSONObject("fuelColumnWidths") ?: JSONObject()
        savedFuelWidths.keys().forEach { key ->
            if (key in fuelColumnTitles.keys) {
                fuelColumnWidths[key] = savedFuelWidths.optInt(key, fuelColumnWidths[key] ?: 100).coerceIn(42, 280)
            }
        }
        showReportTotals = json.optBoolean("showReportTotals", true)
        selectedTotalModes.clear()
        val legacyTotalColumns = strings("totalColumns").map { key ->
            runCatching { ReportGenerator.ReportColumn.valueOf(key).id }.getOrElse { key }
        }
        val restoredTotalModes = json.optJSONObject("totalColumnModes")
        if (restoredTotalModes != null) {
            restoredTotalModes.keys().forEach { key ->
                selectedTotalModes[key] = restoredTotalModes.optString(key, "HIDDEN")
            }
        } else {
            legacyTotalColumns.forEach { selectedTotalModes[it] = "SUM" }
        }
        // Totals label position and merge span are fixed to the first two columns.
        reportPageOrientation = runCatching {
            ReportGenerator.PageOrientation.valueOf(json.optString("orientation", ReportGenerator.PageOrientation.PORTRAIT.name))
        }.getOrDefault(ReportGenerator.PageOrientation.PORTRAIT)
        val selectedNames = strings("selectedColumns")
        selectedColumns.clear()
        selectedNames.mapNotNull { name -> runCatching { ReportGenerator.ReportColumn.valueOf(name) }.getOrNull() }
            .let { selectedColumns.addAll(it) }
        val orderNames = strings("columnOrder")
        if (orderNames.isNotEmpty()) {
            columnOrder.clear()
            columnOrder.addAll((orderNames.mapNotNull { name -> runCatching { ReportGenerator.ReportColumn.valueOf(name) }.getOrNull() } + ReportGenerator.ReportColumn.values().toList()).distinct())
        }
        val widths = json.optJSONObject("columnWidths") ?: JSONObject()
        widths.keys().forEach { name ->
            val column = runCatching { ReportGenerator.ReportColumn.valueOf(name) }.getOrNull()
            val width = widths.optInt(name, 0)
            if (column != null && width > 0) columnWidths[column] = width.coerceIn(48, 280)
        }
        entitiesDisplayMode = json.optString("entitiesDisplayMode", "HORIZONTAL")
        warehouseDisplayMode = json.optString("warehouseDisplayMode", "HORIZONTAL")
        receiverDisplayMode = json.optString("receiverDisplayMode", "HORIZONTAL")
        disburserDisplayMode = json.optString("disburserDisplayMode", "HORIZONTAL")
        subUnitDisplayMode = json.optString("subUnitDisplayMode", "HORIZONTAL")
        val header = json.optJSONObject("headerSettings")
        if (header != null) {
            reportHeaderSettings = reportHeaderSettings.copy(
                organizationName = header.optString("organizationName", ""),
                showOrganizationName = header.optBoolean("showOrganizationName", true),
                organizationAlignment = header.optString("organizationAlignment", "RIGHT"),
                reportTitle = header.optString("reportTitle", ""),
                showReportTitle = header.optBoolean("showReportTitle", true),
                reportTitleAlignment = header.optString("reportTitleAlignment", "RIGHT"),
                reportDateTime = header.optString("reportDateTime", ""),
                showReportDateTime = header.optBoolean("showReportDateTime", true),
                reportDateTimeAlignment = header.optString("reportDateTimeAlignment", "RIGHT"),
                customizationEnabled = header.optBoolean("customizationEnabled", false)
            )
        }
    }

    val reportData = remember(
        snapshot,
        selectedReportCategory,
        selectedWarehouseIds.toList(),
        searchVoucherNumber,
        fromDateMillis,
        toDateMillis,
        selectedSuppliers.toList(),
        selectedReceivers.toList(),
        selectedDisbursers.toList(),
        selectedBeneficiaryEntities.toList(),
        selectedItemIds.toList(),
        selectedItemCategories.toList(),
        selectedSerialStatuses.toList(),
        selectedSerialSubUnits.toList(),
        reportSerialRecords,
        operationAuditLogs,
        reportWarehouseIds,
        reportWarehouseItemPairs,
        globalReportAccess,
        entitiesDisplayMode,
        warehouseDisplayMode,
        receiverDisplayMode,
        disburserDisplayMode,
        subUnitDisplayMode
    ) {
        val rows = mutableListOf<ReportGenerator.ReportRowData>()
        val serialFiltersActive = selectedSerialStatuses.isNotEmpty() || selectedSerialSubUnits.isNotEmpty()
        val matchesItemCategory: (Long) -> Boolean = { itemId ->
            selectedItemCategories.isEmpty() || (itemCategoryById[itemId] ?: "عام") in selectedItemCategories
        }
        val itemAllowedInWarehouse: (Long?, Long) -> Boolean = { warehouseId, itemId ->
            warehouseId != null && (globalReportAccess || (warehouseId to itemId) in reportWarehouseItemPairs)
        }
        val matchesSerialFilter: (Long, String, String, String) -> Boolean = { _, _, itemStatus, unitSub ->
            !serialFiltersActive ||
                ((selectedSerialStatuses.isEmpty() ||
                    selectedSerialStatuses.any { reportStatusMatches(itemStatus, it) }) &&
                 (selectedSerialSubUnits.isEmpty() ||
                    selectedSerialSubUnits.any { it.trim() == unitSub.trim() }))
        }

        val matchesDateRange: (Long) -> Boolean = { true }

        when (selectedReportCategory) {
            "DELETED_ITEMS", "DELETED_EXCLUDED" -> {
                val deletedOperationTypes = if (selectedReportCategory == "DELETED_EXCLUDED") {
                    setOf("DELETE_EXCLUDED_ITEMS")
                } else {
                    setOf("DELETE_ITEM", "REMOVE_ITEM_FROM_WAREHOUSE")
                }
                val permittedWarehouseNames = warehouses
                    .filter { it.id in reportWarehouseIds }
                    .map { it.name }
                val selectedWarehouseNames = if (selectedWarehouseIds.isEmpty()) {
                    permittedWarehouseNames
                } else {
                    permittedWarehouseNames.filter { name ->
                        warehouses.any { it.id in selectedWarehouseIds && it.name == name }
                    }
                }
                operationAuditLogs.asSequence()
                    .filter { it.operationType.uppercase(Locale.ROOT) in deletedOperationTypes }
                    .filter { matchesDateRange(it.timestamp) }
                    // Keep sub-device deletion reports inside the warehouses granted for reports.
                    .filter { log ->
                        globalReportAccess || selectedWarehouseNames.any { name ->
                            log.details.contains(name, true) || log.title.contains(name, true)
                        }
                    }
                    .filter { selectedWarehouseIds.isEmpty() || globalReportAccess ||
                        selectedWarehouseNames.any { name -> it.details.contains(name, true) || it.title.contains(name, true) } }

                    .sortedBy { it.timestamp }
                    .forEach { log ->
                        val date = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault())
                            .format(Date(log.timestamp))
                        rows.add(
                            ReportGenerator.ReportRowData(
                                voucherNumber = "#${log.id}",
                                warehouseName = selectedWarehouseNames.firstOrNull { name ->
                                    log.details.contains(name, true) || log.title.contains(name, true)
                                }.orEmpty(),
                                itemName = log.title,
                                receiverName = log.actorName,
                                disburserName = log.deviceName,
                                voucherDate = date,
                                exclusionReason = log.details,
                                quantity = 1.0,
                                totalQuantity = 1.0,
                                comparisonKey = "audit:${log.id}"
                            )
                        )
                    }
            }
            "EXCLUDED_STOCK" -> {
                val itemById = allItems.associateBy { it.id }
                val warehouseById = warehouses.associateBy { it.id }
                val dateFormatForExclusion = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
                reportSerialRecords
                    .asSequence()
                    .filter { it.isExcluded && it.disbursedVoucherId == null }
                    .filter { selectedWarehouseIds.isEmpty() || it.warehouseId in selectedWarehouseIds }
                    .filter { selectedItemIds.isEmpty() || it.itemId in selectedItemIds }
                    .filter { matchesItemCategory(it.itemId) }
                    .filter { selectedSerialStatuses.isEmpty() || selectedSerialStatuses.any { selected -> reportStatusMatches(it.status, selected) } }
                    .filter { selectedSerialSubUnits.isEmpty() || it.subUnit in selectedSerialSubUnits }


                    .sortedWith(compareBy({ it.warehouseId }, { it.itemId }, { it.unitIndex }))
                    .forEach { serial ->
                        val item = itemById[serial.itemId] ?: return@forEach
                        val warehouse = warehouseById[serial.warehouseId] ?: return@forEach
                        rows.add(
                            ReportGenerator.ReportRowData(
                                voucherNumber = "-",
                                warehouseName = warehouse.name,
                                itemName = item.name,
                                itemUnit = item.unit,
                                serialNumber = serial.serialNumber,
                                itemStatus = serial.status,
                                subUnit = serial.subUnit,
                                voucherDate = serial.exclusionDate,
                                exclusionDate = serial.exclusionDate,
                                exclusionReason = serial.exclusionReason,
                                statusDate = serial.statusDate,
                                notes = serial.notes,
                                fuelType = serial.fuelTypeOverride.ifBlank { item.fuelType },
                                fuelTankCapacity = serial.fuelTankCapacityOverride ?: item.fuelTankCapacity,
                                comparisonKey = "serial:${serial.id}",
                                quantity = 1.0,
                                totalQuantity = 1.0,
                                minStockLevel = 0.0,
                                unitPrice = item.purchasePrice,
                                totalValue = item.purchasePrice,
                                warehouseQuantities = mapOf(warehouse.name to 1.0),
                                subUnitQuantities = serial.subUnit.takeIf { it.isNotBlank() }?.let { mapOf(it to 1.0) } ?: emptyMap()
                            )
                        )
                    }
            }
            "ALL_STOCK", "IN_STOCK", "OUT_OF_STOCK", "LOW_STOCK" -> {
                val rawStocks = (snapshot?.warehouseItemStocks ?: emptyList()).filter {
                    it.warehouseId in reportWarehouseIds &&
                        (globalReportAccess || (it.warehouseId to it.itemId) in reportWarehouseItemPairs)
                }
                val filteredStocks = rawStocks.filter { itemStock ->
                    val matchesWarehouse = selectedWarehouseIds.isEmpty() || selectedWarehouseIds.contains(itemStock.warehouseId)
                    val matchesItem = selectedItemIds.isEmpty() || selectedItemIds.contains(itemStock.itemId)
                    val matchesItemCategory = matchesItemCategory(itemStock.itemId)
                    val matchesCategoryState = when (selectedReportCategory) {
                        "IN_STOCK" -> itemStock.currentStock > 0.0001
                        "OUT_OF_STOCK" -> itemStock.currentStock <= 0.0001
                        "LOW_STOCK" -> itemStock.currentStock > 0 && itemStock.currentStock <= itemStock.minStockLevel
                        else -> true
                    }
                    matchesWarehouse && matchesItem && matchesItemCategory && matchesCategoryState
                }

                for (stock in filteredStocks) {
                    val itemHasSerialNumbers = stock.itemId in serialEnabledItemIds
                    val activeUnitRows = reportSerialRecordsByPair[stock.warehouseId to stock.itemId]
                        .orEmpty()
                        .filter { it.disbursedVoucherId == null && !it.isExcluded }
                    // Row-managed warehouse items carry per-row status even when the
                    // catalogue's serial-number option is disabled. Prefer those rows
                    // whenever they exist so status values are not replaced by the balance.
                    val isAmmunitionStock = (itemCategoryById[stock.itemId] ?: stock.category)
                        .trim().contains("ذخائر", ignoreCase = true)
                    if (isAmmunitionStock) {
                        // Ammunition is a quantity matrix: one report row per item/warehouse,
                        // never one row per physical round or legacy serial batch.
                        val subUnitQuantities = activeUnitRows
                            .filter { it.disbursedVoucherId == null && !it.isExcluded }
                            .groupBy { it.subUnit.trim().ifBlank { "بدون وحدة فرعية" } }
                            .mapValues { (_, batches) -> batches.sumOf { it.quantity.coerceAtLeast(0) }.toDouble() }
                        rows.add(
                            ReportGenerator.ReportRowData(
                                voucherNumber = "-",
                                warehouseName = stock.warehouseName,
                                itemName = stock.itemName,
                                itemUnit = stock.itemUnit,
                                beneficiaryName = "-",
                                receiverName = itemCustodianName(stock.warehouseId, stock.itemId),
                                disburserName = "-",
                                voucherDate = "-",
                                notes = allItems.firstOrNull { it.id == stock.itemId }?.notes.orEmpty(),
                                fuelType = stock.fuelType,
                                fuelTankCapacity = stock.fuelTankCapacity,
                                comparisonKey = "stock:${stock.warehouseId}:${stock.itemId}",
                                quantity = stock.currentStock,
                                totalQuantity = stock.currentStock,
                                minStockLevel = stock.minStockLevel,
                                unitPrice = stock.purchasePrice,
                                totalValue = stock.currentStock * stock.purchasePrice,
                                warehouseQuantities = mapOf(stock.warehouseName to stock.currentStock),
                                subUnitQuantities = subUnitQuantities
                            )
                        )
                    } else if (serialFiltersActive || itemHasSerialNumbers || activeUnitRows.isNotEmpty()) {
                        val matchingSerials = activeUnitRows
                            .filter { matchesSerialFilter(stock.itemId, it.serialNumber, it.status, it.subUnit) }
                            .sortedBy { it.unitIndex }
                        matchingSerials.forEach { serial ->
                            rows.add(
                                ReportGenerator.ReportRowData(
                                    voucherNumber = "-",
                                    warehouseName = stock.warehouseName,
                                    itemName = stock.itemName,
                                    itemUnit = stock.itemUnit,
                                    serialNumber = serial.serialNumber,
                                    itemStatus = serial.status,
                                    statusDate = serial.statusDate,
                                    notes = serial.notes,
                                    fuelType = serial.fuelTypeOverride.ifBlank { allItems.firstOrNull { it.id == stock.itemId }?.fuelType.orEmpty() },
                                    fuelTankCapacity = serial.fuelTankCapacityOverride ?: (allItems.firstOrNull { it.id == stock.itemId }?.fuelTankCapacity ?: 0.0),
                                    subUnit = serial.subUnit,
                                    comparisonKey = "serial:${serial.id}",
                                    beneficiaryName = "-",
                                    receiverName = itemCustodianName(stock.warehouseId, stock.itemId, serial.id, serial.unitIndex, serial.serialNumber),
                                    disburserName = "-",
                                    voucherDate = "-",
                                    quantity = 1.0,
                                    totalQuantity = 1.0,
                                    minStockLevel = stock.minStockLevel,
                                    unitPrice = stock.purchasePrice,
                                    totalValue = stock.purchasePrice,
                                    warehouseQuantities = mapOf(stock.warehouseName to 1.0),
                                    subUnitQuantities = serial.subUnit.takeIf { it.isNotBlank() }?.let { mapOf(it to 1.0) } ?: emptyMap()
                                )
                            )
                        }
                        // Preserve the warehouse balance if a legacy item has no active
                        // unit rows and the user did not activate serial filters.
                        if (matchingSerials.isEmpty() && !serialFiltersActive) {
                            rows.add(
                                ReportGenerator.ReportRowData(
                                    voucherNumber = "-",
                                    warehouseName = stock.warehouseName,
                                    itemName = stock.itemName,
                                    itemUnit = stock.itemUnit,
                                    beneficiaryName = "-",
                                    receiverName = itemCustodianName(stock.warehouseId, stock.itemId),
                                    disburserName = "-",
                                    voucherDate = "-",
                                    notes = allItems.firstOrNull { it.id == stock.itemId }?.notes.orEmpty(),
                                    fuelType = stock.fuelType,
                                    fuelTankCapacity = stock.fuelTankCapacity,
                                    comparisonKey = "stock:${stock.warehouseId}:${stock.itemId}",
                                    quantity = stock.currentStock,
                                    totalQuantity = stock.currentStock,
                                    minStockLevel = stock.minStockLevel,
                                    unitPrice = stock.purchasePrice,
                                    totalValue = stock.currentStock * stock.purchasePrice,
                                    warehouseQuantities = mapOf(stock.warehouseName to stock.currentStock)
                                )
                            )
                        }
                    } else {
                        rows.add(
                            ReportGenerator.ReportRowData(
                                voucherNumber = "-",
                                warehouseName = stock.warehouseName,
                                itemName = stock.itemName,
                                itemUnit = stock.itemUnit,
                                beneficiaryName = "-",
                                receiverName = itemCustodianName(stock.warehouseId, stock.itemId),
                                disburserName = "-",
                                voucherDate = "-",
                                notes = allItems.firstOrNull { it.id == stock.itemId }?.notes.orEmpty(),
                                fuelType = stock.fuelType,
                                fuelTankCapacity = stock.fuelTankCapacity,
                                comparisonKey = "stock:${stock.warehouseId}:${stock.itemId}",
                                quantity = stock.currentStock,
                                totalQuantity = stock.currentStock,
                                minStockLevel = stock.minStockLevel,
                                unitPrice = stock.purchasePrice,
                                totalValue = stock.currentStock * stock.purchasePrice,
                                warehouseQuantities = mapOf(stock.warehouseName to stock.currentStock)
                            )
                        )
                    }
                }
            }

            "INWARD", "DISBURSEMENT", "TRANSFER" -> {
                val targetType = when (selectedReportCategory) {
                    "INWARD" -> VoucherType.INWARD
                    "DISBURSEMENT" -> VoucherType.DISBURSEMENT
                    else -> VoucherType.TRANSFER
                }

                val matchingVouchers = allVouchers.filter { vWithItems ->
                    val v = vWithItems.voucher
                    val matchesType = v.voucherType == targetType
                    val matchesVoucherNum = true
                    val matchesDate = matchesDateRange(v.date)

                    val matchesWarehouse = selectedWarehouseIds.isEmpty() ||
                        selectedWarehouseIds.contains(v.sourceWarehouseId) ||
                        selectedWarehouseIds.contains(v.destinationWarehouseId)

                    val matchesSuppliers = selectedSuppliers.isEmpty() || selectedSuppliers.contains(v.supplierName)
                    val matchesReceivers = selectedReceivers.isEmpty() || selectedReceivers.contains(v.receiverName)
                    val matchesDisbursers = selectedDisbursers.isEmpty() || selectedDisbursers.contains(v.disburserName)
                    val matchesBeneficiaries = selectedBeneficiaryEntities.isEmpty() || selectedBeneficiaryEntities.contains(v.beneficiaryName)

                    matchesType && matchesVoucherNum && matchesDate && matchesWarehouse &&
                        matchesSuppliers && matchesReceivers && matchesDisbursers && matchesBeneficiaries
                }

                for (vWithItems in matchingVouchers) {
                    val v = vWithItems.voucher
                    val wName = when (targetType) {
                        VoucherType.INWARD -> warehouses.find { it.id == v.destinationWarehouseId }?.name ?: "المخزن المستلم"
                        VoucherType.TRANSFER -> {
                            val src = warehouses.find { it.id == v.sourceWarehouseId }?.name ?: ""
                            val dst = warehouses.find { it.id == v.destinationWarehouseId }?.name ?: ""
                            "من $src إلى $dst"
                        }
                        VoucherType.DISBURSEMENT -> warehouses.find { it.id == v.sourceWarehouseId }?.name ?: "مخزن الصرف"
                    }

                    val sourceName = warehouses.find { it.id == v.sourceWarehouseId }?.name.orEmpty()
                    val destinationName = warehouses.find { it.id == v.destinationWarehouseId }?.name.orEmpty()
                    for (itm in vWithItems.items) {
                        val statusWarehouseId = when (targetType) {
                            VoucherType.INWARD -> v.destinationWarehouseId
                            VoucherType.DISBURSEMENT, VoucherType.TRANSFER -> v.sourceWarehouseId
                        }
                        val serialRecord = itm.sourceSerialRecordId?.let(serialById::get)
                            ?: statusWarehouseId?.let { warehouseId ->
                                findReportSerialRecord(
                                    warehouseId = warehouseId,
                                    itemId = itm.itemId,
                                    unitIndex = itm.sourceUnitIndex,
                                    serialNumber = itm.serialNumber
                                )
                            }
                        val lineStatus = itm.itemStatus.trim().ifBlank { serialRecord?.status.orEmpty().trim() }
                        val lineSubUnit = itm.serialSubUnit.trim().ifBlank { serialRecord?.subUnit.orEmpty().trim() }
                        val itemAllowedForMovement = when (targetType) {
                            VoucherType.INWARD -> itemAllowedInWarehouse(v.destinationWarehouseId, itm.itemId)
                            VoucherType.DISBURSEMENT -> itemAllowedInWarehouse(v.sourceWarehouseId, itm.itemId)
                            VoucherType.TRANSFER -> itemAllowedInWarehouse(v.sourceWarehouseId, itm.itemId) &&
                                itemAllowedInWarehouse(v.destinationWarehouseId, itm.itemId)
                        }
                        if (itemAllowedForMovement &&
                            (selectedItemIds.isEmpty() || selectedItemIds.contains(itm.itemId)) &&
                            matchesItemCategory(itm.itemId) &&
                            matchesSerialFilter(itm.itemId, itm.serialNumber, lineStatus, lineSubUnit)
                        ) {
                            val warehouseMovement = when (targetType) {
                                VoucherType.INWARD -> mapOf(destinationName to itm.quantity)
                                VoucherType.DISBURSEMENT -> mapOf(sourceName to -itm.quantity)
                                VoucherType.TRANSFER -> mapOf(sourceName to -itm.quantity, destinationName to itm.quantity)
                            }.filterKeys { it.isNotBlank() }
                            rows.add(
                                ReportGenerator.ReportRowData(
                                    voucherNumber = v.voucherNumber,
                                    warehouseName = wName,
                                    itemName = itm.itemName,
                                    itemUnit = itm.itemUnit,
                                    beneficiaryName = v.beneficiaryName.ifBlank { "-" },
                                    supplierName = v.supplierName.ifBlank { "-" },
                                    receiverName = v.receiverName.ifBlank { "-" },
                                    disburserName = v.disburserName.ifBlank { "-" },
                                    voucherDate = dateFormat.format(Date(v.date)),
                                    serialNumber = itm.serialNumber,
                                    itemStatus = lineStatus,
                                    statusDate = serialRecord?.statusDate.orEmpty(),
                                    notes = serialRecord?.notes.orEmpty(),
                                    fuelType = serialRecord?.fuelTypeOverride?.takeIf { it.isNotBlank() }
                                        ?: allItems.firstOrNull { it.id == itm.itemId }?.fuelType.orEmpty(),
                                    fuelTankCapacity = serialRecord?.fuelTankCapacityOverride
                                        ?: (allItems.firstOrNull { it.id == itm.itemId }?.fuelTankCapacity ?: 0.0),
                                    subUnit = lineSubUnit,
                                    comparisonKey = "movement:${v.voucherNumber}:${itm.itemId}:${itm.sourceUnitIndex}",
                                    quantity = itm.quantity,
                                    totalQuantity = itm.quantity,
                                    minStockLevel = 0.0,
                                    unitPrice = itm.unitPrice,
                                    totalValue = itm.quantity * itm.unitPrice,
                                    entityQuantities = if (v.beneficiaryName.isNotBlank()) mapOf(v.beneficiaryName to itm.quantity) else emptyMap(),
                                    warehouseQuantities = warehouseMovement,
                                    subUnitQuantities = lineSubUnit.takeIf { it.isNotBlank() }?.let { mapOf(it to itm.quantity) } ?: emptyMap(),
                                    receiverQuantities = if (v.receiverName.isNotBlank()) mapOf(v.receiverName to itm.quantity) else emptyMap(),
                                    disburserQuantities = if (v.disburserName.isNotBlank()) mapOf(v.disburserName to itm.quantity) else emptyMap()
                                )
                            )
                        }
                    }
                }
            }

            "ITEM_FLOW" -> {
                for (vWithItems in allVouchers) {
                    val v = vWithItems.voucher
                    if (matchesDateRange(v.date)) {
                        val matchesWarehouse = selectedWarehouseIds.isEmpty() ||
                            selectedWarehouseIds.contains(v.sourceWarehouseId) ||
                            selectedWarehouseIds.contains(v.destinationWarehouseId)

                        if (matchesWarehouse) {
                            val wName = warehouses.find { it.id == (v.destinationWarehouseId ?: v.sourceWarehouseId) }?.name ?: ""
                            val sourceName = warehouses.find { it.id == v.sourceWarehouseId }?.name.orEmpty()
                            val destinationName = warehouses.find { it.id == v.destinationWarehouseId }?.name.orEmpty()
                            for (itm in vWithItems.items) {
                                val statusWarehouseId = when (v.voucherType) {
                                    VoucherType.INWARD -> v.destinationWarehouseId
                                    VoucherType.DISBURSEMENT, VoucherType.TRANSFER -> v.sourceWarehouseId
                                }
                                val serialRecord = itm.sourceSerialRecordId?.let(serialById::get)
                                    ?: statusWarehouseId?.let { warehouseId ->
                                        findReportSerialRecord(
                                            warehouseId = warehouseId,
                                            itemId = itm.itemId,
                                            unitIndex = itm.sourceUnitIndex,
                                            serialNumber = itm.serialNumber
                                        )
                                    }
                                val lineStatus = itm.itemStatus.trim().ifBlank { serialRecord?.status.orEmpty().trim() }
                                val lineSubUnit = itm.serialSubUnit.trim().ifBlank { serialRecord?.subUnit.orEmpty().trim() }
                                val itemAllowedForMovement = when (v.voucherType) {
                                    VoucherType.INWARD -> itemAllowedInWarehouse(v.destinationWarehouseId, itm.itemId)
                                    VoucherType.DISBURSEMENT -> itemAllowedInWarehouse(v.sourceWarehouseId, itm.itemId)
                                    VoucherType.TRANSFER -> itemAllowedInWarehouse(v.sourceWarehouseId, itm.itemId) &&
                                        itemAllowedInWarehouse(v.destinationWarehouseId, itm.itemId)
                                }
                                if (itemAllowedForMovement &&
                                    (selectedItemIds.isEmpty() || selectedItemIds.contains(itm.itemId)) &&
                                    matchesItemCategory(itm.itemId) &&
                                    matchesSerialFilter(itm.itemId, itm.serialNumber, lineStatus, lineSubUnit)
                                ) {
                                    val direction = when (v.voucherType) {
                                        VoucherType.INWARD -> "وارد (+)"
                                        VoucherType.DISBURSEMENT -> "منصرف (-)"
                                        VoucherType.TRANSFER -> "تحويل"
                                    }
                                    val warehouseMovement = when (v.voucherType) {
                                        VoucherType.INWARD -> mapOf(destinationName to itm.quantity)
                                        VoucherType.DISBURSEMENT -> mapOf(sourceName to -itm.quantity)
                                        VoucherType.TRANSFER -> mapOf(sourceName to -itm.quantity, destinationName to itm.quantity)
                                    }.filterKeys { it.isNotBlank() }
                                    rows.add(
                                        ReportGenerator.ReportRowData(
                                            voucherNumber = "${v.voucherNumber} ($direction)",
                                            warehouseName = wName,
                                            itemName = itm.itemName,
                                            itemUnit = itm.itemUnit,
                                            beneficiaryName = v.beneficiaryName.ifBlank { "-" },
                                            supplierName = v.supplierName.ifBlank { "-" },
                                            receiverName = v.receiverName.ifBlank { "-" },
                                            disburserName = v.disburserName.ifBlank { "-" },
                                            voucherDate = dateFormat.format(Date(v.date)),
                                            serialNumber = itm.serialNumber,
                                            itemStatus = lineStatus,
                                            statusDate = serialRecord?.statusDate.orEmpty(),
                                            notes = serialRecord?.notes.orEmpty(),
                                            fuelType = serialRecord?.fuelTypeOverride?.takeIf { it.isNotBlank() }
                                                ?: allItems.firstOrNull { it.id == itm.itemId }?.fuelType.orEmpty(),
                                            fuelTankCapacity = serialRecord?.fuelTankCapacityOverride
                                                ?: (allItems.firstOrNull { it.id == itm.itemId }?.fuelTankCapacity ?: 0.0),
                                            subUnit = lineSubUnit,
                                            comparisonKey = "movement:${v.voucherNumber}:${itm.itemId}:${itm.sourceUnitIndex}",
                                            quantity = itm.quantity,
                                            totalQuantity = itm.quantity,
                                            minStockLevel = 0.0,
                                            unitPrice = itm.unitPrice,
                                            totalValue = itm.quantity * itm.unitPrice,
                                            entityQuantities = if (v.beneficiaryName.isNotBlank()) mapOf(v.beneficiaryName to itm.quantity) else emptyMap(),
                                            warehouseQuantities = warehouseMovement,
                                            subUnitQuantities = lineSubUnit.takeIf { it.isNotBlank() }?.let { mapOf(it to itm.quantity) } ?: emptyMap(),
                                            receiverQuantities = if (v.receiverName.isNotBlank()) mapOf(v.receiverName to itm.quantity) else emptyMap(),
                                            disburserQuantities = if (v.disburserName.isNotBlank()) mapOf(v.disburserName to itm.quantity) else emptyMap()
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val shouldPivotDimensions =
            (warehouseDisplayMode == "VERTICAL" && selectedWarehouseIds.size > 1) ||
            (receiverDisplayMode == "VERTICAL" && selectedReceivers.size > 1) ||
            (disburserDisplayMode == "VERTICAL" && selectedDisbursers.size > 1) ||
            (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1) ||
            (subUnitDisplayMode == "VERTICAL" && selectedSerialSubUnits.size > 1)
        val finalRows = if (shouldPivotDimensions) {
            rows.groupBy { row ->
                val statusGroup = if (selectedSerialStatuses.size > 1) row.itemStatus else ""
                Triple(row.itemName, row.itemUnit, statusGroup)
            }.map { (_, itemRows) ->
                val first = itemRows.first()
                fun sumDimension(selector: (ReportGenerator.ReportRowData) -> Map<String, Double>): Map<String, Double> =
                    itemRows.flatMap { selector(it).entries }.groupBy { it.key }
                        .mapValues { (_, values) -> values.sumOf { it.value } }
                val warehouseValues = sumDimension { it.warehouseQuantities }
                val receiverValues = sumDimension { it.receiverQuantities }
                val disburserValues = sumDimension { it.disburserQuantities }
                val entityValues = sumDimension { it.entityQuantities }
                val subUnitValues = sumDimension { it.subUnitQuantities }
                val uniqueVouchers = itemRows.map { it.voucherNumber }.filter { it.isNotBlank() }.distinct()
                val uniqueDates = itemRows.map { it.voucherDate }.filter { it.isNotBlank() }.distinct()
                ReportGenerator.ReportRowData(
                    voucherNumber = if (uniqueVouchers.size == 1) uniqueVouchers.first() else "مجمع (${uniqueVouchers.size})",
                    warehouseName = warehouseValues.keys.joinToString("، ").ifBlank { itemRows.map { it.warehouseName }.distinct().joinToString("، ") },
                    itemName = first.itemName,
                    itemUnit = first.itemUnit,
                    serialNumber = itemRows.map { it.serialNumber }.filter { it.isNotBlank() }.distinct().joinToString("، "),
                    itemStatus = first.itemStatus,
                    subUnit = itemRows.map { it.subUnit }.filter { it.isNotBlank() }.distinct().joinToString("، "),
                    beneficiaryName = if (entityValues.size == 1) entityValues.keys.first() else "متعدد",
                    supplierName = itemRows.map { it.supplierName }.filter { it.isNotBlank() }.distinct().joinToString("، "),
                    receiverName = receiverValues.keys.joinToString("، ").ifBlank { itemRows.map { it.receiverName }.filter { it.isNotBlank() }.distinct().joinToString("، ") },
                    disburserName = disburserValues.keys.joinToString("، ").ifBlank { itemRows.map { it.disburserName }.filter { it.isNotBlank() }.distinct().joinToString("، ") },
                    voucherDate = if (uniqueDates.size == 1) uniqueDates.first() else "متعدد",
                    quantity = itemRows.sumOf { it.quantity },
                    totalQuantity = itemRows.sumOf { it.totalQuantity },
                    minStockLevel = first.minStockLevel,
                    unitPrice = first.unitPrice,
                    totalValue = itemRows.sumOf { it.totalValue },
                    entityQuantities = entityValues,
                    warehouseQuantities = warehouseValues,
                    receiverQuantities = receiverValues,
                    disburserQuantities = disburserValues,
                    subUnitQuantities = subUnitValues,
                    comparisonKey = "aggregate:${first.itemName}:${warehouseValues.keys.sorted().joinToString("|")}:${subUnitValues.keys.sorted().joinToString("|")}"
                )
            }
        } else rows

        // Alphabetical Sorting (أ-ي)
        finalRows.sortedBy { it.itemName.lowercase(Locale.getDefault()) }
    }

    val sortedReportData = remember(reportData, reportSortOrders.toList(), allItems) {
        val categoryByName = allItems.associate { it.name to it.category.ifBlank { "عام" } }
        reportData.sortedWith(Comparator { left, right ->
            var comparison = 0
            for ((key, ascending) in reportSortOrders) {
                comparison = when (key) {
                    "itemName" -> left.itemName.compareTo(right.itemName, ignoreCase = true)
                    "serialNumber" -> left.serialNumber.compareTo(right.serialNumber, ignoreCase = true)
                    "itemStatus" -> left.itemStatus.compareTo(right.itemStatus, ignoreCase = true)
                    "subUnit" -> left.subUnit.compareTo(right.subUnit, ignoreCase = true)
                    "warehouse" -> left.warehouseName.compareTo(right.warehouseName, ignoreCase = true)
                    "quantity" -> left.totalQuantity.compareTo(right.totalQuantity)
                    "voucherDate" -> left.voucherDate.compareTo(right.voucherDate)
                    "category" -> (categoryByName[left.itemName] ?: "عام").compareTo(categoryByName[right.itemName] ?: "عام", ignoreCase = true)
                    else -> 0
                }
                if (comparison != 0) return@Comparator if (ascending) comparison else -comparison
            }
            0
        })
    }

    val numericTotalColumnOptions = remember(sortedReportData) {
        val candidates = listOf(
            ReportGenerator.ReportColumn.CURRENT_STOCK,
            ReportGenerator.ReportColumn.TOTAL_QUANTITY,
            ReportGenerator.ReportColumn.MIN_STOCK,
            ReportGenerator.ReportColumn.PURCHASE_PRICE,
            ReportGenerator.ReportColumn.TOTAL_VALUE,
            ReportGenerator.ReportColumn.WAREHOUSE,
            ReportGenerator.ReportColumn.BENEFICIARY,
            ReportGenerator.ReportColumn.RECEIVER,
            ReportGenerator.ReportColumn.DISBURSER,
            ReportGenerator.ReportColumn.SUB_UNIT
        )
        candidates.filter { column ->
            sortedReportData.any { row ->
                when (column) {
                    ReportGenerator.ReportColumn.CURRENT_STOCK,
                    ReportGenerator.ReportColumn.TOTAL_QUANTITY,
                    ReportGenerator.ReportColumn.MIN_STOCK,
                    ReportGenerator.ReportColumn.PURCHASE_PRICE,
                    ReportGenerator.ReportColumn.TOTAL_VALUE -> true
                    ReportGenerator.ReportColumn.WAREHOUSE -> row.warehouseQuantities.isNotEmpty()
                    ReportGenerator.ReportColumn.BENEFICIARY -> row.entityQuantities.isNotEmpty() || row.beneficiaryName.isNotBlank()
                    ReportGenerator.ReportColumn.RECEIVER -> row.receiverQuantities.isNotEmpty()
                    ReportGenerator.ReportColumn.DISBURSER -> row.disburserQuantities.isNotEmpty()
                    ReportGenerator.ReportColumn.SUB_UNIT -> row.subUnitQuantities.isNotEmpty()
                    else -> false
                }
            }
        }
    }
    LaunchedEffect(numericTotalColumnOptions, selectedColumns.toList()) {
        selectedColumns.forEach { column ->
            if (column.id !in selectedTotalModes) {
                selectedTotalModes[column.id] = if (column in numericTotalColumnOptions) "SUM" else "HIDDEN"
            }
        }
    }
    val reportTotalLabelColumn = columnOrder.firstOrNull { it in selectedColumns }
        ?: ReportGenerator.ReportColumn.SERIAL
    val reportPreviewVisibleColumnCount = columnOrder.filter { selectedColumns.contains(it) }.sumOf { column ->
        when (column) {
            ReportGenerator.ReportColumn.BENEFICIARY -> if (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1) selectedBeneficiaryEntities.size else 1
            ReportGenerator.ReportColumn.WAREHOUSE -> if (warehouseDisplayMode == "VERTICAL" && selectedWarehouseIds.size > 1) selectedWarehouseIds.size else 1
            ReportGenerator.ReportColumn.RECEIVER -> if (receiverDisplayMode == "VERTICAL" && selectedReceivers.size > 1) selectedReceivers.size else 1
            ReportGenerator.ReportColumn.DISBURSER -> if (disburserDisplayMode == "VERTICAL" && selectedDisbursers.size > 1) selectedDisbursers.size else 1
            ReportGenerator.ReportColumn.SUB_UNIT -> if (subUnitDisplayMode == "VERTICAL" && selectedSerialSubUnits.size > 1) selectedSerialSubUnits.size else 1
            else -> 1
        }
    } + if (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1 && ReportGenerator.ReportColumn.BENEFICIARY !in selectedColumns) selectedBeneficiaryEntities.size else 0
    val reportTotalLabelEntityName = when (reportTotalLabelColumn) {
        ReportGenerator.ReportColumn.BENEFICIARY ->
            if (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1) selectedBeneficiaryEntities.firstOrNull() else null
        ReportGenerator.ReportColumn.WAREHOUSE ->
            if (warehouseDisplayMode == "VERTICAL" && selectedWarehouseIds.size > 1) {
                warehouses.firstOrNull { it.id == selectedWarehouseIds.firstOrNull() }?.name
            } else null
        ReportGenerator.ReportColumn.RECEIVER ->
            if (receiverDisplayMode == "VERTICAL" && selectedReceivers.size > 1) selectedReceivers.firstOrNull() else null
        ReportGenerator.ReportColumn.DISBURSER ->
            if (disburserDisplayMode == "VERTICAL" && selectedDisbursers.size > 1) selectedDisbursers.firstOrNull() else null
        ReportGenerator.ReportColumn.SUB_UNIT ->
            if (subUnitDisplayMode == "VERTICAL" && selectedSerialSubUnits.size > 1) selectedSerialSubUnits.firstOrNull() else null
        else -> null
    }

    data class TotalColumnTab(
        val key: String,
        val title: String,
        val column: ReportGenerator.ReportColumn,
        val supportsMath: Boolean
    )
    val totalColumnTabs = buildList {
        columnOrder.filter { it in selectedColumns }.forEach { column ->
            val expandedNames = when (column) {
                ReportGenerator.ReportColumn.BENEFICIARY ->
                    if (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1) selectedBeneficiaryEntities.toList() else emptyList()
                ReportGenerator.ReportColumn.WAREHOUSE ->
                    if (warehouseDisplayMode == "VERTICAL" && selectedWarehouseIds.size > 1) {
                        selectedWarehouseIds.mapNotNull { id -> warehouses.firstOrNull { it.id == id }?.name }
                    } else emptyList()
                ReportGenerator.ReportColumn.RECEIVER ->
                    if (receiverDisplayMode == "VERTICAL" && selectedReceivers.size > 1) selectedReceivers.toList() else emptyList()
                ReportGenerator.ReportColumn.DISBURSER ->
                    if (disburserDisplayMode == "VERTICAL" && selectedDisbursers.size > 1) selectedDisbursers.toList() else emptyList()
                ReportGenerator.ReportColumn.SUB_UNIT ->
                    if (subUnitDisplayMode == "VERTICAL" && selectedSerialSubUnits.size > 1) selectedSerialSubUnits.toList() else emptyList()
                else -> emptyList()
            }
            if (expandedNames.isNotEmpty()) {
                expandedNames.forEach { name ->
                    add(TotalColumnTab("${column.id}::${name}", name, column, column in numericTotalColumnOptions))
                }
            } else {
                add(TotalColumnTab(column.id, column.titleAr, column, column in numericTotalColumnOptions))
            }
        }
        if (entitiesDisplayMode == "VERTICAL" &&
            selectedBeneficiaryEntities.size > 1 &&
            ReportGenerator.ReportColumn.BENEFICIARY !in selectedColumns
        ) {
            selectedBeneficiaryEntities.forEach { name ->
                add(
                    TotalColumnTab(
                        "${ReportGenerator.ReportColumn.BENEFICIARY.id}::${name}",
                        name,
                        ReportGenerator.ReportColumn.BENEFICIARY,
                        ReportGenerator.ReportColumn.BENEFICIARY in numericTotalColumnOptions
                    )
                )
            }
        }
    }
    LaunchedEffect(totalColumnTabs) {
        totalColumnTabs.forEach { tab ->
            if (tab.key !in selectedTotalModes) {
                selectedTotalModes[tab.key] = if (tab.supportsMath) {
                    selectedTotalModes[tab.column.id] ?: "SUM"
                } else "HIDDEN"
            }
        }
    }

    val reportRowsForOutput = remember(
        sortedReportData,
        showReportTotals,
        reportTotalLabelColumn,
        reportTotalLabelEntityName,
        selectedTotalModes.toMap(),
        totalLabelSpan
    ) {
        if (showReportTotals) {
            ReportGenerator.appendTotalsRow(
                rows = sortedReportData,
                labelColumn = reportTotalLabelColumn,
                labelEntityName = reportTotalLabelEntityName,
                totalLabelSpan = totalLabelSpan,
                aggregationModes = selectedTotalModes.toMap()
            )
        } else {
            sortedReportData
        }
    }

    val fuelReportRows = remember(
        snapshot,
        allItems,
        reportSerialRecords,
        reportWarehouseItemPairs,
        globalReportAccess,
        warehouses,
        selectedWarehouseIds.toList(),
        selectedItemIds.toList(),
        selectedItemCategories.toList(),
        selectedSerialStatuses.toList(),
        selectedSerialSubUnits.toList(),
        selectedFuelTypes.toList()
    ) {
        val itemById = allItems.associateBy { it.id }
        val warehouseById = warehouses.associateBy { it.id }
        val rows = mutableListOf<FuelReportLine>()
        (snapshot?.warehouseItemStocks ?: emptyList()).forEach { stock ->
            if (stock.warehouseId !in reportWarehouseIds) return@forEach
            if (!globalReportAccess && (stock.warehouseId to stock.itemId) !in reportWarehouseItemPairs) return@forEach
            if (selectedWarehouseIds.isNotEmpty() && stock.warehouseId !in selectedWarehouseIds) return@forEach
            if (selectedItemIds.isNotEmpty() && stock.itemId !in selectedItemIds) return@forEach
            if (stock.currentStock <= 0.0001) return@forEach

            val item = itemById[stock.itemId] ?: return@forEach
            if (!item.category.trim().equals("آليات", ignoreCase = true)) return@forEach
            if (selectedItemCategories.isNotEmpty() &&
                item.category.ifBlank { "عام" } !in selectedItemCategories
            ) return@forEach
            val warehouseName = warehouseById[stock.warehouseId]?.name ?: "مخزن رقم ${stock.warehouseId}"
            val currentUnitRows = reportSerialRecordsByPair[stock.warehouseId to stock.itemId]
                .orEmpty()
                .filter { it.disbursedVoucherId == null }
            if (item.hasSerialNumbers || currentUnitRows.isNotEmpty()) {
                var serialRows = currentUnitRows
                if (selectedSerialStatuses.isNotEmpty()) {
                    serialRows = serialRows.filter { serial -> selectedSerialStatuses.any { selected -> reportStatusMatches(serial.status, selected) } }
                }
                if (selectedSerialSubUnits.isNotEmpty()) {
                    serialRows = serialRows.filter { it.subUnit in selectedSerialSubUnits }
                }

                if (serialRows.isNotEmpty()) {
                    serialRows.groupBy { serial ->
                        Triple(
                            serial.subUnit.ifBlank { "بدون وحدة فرعية" },
                            serial.fuelTypeOverride.ifBlank { item.fuelType },
                            serial.fuelTankCapacityOverride ?: item.fuelTankCapacity
                        )
                    }.forEach { (configuration, unitRows) ->
                        val (subUnit, fuelType, tankCapacity) = configuration
                        val count = unitRows.size.toDouble()
                        if (count > 0.0 && fuelType in selectedFuelTypes && tankCapacity > 0.0) {
                            rows.add(
                                FuelReportLine(
                                    warehouseName = warehouseName,
                                    itemName = item.name,
                                    subUnit = subUnit,
                                    machineCount = count,
                                    fuelType = fuelType,
                                    tankCapacityLiters = tankCapacity
                                )
                            )
                        }
                    }
                } else if (
                    selectedSerialStatuses.isEmpty() &&
                    selectedSerialSubUnits.isEmpty() &&
                    item.fuelType in selectedFuelTypes &&
                    item.fuelTankCapacity > 0.0
                ) {
                    rows.add(
                        FuelReportLine(
                            warehouseName = warehouseName,
                            itemName = item.name,
                            subUnit = "—",
                            machineCount = stock.currentStock,
                            fuelType = item.fuelType,
                            tankCapacityLiters = item.fuelTankCapacity
                        )
                    )
                }
            } else if (
                selectedSerialStatuses.isEmpty() &&
                selectedSerialSubUnits.isEmpty() &&
                item.fuelType in selectedFuelTypes &&
                item.fuelTankCapacity > 0.0
            ) {
                rows.add(
                    FuelReportLine(
                        warehouseName = warehouseName,
                        itemName = item.name,
                        subUnit = "—",
                        machineCount = stock.currentStock,
                        fuelType = item.fuelType,
                        tankCapacityLiters = item.fuelTankCapacity
                    )
                )
            }
        }
        rows.sortedWith(compareBy({ it.warehouseName }, { it.itemName }, { it.subUnit }))
    }
    val sortedFuelReportRows = remember(fuelReportRows, fuelSortColumn, fuelSortAscending) {
        val comparator = when (fuelSortColumn) {
            "item" -> compareBy<FuelReportLine> { it.itemName.lowercase(Locale.getDefault()) }
            "subUnit" -> compareBy<FuelReportLine> { it.subUnit.lowercase(Locale.getDefault()) }
            else -> compareBy<FuelReportLine> { it.warehouseName.lowercase(Locale.getDefault()) }
        }
        if (fuelSortAscending) fuelReportRows.sortedWith(comparator)
        else fuelReportRows.sortedWith(comparator.reversed())
    }
    fun buildFuelReportTable(): FuelReportTable {
        val warehouseNames = sortedFuelReportRows.map { it.warehouseName }.distinct()
        val selectedKeys = fuelColumnOrder.filter { key ->
            key in fuelSelectedColumns &&
                (key != "petrol" || "بترول" in selectedFuelTypes) &&
                (key != "diesel" || "ديزل" in selectedFuelTypes)
        }
        val visibleKeys = selectedKeys.ifEmpty { listOf("item") }
        val columns = visibleKeys.flatMap { key ->
            if (key == "warehouse" && fuelWarehouseDisplayMode == "VERTICAL" && warehouseNames.size > 1) {
                warehouseNames.map { name -> FuelReportDisplayColumn("warehouse::$name", name) }
            } else {
                listOf(FuelReportDisplayColumn(key, fuelColumnTitles[key].orEmpty()))
            }
        }

        val groupedRows: List<List<FuelReportLine>> = if (
            fuelWarehouseDisplayMode == "VERTICAL" && warehouseNames.size > 1
        ) {
            sortedFuelReportRows.groupBy {
                listOf(it.itemName, it.subUnit, it.fuelType, it.tankCapacityLiters.toString())
            }.values.toList()
        } else {
            sortedFuelReportRows.map { listOf(it) }
        }

        val rows = groupedRows.mapIndexed { rowIndex, group ->
            columns.map { column ->
                val key = column.key
                when {
                    key == "serial" -> (rowIndex + 1).toString()
                    key == "item" -> group.first().itemName
                    key == "subUnit" -> group.first().subUnit
                    key == "warehouse" -> group.first().warehouseName
                    key.startsWith("warehouse::") -> {
                        val warehouseName = key.removePrefix("warehouse::")
                        "%.0f".format(group.filter { it.warehouseName == warehouseName }.sumOf { it.machineCount })
                    }
                    key == "machineCount" -> "%.0f".format(group.sumOf { it.machineCount })
                    key == "fuelType" -> group.first().fuelType
                    key == "tankCapacity" -> "%.1f".format(group.first().tankCapacityLiters)
                    key == "petrol" -> "%.1f".format(group.filter { it.fuelType == "بترول" }.sumOf { it.requiredLiters })
                    key == "diesel" -> "%.1f".format(group.filter { it.fuelType == "ديزل" }.sumOf { it.requiredLiters })
                    else -> ""
                }
            }
        }.toMutableList()

        if (showReportTotals && rows.isNotEmpty()) {
            val petrol = sortedFuelReportRows.filter { it.fuelType == "بترول" }.sumOf { it.requiredLiters }
            val diesel = sortedFuelReportRows.filter { it.fuelType == "ديزل" }.sumOf { it.requiredLiters }
            val totalLabelColumnIndex = columns.indexOfFirst { it.key == "serial" || it.key == "item" }
                .takeIf { it >= 0 } ?: 0
            rows.add(columns.mapIndexed { index, column ->
                when {
                    index == totalLabelColumnIndex -> "الإجمالي"
                    column.key == "serial" || column.key == "item" -> ""
                    column.key == "warehouse" -> ""
                    column.key.startsWith("warehouse::") -> {
                        val warehouseName = column.key.removePrefix("warehouse::")
                        "%.0f".format(sortedFuelReportRows.filter { it.warehouseName == warehouseName }.sumOf { it.machineCount })
                    }
                    column.key == "machineCount" -> "%.0f".format(sortedFuelReportRows.sumOf { it.machineCount })
                    column.key == "petrol" -> "%.1f".format(petrol)
                    column.key == "diesel" -> "%.1f".format(diesel)
                    else -> ""
                }
            })
        }
        return FuelReportTable(columns, rows)
    }

    // Dynamic title based on report category
    val dynamicReportTitle = remember(selectedReportCategory) {
        when (selectedReportCategory) {
            "ALL_STOCK" -> "تقرير جرد المخزون العام"
            "IN_STOCK" -> "تقرير الأصناف التي تحتوي على كميات"
            "OUT_OF_STOCK" -> "تقرير المخزون المنتهي والنافد"
            "LOW_STOCK" -> "تقرير الأصناف التي بحاجة إلى إعادة طلب"
            "INWARD" -> "تقرير حركة التوريد والمشتريات"
            "DISBURSEMENT" -> "تقرير أوامر الصرف للجهات المستفيدة"
            "TRANSFER" -> "تقرير التحويلات المخزنية"
            "ITEM_FLOW" -> "تقرير حركة الوارد والمنصرف للأصناف"
            "FUEL_REQUIRED" -> "تقرير احتياج وقود الآليات"
            "AMMUNITION" -> "كشف الذخائر حسب الوحدات الفرعية"
            "EXCLUDED_STOCK" -> "تقرير الوحدات المستبعدة"
            "DELETED_ITEMS" -> "تقرير الأصناف والصفوف المحذوفة"
            "DELETED_EXCLUDED" -> "تقرير الوحدات المحذوفة من المستبعدات"
            else -> "تقرير المخزون"
        }
    }

    val ammunitionItemIds = remember(allItems, reportWarehouseItemPairs, selectedWarehouseIds.toList(), selectedItemIds.toList()) {
        allItems.filter { item ->
            item.category.trim().equals("ذخائر", ignoreCase = true) &&
                (selectedItemIds.isEmpty() || item.id in selectedItemIds) &&
                reportWarehouseItemPairs.any { pair ->
                    pair.second == item.id && (selectedWarehouseIds.isEmpty() || pair.first in selectedWarehouseIds)
                }
        }.map { it.id }.toSet()
    }
    val ammunitionSerials = remember(
        reportSerialRecords, ammunitionItemIds, selectedWarehouseIds.toList(), selectedSerialStatuses.toList(),
        selectedSerialSubUnits.toList()
    ) {
        reportSerialRecords.filter { serial ->
            serial.itemId in ammunitionItemIds &&
                (selectedWarehouseIds.isEmpty() || serial.warehouseId in selectedWarehouseIds) &&
                (selectedSerialStatuses.isEmpty() || selectedSerialStatuses.any { selected -> reportStatusMatches(serial.status, selected) }) &&
                (selectedSerialSubUnits.isEmpty() || serial.subUnit in selectedSerialSubUnits) &&
                !serial.isExcluded && serial.disbursedVoucherId == null
        }
    }
    val ammunitionSubUnits = remember(ammunitionSerials) {
        val namedSubUnits = ammunitionSerials.map { it.subUnit.trim() }
            .filter { it.isNotBlank() }.distinct().sorted()
        if (ammunitionSerials.any { it.subUnit.isBlank() }) namedSubUnits + "بدون وحدة فرعية"
        else namedSubUnits
    }
    LaunchedEffect(ammunitionSubUnits) {
        visibleAmmunitionSubUnits.retainAll { it in ammunitionSubUnits }
        ammunitionSubUnits.filter { it !in visibleAmmunitionSubUnits }.forEach {
            visibleAmmunitionSubUnits.add(it)
        }
    }
    val selectedAmmunitionSubUnits = ammunitionSubUnits.filter { it in visibleAmmunitionSubUnits }
    val ammunitionWarehouseOptions = remember(warehouses, selectedWarehouseIds.toList()) {
        warehouses.filter { selectedWarehouseIds.isEmpty() || it.id in selectedWarehouseIds }
    }
    val ammunitionWarehouseSlots: List<Long?> =
        if (ammunitionWarehouseDisplayMode == "VERTICAL" && ammunitionWarehouseOptions.isNotEmpty()) {
            ammunitionWarehouseOptions.map { it.id }
        } else listOf(null)
    val ammunitionSubUnitSlots: List<String?> = when {
        ammunitionSubUnitDisplayMode == "VERTICAL" -> selectedAmmunitionSubUnits.map { it }
        selectedAmmunitionSubUnits.isNotEmpty() -> listOf(null)
        else -> emptyList()
    }
    val ammunitionReportColumns = buildList<Triple<String, Long?, String?>> {
        ammunitionWarehouseSlots.forEach { warehouseId ->
            ammunitionSubUnitSlots.forEach { subUnit ->
                add(Triple("${warehouseId ?: "all"}::${subUnit ?: "all"}", warehouseId, subUnit))
            }
        }
    }
    LaunchedEffect(ammunitionReportColumns) {
        ammunitionReportColumns.forEach { column ->
            if (column.first !in ammunitionColumnWidths) ammunitionColumnWidths[column.first] = 110
        }
    }
    fun ammunitionColumnWidthForKey(key: String): Int =
        ammunitionColumnWidths[key] ?: when (key) {
            "sequence" -> 48
            "item" -> 160
            else -> 110
        }
    fun ammunitionColumnTitle(column: Triple<String, Long?, String?>): String {
        val warehouseName = column.second?.let { id ->
            ammunitionWarehouseOptions.firstOrNull { it.id == id }?.name
        }
        val subUnit = column.third
        return when {
            warehouseName != null && subUnit != null -> "$warehouseName / $subUnit"
            warehouseName != null -> warehouseName
            subUnit != null -> subUnit
            else -> "إجمالي الوحدات"
        }
    }
    val ammunitionExcelHeaders = listOf("م", "الصنف") + ammunitionReportColumns.map(::ammunitionColumnTitle)
    val ammunitionExcelRows: List<List<String>> = remember(
        ammunitionItemIds, allItems, ammunitionSerials, ammunitionReportColumns, selectedAmmunitionSubUnits
    ) {
        val ammoItems = allItems.filter { it.id in ammunitionItemIds }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
        val ammunitionCountsByItemWarehouseSubUnit = ammunitionSerials
            .groupingBy { serial ->
                Triple(
                    serial.itemId,
                    serial.warehouseId,
                    serial.subUnit.trim().ifBlank { "بدون وحدة فرعية" }
                )
            }
            .fold(0) { total, serial -> total + serial.quantity.coerceAtLeast(0) }
        fun countUnits(itemId: Long?, column: Triple<String, Long?, String?>): Int =
            ammunitionCountsByItemWarehouseSubUnit.entries.sumOf { (key, count) ->
                val matchesItem = itemId == null || key.first == itemId
                val matchesWarehouse = column.second == null || key.second == column.second
                val matchesSubUnit = if (column.third != null) {
                    key.third == column.third
                } else {
                    key.third in selectedAmmunitionSubUnits
                }
                if (matchesItem && matchesWarehouse && matchesSubUnit) count else 0
            }
        val dataRows = ammoItems.mapIndexed { index, item ->
            listOf((index + 1).toString(), item.name) +
                ammunitionReportColumns.map { column -> countUnits(item.id, column).toString() }
        }
        val totalRow = listOf("الإجمالي", "") +
            ammunitionReportColumns.map { column -> countUnits(null, column).toString() }
        dataRows + listOf(totalRow)
    }
    val ammunitionAvailableColumnKeys = listOf("sequence", "item") + ammunitionReportColumns.map { it.first }
    LaunchedEffect(ammunitionAvailableColumnKeys) {
        ammunitionAvailableColumnKeys.forEach { key ->
            if (key !in ammunitionColumnOrder) ammunitionColumnOrder.add(key)
        }
    }
    val ammunitionVisibleColumnKeys = ammunitionColumnOrder.filter { key ->
        key in ammunitionAvailableColumnKeys && key !in ammunitionHiddenColumns
    }
    val ammunitionVisibleColumnIndices = ammunitionVisibleColumnKeys.map { key ->
        when (key) {
            "sequence" -> 0
            "item" -> 1
            else -> ammunitionReportColumns.indexOfFirst { it.first == key } + 2
        }
    }
    val ammunitionVisibleHeaders = ammunitionVisibleColumnKeys.map { key ->
        when (key) {
            "sequence" -> "م"
            "item" -> "الصنف"
            else -> ammunitionReportColumns.firstOrNull { it.first == key }?.let(::ammunitionColumnTitle).orEmpty()
        }
    }
    val ammunitionVisibleColumnWidths = ammunitionVisibleColumnKeys.map(::ammunitionColumnWidthForKey)
    val ammunitionMergeTotalLabelAcrossFirstTwoColumns =
        ammunitionVisibleColumnKeys.take(2).toSet() == setOf("sequence", "item")
    val ammunitionTotalLabelKey = ammunitionVisibleColumnKeys.firstOrNull {
        it == "sequence" || it == "item"
    }
    val ammunitionVisibleRows = ammunitionExcelRows.mapIndexed { rowIndex, row ->
        val isTotalRow = rowIndex == ammunitionExcelRows.lastIndex
        ammunitionVisibleColumnIndices.mapIndexed { visibleIndex, sourceIndex ->
            if (!isTotalRow) {
                row.getOrElse(sourceIndex) { "" }
            } else {
                val key = ammunitionVisibleColumnKeys[visibleIndex]
                when {
                    key == ammunitionTotalLabelKey -> "الإجمالي"
                    key == "sequence" || key == "item" -> ""
                    else -> row.getOrElse(sourceIndex) { "" }
                }
            }
        }
    }

    val selectedWarehouseTitle = remember(warehouses, selectedWarehouseIds.size) {
        if (selectedWarehouseIds.isEmpty()) "كافة المخازن"
        else if (selectedWarehouseIds.size == 1) warehouses.find { it.id == selectedWarehouseIds.first() }?.name ?: "مخزن محدد"
        else "عدة مخازن مختارة (${selectedWarehouseIds.size})"
    }

    var lastGeneratedPdfFile by remember { mutableStateOf<File?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("reports_screen_root"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            TabRow(selectedTabIndex = 0) {
                Tab(selected = true, onClick = {}, text = { Text("تقارير المخزون") })
                Tab(selected = false, onClick = onOpenPersonnelReports, text = { Text("البشرية") })
            }
        }
        if (canViewPrivateReportTemplates) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("النماذج الخاصة", fontWeight = FontWeight.Bold)
                        TabRow(selectedTabIndex = privateModelsTab) {
                            Tab(
                                selected = privateModelsTab == 0,
                                onClick = { privateModelsTab = 0 },
                                text = { Text("النموذج الأول") }
                            )
                            Tab(
                                selected = privateModelsTab == 1,
                                onClick = {
                                    privateModelsTab = 1
                                    reportScope.launch {
                                        savedTemplates = viewModel.getSavedReportTemplates(templateOwnerKey, "inventory")
                                    }
                                },
                                text = { Text("التصاميم المحفوظة") }
                            )
                        }
                        if (privateModelsTab == 0) {
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { showMatrixReportDialog = true }
                            ) { Text("النموذج الأول — تقرير جرد المخازن") }
                        } else {
                            if (savedTemplates.isEmpty()) {
                                Text(
                                    "لا توجد تصاميم تقارير محفوظة لهذا المستخدم.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                savedTemplates.forEach { template ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            template.name,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                runCatching { applyInventoryTemplatePayload(template.payload) }
                                                    .onFailure {
                                                        makeCenteredToast(context, it.localizedMessage ?: "تعذر تطبيق التصميم", Toast.LENGTH_LONG).show()
                                                    }
                                            }
                                        ) { Text("اختيار") }
                                        OutlinedButton(
                                            onClick = { pendingDeleteTemplate = template }
                                        ) { Text("حذف") }
                                    }
                                    androidx.compose.material3.HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        }
        // Shared configurable header controls; its preview updates as the settings change.
        item {
            ReportHeaderSettingsEditor(
                settings = reportHeaderSettings,
                onSettingsChange = { reportHeaderSettings = it },
                organizationName = orgName,
                reportTitle = dynamicReportTitle,
            )
        }

        // 1. Report Type Tabs
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("نوع التقرير المطلوب استخراجه:", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "ALL_STOCK",
                                onClick = { selectedReportCategory = "ALL_STOCK" },
                                label = { Text("المخزون العام") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "IN_STOCK",
                                onClick = { selectedReportCategory = "IN_STOCK" },
                                label = { Text("المخزون الموجود") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "OUT_OF_STOCK",
                                onClick = { selectedReportCategory = "OUT_OF_STOCK" },
                                label = { Text("المخزون المنتهي") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "LOW_STOCK",
                                onClick = { selectedReportCategory = "LOW_STOCK" },
                                label = { Text("بحاجة إعادة طلب") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "EXCLUDED_STOCK",
                                onClick = { selectedReportCategory = "EXCLUDED_STOCK" },
                                label = { Text("المستبعدات") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "DELETED_ITEMS",
                                onClick = { selectedReportCategory = "DELETED_ITEMS" },
                                label = { Text("المحذوفات") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "DELETED_EXCLUDED",
                                onClick = { selectedReportCategory = "DELETED_EXCLUDED" },
                                label = { Text("المحذوف من المستبعدات") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "INWARD",
                                onClick = { selectedReportCategory = "INWARD" },
                                label = { Text("أوامر الوارد") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "DISBURSEMENT",
                                onClick = { selectedReportCategory = "DISBURSEMENT" },
                                label = { Text("المنصرف للجهات") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "ITEM_FLOW",
                                onClick = { selectedReportCategory = "ITEM_FLOW" },
                                label = { Text("حركة صنف") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "AMMUNITION",
                                onClick = { selectedReportCategory = "AMMUNITION" },
                                label = { Text("كشف الذخائر") }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedReportCategory == "FUEL_REQUIRED",
                                onClick = { selectedReportCategory = "FUEL_REQUIRED" },
                                label = { Text("حساب وقود الآليات") }
                            )
                        }
                    }
                }
            }
        }

        // Multi-select warehouse and beneficiary tabs on one horizontal row.
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("المخازن والجهات المستفيدة", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        item {
                            FilterChip(
                                selected = selectedWarehouseIds.isEmpty(),
                                onClick = { selectedWarehouseIds.clear() },
                                label = { Text("كل المخازن", fontSize = 10.sp, maxLines = 1) }
                            )
                        }
                        items(warehouses, key = { it.id }) { warehouse ->
                            FilterChip(
                                selected = warehouse.id in selectedWarehouseIds,
                                onClick = {
                                    if (warehouse.id in selectedWarehouseIds) selectedWarehouseIds.remove(warehouse.id)
                                    else selectedWarehouseIds.add(warehouse.id)
                                },
                                label = { Text(warehouse.name, fontSize = 10.sp, maxLines = 1) }
                            )
                        }
                        item {
                            FilterChip(
                                selected = selectedBeneficiaryEntities.isEmpty(),
                                onClick = { selectedBeneficiaryEntities.clear() },
                                label = { Text("كل الجهات", fontSize = 10.sp, maxLines = 1) }
                            )
                        }
                        items(beneficiaries.distinctBy { it.name }.sortedBy { it.name }, key = { it.id }) { beneficiary ->
                            FilterChip(
                                selected = beneficiary.name in selectedBeneficiaryEntities,
                                onClick = {
                                    if (beneficiary.name in selectedBeneficiaryEntities) selectedBeneficiaryEntities.remove(beneficiary.name)
                                    else selectedBeneficiaryEntities.add(beneficiary.name)
                                },
                                label = { Text("جهة: ${beneficiary.name}", fontSize = 10.sp, maxLines = 1) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showItemFilterDialog = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)
                        ) {
                            val count = selectedItemIds.size
                            Text(if (count == 0) "الأصناف" else "الأصناف ($count)", fontSize = 10.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showItemCategoryFilterDialog = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)
                        ) {
                            Text(
                                if (selectedItemCategories.isEmpty()) "الفئات (الكل)"
                                else "الفئات (${selectedItemCategories.size})",
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }

                    if (selectedReportCategory != "AMMUNITION" && !ammunitionOnlyCategorySelected &&
                        (serialEnabledItemIds.isNotEmpty() || reportSerialRecords.isNotEmpty())
                    ) {
                        Text(
                            if (ammunitionOnlyCategorySelected) "الكمية والوحدات الفرعية"
                            else "فلاتر حالات صفوف الأصناف",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            if (ammunitionOnlyCategorySelected) {
                                item {
                                    FilterChip(
                                        selected = true,
                                        onClick = {},
                                        enabled = false,
                                        label = { Text("الكمية", fontSize = 10.sp, maxLines = 1) }
                                    )
                                }
                            } else {
                                item {
                                    FilterChip(
                                        selected = selectedSerialStatuses.isEmpty() && selectedSerialSubUnits.isEmpty(),
                                        onClick = {
                                            selectedSerialStatuses.clear()
                                            selectedSerialSubUnits.clear()
                                        },
                                        label = { Text("كل الحالات والوحدات", fontSize = 10.sp, maxLines = 1) }
                                    )
                                }
                                items(serialStatusOptions) { status ->
                                    FilterChip(
                                        selected = status in selectedSerialStatuses,
                                        onClick = {
                                            if (status in selectedSerialStatuses) {
                                                selectedSerialStatuses.remove(status)
                                            } else {
                                                selectedSerialStatuses.add(status)
                                                listOf(
                                                    ReportGenerator.ReportColumn.SERIAL_NUMBER,
                                                    ReportGenerator.ReportColumn.ITEM_STATUS,
                                                    ReportGenerator.ReportColumn.SUB_UNIT
                                                ).forEach { if (it !in selectedColumns) selectedColumns.add(it) }
                                            }
                                        },
                                        label = { Text(status, fontSize = 10.sp, maxLines = 1) }
                                    )
                                }
                            }
                            items(serialSubUnitOptions) { subUnit ->
                                FilterChip(
                                    selected = subUnit in selectedSerialSubUnits,
                                    onClick = {
                                        if (subUnit in selectedSerialSubUnits) {
                                            selectedSerialSubUnits.remove(subUnit)
                                        } else {
                                            selectedSerialSubUnits.add(subUnit)
                                            listOf(
                                                ReportGenerator.ReportColumn.SERIAL_NUMBER,
                                                ReportGenerator.ReportColumn.ITEM_STATUS,
                                                ReportGenerator.ReportColumn.SUB_UNIT
                                            ).forEach { if (it !in selectedColumns) selectedColumns.add(it) }
                                        }
                                    },
                                    label = { Text("وحدة: $subUnit", fontSize = 10.sp, maxLines = 1) }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (selectedReportCategory != "AMMUNITION" && !ammunitionOnlyCategorySelected) {
                            OutlinedButton(
                                onClick = { showSupplierFilterDialog = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 5.dp)
                            ) {
                                val count = selectedSuppliers.size
                                Text(if (count == 0) "الموردون" else "الموردون ($count)", fontSize = 10.sp, maxLines = 1)
                            }
                        }
                        if (selectedReportCategory == "AMMUNITION" || ammunitionOnlyCategorySelected) {
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    "الكمية",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { showReceiverFilterDialog = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 5.dp)
                            ) {
                                val count = selectedReceivers.size
                                Text(if (count == 0) "المستلمون" else "المستلمون ($count)", fontSize = 10.sp, maxLines = 1)
                            }
                        }
                        if (selectedReportCategory != "AMMUNITION" && !ammunitionOnlyCategorySelected) {
                            OutlinedButton(
                                onClick = { showDisburserFilterDialog = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 5.dp)
                            ) {
                                val count = selectedDisbursers.size
                                Text(if (count == 0) "الصارفون" else "الصارفون ($count)", fontSize = 10.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        if (selectedReportCategory == "AMMUNITION") {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("كشف الذخائر حسب الوحدات الفرعية والمخازن", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "يعرض أعداد وحدات كل صنف وفق الوحدات الفرعية والمخازن المسموح بها.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = { showReportColumnSettings = !showReportColumnSettings },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (showReportColumnSettings) "إخفاء إعدادات الأعمدة" else "إظهار إعدادات الوحدات والأعمدة")
                        }
                        if (showReportColumnSettings) {
                            Text("الوحدات الفرعية التي ستظهر في التقرير", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            if (ammunitionSubUnits.isEmpty()) {
                                Text("لا توجد وحدات فرعية ضمن أصناف الذخائر المحددة.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                ammunitionSubUnits.forEach { subUnit ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            if (subUnit in visibleAmmunitionSubUnits) visibleAmmunitionSubUnits.remove(subUnit)
                                            else visibleAmmunitionSubUnits.add(subUnit)
                                        },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = subUnit in visibleAmmunitionSubUnits,
                                            onCheckedChange = { checked ->
                                                if (checked) {
                                                    if (subUnit !in visibleAmmunitionSubUnits) visibleAmmunitionSubUnits.add(subUnit)
                                                } else {
                                                    visibleAmmunitionSubUnits.remove(subUnit)
                                                }
                                            }
                                        )
                                        Text(subUnit)
                                    }
                                }
                            }
                            Text("طريقة عرض الوحدات الفرعية", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                FilterChip(
                                    selected = ammunitionSubUnitDisplayMode == "HORIZONTAL",
                                    onClick = { ammunitionSubUnitDisplayMode = "HORIZONTAL" },
                                    label = { Text("عرضي: إجمالي الوحدات") },
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = ammunitionSubUnitDisplayMode == "VERTICAL",
                                    onClick = { ammunitionSubUnitDisplayMode = "VERTICAL" },
                                    label = { Text("عمودي: عمود لكل وحدة") },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Text("طريقة عرض المخازن", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                FilterChip(
                                    selected = ammunitionWarehouseDisplayMode == "HORIZONTAL",
                                    onClick = { ammunitionWarehouseDisplayMode = "HORIZONTAL" },
                                    label = { Text("عرضي: إجمالي المخازن") },
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = ammunitionWarehouseDisplayMode == "VERTICAL",
                                    onClick = { ammunitionWarehouseDisplayMode = "VERTICAL" },
                                    label = { Text("عمودي: عمود لكل مخزن") },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Text("الأعمدة الظاهرة وترتيبها وعرضها", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            val orderedAmmunitionSettingsKeys = ammunitionColumnOrder.filter { it in ammunitionAvailableColumnKeys }
                            orderedAmmunitionSettingsKeys.forEachIndexed { orderIndex, key ->
                                val columnTitle = when (key) {
                                    "sequence" -> "م"
                                    "item" -> "الصنف"
                                    else -> ammunitionReportColumns.firstOrNull { it.first == key }
                                        ?.let(::ammunitionColumnTitle).orEmpty()
                                }
                                val visible = key !in ammunitionHiddenColumns
                                val visibleStaticCountAfterHide = listOf("sequence", "item").count {
                                    it in ammunitionAvailableColumnKeys && it !in ammunitionHiddenColumns && it != key
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Checkbox(
                                        checked = visible,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                ammunitionHiddenColumns.remove(key)
                                            } else if (
                                                ammunitionVisibleColumnKeys.size > 1 &&
                                                (key !in setOf("sequence", "item") || visibleStaticCountAfterHide > 0)
                                            ) {
                                                if (key !in ammunitionHiddenColumns) ammunitionHiddenColumns.add(key)
                                            }
                                        }
                                    )
                                    Text(
                                        columnTitle,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    TextButton(
                                        enabled = orderIndex > 0,
                                        onClick = {
                                            val targetKey = orderedAmmunitionSettingsKeys.getOrNull(orderIndex - 1)
                                            val from = ammunitionColumnOrder.indexOf(key)
                                            val target = ammunitionColumnOrder.indexOf(targetKey)
                                            if (targetKey != null && from >= 0 && target >= 0) {
                                                val moved = ammunitionColumnOrder.removeAt(from)
                                                ammunitionColumnOrder.add(target, moved)
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("↑") }
                                    TextButton(
                                        enabled = orderIndex < orderedAmmunitionSettingsKeys.lastIndex,
                                        onClick = {
                                            val targetKey = orderedAmmunitionSettingsKeys.getOrNull(orderIndex + 1)
                                            val from = ammunitionColumnOrder.indexOf(key)
                                            val target = ammunitionColumnOrder.indexOf(targetKey)
                                            if (targetKey != null && from >= 0 && target >= 0) {
                                                val moved = ammunitionColumnOrder.removeAt(from)
                                                ammunitionColumnOrder.add(target, moved)
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("↓") }
                                    IconButton(
                                        onClick = {
                                            ammunitionColumnWidths[key] =
                                                (ammunitionColumnWidthForKey(key) - 10).coerceAtLeast(44)
                                        }
                                    ) { Icon(Icons.Default.Remove, contentDescription = "تصغير عرض العمود", modifier = Modifier.size(16.dp)) }
                                    Text("${ammunitionColumnWidthForKey(key)}", style = MaterialTheme.typography.labelSmall)
                                    IconButton(
                                        onClick = {
                                            ammunitionColumnWidths[key] =
                                                (ammunitionColumnWidthForKey(key) + 10).coerceAtMost(300)
                                        }
                                    ) { Icon(Icons.Default.Add, contentDescription = "تكبير عرض العمود", modifier = Modifier.size(16.dp)) }
                                }
                            }
                        }
                        if (ammunitionItemIds.isEmpty()) {
                            Text("لا توجد أصناف من فئة الذخائر ضمن المخازن والفلاتر المحددة.")
                        } else {
                            Text("المعاينة المباشرة للتقرير (${ammunitionItemIds.size} صنف)", fontWeight = FontWeight.Bold)
                            Column(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                Row(
                                    modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer).padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ammunitionVisibleColumnKeys.forEachIndexed { index, key ->
                                        Column(
                                            modifier = Modifier.width(ammunitionVisibleColumnWidths[index].dp).padding(horizontal = 3.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                ammunitionVisibleHeaders[index],
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 2,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }
                                ammunitionVisibleRows.forEachIndexed { rowIndex, row ->
                                    val isTotalRow = rowIndex == ammunitionVisibleRows.lastIndex
                                    Row(
                                        modifier = Modifier
                                            .background(
                                                if (isTotalRow) MaterialTheme.colorScheme.secondaryContainer
                                                else if (rowIndex % 2 == 0) MaterialTheme.colorScheme.surface
                                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                            )
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        row.forEachIndexed { columnIndex, value ->
                                            if (isTotalRow && ammunitionMergeTotalLabelAcrossFirstTwoColumns && columnIndex == 1) {
                                                return@forEachIndexed
                                            }
                                            val width = if (isTotalRow && ammunitionMergeTotalLabelAcrossFirstTwoColumns && columnIndex == 0) {
                                                (ammunitionVisibleColumnWidths[0] + ammunitionVisibleColumnWidths[1]).dp
                                            } else ammunitionVisibleColumnWidths[columnIndex].dp
                                            Text(
                                                value,
                                                modifier = Modifier.width(width).padding(horizontal = 4.dp),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = if (isTotalRow) FontWeight.ExtraBold
                                                    else if (ammunitionVisibleColumnKeys[columnIndex] == "item") FontWeight.SemiBold else FontWeight.Normal,
                                                softWrap = true
                                            )
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val headers = ammunitionVisibleHeaders.toList()
                                        val rows = ammunitionVisibleRows.map { it.toList() }
                                        val widths = ammunitionVisibleColumnWidths.map { it.toFloat() }
                                        val title = dynamicReportTitle
                                        val organization = orgName.ifBlank { "مخزني الذكي" }
                                        val user = appUserName.ifBlank { "مستخدم التطبيق" }
                                        val totalItems = ammunitionItemIds.size
                                        val labelSpan = if (ammunitionMergeTotalLabelAcrossFirstTwoColumns) 2 else 1
                                        val header = reportHeaderSettings
                                        generateReportInBackground(
                                            createFile = {
                                                PersonnelReportGenerator.generatePdf(
                                                    context = context,
                                                    organizationName = organization,
                                                    title = title,
                                                    userName = user,
                                                    headers = headers,
                                                    rows = rows,
                                                    landscape = true,
                                                    totalsEnabled = false,
                                                    totalPeopleCount = totalItems,
                                                    totalLabelSpan = labelSpan,
                                                    totalCountLabel = "إجمالي أصناف الذخائر",
                                                    columnWidths = widths,
                                                    headerSettings = header
                                                )
                                            },
                                            onCreated = { file ->
                                                ReportGenerator.viewFile(context, file, "application/pdf")
                                            }
                                        )
                                    }
                                ) {
                                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("معاينة PDF")
                                }
                                Button(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val headers = ammunitionVisibleHeaders.toList()
                                        val rows = ammunitionVisibleRows.map { it.toList() }
                                        val widths = ammunitionVisibleColumnWidths.map { it.toFloat() }
                                        val title = dynamicReportTitle
                                        val organization = orgName.ifBlank { "مخزني الذكي" }
                                        val user = appUserName.ifBlank { "مستخدم التطبيق" }
                                        val totalItems = ammunitionItemIds.size
                                        val labelSpan = if (ammunitionMergeTotalLabelAcrossFirstTwoColumns) 2 else 1
                                        val header = reportHeaderSettings
                                        generateReportInBackground(
                                            createFile = {
                                                PersonnelReportGenerator.generatePdf(
                                                    context = context,
                                                    organizationName = organization,
                                                    title = title,
                                                    userName = user,
                                                    headers = headers,
                                                    rows = rows,
                                                    landscape = true,
                                                    totalsEnabled = false,
                                                    totalPeopleCount = totalItems,
                                                    totalLabelSpan = labelSpan,
                                                    totalCountLabel = "إجمالي أصناف الذخائر",
                                                    columnWidths = widths,
                                                    headerSettings = header
                                                )
                                            },
                                            onCreated = { file ->
                                                ReportGenerator.shareFile(context, file, "application/pdf", "حفظ ومشاركة كشف الذخائر PDF")
                                            }
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                                ) {
                                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("حفظ PDF")
                                }
                            }
                            Button(
                                onClick = {
                                    val headers = ammunitionVisibleHeaders.toList()
                                    val rows = ammunitionVisibleRows.map { it.toList() }
                                    val widths = ammunitionVisibleColumnWidths.map { (it / 7).coerceIn(6, 42) }
                                    val integerColumns = ammunitionVisibleColumnKeys.mapIndexedNotNull { index, key ->
                                        index.takeIf { key !in setOf("sequence", "item") }
                                    }.toSet()
                                    val title = dynamicReportTitle
                                    val mergeLabel = ammunitionMergeTotalLabelAcrossFirstTwoColumns
                                    generateReportInBackground(
                                        createFile = {
                                            ExcelWorkbookWriter.create(
                                                context = context,
                                                title = title,
                                                headers = headers,
                                                rows = rows,
                                                totalRowIndices = setOf(rows.lastIndex),
                                                mergeTotalLabelAcrossFirstTwoColumns = mergeLabel,
                                                columnWidths = widths,
                                                pageOrientation = "landscape",
                                                integerInputColumns = integerColumns
                                            )
                                        },
                                        onCreated = { file ->
                                            pendingExcelExport = file
                                            excelSaveLauncher.launch(file.name)
                                        }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen)
                            ) {
                                Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تصدير كشف الذخائر إلى Excel")
                            }
                            ReportArchiveControls(
                                viewModel = viewModel,
                                ownerKey = templateOwnerKey,
                                reportType = "inventory",
                                categoryKey = "AMMUNITION",
                                categoryName = dynamicReportTitle,
                                reportTitle = dynamicReportTitle,
                                rows = emptyList(),
                                selectedColumns = emptySet(),
                                columnOrder = emptyList(),
                                snapshotHeaders = ammunitionVisibleHeaders,
                                snapshotColumnIds = ammunitionVisibleColumnKeys,
                                snapshotRows = ammunitionVisibleRows.dropLast(1),
                                snapshotRowKeys = allItems.filter { it.id in ammunitionItemIds }
                                    .sortedBy { it.name.lowercase(Locale.ROOT) }
                                    .map { "ammunition:${it.id}" }
                            )
                        }
                    }
                }
            }
        }

        if (selectedReportCategory == "FUEL_REQUIRED") {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("حساب كمية الوقود المطلوبة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "الحساب يفترض تعبئة خزان كل آلية بالكامل مرة واحدة: عدد الآليات المتاحة × سعة الخزان المسجلة للصنف.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("نوع الوقود المطلوب إظهاره", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = "بترول" in selectedFuelTypes,
                                onClick = {
                                    if ("بترول" in selectedFuelTypes) selectedFuelTypes.remove("بترول")
                                    else selectedFuelTypes.add("بترول")
                                },
                                label = { Text("بترول") }
                            )
                            FilterChip(
                                selected = "ديزل" in selectedFuelTypes,
                                onClick = {
                                    if ("ديزل" in selectedFuelTypes) selectedFuelTypes.remove("ديزل")
                                    else selectedFuelTypes.add("ديزل")
                                },
                                label = { Text("ديزل") }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = showReportTotals, onCheckedChange = { showReportTotals = it })
                            Text("إظهار صف الإجمالي أسفل آخر آلية")
                        }
                        Text("اتجاه ورقة التقرير", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            FilterChip(
                                selected = fuelPageOrientation == ReportGenerator.PageOrientation.PORTRAIT,
                                onClick = { fuelPageOrientation = ReportGenerator.PageOrientation.PORTRAIT },
                                label = { Text("طولي") },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = fuelPageOrientation == ReportGenerator.PageOrientation.LANDSCAPE,
                                onClick = { fuelPageOrientation = ReportGenerator.PageOrientation.LANDSCAPE },
                                label = { Text("عرضي") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text("طريقة عرض المخازن", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            FilterChip(
                                selected = fuelWarehouseDisplayMode == "HORIZONTAL",
                                onClick = { fuelWarehouseDisplayMode = "HORIZONTAL" },
                                label = { Text("أفقي: صف لكل مخزن") },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = fuelWarehouseDisplayMode == "VERTICAL",
                                onClick = { fuelWarehouseDisplayMode = "VERTICAL" },
                                label = { Text("عمودي: عمود لكل مخزن") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedButton(
                            onClick = { showReportColumnSettings = !showReportColumnSettings },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (showReportColumnSettings) "إخفاء إعدادات الأعمدة" else "إظهار إعدادات الأعمدة وترتيبها")
                        }
                        if (showReportColumnSettings) {
                            Text("الأعمدة الظاهرة وترتيبها وعرضها", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            fuelColumnOrder.forEachIndexed { orderIndex, key ->
                                val enabled = key in fuelSelectedColumns &&
                                    (key != "petrol" || "بترول" in selectedFuelTypes) &&
                                    (key != "diesel" || "ديزل" in selectedFuelTypes)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Checkbox(
                                        checked = key in fuelSelectedColumns,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                if (key !in fuelSelectedColumns) fuelSelectedColumns.add(key)
                                            } else {
                                                fuelSelectedColumns.remove(key)
                                            }
                                        }
                                    )
                                    Text(
                                        fuelColumnTitles[key].orEmpty(),
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    TextButton(
                                        enabled = orderIndex > 0,
                                        onClick = {
                                            val moved = fuelColumnOrder.removeAt(orderIndex)
                                            fuelColumnOrder.add(orderIndex - 1, moved)
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("↑") }
                                    TextButton(
                                        enabled = orderIndex < fuelColumnOrder.lastIndex,
                                        onClick = {
                                            val moved = fuelColumnOrder.removeAt(orderIndex)
                                            fuelColumnOrder.add(orderIndex + 1, moved)
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("↓") }
                                    IconButton(
                                        onClick = { fuelColumnWidths[key] = ((fuelColumnWidths[key] ?: 100) - 10).coerceAtLeast(42) }
                                    ) { Icon(Icons.Default.Remove, contentDescription = "تصغير عرض العمود", modifier = Modifier.size(16.dp)) }
                                    Text("${fuelColumnWidths[key] ?: 100}", style = MaterialTheme.typography.labelSmall)
                                    IconButton(
                                        onClick = { fuelColumnWidths[key] = ((fuelColumnWidths[key] ?: 100) + 10).coerceAtMost(280) }
                                    ) { Icon(Icons.Default.Add, contentDescription = "تكبير عرض العمود", modifier = Modifier.size(16.dp)) }
                                }
                            }
                        }
                        Text("فرز الأصناف حسب", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                            FilterChip(selected = fuelSortColumn == "warehouse", onClick = { fuelSortColumn = "warehouse" }, label = { Text("المخزن") })
                            FilterChip(selected = fuelSortColumn == "item", onClick = { fuelSortColumn = "item" }, label = { Text("الصنف") })
                            FilterChip(selected = fuelSortColumn == "subUnit", onClick = { fuelSortColumn = "subUnit" }, label = { Text("الوحدة الفرعية") })
                            TextButton(onClick = { fuelSortAscending = !fuelSortAscending }) {
                                Text(if (fuelSortAscending) "تصاعدي ↑" else "تنازلي ↓")
                            }
                        }
                        Text(
                            "الفلاتر الحالية للمخازن والأصناف والوحدات الفرعية تنطبق على هذا التقرير أيضاً.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (selectedFuelTypes.isEmpty()) {
                            Text("اختر البترول أو الديزل أو كليهما.")
                        } else if (sortedFuelReportRows.isEmpty()) {
                            Text("لا توجد آليات مطابقة للفلاتر المحددة أو لم تُدخل بيانات نوع الوقود وسعة الخزان للأصناف.")
                        } else {
                            val fuelTable = buildFuelReportTable()
                            val tableScroll = rememberScrollState()
                            Column(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(tableScroll)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    fuelTable.columns.forEach { column ->
                                        Text(
                                            column.title,
                                            modifier = Modifier.width((fuelColumnWidths[column.key.substringBefore("::")] ?: 100).dp),
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                fuelTable.rows.forEachIndexed { rowIndex, row ->
                                    val isTotal = showReportTotals && rowIndex == fuelTable.rows.lastIndex
                                    Row(
                                        modifier = Modifier
                                            .background(
                                                if (isTotal) MaterialTheme.colorScheme.secondaryContainer
                                                else if (rowIndex % 2 == 0) MaterialTheme.colorScheme.surface
                                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                            )
                                            .padding(vertical = if (isTotal) 9.dp else 8.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val mergeFuelTotalLabel = fuelTable.columns.size >= 2 &&
                                            fuelTable.columns[0].key == "serial" && fuelTable.columns[1].key == "item"
                                        val totalLabelColumnIndex = if (mergeFuelTotalLabel) 0 else {
                                            fuelTable.columns.indexOfFirst { it.key == "serial" || it.key == "item" }
                                                .takeIf { it >= 0 } ?: 0
                                        }
                                        val mergedFuelTotalWidth = if (mergeFuelTotalLabel) {
                                            (fuelColumnWidths[fuelTable.columns[0].key.substringBefore("::")] ?: 100) +
                                                (fuelColumnWidths[fuelTable.columns[1].key.substringBefore("::")] ?: 100)
                                        } else fuelColumnWidths[fuelTable.columns[totalLabelColumnIndex].key.substringBefore("::")] ?: 100
                                        row.forEachIndexed { columnIndex, value ->
                                            val column = fuelTable.columns[columnIndex]
                                            val mergedContinuation = isTotal && mergeFuelTotalLabel && columnIndex == 1
                                            if (!mergedContinuation) {
                                                val cellWidth = if (isTotal && columnIndex == totalLabelColumnIndex) {
                                                    mergedFuelTotalWidth
                                                } else fuelColumnWidths[column.key.substringBefore("::")] ?: 100
                                                Text(
                                                    value,
                                                    modifier = Modifier.width(cellWidth.dp),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = if (isTotal) FontWeight.ExtraBold else
                                                        if (column.key == "item") FontWeight.SemiBold else FontWeight.Normal,
                                                    softWrap = true
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val columns = fuelTable.columns.toList()
                                        val headers = columns.map { it.title }
                                        val rows = fuelTable.rows.map { it.toList() }
                                        val landscape = fuelPageOrientation == ReportGenerator.PageOrientation.LANDSCAPE
                                        val totalMachines = sortedFuelReportRows.sumOf { it.machineCount }.toInt()
                                        val labelSpan = if (
                                            columns.size >= 2 && columns[0].key == "serial" && columns[1].key == "item"
                                        ) 2 else 1
                                        val widths = columns.map {
                                            (fuelColumnWidths[it.key.substringBefore("::")] ?: 100).toFloat()
                                        }
                                        val title = dynamicReportTitle
                                        val organization = orgName.ifBlank { "مخزني الذكي" }
                                        val user = appUserName.ifBlank { "مستخدم التطبيق" }
                                        val header = reportHeaderSettings
                                        generateReportInBackground(
                                            createFile = {
                                                PersonnelReportGenerator.generatePdf(
                                                    context = context,
                                                    organizationName = organization,
                                                    title = title,
                                                    userName = user,
                                                    headers = headers,
                                                    rows = rows,
                                                    landscape = landscape,
                                                    totalsEnabled = false,
                                                    totalPeopleCount = totalMachines,
                                                    totalLabelSpan = labelSpan,
                                                    totalCountLabel = "إجمالي الآليات",
                                                    columnWidths = widths,
                                                    headerSettings = header
                                                )
                                            },
                                            onCreated = { file ->
                                                ReportGenerator.viewFile(context, file, "application/pdf")
                                            }
                                        )
                                    }
                                ) {
                                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("معاينة PDF")
                                }
                                Button(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val columns = fuelTable.columns.toList()
                                        val headers = columns.map { it.title }
                                        val rows = fuelTable.rows.map { it.toList() }
                                        val landscape = fuelPageOrientation == ReportGenerator.PageOrientation.LANDSCAPE
                                        val totalMachines = sortedFuelReportRows.sumOf { it.machineCount }.toInt()
                                        val labelSpan = if (
                                            columns.size >= 2 && columns[0].key == "serial" && columns[1].key == "item"
                                        ) 2 else 1
                                        val widths = columns.map {
                                            (fuelColumnWidths[it.key.substringBefore("::")] ?: 100).toFloat()
                                        }
                                        val title = dynamicReportTitle
                                        val organization = orgName.ifBlank { "مخزني الذكي" }
                                        val user = appUserName.ifBlank { "مستخدم التطبيق" }
                                        val header = reportHeaderSettings
                                        generateReportInBackground(
                                            createFile = {
                                                PersonnelReportGenerator.generatePdf(
                                                    context = context,
                                                    organizationName = organization,
                                                    title = title,
                                                    userName = user,
                                                    headers = headers,
                                                    rows = rows,
                                                    landscape = landscape,
                                                    totalsEnabled = false,
                                                    totalPeopleCount = totalMachines,
                                                    totalLabelSpan = labelSpan,
                                                    totalCountLabel = "إجمالي الآليات",
                                                    columnWidths = widths,
                                                    headerSettings = header
                                                )
                                            },
                                            onCreated = { file ->
                                                ReportGenerator.shareFile(context, file, "application/pdf", "حفظ ومشاركة تقرير الوقود PDF")
                                            }
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                                ) {
                                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("حفظ PDF")
                                }
                            }
                            Button(
                                onClick = {
                                    val columns = fuelTable.columns.toList()
                                    val headers = columns.map { it.title }
                                    val rows = fuelTable.rows.map { it.toList() }
                                    val totalIndices = rows.indices.filter { index ->
                                        rows[index].firstOrNull().orEmpty().startsWith("الإجمالي")
                                    }.toSet()
                                    val mergeLabel = columns.size >= 2 &&
                                        columns[0].key == "serial" && columns[1].key == "item"
                                    val widths = columns.map {
                                        fuelColumnWidths[it.key.substringBefore("::")] ?: 100
                                    }
                                    val title = dynamicReportTitle
                                    val orientation = if (fuelPageOrientation == ReportGenerator.PageOrientation.LANDSCAPE) "landscape" else "portrait"
                                    generateReportInBackground(
                                        createFile = {
                                            ExcelWorkbookWriter.create(
                                                context = context,
                                                title = title,
                                                headers = headers,
                                                rows = rows,
                                                totalRowIndices = totalIndices,
                                                mergeTotalLabelAcrossFirstTwoColumns = mergeLabel,
                                                columnWidths = widths,
                                                pageOrientation = orientation
                                            )
                                        },
                                        onCreated = { file ->
                                            pendingExcelExport = file
                                            excelSaveLauncher.launch(file.name)
                                        }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen)
                            ) {
                                Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تصدير تقرير الوقود إلى Excel")
                            }
                            val fuelArchiveRowKeys = buildList {
                                val itemIndex = fuelTable.columns.indexOfFirst { it.key == "item" }
                                val subUnitIndex = fuelTable.columns.indexOfFirst { it.key == "subUnit" }
                                val warehouseIndex = fuelTable.columns.indexOfFirst { it.key == "warehouse" }
                                val occurrences = mutableMapOf<String, Int>()
                                fuelTable.rows.forEach { row ->
                                    if (row.firstOrNull().orEmpty().startsWith("الإجمالي")) return@forEach
                                    val itemName = row.getOrNull(itemIndex).orEmpty()
                                    val subUnit = row.getOrNull(subUnitIndex).orEmpty()
                                    val warehouseName = row.getOrNull(warehouseIndex).orEmpty()
                                    val base = "fuel:${itemName}:${subUnit}:${warehouseName}"
                                    val occurrence = occurrences.getOrDefault(base, 0)
                                    occurrences[base] = occurrence + 1
                                    add("$base#$occurrence")
                                }
                            }
                            ReportArchiveControls(
                                viewModel = viewModel,
                                ownerKey = templateOwnerKey,
                                reportType = "inventory",
                                categoryKey = "FUEL_REQUIRED",
                                categoryName = dynamicReportTitle,
                                reportTitle = dynamicReportTitle,
                                rows = emptyList(),
                                selectedColumns = emptySet(),
                                columnOrder = emptyList(),
                                snapshotHeaders = fuelTable.columns.map { it.title },
                                snapshotColumnIds = fuelTable.columns.map { it.key },
                                snapshotRows = fuelTable.rows,
                                snapshotRowKeys = fuelArchiveRowKeys
                            )
                        }
                    }
                }
            }
        }

        if (selectedReportCategory != "FUEL_REQUIRED" && selectedReportCategory != "AMMUNITION") {
            item {
                OutlinedButton(
                    onClick = { showReportColumnSettings = !showReportColumnSettings },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (showReportColumnSettings) "إخفاء إعدادات الأعمدة" else "إظهار إعدادات الأعمدة وترتيبها")
                }
            }
            if (showReportColumnSettings) {
                item {
                    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("الأعمدة الظاهرة وترتيب عرضها في التقرير:", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(6.dp))
                            val allCols = ReportGenerator.ReportColumn.values().filter { column ->
                                selectedReportCategory == "EXCLUDED_STOCK" ||
                                    (column != ReportGenerator.ReportColumn.EXCLUSION_DATE &&
                                        column != ReportGenerator.ReportColumn.EXCLUSION_REASON)
                            }
                            val orderedVisibleCols = columnOrder.filter { it in allCols }
                            orderedVisibleCols.forEachIndexed { orderIndex, col ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Checkbox(
                                        checked = selectedColumns.contains(col),
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                if (col !in selectedColumns) selectedColumns.add(col)
                                            } else if (selectedColumns.size > 1) {
                                                selectedColumns.remove(col)
                                            }
                                        }
                                    )
                                    Text(col.titleAr, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    TextButton(
                                        enabled = orderIndex > 0,
                                        onClick = { moveReportColumn(col, -1) },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("↑") }
                                    TextButton(
                                        enabled = orderIndex < orderedVisibleCols.lastIndex,
                                        onClick = { moveReportColumn(col, 1) },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("↓") }
                                    IconButton(
                                        onClick = { resizeReportColumn(col, -10) }
                                    ) {
                                        Icon(Icons.Default.Remove, contentDescription = "تصغير عرض العمود", modifier = Modifier.size(16.dp))
                                    }
                                    Text("${columnWidths[col] ?: 110}", style = MaterialTheme.typography.labelSmall)
                                    IconButton(
                                        onClick = { resizeReportColumn(col, 10) }
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "تكبير عرض العمود", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Column layout selectors are independent and appear when the relevant field has multiple values.
        val showWarehouseLayout = selectedWarehouseIds.size > 1
        val showReceiverLayout = selectedReceivers.size > 1
        val showDisburserLayout = selectedDisbursers.size > 1
        val showEntityLayout = selectedBeneficiaryEntities.size > 1
        val showSubUnitLayout = selectedSerialSubUnits.size > 1
        if (selectedReportCategory != "FUEL_REQUIRED" && selectedReportCategory != "AMMUNITION" && (showWarehouseLayout || showReceiverLayout || showDisburserLayout || showEntityLayout || showSubUnitLayout)) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("طريقة عرض الأعمدة", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        @Composable fun ColumnLayoutPicker(title: String, mode: String, onMode: (String) -> Unit, modifier: Modifier = Modifier) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
                                Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    FilterChip(selected = mode == "HORIZONTAL", onClick = { onMode("HORIZONTAL") }, label = { Text("أفقي", fontSize = 10.sp) })
                                    FilterChip(selected = mode == "VERTICAL", onClick = { onMode("VERTICAL") }, label = { Text("عمودي", fontSize = 10.sp) })
                                }
                            }
                        }
                        if (showWarehouseLayout) {
                            ColumnLayoutPicker("المخزن (${selectedWarehouseIds.size})", warehouseDisplayMode, { warehouseDisplayMode = it }, Modifier.fillMaxWidth())
                        }
                        if (showSubUnitLayout) {
                            ColumnLayoutPicker("الوحدات الفرعية (${selectedSerialSubUnits.size})", subUnitDisplayMode, { subUnitDisplayMode = it }, Modifier.fillMaxWidth())
                        }
                        if (showReceiverLayout || showDisburserLayout) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                if (showReceiverLayout) ColumnLayoutPicker("المستلم (${selectedReceivers.size})", receiverDisplayMode, { receiverDisplayMode = it }, Modifier.weight(1f))
                                if (showDisburserLayout) ColumnLayoutPicker("القائم بالصرف (${selectedDisbursers.size})", disburserDisplayMode, { disburserDisplayMode = it }, Modifier.weight(1f))
                            }
                        }
                        if (showEntityLayout) {
                            androidx.compose.material3.HorizontalDivider()
                            Text("الجهات المستفيدة (${selectedBeneficiaryEntities.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = entitiesDisplayMode == "HORIZONTAL", onClick = { entitiesDisplayMode = "HORIZONTAL" }, label = { Text("أفقي: عمود موحد") }, modifier = Modifier.weight(1f))
                                FilterChip(selected = entitiesDisplayMode == "VERTICAL", onClick = { entitiesDisplayMode = "VERTICAL" }, label = { Text("عمودي: عمود لكل جهة") }, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        if (selectedReportCategory != "FUEL_REQUIRED" && selectedReportCategory != "AMMUNITION") {
        // 6. Export & Share Action Buttons (Direct Preview, Share PDF, Share Excel)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = dynamicReportTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { templateName = ""; showSaveTemplateDialog = true }) {
                            Text("حفظ طريقة التقرير", fontSize = 11.sp)
                        }
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { showTemplatesDialog = true }) {
                            Text("الطرق المحفوظة (${savedTemplates.size})", fontSize = 11.sp)
                        }
                    }
                    Text("اتجاه ورقة التقرير", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        FilterChip(
                            selected = reportPageOrientation == ReportGenerator.PageOrientation.PORTRAIT,
                            onClick = { reportPageOrientation = ReportGenerator.PageOrientation.PORTRAIT },
                            label = { Text("طولي") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = reportPageOrientation == ReportGenerator.PageOrientation.LANDSCAPE,
                            onClick = { reportPageOrientation = ReportGenerator.PageOrientation.LANDSCAPE },
                            label = { Text("عرضي") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = showReportTotals,
                            onClick = { showReportTotals = !showReportTotals },
                            label = { Text("سطر الإجمالي") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (showReportTotals) {
                        Text("اختر إعداد الإجمالي لكل عمود ظاهر في المعاينة", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(totalColumnTabs, key = { it.key }) { tab ->
                                val mode = selectedTotalModes[tab.key] ?: "HIDDEN"
                                Box {
                                    FilterChip(
                                        selected = mode != "HIDDEN",
                                        onClick = { expandedTotalColumnMenu = tab.key },
                                        label = { Text(tab.title, fontSize = 10.sp, maxLines = 1) }
                                    )
                                    DropdownMenu(
                                        expanded = expandedTotalColumnMenu == tab.key,
                                        onDismissRequest = { expandedTotalColumnMenu = null }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("إظهار الإجمالي") },
                                            enabled = tab.supportsMath,
                                            onClick = { setInventoryTotalMode(tab.key, "SUM") }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("إظهار عدد الأصناف") },
                                            onClick = { setInventoryTotalMode(tab.key, "COUNT") }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("إظهار المتوسط الحسابي") },
                                            enabled = tab.supportsMath,
                                            onClick = { setInventoryTotalMode(tab.key, "AVERAGE") }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("إخفاء الإجمالي") },
                                            onClick = { setInventoryTotalMode(tab.key, "HIDDEN") }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    val activeEntityCols = if (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1) selectedBeneficiaryEntities.toList() else emptyList()
                    val activeWarehouseCols = if (warehouseDisplayMode == "VERTICAL" && selectedWarehouseIds.size > 1) selectedWarehouseIds.mapNotNull { id -> warehouses.find { it.id == id }?.name } else emptyList()
                    val activeReceiverCols = if (receiverDisplayMode == "VERTICAL" && selectedReceivers.size > 1) selectedReceivers.toList() else emptyList()
                    val activeDisburserCols = if (disburserDisplayMode == "VERTICAL" && selectedDisbursers.size > 1) selectedDisbursers.toList() else emptyList()
                    val activeSubUnitCols = if (subUnitDisplayMode == "VERTICAL" && selectedSerialSubUnits.size > 1) selectedSerialSubUnits.toList() else emptyList()
                    val activeDimensionColumns = mapOf(
                        ReportGenerator.ReportColumn.WAREHOUSE to activeWarehouseCols,
                        ReportGenerator.ReportColumn.RECEIVER to activeReceiverCols,
                        ReportGenerator.ReportColumn.DISBURSER to activeDisburserCols,
                        ReportGenerator.ReportColumn.SUB_UNIT to activeSubUnitCols
                    ).filterValues { it.isNotEmpty() }

                    // Capture immutable report inputs before dispatching document creation off the UI thread.
                    val exportTitle = dynamicReportTitle
                    val exportWarehouseTitle = selectedWarehouseTitle
                    val exportRows = reportRowsForOutput.toList()
                    val exportSelectedColumns = columnOrder.filter { selectedColumns.contains(it) }.toSet()
                    val exportColumnOrder = columnOrder.toList()
                    val exportDisplayModes = mapOf(
                        ReportGenerator.ReportColumn.WAREHOUSE to warehouseDisplayMode,
                        ReportGenerator.ReportColumn.RECEIVER to receiverDisplayMode,
                        ReportGenerator.ReportColumn.DISBURSER to disburserDisplayMode,
                        ReportGenerator.ReportColumn.SUB_UNIT to subUnitDisplayMode
                    )
                    val exportColumnWidths = columnWidths.toMap()
                    val exportOrientation = reportPageOrientation
                    val exportHeaderSettings = reportHeaderSettings
                    val exportTotalLabelSpan = totalLabelSpan

                    fun createInventoryPdfFile(): File = ReportGenerator.generatePdf(
                        context = context,
                        title = exportTitle,
                        warehouseName = exportWarehouseTitle,
                        appUserName = appUserName,
                        orgName = orgName,
                        rows = exportRows,
                        selectedColumns = exportSelectedColumns,
                        columnOrder = exportColumnOrder,
                        entityColumns = activeEntityCols,
                        columnDisplayModes = exportDisplayModes,
                        columnEntityValues = activeDimensionColumns,
                        pageOrientation = exportOrientation,
                        columnWidths = exportColumnWidths,
                        totalLabelSpan = exportTotalLabelSpan,
                        headerSettings = exportHeaderSettings
                    )

                    fun createInventoryExcelFile(): File = ReportGenerator.generateExcel(
                        context = context,
                        title = exportTitle,
                        warehouseName = exportWarehouseTitle,
                        appUserName = appUserName,
                        rows = exportRows,
                        selectedColumns = exportSelectedColumns,
                        columnOrder = exportColumnOrder,
                        entityColumns = activeEntityCols,
                        columnDisplayModes = exportDisplayModes,
                        columnEntityValues = activeDimensionColumns,
                        orgName = orgName,
                        headerSettings = exportHeaderSettings,
                        columnWidths = exportColumnWidths
                    )

                    ReportArchiveControls(
                        viewModel = viewModel,
                        ownerKey = templateOwnerKey,
                        reportType = "inventory",
                        categoryKey = selectedReportCategory,
                        categoryName = selectedReportCategory,
                        reportTitle = exportTitle,
                        rows = exportRows,
                        selectedColumns = exportSelectedColumns,
                        columnOrder = exportColumnOrder,
                        entityColumns = activeEntityCols,
                        columnEntityValues = activeDimensionColumns
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                generateReportInBackground(
                                    createFile = { createInventoryPdfFile() },
                                    onCreated = { file ->
                                        lastGeneratedPdfFile = file
                                        ReportGenerator.viewFile(context, file, "application/pdf")
                                    }
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.weight(1f).testTag("preview_pdf_btn"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("معاينة", fontSize = 11.sp)
                        }

                        Button(
                            onClick = {
                                generateReportInBackground(
                                    createFile = { createInventoryPdfFile() },
                                    onCreated = { file ->
                                        lastGeneratedPdfFile = file
                                        ReportGenerator.shareFile(context, file, "application/pdf", "مشاركة التقرير PDF")
                                    }
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                            modifier = Modifier.weight(1f).testTag("export_pdf_btn"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("تصدير PDF", fontSize = 11.sp)
                        }

                        Button(
                            onClick = {
                                generateReportInBackground(
                                    createFile = { createInventoryExcelFile() },
                                    onCreated = { file ->
                                        makeCenteredToast(context, "تم إنشاء ملف Excel بصيغة XLSX", Toast.LENGTH_SHORT).show()
                                        pendingExcelExport = file
                                        excelSaveLauncher.launch(file.name)
                                    }
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                            modifier = Modifier.weight(1f).testTag("export_excel_btn"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("تصدير Excel", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        }
        if (selectedReportCategory != "FUEL_REQUIRED" && selectedReportCategory != "AMMUNITION") {
        // 6. Direct Live On-Screen Table Preview with Word Wrapping & Multi-Entity Pivot Columns
        item {
            Card(
                modifier = Modifier.fillMaxWidth().aspectRatio(
                    if (reportPageOrientation == ReportGenerator.PageOrientation.LANDSCAPE) 842f / 595f else 595f / 842f
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                val previewActiveCols = columnOrder.filter { selectedColumns.contains(it) }
                val previewEntityCols = if (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1) selectedBeneficiaryEntities.toList() else emptyList()
                val previewWarehouseCols = if (warehouseDisplayMode == "VERTICAL" && selectedWarehouseIds.size > 1) selectedWarehouseIds.mapNotNull { id -> warehouses.find { it.id == id }?.name } else emptyList()
                val previewReceiverCols = if (receiverDisplayMode == "VERTICAL" && selectedReceivers.size > 1) selectedReceivers.toList() else emptyList()
                val previewDisburserCols = if (disburserDisplayMode == "VERTICAL" && selectedDisbursers.size > 1) selectedDisbursers.toList() else emptyList()
                val previewSubUnitCols = if (subUnitDisplayMode == "VERTICAL" && selectedSerialSubUnits.size > 1) selectedSerialSubUnits.toList() else emptyList()
                val previewCells = buildList<Pair<ReportGenerator.ReportColumn, String?>> {
                    previewActiveCols.forEach { column ->
                        val expanded = when (column) {
                            ReportGenerator.ReportColumn.BENEFICIARY -> previewEntityCols
                            ReportGenerator.ReportColumn.WAREHOUSE -> previewWarehouseCols
                            ReportGenerator.ReportColumn.RECEIVER -> previewReceiverCols
                            ReportGenerator.ReportColumn.DISBURSER -> previewDisburserCols
                            ReportGenerator.ReportColumn.SUB_UNIT -> previewSubUnitCols
                            else -> emptyList()
                        }
                        if (expanded.isEmpty()) add(column to null) else expanded.forEach { add(column to it) }
                    }
                    if (previewEntityCols.isNotEmpty() && ReportGenerator.ReportColumn.BENEFICIARY !in previewActiveCols) {
                        previewEntityCols.forEach { add(ReportGenerator.ReportColumn.BENEFICIARY to it) }
                    }
                }
                fun previewCellWidth(column: ReportGenerator.ReportColumn): Int = columnWidths[column] ?: when (column) {
                    ReportGenerator.ReportColumn.BENEFICIARY -> 130
                    ReportGenerator.ReportColumn.WAREHOUSE -> 110
                    ReportGenerator.ReportColumn.RECEIVER, ReportGenerator.ReportColumn.DISBURSER -> 105
                    ReportGenerator.ReportColumn.SUB_UNIT -> 95
                    else -> 110
                }
                Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "المعاينة المباشرة للتقرير (${reportData.size} سجل)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "المستخدم: $appUserName",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text("ترتيب حسب عدة أعمدة (اضغط لإضافة الترتيب أو عكسه أو إزالته):", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sortableReportColumns) { (key, label) ->
                            val activeSort = reportSortOrders.firstOrNull { it.first == key }
                            FilterChip(
                                selected = activeSort != null,
                                onClick = { toggleReportSort(key) },
                                label = {
                                    Text(
                                        label + when (activeSort?.second) {
                                            true -> " ↑"
                                            false -> " ↓"
                                            null -> ""
                                        },
                                        fontSize = 10.sp
                                    )
                                }
                            )
                        }
                        item {
                            if (reportSortOrders.isNotEmpty()) {
                                FilterChip(
                                    selected = false,
                                    onClick = { reportSortOrders.clear() },
                                    label = { Text("مسح الترتيب", fontSize = 10.sp) }
                                )
                            }
                        }
                    }
                    val activeCols = columnOrder.filter { selectedColumns.contains(it) }
                    val activeEntityCols = if (entitiesDisplayMode == "VERTICAL" && selectedBeneficiaryEntities.size > 1) selectedBeneficiaryEntities.toList() else emptyList()
                    val activeWarehouseCols = if (warehouseDisplayMode == "VERTICAL" && selectedWarehouseIds.size > 1) selectedWarehouseIds.mapNotNull { id -> warehouses.find { it.id == id }?.name } else emptyList()
                    val activeReceiverCols = if (receiverDisplayMode == "VERTICAL" && selectedReceivers.size > 1) selectedReceivers.toList() else emptyList()
                    val activeDisburserCols = if (disburserDisplayMode == "VERTICAL" && selectedDisbursers.size > 1) selectedDisbursers.toList() else emptyList()
                    val activeSubUnitCols = if (subUnitDisplayMode == "VERTICAL" && selectedSerialSubUnits.size > 1) selectedSerialSubUnits.toList() else emptyList()

                    // Lazy vertical rows keep large report previews responsive.
                    val horizontalScrollState = rememberScrollState()
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        stickyHeader(key = "inventory-preview-table-header") {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(horizontalScrollState)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                activeCols.forEach { col ->
                                    val colWidth = (columnWidths[col] ?: 110).dp
                                    val expandedNames = when (col) {
                                        ReportGenerator.ReportColumn.BENEFICIARY -> activeEntityCols
                                        ReportGenerator.ReportColumn.WAREHOUSE -> activeWarehouseCols
                                        ReportGenerator.ReportColumn.RECEIVER -> activeReceiverCols
                                        ReportGenerator.ReportColumn.DISBURSER -> activeDisburserCols
                                        ReportGenerator.ReportColumn.SUB_UNIT -> activeSubUnitCols
                                        else -> emptyList()
                                    }
                                    val headerNames = expandedNames.ifEmpty { listOf(col.titleAr) }
                                    headerNames.forEach { headerName ->
                                        Column(
                                            modifier = Modifier.width(colWidth),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = headerName,
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                softWrap = true,
                                                maxLines = 2
                                            )
                                        }
                                    }
                                }

                                if (activeEntityCols.isNotEmpty() &&
                                    activeCols.none { it == ReportGenerator.ReportColumn.BENEFICIARY }
                                ) {
                                    activeEntityCols.forEach { entName ->
                                        Column(
                                            modifier = Modifier.width(
                                                (columnWidths[ReportGenerator.ReportColumn.BENEFICIARY] ?: 130).dp
                                            ),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = entName,
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                softWrap = true,
                                                maxLines = 2
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        itemsIndexed(
                            items = reportRowsForOutput,
                            key = { index, rowItem ->
                                "inventory-preview-row-$index-${rowItem.voucherNumber}-${rowItem.itemName}"
                            }
                        ) { index, rowItem ->
                            val rowBg = if (rowItem.isTotalRow) MaterialTheme.colorScheme.secondaryContainer
                                else if (index % 2 == 1) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                else MaterialTheme.colorScheme.surface

                            Row(
                                modifier = Modifier
                                    .horizontalScroll(horizontalScrollState)
                                    .background(rowBg)
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val totalLabelCellIndex = if (rowItem.isTotalRow) {
                                    previewCells.indexOfFirst { (column, entity) ->
                                        column.id == rowItem.totalLabelColumnId &&
                                            (rowItem.totalLabelEntityName == null || entity == rowItem.totalLabelEntityName)
                                    }.takeIf { it >= 0 }
                                } else null
                                val mergedCellCount = if (totalLabelCellIndex != null) {
                                    rowItem.totalLabelSpan.coerceIn(1, previewCells.size - totalLabelCellIndex)
                                } else 1
                                previewCells.forEachIndexed { cellIndex, (column, entityName) ->
                                    if (totalLabelCellIndex != null &&
                                        cellIndex > totalLabelCellIndex &&
                                        cellIndex < totalLabelCellIndex + mergedCellCount
                                    ) return@forEachIndexed
                                    val cellWidth = if (cellIndex == totalLabelCellIndex) {
                                        previewCells.drop(cellIndex).take(mergedCellCount)
                                            .sumOf { previewCellWidth(it.first) }
                                    } else previewCellWidth(column)
                                    val displayText = when {
                                        cellIndex == totalLabelCellIndex -> "الإجمالي"
                                        entityName != null -> ReportGenerator.reportDimensionCellText(rowItem, column, entityName)
                                        column == ReportGenerator.ReportColumn.SUB_UNIT &&
                                            subUnitDisplayMode == "VERTICAL" && !rowItem.isTotalRow ->
                                            rowItem.subUnit.split("،", ",", " | ", "\n")
                                                .map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n")
                                        else -> ReportGenerator.reportCellText(rowItem, column, index)
                                    }
                                    Text(
                                        text = displayText.ifBlank { "—" },
                                        modifier = Modifier.width(cellWidth.dp).padding(horizontal = 4.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (rowItem.isTotalRow ||
                                            column == ReportGenerator.ReportColumn.ITEM_NAME
                                        ) FontWeight.ExtraBold else FontWeight.Normal,
                                        softWrap = true,
                                        maxLines = Int.MAX_VALUE
                                    )
                                }
                            }
                        }
                        item(key = "inventory-preview-footer") {
                            Column {
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                            RoundedCornerShape(8.dp)
                                        )
                                        .padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "المستخدم: $appUserName",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "طور بواسطة عيسى عبدربه 771438740",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    // Warehouse Multi-Selection Dialog
    if (showWarehouseFilterDialog) {
        AlertDialog(
            onDismissRequest = { showWarehouseFilterDialog = false },
            title = { Text("اختيار مخزن واحد أو أكثر", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    warehouses.forEach { wh ->
                        val isChecked = selectedWarehouseIds.contains(wh.id)
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (isChecked) selectedWarehouseIds.remove(wh.id)
                                else selectedWarehouseIds.add(wh.id)
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = {
                                    if (it) selectedWarehouseIds.add(wh.id)
                                    else selectedWarehouseIds.remove(wh.id)
                                }
                            )
                            Text(text = wh.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showWarehouseFilterDialog = false }) { Text("تأكيد") }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    selectedWarehouseIds.clear()
                    showWarehouseFilterDialog = false
                }) { Text("تحديد كافة المخازن") }
            }
        )
    }

    // Suppliers Multi-Selection Dialog
    if (showSupplierFilterDialog) {
        MultiSelectDialog(
            title = "اختيار مورد أو أكثر",
            allItems = suppliers.map { it.name }.sorted(),
            selectedItems = selectedSuppliers,
            onDismiss = { showSupplierFilterDialog = false }
        )
    }

    // Receivers Multi-Selection Dialog
    if (showReceiverFilterDialog) {
        MultiSelectDialog(
            title = "اختيار اسم مستلم أو أكثر",
            allItems = parties.map { it.name }.sorted(),
            selectedItems = selectedReceivers,
            onDismiss = { showReceiverFilterDialog = false }
        )
    }

    // Disbursers Multi-Selection Dialog
    if (showDisburserFilterDialog) {
        MultiSelectDialog(
            title = "اختيار القائم بالصرف أو أكثر",
            allItems = parties.map { it.name }.sorted(),
            selectedItems = selectedDisbursers,
            onDismiss = { showDisburserFilterDialog = false }
        )
    }

    // Beneficiaries Multi-Selection Dialog
    if (showBeneficiaryFilterDialog) {
        MultiSelectDialog(
            title = "اختيار جهة مستفيدة أو أكثر",
            allItems = beneficiaries.map { it.name }.sorted(),
            selectedItems = selectedBeneficiaryEntities,
            onDismiss = { showBeneficiaryFilterDialog = false }
        )
    }

    // Multi-category report filter.
    if (showItemCategoryFilterDialog) {
        MultiSelectDialog(
            title = "اختيار فئة واحدة أو أكثر للتقرير",
            allItems = reportVisibleCategories,
            selectedItems = selectedItemCategories,
            onDismiss = { showItemCategoryFilterDialog = false }
        )
    }

    // Serial status multi-selection dialog
    if (showSerialStatusFilterDialog) {
        MultiSelectDialog(
            title = "اختيار حالة واحدة أو أكثر للأصناف",
            allItems = serialStatusOptions,
            selectedItems = selectedSerialStatuses,
            onDismiss = {
                showSerialStatusFilterDialog = false
                if (selectedSerialStatuses.isNotEmpty()) {
                    listOf(
                        ReportGenerator.ReportColumn.SERIAL_NUMBER,
                        ReportGenerator.ReportColumn.ITEM_STATUS,
                        ReportGenerator.ReportColumn.SUB_UNIT
                    ).forEach { if (!selectedColumns.contains(it)) selectedColumns.add(it) }
                }
            }
        )
    }

    // Serial sub-unit multi-selection dialog
    if (showSerialSubUnitFilterDialog) {
        MultiSelectDialog(
            title = "اختيار وحدة فرعية واحدة أو أكثر",
            allItems = serialSubUnitOptions,
            selectedItems = selectedSerialSubUnits,
            onDismiss = {
                showSerialSubUnitFilterDialog = false
                if (selectedSerialSubUnits.isNotEmpty()) {
                    listOf(
                        ReportGenerator.ReportColumn.SERIAL_NUMBER,
                        ReportGenerator.ReportColumn.ITEM_STATUS,
                        ReportGenerator.ReportColumn.SUB_UNIT
                    ).forEach { if (!selectedColumns.contains(it)) selectedColumns.add(it) }
                }
            }
        )
    }

    // Items Multi-Selection Dialog
    if (showItemFilterDialog) {
        AlertDialog(
            onDismissRequest = { showItemFilterDialog = false },
            title = { Text("اختيار صنف واحد أو أكثر للتقرير", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    val reportItemsForSelection = if (selectedReportCategory == "AMMUNITION") {
                        allItems.filter { it.category.trim().equals("ذخائر", ignoreCase = true) }
                    } else allItems
                    reportItemsForSelection.forEach { itm ->
                        val isChecked = selectedItemIds.contains(itm.id)
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (isChecked) selectedItemIds.remove(itm.id)
                                else selectedItemIds.add(itm.id)
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = {
                                    if (it) selectedItemIds.add(itm.id)
                                    else selectedItemIds.remove(itm.id)
                                }
                            )
                            Text(text = "${itm.name} (${itm.unit})", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showItemFilterDialog = false }) { Text("تأكيد") }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    selectedItemIds.clear()
                    showItemFilterDialog = false
                }) { Text("تحديد الكل") }
            }
        )
    }

    if (showSaveTemplateDialog) {
        AlertDialog(
            onDismissRequest = { showSaveTemplateDialog = false },
            title = { Text("حفظ طريقة تقرير المخزون") },
            text = {
                OutlinedTextField(
                    value = templateName,
                    onValueChange = { templateName = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("اسم الطريقة") }
                )
            },
            confirmButton = {
                Button(
                    enabled = templateName.isNotBlank(),
                    onClick = {
                        val name = templateName.trim()
                        val payload = buildInventoryTemplatePayload()
                        // Save in the user's private templates list.
                        reportScope.launch {
                                runCatching {
                                    viewModel.saveReportTemplate(templateOwnerKey, "inventory", name, payload)
                                    savedTemplates = viewModel.getSavedReportTemplates(templateOwnerKey, "inventory")
                                    privateModelsTab = 1
                                    showSaveTemplateDialog = false
                                }
                        }
                    }
                ) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showSaveTemplateDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showTemplatesDialog) {
        AlertDialog(
            onDismissRequest = { showTemplatesDialog = false },
            title = { Text("طرق تقارير المخزون المحفوظة") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (savedTemplates.isEmpty()) {
                        Text("لا توجد طرق محفوظة لهذا المستخدم بعد.")
                    } else {
                        savedTemplates.forEach { template ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(template.name, fontWeight = FontWeight.Bold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                runCatching { applyInventoryTemplatePayload(template.payload) }
                                                showTemplatesDialog = false
                                            }
                                        ) { Text("تطبيق") }
                                        OutlinedButton(
                                            modifier = Modifier.weight(1f),
                                            onClick = { pendingDeleteTemplate = template }
                                        ) { Text("حذف") }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTemplatesDialog = false }) { Text("إغلاق") } }
        )
    }    
    pendingDeleteTemplate?.let { template ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTemplate = null },
            title = { Text("تأكيد حذف طريقة التقرير") },
            text = { Text("هل تريد حذف الطريقة المحفوظة «${template.name}»؟") },
            confirmButton = {
                Button(onClick = {
                    val name = template.name
                    pendingDeleteTemplate = null
                    reportScope.launch {
                        runCatching {
                            viewModel.deleteReportTemplate(templateOwnerKey, "inventory", name)
                            savedTemplates = viewModel.getSavedReportTemplates(templateOwnerKey, "inventory")
                        }.onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر حذف طريقة التقرير", Toast.LENGTH_LONG).show() }
                    }
                }) { Text("تأكيد الحذف") }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteTemplate = null }) { Text("إلغاء") } }
        )
    }

    if (showMatrixReportDialog && canViewPrivateReportTemplates) {
        WarehouseMatrixReportDialog(
            viewModel = viewModel,
            warehouses = warehouses,
            items = modelOneItems,
            stocks = snapshot?.warehouseItemStocks.orEmpty().filter { it.warehouseId in reportWarehouseIds },
            serials = reportSerialRecords,
            categories = reportVisibleCategories,
            statuses = serialStatusOptions,
            ownerKey = templateOwnerKey,
            onDismiss = { showMatrixReportDialog = false }
        )
    }
}

@Composable
private fun MultiSelectDialog(
    title: String,
    allItems: List<String>,
    selectedItems: androidx.compose.runtime.snapshots.SnapshotStateList<String>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                allItems.forEach { itemText ->
                    val isChecked = selectedItems.contains(itemText)
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (isChecked) selectedItems.remove(itemText)
                            else selectedItems.add(itemText)
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = {
                                if (it) selectedItems.add(itemText)
                                else selectedItems.remove(itemText)
                            }
                        )
                        Text(text = itemText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("تأكيد") }
        },
        dismissButton = {
            OutlinedButton(onClick = {
                selectedItems.clear()
                onDismiss()
            }) { Text("إلغاء التحديد") }
        }
    )
}


private fun formatColumnLayout(value: String, mode: String): String {
    if (mode != "VERTICAL") return value
    return value.split("،", ",", " | ", "\n").map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n")
}


private data class FuelReportDisplayColumn(val key: String, val title: String)
private data class FuelReportTable(
    val columns: List<FuelReportDisplayColumn>,
    val rows: List<List<String>>
)

private data class FuelReportLine(
    val warehouseName: String,
    val itemName: String,
    val subUnit: String,
    val machineCount: Double,
    val fuelType: String,
    val tankCapacityLiters: Double
) {
    val requiredLiters: Double
        get() = machineCount * tankCapacityLiters
}
