package com.example.ui.screens

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.widget.Toast
import com.example.util.makeCenteredToast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.AppNavigationGuard
import com.example.data.model.ItemStatus
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.DuplicateSerialGroup
import com.example.data.model.SerialSubUnit
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemStock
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
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val MAX_SERIAL_ROWS_PER_SCREEN = 2000

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemUnitSerialTrackingScreen(
    warehouse: Warehouse,
    itemStock: WarehouseItemStock,
    viewModel: InventoryViewModel,
    initiallyExcluded: Boolean = false,
    onBack: () -> Unit,
    onDisburseSelected: (List<ItemUnitSerialRecord>) -> Unit,
    onTransferSelected: (List<ItemUnitSerialRecord>) -> Unit,
    onNavigationGuardChanged: (AppNavigationGuard?) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val appUserName by viewModel.userName.collectAsState()
    val orgName by viewModel.orgName.collectAsState()
    val dbStatuses by viewModel.itemStatuses.collectAsState()
    val dbSubUnits by viewModel.serialSubUnits.collectAsState()
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val warehouseGrant = remember(devicePermissions, warehouse.id) {
        devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouse.id }
    }
    val isPersonnelWarehouse = warehouse.name.trim().equals(
        com.example.data.model.PERSONNEL_WAREHOUSE_NAME,
        ignoreCase = true
    )
    val canRestoreExcludedItems = isMainDevice || devicePermissions.isMainDevice ||
        (warehouseGrant?.canView == true && warehouseGrant.canRestoreExcludedItems)
    val canDeleteExcludedItems = isMainDevice || devicePermissions.isMainDevice ||
        (warehouseGrant?.canView == true && warehouseGrant.canDeleteExcludedItems)
    val canExcludeSerialUnits = isMainDevice || devicePermissions.isMainDevice ||
        (warehouseGrant?.canView == true && warehouseGrant.canExcludeSerialUnits)
    val canEditInventory = isMainDevice || devicePermissions.isMainDevice ||
        (warehouseGrant?.canView == true && warehouseGrant.canEditInventory)

    // Never allocate an unbounded number of serial rows from a corrupt or
    // unexpectedly large stock quantity; this previously could exhaust memory
    // while opening the serial-number screen.
    var displayedStockQuantity by remember(warehouse.id, itemStock.itemId) {
        mutableStateOf(itemStock.currentStock)
    }
    LaunchedEffect(itemStock.currentStock) {
        displayedStockQuantity = itemStock.currentStock
    }
    val requestedSerialCount = displayedStockQuantity
        .takeIf { it.isFinite() && it > 0.0 }
        ?.toLong()?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
    val totalCount = requestedSerialCount.coerceAtMost(MAX_SERIAL_ROWS_PER_SCREEN)

    // Keep editor state isolated per warehouse/item when moving between serialized items.
    val serialsList = remember(warehouse.id, itemStock.itemId) {
        mutableStateListOf<ItemUnitSerialRecord>()
    }
    val serialListState = rememberLazyListState()
    var showSerialReturnToTop by remember { mutableStateOf(false) }
    LaunchedEffect(serialListState) {
        snapshotFlow { serialListState.firstVisibleItemIndex to serialListState.firstVisibleItemScrollOffset }
            .collectLatest { (index, offset) ->
                if (index > 0 || offset > 0) {
                    showSerialReturnToTop = true
                    delay(3_000L)
                    showSerialReturnToTop = false
                } else {
                    showSerialReturnToTop = false
                }
            }
    }
    // Selection follows each unit's immutable hidden DB ID, never its visible number.
    val selectedSerialRecordIds = remember(warehouse.id, itemStock.itemId) {
        mutableStateListOf<Long>()
    }
    var isLoadingSerials by remember(warehouse.id, itemStock.itemId) { mutableStateOf(true) }
    var serialLoadError by remember(warehouse.id, itemStock.itemId) { mutableStateOf<String?>(null) }
    var serialReloadToken by remember(warehouse.id, itemStock.itemId) { mutableStateOf(0) }
    var savedSerialsSnapshot by remember(warehouse.id, itemStock.itemId) {
        mutableStateOf<List<ItemUnitSerialRecord>>(emptyList())
    }
    var showUnsavedChangesDialog by remember(warehouse.id, itemStock.itemId) { mutableStateOf(false) }
    var pendingExternalNavigation by remember(warehouse.id, itemStock.itemId) {
        mutableStateOf<(() -> Unit)?>(null)
    }

    // DB-backed status options merged with any status values on loaded records
    val statusOptions = remember(dbStatuses, serialsList.toList()) {
        (dbStatuses.map { it.name } + serialsList.map { it.status }.filter { it.isNotBlank() }).distinct()
            .ifEmpty { listOf("موجود", "مفقود", "مدمر", "عاطل") }
    }
    val subUnitOptions = remember(dbSubUnits) {
        dbSubUnits.map { it.name }.distinct().sortedBy { it.lowercase(Locale.getDefault()) }
    }
    var statusFilter by remember { mutableStateOf<String?>(null) }
    var subUnitFilter by remember { mutableStateOf<String?>(null) }
    var serialSearchQuery by remember { mutableStateOf("") }
    var serialSortKey by remember { mutableStateOf("serial") }
    var serialSortAscending by remember { mutableStateOf(true) }
    var exclusionDate by remember { mutableStateOf(SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date())) }
    var exclusionReason by remember { mutableStateOf("") }
    var exclusionAttachmentsJson by remember { mutableStateOf("[]") }
    var showRestoreExcludedConfirm by remember { mutableStateOf(false) }
    var showDeleteExcludedConfirm by remember { mutableStateOf(false) }
    var pendingAttachmentDelete by remember { mutableStateOf<Triple<String, Long, Int>?>(null) }
    val exclusionAttachmentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            coroutineScope.launch {
                val serialized = withContext(Dispatchers.IO) {
                    val previous = runCatching { JSONArray(exclusionAttachmentsJson) }.getOrElse { JSONArray() }
                    uris.forEach { uri ->
                        runCatching {
                            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                ?: throw IllegalStateException("تعذر قراءة المرفق")
                            require(bytes.size <= 8 * 1024 * 1024) { "حجم المرفق الواحد يجب ألا يتجاوز 8 ميجابايت" }
                            val mime = context.contentResolver.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
                            val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "مرفق" } ?: "مرفق"
                            previous.put(JSONObject().apply {
                                put("name", name)
                                put("mimeType", mime)
                                put("dataBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                            })
                        }.onFailure { error ->
                            withContext(Dispatchers.Main) {
                                makeCenteredToast(context, error.localizedMessage ?: "تعذر إضافة المرفق", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    previous.toString()
                }
                exclusionAttachmentsJson = serialized
            }
        }
    }

    fun removeAttachmentAt(sourceJson: String, indexToRemove: Int): String {
        val source = runCatching { JSONArray(sourceJson) }.getOrElse { JSONArray() }
        val result = JSONArray()
        for (index in 0 until source.length()) {
            if (index != indexToRemove) source.optJSONObject(index)?.let(result::put)
        }
        return result.toString()
    }

    fun openExclusionAttachment(attachment: JSONObject) {
        runCatching {
            val bytes = Base64.decode(attachment.optString("dataBase64"), Base64.DEFAULT)
            val name = attachment.optString("name", "attachment").replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = File(context.cacheDir, "excluded_${System.currentTimeMillis()}_$name")
            file.writeBytes(bytes)
            val contentUri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val mime = attachment.optString("mimeType", "application/octet-stream")
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(contentUri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, "فتح المرفق"))
        }.onFailure {
            makeCenteredToast(context, it.localizedMessage ?: "تعذر فتح المرفق", Toast.LENGTH_LONG).show()
        }
    }

    var showAddSubUnitDialog by remember { mutableStateOf(false) }
    var subUnitToEdit by remember { mutableStateOf<SerialSubUnit?>(null) }
    var subUnitToDelete by remember { mutableStateOf<SerialSubUnit?>(null) }

    var showAddStatusDialog by remember { mutableStateOf(false) }
    var statusToEdit by remember { mutableStateOf<ItemStatus?>(null) }
    var statusToDelete by remember { mutableStateOf<ItemStatus?>(null) }
    var statusBlockedMessage by remember { mutableStateOf<String?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showDuplicateSerialDialog by remember { mutableStateOf(false) }
    var duplicateSerialGroups by remember { mutableStateOf<List<DuplicateSerialGroup>>(emptyList()) }
    var isCheckingDuplicateSerials by remember { mutableStateOf(false) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    var showExcludeSelectedDialog by remember { mutableStateOf(false) }
    var exclusionEditRecordId by remember { mutableStateOf<Long?>(null) }
    var exclusionEditDate by remember { mutableStateOf("") }
    var exclusionEditReason by remember { mutableStateOf("") }
    var showAddSerialCountDialog by remember { mutableStateOf(false) }
    var addSerialCountText by remember { mutableStateOf("1") }
    var addSerialCountError by remember { mutableStateOf("") }
    var restrictedActionName by remember { mutableStateOf<String?>(null) }
    fun loadDuplicateSerialNumbers() {
        coroutineScope.launch {
            isCheckingDuplicateSerials = true
            try {
                duplicateSerialGroups = viewModel.findDuplicateSerialNumbers()
                showDuplicateSerialDialog = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                makeCenteredToast(
                    context,
                    error.localizedMessage ?: "تعذر فحص الأرقام المميزة المكررة",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                isCheckingDuplicateSerials = false
            }
        }
    }

    suspend fun saveCurrentSerials(): List<ItemUnitSerialRecord>? {
        return try {
            val saved = viewModel.saveSerialsAndGet(serialsList.toList())
            serialsList.clear()
            serialsList.addAll(saved)
            savedSerialsSnapshot = saved.toList()
            saved
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            makeCenteredToast(
                context,
                error.localizedMessage ?: "تعذر حفظ الرقم المميز؛ تحقق من عدم تكراره",
                Toast.LENGTH_LONG
            ).show()
            null
        }
    }

    val hasUnsavedSerialChanges = !isLoadingSerials && serialsList.toList() != savedSerialsSnapshot

    fun continueRequestedExit() {
        val pending = pendingExternalNavigation
        pendingExternalNavigation = null
        if (pending != null) pending() else onBack()
    }

    fun requestSerialScreenExit() {
        if (hasUnsavedSerialChanges) showUnsavedChangesDialog = true
        else onBack()
    }

    // Keep the editor's dirty state available to the app shell before top-level navigation.
    val externalNavigationGuard: AppNavigationGuard = remember(hasUnsavedSerialChanges) {
        { continueNavigation: () -> Unit ->
            if (hasUnsavedSerialChanges) {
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
        } else requestSerialScreenExit()
    }

    val filteredSerials = remember(serialsList.toList(), statusFilter, subUnitFilter, serialSearchQuery, serialSortKey, serialSortAscending) {
        val matching = serialsList.filter { serial ->
            (statusFilter == null || serial.status.ifBlank { "موجود" } == statusFilter) &&
                (subUnitFilter == null || if (subUnitFilter == "__NONE__") serial.subUnit.isBlank() else serial.subUnit == subUnitFilter) &&
                (serialSearchQuery.isBlank() || serial.serialNumber.contains(serialSearchQuery.trim(), ignoreCase = true))
        }
        val comparator = Comparator<ItemUnitSerialRecord> { first, second ->
            val firstValue = when (serialSortKey) { "subUnit" -> first.subUnit; "status" -> first.status; else -> first.serialNumber }
            val secondValue = when (serialSortKey) { "subUnit" -> second.subUnit; "status" -> second.status; else -> second.serialNumber }
            val firstNumber = firstValue.trim().toDoubleOrNull()
            val secondNumber = secondValue.trim().toDoubleOrNull()
            if (firstNumber != null && secondNumber != null) firstNumber.compareTo(secondNumber)
            else firstValue.compareTo(secondValue, ignoreCase = true)
        }
        matching.sortedWith(if (serialSortAscending) comparator else comparator.reversed())
    }
    val serialsScopedToSubUnit = remember(serialsList.toList(), subUnitFilter) {
        if (subUnitFilter == null) serialsList.toList()
        else serialsList.filter { serial -> if (subUnitFilter == "__NONE__") serial.subUnit.isBlank() else serial.subUnit == subUnitFilter }
    }
    val visibleStatusOptions = remember(statusOptions, serialsScopedToSubUnit, subUnitFilter) {
        if (subUnitFilter == null) statusOptions else serialsScopedToSubUnit.map { it.status.ifBlank { "موجود" } }.distinct().sorted()
    }
    val statusCounts = remember(serialsScopedToSubUnit, visibleStatusOptions) {
        visibleStatusOptions.associateWith { status -> serialsScopedToSubUnit.count { it.status.ifBlank { "موجود" } == status } }
    }
    val subUnitCounts = remember(serialsList.toList(), subUnitOptions) {
        subUnitOptions.associateWith { option -> serialsList.count { it.subUnit == option } }
    }
    val noSubUnitCount = remember(serialsList.toList()) { serialsList.count { it.subUnit.isBlank() } }

    // Load serial rows defensively. Legacy duplicate indices or a database-read error
    // must produce an on-screen error, not terminate the whole Activity.
    LaunchedEffect(warehouse.id, itemStock.itemId, requestedSerialCount, isMainDevice, serialReloadToken, initiallyExcluded) {
        isLoadingSerials = true
        serialLoadError = null
        try {
            // On the primary device, reconcile the saved unit records against the actual
            // stock: remove orphaned rows, compact visible numbers, and create fresh blank
            // rows with their own permanent IDs. Read-only linked devices only display.
            val existing = if (initiallyExcluded) {
                viewModel.getExcludedSerialsList(warehouse.id, itemStock.itemId)
            } else if (isMainDevice && requestedSerialCount <= MAX_SERIAL_ROWS_PER_SCREEN) {
                viewModel.ensureSerialUnitsForStock(
                    warehouseId = warehouse.id,
                    itemId = itemStock.itemId,
                    expectedCount = totalCount
                )
            } else {
                viewModel.getSerialsList(warehouse.id, itemStock.itemId)
            }
            // Never hide an existing serial row just because the stock count is
            // temporarily lower. The repository now creates missing rows only; deletion
            // must be an explicit user action against the row's immutable ID.
            val uniqueExisting = existing
                .distinctBy { it.id }
                .sortedWith(compareBy<ItemUnitSerialRecord> { it.unitIndex }.thenBy { it.id })
                .take(MAX_SERIAL_ROWS_PER_SCREEN)
            var nextIdx = maxOf(
                viewModel.getNextStartUnitIndex(warehouse.id, itemStock.itemId),
                (uniqueExisting.maxOfOrNull { it.unitIndex } ?: 0) + 1
            )

            val activeRecords = uniqueExisting.toMutableList()
            while (!initiallyExcluded && activeRecords.size < totalCount) {
                activeRecords.add(
                    ItemUnitSerialRecord(
                        warehouseId = warehouse.id,
                        itemId = itemStock.itemId,
                        unitIndex = nextIdx++,
                        serialNumber = "",
                        subUnit = "",
                        status = "موجود",
                        statusDate = "",
                        fuelTypeOverride = "",
                        fuelTankCapacityOverride = null,
                        notes = ""
                    )
                )
            }

            serialsList.clear()
            serialsList.addAll(activeRecords)
            // Reconciliation has already persisted additions/reindexing; this is the
            // clean baseline from which the editor detects new unsaved changes.
            savedSerialsSnapshot = activeRecords.toList()
            val validSerialIds = activeRecords.map { it.id }.filter { it > 0L }.toSet()
            selectedSerialRecordIds.removeAll { it !in validSerialIds }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(
                "ItemUnitSerialTracking",
                "Failed to load serial rows for warehouse=${warehouse.id}, item=${itemStock.itemId}",
                error
            )
            serialLoadError = error.localizedMessage ?: "تعذر تحميل الأرقام التسلسلية لهذا الصنف"
        } finally {
            isLoadingSerials = false
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            if (showSerialReturnToTop && !isLoadingSerials) {
                FloatingActionButton(
                    onClick = { coroutineScope.launch { serialListState.animateScrollToItem(0) } },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) { Icon(Icons.Default.ArrowUpward, contentDescription = "العودة إلى أول وحدة") }
            }
        },
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = 112.dp,
                title = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (initiallyExcluded) "تفصيل الوحدات المستبعدة" else "تفصيل وترقيم",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = itemStock.itemName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (initiallyExcluded) "المخزن: ${warehouse.name} | وحدات مستبعدة: ${serialsList.size}" else "المخزن: ${warehouse.name} | الكمية: ${displayedStockQuantity.toInt()} ${itemStock.itemUnit}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = ::requestSerialScreenExit) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    if (!initiallyExcluded && canEditInventory) IconButton(
                        onClick = {
                            viewModel.checkPermission(
                                action = DeviceAction.ADJUST_STOCK,
                                warehouseIds = setOf(warehouse.id),
                                onDenied = { restrictedActionName = "إضافة وحدة جديدة إلى الصنف" }
                            ) {
                                addSerialCountText = "1"
                                addSerialCountError = ""
                                showAddSerialCountDialog = true
                            }
                        },
                        enabled = displayedStockQuantity < MAX_SERIAL_ROWS_PER_SCREEN.toDouble()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "إضافة وحدات للصنف", tint = MaterialTheme.colorScheme.primary)
                    }
                    val hasSelectedSavedUnits = serialsList.any { record ->
                        record.id > 0L &&
                            record.id in selectedSerialRecordIds &&
                            record.isExcluded == initiallyExcluded
                    }
                    if (!initiallyExcluded && canEditInventory) {
                        IconButton(
                            enabled = hasSelectedSavedUnits,
                            onClick = { showDeleteSelectedConfirm = true },
                            modifier = Modifier.testTag("delete_selected_serial_units_btn")
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "حذف الوحدات المحددة", tint = DangerRed)
                        }
                    }
                    if (initiallyExcluded && canRestoreExcludedItems) {
                        IconButton(
                            enabled = hasSelectedSavedUnits,
                            onClick = { showRestoreExcludedConfirm = true }
                        ) {
                            Icon(Icons.Default.Reply, contentDescription = "إعادة الوحدات المحددة إلى الفعلي", tint = SuccessGreen)
                        }
                    }
                    if (initiallyExcluded && canDeleteExcludedItems) {
                        IconButton(
                            enabled = hasSelectedSavedUnits,
                            onClick = { showDeleteExcludedConfirm = true }
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "حذف الوحدات المستبعدة نهائياً", tint = DangerRed)
                        }
                    }
                    if (!initiallyExcluded && canExcludeSerialUnits) {
                        IconButton(
                            enabled = hasSelectedSavedUnits,
                            modifier = Modifier.testTag("exclude_selected_serial_units_btn"),
                            onClick = {
                                exclusionDate = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date())
                                exclusionReason = ""
                                exclusionAttachmentsJson = "[]"
                                showExcludeSelectedDialog = true
                            }
                        ) {
                            Icon(
                                Icons.Default.Inventory2,
                                contentDescription = "نقل الوحدات المحددة إلى المستبعدات",
                                tint = WarningOrange
                            )
                        }
                    }
                    // Disbursement is launched from the Ammo category tab; transfer is not available from serial-unit details.
                    IconButton(onClick = ::loadDuplicateSerialNumbers, enabled = !isCheckingDuplicateSerials) {
                        if (isCheckingDuplicateSerials) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Warning, contentDescription = "فحص الأرقام المميزة المكررة", tint = WarningOrange)
                        }
                    }
                    IconButton(onClick = { showExportDialog = true }) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = "حفظ PDF", tint = MaterialTheme.colorScheme.primary)
                    }
                    if (canEditInventory) IconButton(
                        modifier = Modifier.testTag("save_serials_btn"),
                        onClick = {
                            viewModel.checkPermission(
                                action = DeviceAction.EDIT_SERIALS,
                                warehouseIds = setOf(warehouse.id),
                                onDenied = { restrictedActionName = "حفظ وتعديل الأرقام المميزة" }
                            ) {
                                coroutineScope.launch {
                                    val saved = saveCurrentSerials()
                                    if (saved != null) {
                                        makeCenteredToast(context, "تم حفظ بيانات الترقيم بنجاح", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Save, contentDescription = "حفظ التعديلات", tint = MaterialTheme.colorScheme.primary)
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
                .imePadding()
        ) {
            if (requestedSerialCount > MAX_SERIAL_ROWS_PER_SCREEN) {
                androidx.compose.material3.Text(
                    text = "تنبيه: رصيد الصنف كبير جداً لعرض جميع الوحدات دفعة واحدة. يتم عرض أول $MAX_SERIAL_ROWS_PER_SCREEN وحدة لتجنب إغلاق التطبيق.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                )
            }
            if (!isLoadingSerials && serialLoadError == null && serialsList.size != requestedSerialCount) {
                val difference = serialsList.size - requestedSerialCount
                val mismatchText = if (difference > 0) {
                    "تنبيه مراجعة: توجد $difference سجلات ترقيم زائدة عن الرصيد الحالي. حُذفت السجلات الفارغة فقط تلقائياً؛ وتم الإبقاء على السجلات التي تحتوي بيانات حفاظاً عليها. راجع السجلات الزائدة وحدد ما تريد حذفه."
                } else {
                    "تنبيه مراجعة: الرصيد الحالي أكبر من سجلات الوحدات بمقدار ${-difference}. أضف الوحدات الناقصة أو أعد تحميل البيانات."
                }
                androidx.compose.material3.Text(
                    text = mismatchText,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                )
            }
            OutlinedTextField(
                value = serialSearchQuery, onValueChange = { serialSearchQuery = it },
                modifier = Modifier.fillMaxWidth().testTag("serial_number_search"),
                singleLine = true, label = { Text("بحث بالرقم المميز") },
                placeholder = { Text("أدخل الرقم المميز للبحث داخل وحدات الصنف") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("serial" to "الرقم المميز", "subUnit" to "الوحدة الفرعية", "status" to "الحالة").forEach { (key, label) ->
                    FilterChip(selected = serialSortKey == key, onClick = { serialSortKey = key }, label = { Text(label, fontSize = 10.sp, maxLines = 1) })
                }
                FilterChip(selected = serialSortAscending, onClick = { serialSortAscending = !serialSortAscending }, label = { Text(if (serialSortAscending) "تصاعدي" else "تنازلي", fontSize = 10.sp) })
            }

            // Quick select all / unselect all
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "العناصر المحددة: ${selectedSerialRecordIds.size} من أصل ${if (initiallyExcluded) serialsList.size else totalCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row {
                    TextButton(onClick = {
                        selectedSerialRecordIds.clear()
                        selectedSerialRecordIds.addAll(serialsList.map { it.id }.filter { it > 0L })
                    }) {
                        Text("تحديد الكل", fontSize = 11.sp)
                    }
                    TextButton(onClick = { selectedSerialRecordIds.clear() }) {
                        Text("إلغاء التحديد", fontSize = 11.sp)
                    }
                }
            }

            // Filter tabs show live counts for both status and sub-unit.
            // Select a sub-unit first so the status list and counts reflect it.
            Text("الفرز حسب الوحدة الفرعية", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                item {
                    FilterChip(selected = subUnitFilter == null, onClick = { subUnitFilter = null; statusFilter = null },
                        label = { Text("الكل (${serialsList.size})") },
                        modifier = Modifier.testTag("serial_subunit_filter_all"))
                }
                item {
                    FilterChip(selected = subUnitFilter == "__NONE__", onClick = { subUnitFilter = if (subUnitFilter == "__NONE__") null else "__NONE__"; statusFilter = null },
                        label = { Text("بدون وحدة ($noSubUnitCount)") },
                        modifier = Modifier.testTag("serial_subunit_filter_none"))
                }
                items(subUnitOptions) { option ->
                    FilterChip(selected = subUnitFilter == option, onClick = { subUnitFilter = if (subUnitFilter == option) null else option; statusFilter = null },
                        label = { Text("$option (${subUnitCounts[option] ?: 0})") },
                        modifier = Modifier.testTag("serial_subunit_filter_$option"))
                }
            }

            Text("الفرز حسب الحالة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                item {
                    FilterChip(selected = statusFilter == null, onClick = { statusFilter = null },
                        label = { Text("الكل (${serialsScopedToSubUnit.size})") },
                        modifier = Modifier.testTag("serial_status_filter_all"))
                }
                items(visibleStatusOptions) { option ->
                    FilterChip(selected = statusFilter == option, onClick = { statusFilter = if (statusFilter == option) null else option },
                        label = { Text("$option (${statusCounts[option] ?: 0})") },
                        modifier = Modifier.testTag("serial_status_filter_$option"))
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            if (isLoadingSerials) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator()
                        Text("جارٍ تحميل الأرقام التسلسلية...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else if (serialLoadError != null) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = WarningOrange, modifier = Modifier.size(34.dp))
                        Text(serialLoadError.orEmpty(), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { serialReloadToken += 1 }) { Text("إعادة المحاولة") }
                    }
                }
            } else if (serialsList.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "لا توجد وحدات متبقية في هذا المخزن (الرصيد: 0 ${itemStock.itemUnit})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (filteredSerials.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text("لا توجد أرقام تسلسلية تطابق الفلتر المحدد", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    state = serialListState,
                    // Fill the remaining screen height and let this list own vertical scrolling.
                    // The previous fixed 280dp cap cut off the serial cards and left a large
                    // unused area below them on taller displays.
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    itemsIndexed(
                        items = filteredSerials,
                        key = { index, rec ->
                            if (rec.id > 0L) "serial-id-${rec.id}"
                            else "serial-new-${rec.warehouseId}-${rec.itemId}-${rec.unitIndex}-$index"
                        }
                    ) { _, serialRec ->
                        val unitKey = serialRec.unitIndex
                        val serialKey = serialRec.id
                        val isSelected = serialKey > 0L && selectedSerialRecordIds.contains(serialKey)

                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        UnitSerialCard(
                            unitNumber = serialRec.unitIndex,
                            itemName = itemStock.itemName,
                            serialRecord = serialRec,
                            defaultFuelType = itemStock.fuelType,
                            defaultFuelTankCapacity = itemStock.fuelTankCapacity,
                            isMachinery = itemStock.category.trim().equals("آليات", ignoreCase = true),
                            statusOptions = statusOptions,
                            subUnitOptions = subUnitOptions,
                            canManageSubUnits = isMainDevice && !isPersonnelWarehouse,
                            canManageStatuses = isMainDevice && !isPersonnelWarehouse,
                            canEditInventory = canEditInventory,
                            isSelected = isSelected,
                            onToggleSelect = {
                                if (serialKey > 0L) {
                                    if (isSelected) selectedSerialRecordIds.remove(serialKey)
                                    else selectedSerialRecordIds.add(serialKey)
                                }
                            },
                            onUpdate = { updated ->
                                // Persisted rows are addressed only by their immutable DB ID.
                                // Never fall back to unitIndex: a stale card callback can otherwise
                                // overwrite a different unit after deletion, transfer, or re-numbering.
                                val originalIndex = if (updated.id > 0L) {
                                    serialsList.indexOfFirst { it.id == updated.id }
                                } else {
                                    serialsList.indexOfFirst { it.id == 0L && it.unitIndex == unitKey }
                                }
                                if (originalIndex >= 0) serialsList[originalIndex] = updated
                            },
                            onAddNewStatus = {
                                viewModel.checkPermission(
                                    action = DeviceAction.ADD_OR_MANAGE_CATALOG,
                                    onDenied = { restrictedActionName = "إضافة حالة صنف جديدة" }
                                ) {
                                    showAddStatusDialog = true
                                }
                            },
                            onAddNewSubUnit = { showAddSubUnitDialog = true },
                            onEditSubUnit = { name ->
                                subUnitToEdit = dbSubUnits.firstOrNull { it.name.equals(name, ignoreCase = true) }
                            },
                            onDeleteSubUnit = { name ->
                                subUnitToDelete = dbSubUnits.firstOrNull { it.name.equals(name, ignoreCase = true) }
                            },
                            onEditStatus = { targetStatusName ->
                                viewModel.checkPermission(
                                    action = DeviceAction.EDIT_SERIALS,
                                    warehouseIds = setOf(warehouse.id),
                                    onDenied = { restrictedActionName = "تعديل حالة الصنف" }
                                ) {
                                    coroutineScope.launch {
                                        val usedInDb = viewModel.checkItemStatusHasOperations(targetStatusName)
                                        val usedInCurrentScreen = serialsList.any {
                                            it.status.equals(targetStatusName, ignoreCase = true)
                                        }
                                        val dbObj = dbStatuses.find {
                                            it.name.equals(targetStatusName, ignoreCase = true)
                                        }
                                        if (usedInDb || usedInCurrentScreen) {
                                            statusBlockedMessage = "لا يمكن تعديل الحالة ($targetStatusName) لوجود وحدات أو عمليات مخزنية تستخدمها!"
                                        } else if (dbObj == null) {
                                            statusBlockedMessage = "تعذر العثور على سجل الحالة في قاعدة البيانات."
                                        } else {
                                            statusToEdit = dbObj
                                        }
                                    }
                                }
                            },
                            onDeleteStatus = { targetStatusName ->
                                viewModel.checkPermission(
                                    action = DeviceAction.EDIT_SERIALS,
                                    warehouseIds = setOf(warehouse.id),
                                    onDenied = { restrictedActionName = "حذف حالة الصنف" }
                                ) {
                                    coroutineScope.launch {
                                        val usedInDb = viewModel.checkItemStatusHasOperations(targetStatusName)
                                        val usedInCurrentScreen = serialsList.any {
                                            it.status.equals(targetStatusName, ignoreCase = true)
                                        }
                                        val dbObj = dbStatuses.find {
                                            it.name.equals(targetStatusName, ignoreCase = true)
                                        }
                                        if (usedInDb || usedInCurrentScreen) {
                                            statusBlockedMessage = "لا يمكن حذف الحالة ($targetStatusName) لوجود وحدات أو عمليات مخزنية تستخدمها!"
                                        } else if (dbObj == null) {
                                            statusBlockedMessage = "تعذر العثور على سجل الحالة في قاعدة البيانات."
                                        } else {
                                            statusToDelete = dbObj
                                        }
                                    }
                                }
                            }
                        )
                        if (initiallyExcluded) {
                            val attachments = remember(serialRec.exclusionAttachmentsJson) {
                                runCatching { JSONArray(serialRec.exclusionAttachmentsJson) }.getOrElse { JSONArray() }
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("تاريخ الاستبعاد: ${serialRec.exclusionDate}", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                        Text("سبب الاستبعاد: ${serialRec.exclusionReason}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (canEditInventory) IconButton(onClick = {
                                            exclusionEditRecordId = serialRec.id
                                            exclusionEditDate = serialRec.exclusionDate
                                            exclusionEditReason = serialRec.exclusionReason
                                            exclusionAttachmentsJson = serialRec.exclusionAttachmentsJson
                                        }) { Icon(Icons.Default.Edit, contentDescription = "تعديل بيانات الاستبعاد") }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("المرفقات: ${attachments.length()}", modifier = Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelSmall)
                                    }
                                    for (attachmentIndex in 0 until attachments.length()) {
                                        val attachment = attachments.optJSONObject(attachmentIndex) ?: continue
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                attachment.optString("name", "مرفق"),
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            TextButton(onClick = { openExclusionAttachment(attachment) }) { Text("عرض") }
                                            if (canEditInventory) IconButton(onClick = {
                                                pendingAttachmentDelete = Triple("RECORD", serialRec.id, attachmentIndex)
                                            }) { Icon(Icons.Default.Delete, contentDescription = "حذف المرفق", tint = DangerRed) }
                                        }
                                    }
                                }
                            }
                        }
                        }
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
            text = {
                Text("عدّلت بيانات الأرقام التسلسلية أو الوحدات أو الحالات أو الوقود ولم تحفظها. هل تريد حفظ التعديلات قبل الخروج؟")
            },
            confirmButton = {
                Button(
                    onClick = {
                        coroutineScope.launch {
                            val saved = saveCurrentSerials()
                            if (saved != null) {
                                showUnsavedChangesDialog = false
                                continueRequestedExit()
                            }
                        }
                    }
                ) { Text("حفظ والخروج") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showUnsavedChangesDialog = false
                            continueRequestedExit()
                        }
                    ) { Text("خروج دون حفظ") }
                    TextButton(onClick = {
                        showUnsavedChangesDialog = false
                        pendingExternalNavigation = null
                    }) {
                        Text("متابعة التعديل")
                    }
                }
            }
        )
    }

    if (showAddSerialCountDialog) {
        AlertDialog(
            onDismissRequest = { showAddSerialCountDialog = false },
            title = { Text("إضافة وحدات تسلسلية") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("أدخل عدد الوحدات التي تريد إضافتها إلى هذا الصنف:")
                    OutlinedTextField(
                        value = addSerialCountText,
                        onValueChange = {
                            addSerialCountText = it.filter(Char::isDigit)
                            addSerialCountError = ""
                        },
                        label = { Text("عدد الوحدات") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (addSerialCountError.isNotBlank()) {
                        Text(addSerialCountError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val count = addSerialCountText.toIntOrNull()
                    when {
                        count == null || count <= 0 -> addSerialCountError = "أدخل عدداً صحيحاً أكبر من صفر"
                        count > MAX_SERIAL_ROWS_PER_SCREEN - requestedSerialCount ->
                            addSerialCountError = "الحد الأقصى المعروض هو $MAX_SERIAL_ROWS_PER_SCREEN وحدة في هذه الشاشة"
                        else -> coroutineScope.launch {
                            if (saveCurrentSerials() == null) return@launch
                            val nextQuantity = displayedStockQuantity + count.toDouble()
                            showAddSerialCountDialog = false
                            viewModel.adjustWarehouseStock(
                                warehouseId = warehouse.id,
                                itemId = itemStock.itemId,
                                newQuantity = nextQuantity,
                                reasonNote = "إضافة $count وحدة تسلسلية من شاشة تفصيل الصنف"
                            ) {
                                displayedStockQuantity = nextQuantity
                                serialReloadToken += 1
                                makeCenteredToast(context, "تمت إضافة $count وحدة إلى الصنف", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }) { Text("إضافة") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showAddSerialCountDialog = false }) { Text("إلغاء") }
            }
        )
    }

    if (showDuplicateSerialDialog) {
        AlertDialog(
            onDismissRequest = { showDuplicateSerialDialog = false },
            title = {
                Text(
                    if (duplicateSerialGroups.isEmpty()) "فحص الأرقام المميزة"
                    else "أرقام مميزة مكررة (" + duplicateSerialGroups.size + ")",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                if (duplicateSerialGroups.isEmpty()) {
                    Text("لم يتم العثور على أرقام مميزة مكررة في المخازن المصرح لك بعرضها.")
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().height(420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "يعرض الفحص التكرار داخل الصنف نفسه فقط، ولا يعتبر تطابق الرقم بين صنفين مختلفين تكراراً. تم استبعاد الوحدات المصروفة والأصناف أو ارتباطات المخازن المحذوفة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        duplicateSerialGroups.forEach { group ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Text(
                                        "الصنف: " + group.entries.firstOrNull()?.itemName.orEmpty(),
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "الرقم المميز: " + group.serialNumber,
                                        color = DangerRed,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text("عدد مرات الاستخدام داخل الصنف: " + group.entries.size)
                                    group.entries.forEachIndexed { index, entry ->
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                (index + 1).toString() + ". " + entry.itemName,
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                            Text(
                                                "المخزن: " + entry.warehouseName,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Text(
                                                "الحالة: " + entry.status,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            if (entry.notes.isNotBlank()) {
                                                Text("الملاحظة: " + entry.notes, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDuplicateSerialDialog = false }) { Text("إغلاق") }
            },
            dismissButton = {
                TextButton(onClick = ::loadDuplicateSerialNumbers, enabled = !isCheckingDuplicateSerials) {
                    Text("إعادة الفحص")
                }
            }
        )
    }

    if (showExcludeSelectedDialog) {
        AlertDialog(
            onDismissRequest = { showExcludeSelectedDialog = false },
            title = { Text("نقل الوحدات إلى المستبعدات") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text("سيتم نقل ${selectedSerialRecordIds.size} وحدة إلى قسم المستبعدات مع الاحتفاظ برقمها الداخلي وبياناتها.")
                    OutlinedTextField(
                        value = exclusionDate,
                        onValueChange = { exclusionDate = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("تاريخ الاستبعاد") },
                        trailingIcon = {
                            IconButton(onClick = {
                                val calendar = Calendar.getInstance()
                                DatePickerDialog(
                                    context,
                                    { _, year, month, day ->
                                        exclusionDate = "%04d/%02d/%02d".format(year, month + 1, day)
                                    },
                                    calendar.get(Calendar.YEAR),
                                    calendar.get(Calendar.MONTH),
                                    calendar.get(Calendar.DAY_OF_MONTH)
                                ).show()
                            }) { Icon(Icons.Default.DateRange, contentDescription = "اختيار التاريخ") }
                        },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = exclusionReason,
                        onValueChange = { exclusionReason = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("ملاحظة سبب الاستبعاد") },
                        minLines = 2
                    )
                    OutlinedButton(
                        onClick = { exclusionAttachmentPicker.launch(arrayOf("image/*", "application/pdf")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Text("إضافة مرفقات صور أو PDF")
                    }
                    val attachmentCount = remember(exclusionAttachmentsJson) {
                        runCatching { JSONArray(exclusionAttachmentsJson).length() }.getOrDefault(0)
                    }
                    Text("عدد المرفقات المحددة: $attachmentCount", style = MaterialTheme.typography.bodySmall)
                    val draftAttachments = remember(exclusionAttachmentsJson) {
                        runCatching { JSONArray(exclusionAttachmentsJson) }.getOrElse { JSONArray() }
                    }
                    for (index in 0 until draftAttachments.length()) {
                        val attachment = draftAttachments.optJSONObject(index) ?: continue
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(attachment.optString("name", "مرفق"), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { openExclusionAttachment(attachment) }) { Text("عرض") }
                            IconButton(onClick = { pendingAttachmentDelete = Triple("DRAFT", 0L, index) }) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف المرفق", tint = DangerRed)
                            }
                        }
                    }
                    Text("يمكن اختيار عدة ملفات معاً، والحد الأقصى لكل ملف 8 ميجابايت.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(
                    enabled = exclusionDate.isNotBlank() && exclusionReason.isNotBlank() && selectedSerialRecordIds.isNotEmpty(),
                    onClick = {
                        viewModel.checkPermission(
                            action = DeviceAction.EXCLUDE_SERIAL_UNITS,
                            warehouseIds = setOf(warehouse.id),
                            onDenied = { restrictedActionName = "استبعاد الوحدات من المخزن" }
                        ) {
                            coroutineScope.launch {
                                val persisted = saveCurrentSerials() ?: return@launch
                                val selectedIds = selectedSerialRecordIds.toSet()
                                val validIds = persisted.filter { it.id in selectedIds }.map { it.id }.toSet()
                                if (validIds.size != selectedIds.size) {
                                    makeCenteredToast(context, "تغيرت الوحدات المحددة؛ أعد تحديدها", Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                                showExcludeSelectedDialog = false
                                viewModel.excludeSerialUnits(
                                    warehouseId = warehouse.id,
                                    itemId = itemStock.itemId,
                                    serialRecordIds = validIds,
                                    exclusionDate = exclusionDate,
                                    exclusionReason = exclusionReason,
                                    attachmentsJson = exclusionAttachmentsJson
                                ) {
                                    selectedSerialRecordIds.clear()
                                    exclusionReason = ""
                                    exclusionAttachmentsJson = "[]"
                                    serialReloadToken += 1
                                }
                            }
                        }
                    }
                ) { Text("تأكيد الاستبعاد") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showExcludeSelectedDialog = false }) { Text("إلغاء") }
            }
        )
    }

    if (exclusionEditRecordId != null) {
        AlertDialog(
            onDismissRequest = { exclusionEditRecordId = null },
            title = { Text("تعديل بيانات الوحدة المستبعدة") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = exclusionEditDate,
                        onValueChange = { exclusionEditDate = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("تاريخ الاستبعاد") },
                        trailingIcon = {
                            IconButton(onClick = {
                                val calendar = Calendar.getInstance()
                                DatePickerDialog(
                                    context,
                                    { _, year, month, day ->
                                        exclusionEditDate = "%04d/%02d/%02d".format(year, month + 1, day)
                                    },
                                    calendar.get(Calendar.YEAR),
                                    calendar.get(Calendar.MONTH),
                                    calendar.get(Calendar.DAY_OF_MONTH)
                                ).show()
                            }) { Icon(Icons.Default.DateRange, contentDescription = "اختيار التاريخ") }
                        },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = exclusionEditReason,
                        onValueChange = { exclusionEditReason = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("ملاحظة سبب الاستبعاد") },
                        minLines = 2
                    )
                    OutlinedButton(
                        onClick = { exclusionAttachmentPicker.launch(arrayOf("image/*", "application/pdf")) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("إضافة مرفقات إضافية") }
                    val count = remember(exclusionAttachmentsJson) {
                        runCatching { JSONArray(exclusionAttachmentsJson).length() }.getOrDefault(0)
                    }
                    Text("إجمالي المرفقات: $count", style = MaterialTheme.typography.labelSmall)
                    val editAttachments = remember(exclusionAttachmentsJson) {
                        runCatching { JSONArray(exclusionAttachmentsJson) }.getOrElse { JSONArray() }
                    }
                    for (index in 0 until editAttachments.length()) {
                        val attachment = editAttachments.optJSONObject(index) ?: continue
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(attachment.optString("name", "مرفق"), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { openExclusionAttachment(attachment) }) { Text("عرض") }
                            IconButton(onClick = { pendingAttachmentDelete = Triple("EDIT", exclusionEditRecordId ?: 0L, index) }) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف المرفق", tint = DangerRed)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = exclusionEditDate.isNotBlank() && exclusionEditReason.isNotBlank(),
                    onClick = {
                        coroutineScope.launch {
                            val rowIndex = serialsList.indexOfFirst { it.id == exclusionEditRecordId }
                            if (rowIndex >= 0) {
                                serialsList[rowIndex] = serialsList[rowIndex].copy(
                                    exclusionDate = exclusionEditDate.trim(),
                                    exclusionReason = exclusionEditReason.trim(),
                                    exclusionAttachmentsJson = exclusionAttachmentsJson
                                )
                                val saved = saveCurrentSerials()
                                if (saved != null) {
                                    exclusionEditRecordId = null
                                    makeCenteredToast(context, "تم تحديث بيانات الاستبعاد", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                exclusionEditRecordId = null
                            }
                        }
                    }
                ) { Text("حفظ التعديلات") }
            },
            dismissButton = {
                OutlinedButton(onClick = { exclusionEditRecordId = null }) { Text("إلغاء") }
            }
        )
    }

    if (showRestoreExcludedConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreExcludedConfirm = false },
            title = { Text("تأكيد إعادة الوحدات إلى الفعلي") },
            text = { Text("سيتم إعادة ${selectedSerialRecordIds.size} وحدة محددة من المستبعدات إلى المخزن الفعلي. هل تريد المتابعة؟") },
            confirmButton = {
                Button(onClick = {
                    showRestoreExcludedConfirm = false
                    coroutineScope.launch {
                        val persisted = saveCurrentSerials() ?: return@launch
                        val selectedIds = selectedSerialRecordIds.toSet()
                        val validIds = persisted.filter { it.id in selectedIds && it.isExcluded }.map { it.id }.toSet()
                        if (validIds.size != selectedIds.size) {
                            makeCenteredToast(context, "تغيرت الوحدات المحددة؛ حدّث القائمة ثم أعد المحاولة", Toast.LENGTH_LONG).show()
                            return@launch
                        }
                        viewModel.restoreExcludedSerialUnits(
                            warehouseId = warehouse.id,
                            itemId = itemStock.itemId,
                            serialRecordIds = validIds
                        ) {
                            selectedSerialRecordIds.clear()
                            serialReloadToken += 1
                        }
                    }
                }) { Text("تأكيد الإرجاع") }
            },
            dismissButton = { OutlinedButton(onClick = { showRestoreExcludedConfirm = false }) { Text("إلغاء") } }
        )
    }

    if (showDeleteExcludedConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteExcludedConfirm = false },
            title = { Text("حذف الوحدات المستبعدة نهائياً") },
            text = { Text("سيتم حذف " + selectedSerialRecordIds.size + " وحدة من سجل المستبعدات فقط. لن يتغير رصيد الصنف الفعلي. لا يمكن التراجع عن الحذف.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    onClick = {
                        showDeleteExcludedConfirm = false
                        coroutineScope.launch {
                            val persisted = saveCurrentSerials() ?: return@launch
                            val selectedIds = selectedSerialRecordIds.toSet()
                            val validIds = persisted.filter { it.id in selectedIds && it.isExcluded }.map { it.id }.toSet()
                            if (validIds.size != selectedIds.size) {
                                makeCenteredToast(context, "تغيرت الوحدات المحددة؛ حدّث القائمة ثم أعد المحاولة", Toast.LENGTH_LONG).show()
                                return@launch
                            }
                            viewModel.deleteExcludedSerialUnitsForItem(
                                warehouseId = warehouse.id,
                                itemId = itemStock.itemId,
                                serialRecordIds = validIds,
                                onDone = {
                                    selectedSerialRecordIds.clear()
                                    serialReloadToken += 1
                                }
                            )
                        }
                    }
                ) { Text("حذف نهائي") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showDeleteExcludedConfirm = false }) { Text("إلغاء") }
            }
        )
    }

    if (pendingAttachmentDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingAttachmentDelete = null },
            title = { Text("تأكيد حذف المرفق") },
            text = { Text("هل أنت متأكد من حذف هذا المرفق؟ لا يمكن التراجع عن الحذف بعد حفظ بيانات الاستبعاد.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    onClick = {
                        val pending = pendingAttachmentDelete
                        pendingAttachmentDelete = null
                        if (pending != null) {
                            val (source, recordId, index) = pending
                            if (source == "RECORD") {
                                val rowIndex = serialsList.indexOfFirst { it.id == recordId }
                                if (rowIndex >= 0) {
                                    val remaining = removeAttachmentAt(serialsList[rowIndex].exclusionAttachmentsJson, index)
                                    serialsList[rowIndex] = serialsList[rowIndex].copy(exclusionAttachmentsJson = remaining)
                                    coroutineScope.launch { saveCurrentSerials() }
                                }
                            } else {
                                exclusionAttachmentsJson = removeAttachmentAt(exclusionAttachmentsJson, index)
                            }
                        }
                    }
                ) { Text("حذف المرفق") }
            },
            dismissButton = { OutlinedButton(onClick = { pendingAttachmentDelete = null }) { Text("إلغاء") } }
        )
    }

    if (showDeleteSelectedConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteSelectedConfirm = false },
            title = { Text("حذف الوحدات المحددة") },
            text = {
                val excessCount = (serialsList.size - requestedSerialCount).coerceAtLeast(0)
                val excessSelected = minOf(excessCount, selectedSerialRecordIds.size)
                if (excessCount > 0) {
                    Text(
                        "الرصيد الحالي يساوي $requestedSerialCount وحدة، بينما توجد $excessCount سجلات ترقيم زائدة. " +
                            "سيتم حذف $excessSelected من السجلات الزائدة المحددة أولاً دون تخفيض الرصيد، " +
                            "والإبقاء على عدد سجلات يطابق الرصيد. بعد ذلك يمكنك حذف الوحدات الفعلية المتبقية بشكل مستقل."
                    )
                } else {
                    Text(
                        "سيتم حذف ${selectedSerialRecordIds.size} وحدة فعلية من هذا المخزن وتخفيض الرصيد بالمقدار نفسه. لا يمكن التراجع عن هذه العملية."
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteSelectedConfirm = false
                        viewModel.checkPermission(
                            action = DeviceAction.ADJUST_STOCK,
                            warehouseIds = setOf(warehouse.id),
                            onDenied = { restrictedActionName = "حذف الوحدات المحددة وتخفيض رصيدها" }
                        ) {
                            coroutineScope.launch {
                                val persisted = saveCurrentSerials() ?: return@launch
                                val selectedIds = selectedSerialRecordIds.toSet()
                                val validSelectedIds = persisted.map { it.id }.toSet().intersect(selectedIds)
                                if (validSelectedIds.isEmpty() || validSelectedIds.size != selectedIds.size) {
                                    selectedSerialRecordIds.clear()
                                    makeCenteredToast(context, "لم تعد الوحدات المحددة موجودة", Toast.LENGTH_SHORT).show()
                                    return@launch
                                }
                                viewModel.deleteSerialUnits(
                                    warehouseId = warehouse.id,
                                    itemId = itemStock.itemId,
                                    serialRecordIds = validSelectedIds
                                ) { result ->
                                    displayedStockQuantity =
                                        (displayedStockQuantity - result.balanceReduced).coerceAtLeast(0.0)
                                    // Clear all selections after cleanup. Any remaining real
                                    // stock must be selected again deliberately before deletion.
                                    selectedSerialRecordIds.clear()
                                    serialReloadToken += 1
                                }
                            }
                        }
                    }
                ) {
                    Text("حذف وتخفيض الرصيد")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showDeleteSelectedConfirm = false }) { Text("إلغاء") }
            }
        )
    }

    if (restrictedActionName != null) {
        SubDeviceRestrictedDialog(
            actionName = restrictedActionName!!,
            onDismiss = { restrictedActionName = null }
        )
    }

    // Main-device-only serial sub-unit options. Sub-devices receive and select them.
    if (showAddSubUnitDialog && isMainDevice) {
        var newSubUnitName by remember { mutableStateOf("") }
        var subUnitError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSubUnitDialog = false },
            title = { Text("إضافة وحدة فرعية") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newSubUnitName,
                        onValueChange = { newSubUnitName = it; subUnitError = "" },
                        label = { Text("اسم الوحدة الفرعية") },
                        modifier = Modifier.fillMaxWidth().testTag("add_serial_subunit_name"),
                        singleLine = true
                    )
                    if (subUnitError.isNotBlank()) Text(subUnitError, color = DangerRed)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val clean = newSubUnitName.trim()
                    when {
                        clean.isBlank() -> subUnitError = "أدخل اسم الوحدة الفرعية"
                        subUnitOptions.any { it.equals(clean, ignoreCase = true) } -> subUnitError = "هذه الوحدة موجودة بالفعل"
                        else -> viewModel.saveSerialSubUnit(clean) { showAddSubUnitDialog = false }
                    }
                }) { Text("إضافة") }
            },
            dismissButton = { OutlinedButton(onClick = { showAddSubUnitDialog = false }) { Text("إلغاء") } }
        )
    }

    subUnitToEdit?.let { target ->
        var editedName by remember(target) { mutableStateOf(target.name) }
        var editError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { subUnitToEdit = null },
            title = { Text("تعديل الوحدة الفرعية") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editedName,
                        onValueChange = { editedName = it; editError = "" },
                        label = { Text("اسم الوحدة الفرعية") },
                        modifier = Modifier.fillMaxWidth().testTag("edit_serial_subunit_name"),
                        singleLine = true
                    )
                    if (editError.isNotBlank()) Text(editError, color = DangerRed)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val clean = editedName.trim()
                    when {
                        clean.isBlank() -> editError = "أدخل اسم الوحدة الفرعية"
                        subUnitOptions.any { it != target.name && it.equals(clean, ignoreCase = true) } ->
                            editError = "اسم الوحدة مستخدم بالفعل"
                        else -> viewModel.updateSerialSubUnit(target, clean) { subUnitToEdit = null }
                    }
                }) { Text("حفظ") }
            },
            dismissButton = { OutlinedButton(onClick = { subUnitToEdit = null }) { Text("إلغاء") } }
        )
    }

    subUnitToDelete?.let { target ->
        SimpleConfirmDialog(
            title = "تأكيد حذف الوحدة الفرعية",
            message = "هل تريد حذف الوحدة الفرعية (${target.name}) من قائمة الاختيار؟ ستبقى القيم المسجلة سابقاً على الأرقام التسلسلية كما هي.",
            confirmButtonText = "نعم، احذف",
            isDestructive = true,
            onConfirm = { viewModel.deleteSerialSubUnit(target) { subUnitToDelete = null } },
            onDismiss = { subUnitToDelete = null }
        )
    }

    // Add New Custom Status Dialog
    if (showAddStatusDialog && isMainDevice) {
        var newStatusName by remember { mutableStateOf("") }
        var statusErr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddStatusDialog = false },
            title = { Text("إضافة حالة جديدة للصنف", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = newStatusName,
                        onValueChange = { newStatusName = it; statusErr = "" },
                        label = { Text("اسم الحالة (مثال: قيد الصيانة، محجوز...) *") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_status_name_input"),
                        singleLine = true
                    )
                    if (statusErr.isNotBlank()) {
                        Text(statusErr, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = newStatusName.trim()
                        if (trimmed.isBlank()) {
                            statusErr = "يرجى إدخال اسم الحالة"
                            return@Button
                        }
                        if (statusOptions.any { it.equals(trimmed, ignoreCase = true) }) {
                            statusErr = "هذه الحالة موجودة بالفعل"
                            return@Button
                        }
                        viewModel.saveItemStatus(trimmed)
                        showAddStatusDialog = false
                    },
                    modifier = Modifier.testTag("confirm_add_status_btn")
                ) { Text("إضافة") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showAddStatusDialog = false }) { Text("إلغاء") }
            }
        )
    }

    // Edit Unused Status Dialog
    statusToEdit?.takeIf { isMainDevice }?.let { targetStatus ->
        var editedName by remember(targetStatus) { mutableStateOf(targetStatus.name) }
        var editErr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { statusToEdit = null },
            title = { Text("تعديل اسم الحالة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = editedName,
                        onValueChange = { editedName = it; editErr = "" },
                        label = { Text("اسم الحالة الجديد *") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("edit_status_name_input"),
                        singleLine = true
                    )
                    if (editErr.isNotBlank()) {
                        Text(editErr, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = editedName.trim()
                        if (trimmed.isBlank()) {
                            editErr = "يرجى إدخال اسم الحالة الجديد"
                            return@Button
                        }
                        viewModel.updateItemStatusSafely(targetStatus, trimmed, warehouseId = warehouse.id) {
                            statusToEdit = null
                        }
                    },
                    modifier = Modifier.testTag("confirm_edit_status_btn")
                ) { Text("حفظ التعديل") }
            },
            dismissButton = {
                OutlinedButton(onClick = { statusToEdit = null }) { Text("إلغاء") }
            }
        )
    }

    // Confirm Delete Unused Status Dialog
    statusToDelete?.takeIf { isMainDevice }?.let { targetStatus ->
        SimpleConfirmDialog(
            title = "تأكيد حذف الحالة",
            message = "هل أنت متأكد من حذف الحالة \"${targetStatus.name}\" نهائياً؟ لا توجد لها أي عمليات أو وحدات مرتبطة بها.",
            confirmButtonText = "نعم، احذف الحالة",
            isDestructive = true,
            onConfirm = {
                viewModel.deleteItemStatusSafely(targetStatus, warehouseId = warehouse.id) {
                    statusToDelete = null
                }
            },
            onDismiss = { statusToDelete = null }
        )
    }

    // Blocked Edit/Delete Status Warning
    statusBlockedMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { statusBlockedMessage = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = WarningOrange)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("تعذر تعديل أو حذف الحالة", fontWeight = FontWeight.Bold)
                }
            },
            text = { Text(msg) },
            confirmButton = {
                Button(onClick = { statusBlockedMessage = null }) { Text("فهمت ذلك") }
            }
        )
    }

    // Export & Preview Dialog with column selection
    if (showExportDialog) {
        ItemSerialsExportDialog(
            warehouseName = warehouse.name,
            itemName = itemStock.itemName,
            itemUnit = itemStock.itemUnit,
            appUserName = appUserName,
            orgName = orgName,
            serials = serialsList.toList(),
            onDismiss = { showExportDialog = false }
        )
    }
}

private fun normalizeSerialDigits(value: String): String? {
    val normalized = buildString(value.length) {
        value.forEach { character ->
            append(
                when (character) {
                    in '٠'..'٩' -> '0' + (character - '٠')
                    in '۰'..'۹' -> '0' + (character - '۰')
                    in '０'..'９' -> '0' + (character - '０')
                    else -> character
                }
            )
        }
    }
    // Never strip a decimal separator and concatenate both sides (e.g. 123.0 -> 1230).
    return normalized.takeIf { it.all { digit -> digit in '0'..'9' } }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun UnitSerialCard(
    unitNumber: Int,
    itemName: String,
    serialRecord: ItemUnitSerialRecord,
    defaultFuelType: String,
    defaultFuelTankCapacity: Double,
    isMachinery: Boolean,
    statusOptions: List<String>,
    subUnitOptions: List<String>,
    canManageSubUnits: Boolean,
    canManageStatuses: Boolean,
    canEditInventory: Boolean = true,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onUpdate: (ItemUnitSerialRecord) -> Unit,
    onAddNewStatus: () -> Unit,
    onEditStatus: (String) -> Unit,
    onDeleteStatus: (String) -> Unit,
    onAddNewSubUnit: () -> Unit,
    onEditSubUnit: (String) -> Unit,
    onDeleteSubUnit: (String) -> Unit
) {
    var statusDropdownExpanded by remember { mutableStateOf(false) }
    var subUnitDropdownExpanded by remember { mutableStateOf(false) }
    var showStatusDatePicker by remember { mutableStateOf(false) }
    var fuelCapacityText by remember(serialRecord.id, serialRecord.unitIndex, defaultFuelTankCapacity) {
        mutableStateOf(
            (serialRecord.fuelTankCapacityOverride ?: defaultFuelTankCapacity)
                .takeIf { it > 0.0 }?.toString().orEmpty()
        )
    }
    val context = LocalContext.current
    val showFuelFields = isMachinery || defaultFuelType.isNotBlank() ||
        defaultFuelTankCapacity > 0.0 || serialRecord.fuelTypeOverride.isNotBlank() ||
        serialRecord.fuelTankCapacityOverride != null
    val effectiveFuelType = serialRecord.fuelTypeOverride.ifBlank { defaultFuelType }
    val serialBringIntoViewRequester = remember { BringIntoViewRequester() }
    val fuelBringIntoViewRequester = remember { BringIntoViewRequester() }
    val notesBringIntoViewRequester = remember { BringIntoViewRequester() }
    val serialInputScope = rememberCoroutineScope()
    val notesInteractionSource = remember { MutableInteractionSource() }
    val fuelCapacityInteractionSource = remember { MutableInteractionSource() }
    val serialNumberInteractionSource = remember { MutableInteractionSource() }
    val statusDateInteractionSource = remember { MutableInteractionSource() }

    val statusColor = when (serialRecord.status) {
        "موجود" -> SuccessGreen
        "مفقود" -> WarningOrange
        "مدمر" -> DangerRed
        "عاطل" -> DangerRed
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            else MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Compact centered machine identity and per-machine fuel settings.
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() }
                )
                Text(
                    text = itemName,
                    modifier = Modifier.width(118.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (showFuelFields) {
                    FilterChip(
                        enabled = canEditInventory,
                        selected = effectiveFuelType == "بترول",
                        onClick = { onUpdate(serialRecord.copy(fuelTypeOverride = "بترول")) },
                        modifier = Modifier.height(28.dp),
                        label = { Text("بترول", fontSize = 11.sp) }
                    )
                    FilterChip(
                        enabled = canEditInventory,
                        selected = effectiveFuelType == "ديزل",
                        onClick = { onUpdate(serialRecord.copy(fuelTypeOverride = "ديزل")) },
                        modifier = Modifier.height(28.dp),
                        label = { Text("ديزل", fontSize = 11.sp) }
                    )
                    FilterChip(
                        enabled = canEditInventory,
                        selected = serialRecord.fuelTypeOverride.isBlank(),
                        onClick = {
                            fuelCapacityText = defaultFuelTankCapacity
                                .takeIf { it.isFinite() && it > 0.0 }
                                ?.toString().orEmpty()
                            onUpdate(
                                serialRecord.copy(
                                    fuelTypeOverride = "",
                                    fuelTankCapacityOverride = null
                                )
                            )
                        },
                        modifier = Modifier.height(28.dp),
                        label = { Text("حسب الصنف", fontSize = 10.sp) }
                    )
                    BasicTextField(
                        value = fuelCapacityText,
                    enabled = canEditInventory,
                        onValueChange = { entered ->
                            val normalized = normalizeFuelCapacityInput(entered)
                            fuelCapacityText = normalized
                            onUpdate(serialRecord.copy(fuelTankCapacityOverride = normalized.toDoubleOrNull()))
                        },
                        modifier = Modifier
                            .width(98.dp)
                            .height(28.dp)
                            .bringIntoViewRequester(fuelBringIntoViewRequester)
                            .onFocusChanged { state ->
                                if (state.isFocused) serialInputScope.launch {
                                    delay(300)
                                    fuelBringIntoViewRequester.bringIntoView()
                                }
                            }
                            .testTag("serial_fuel_capacity_$unitNumber"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        interactionSource = fuelCapacityInteractionSource,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        decorationBox = { innerTextField ->
                            OutlinedTextFieldDefaults.DecorationBox(
                                value = fuelCapacityText,
                                innerTextField = innerTextField,
                                enabled = canEditInventory,
                                singleLine = true,
                                visualTransformation = VisualTransformation.None,
                                interactionSource = fuelCapacityInteractionSource,
                                placeholder = { Text("لتر", fontSize = 10.sp) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                            )
                        }
                    )
                }
            }

            // Serial number, sub-unit and status fields share one horizontal row.
            // A single scroll container avoids nested horizontal-scroll measurement crashes.
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = serialRecord.serialNumber,
                    enabled = canEditInventory,
                    onValueChange = { entered ->
                        normalizeSerialDigits(entered)?.let { normalized ->
                            onUpdate(serialRecord.copy(serialNumber = normalized))
                        }
                    },
                    modifier = Modifier
                        .width(190.dp)
                        .height(56.dp)
                        .bringIntoViewRequester(serialBringIntoViewRequester)
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                serialInputScope.launch {
                                    delay(300)
                                    serialBringIntoViewRequester.bringIntoView()
                                }
                            }
                        }
                        .testTag("serial_number_input_$unitNumber"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    interactionSource = serialNumberInteractionSource,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    decorationBox = { innerTextField ->
                        OutlinedTextFieldDefaults.DecorationBox(
                            value = serialRecord.serialNumber,
                            innerTextField = innerTextField,
                            enabled = canEditInventory,
                            singleLine = true,
                            visualTransformation = VisualTransformation.None,
                            interactionSource = serialNumberInteractionSource,
                            label = { Text("الرقم المميز / السيريال", fontSize = 11.sp) },
                            placeholder = { Text("أرقام صحيحة فقط", fontSize = 10.sp) },
                            contentPadding = PaddingValues(start = 4.dp, top = 3.dp, end = 4.dp, bottom = 1.dp)
                        )
                    }
                )
                // Main device manages the options; every linked user can select a value.
                                                Box(modifier = Modifier.width(126.dp)) {
                                                    ExposedDropdownMenuBox(
                                                        expanded = subUnitDropdownExpanded,
                                                        onExpandedChange = { if (canEditInventory) subUnitDropdownExpanded = !subUnitDropdownExpanded },
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        OutlinedTextField(
                                                            value = serialRecord.subUnit.ifBlank { "بدون وحدة" },
                                                            onValueChange = {},
                                                            readOnly = true,
                                                            label = { Text("الوحدة الفرعية", fontSize = 11.sp) },
                                                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = subUnitDropdownExpanded) },
                                                            modifier = Modifier.menuAnchor().fillMaxWidth().height(56.dp).testTag("serial_subunit_dropdown_$unitNumber"),
                                                            textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
                                                        )
                                                        ExposedDropdownMenu(
                                                            expanded = subUnitDropdownExpanded,
                                                            onDismissRequest = { subUnitDropdownExpanded = false }
                                                        ) {
                                                            DropdownMenuItem(
                                                                text = { Text("بدون وحدة فرعية") },
                                                                onClick = {
                                                                    onUpdate(serialRecord.copy(subUnit = ""))
                                                                    subUnitDropdownExpanded = false
                                                                }
                                                            )
                                                            subUnitOptions.forEach { option ->
                                                                DropdownMenuItem(
                                                                    text = {
                                                                        Row(
                                                                            modifier = Modifier.fillMaxWidth(),
                                                                            verticalAlignment = Alignment.CenterVertically
                                                                        ) {
                                                                            Text(option, modifier = Modifier.weight(1f), maxLines = 1)
                                                                            if (canManageSubUnits) {
                                                                                IconButton(
                                                                                    onClick = {
                                                                                        subUnitDropdownExpanded = false
                                                                                        onEditSubUnit(option)
                                                                                    },
                                                                                    modifier = Modifier.size(30.dp)
                                                                                ) {
                                                                                    Icon(Icons.Default.Edit, contentDescription = "تعديل الوحدة الفرعية", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                                                                }
                                                                                IconButton(
                                                                                    onClick = {
                                                                                        subUnitDropdownExpanded = false
                                                                                        onDeleteSubUnit(option)
                                                                                    },
                                                                                    modifier = Modifier.size(30.dp)
                                                                                ) {
                                                                                    Icon(Icons.Default.Delete, contentDescription = "حذف الوحدة الفرعية", tint = DangerRed, modifier = Modifier.size(16.dp))
                                                                                }
                                                                            }
                                                                        }
                                                                    },
                                                                    onClick = {
                                                                        onUpdate(serialRecord.copy(subUnit = option))
                                                                        subUnitDropdownExpanded = false
                                                                    }
                                                                )
                                                            }
                                                            if (canManageSubUnits) {
                                                                DropdownMenuItem(
                                                                    text = {
                                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                                            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                                                            Spacer(modifier = Modifier.width(4.dp))
                                                                            Text("إضافة وحدة فرعية", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                                                        }
                                                                    },
                                                                    onClick = {
                                                                        subUnitDropdownExpanded = false
                                                                        onAddNewSubUnit()
                                                                    }
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                Box(modifier = Modifier.width(110.dp)) {
                                                        ExposedDropdownMenuBox(
                                                            expanded = statusDropdownExpanded,
                                                            onExpandedChange = { if (canEditInventory) statusDropdownExpanded = !statusDropdownExpanded },
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            OutlinedTextField(
                                                                value = serialRecord.status.ifBlank { "موجود" },
                                                                onValueChange = {},
                                                                readOnly = true,
                                                                label = { Text("الحالة", fontSize = 11.sp) },
                                                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = statusDropdownExpanded) },
                                                                modifier = Modifier
                                                                    .menuAnchor()
                                                                    .fillMaxWidth()
                                                                    .height(56.dp)
                                                                    .testTag("serial_status_dropdown_$unitNumber"),
                                                                textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
                                                            )
                                                            ExposedDropdownMenu(
                                                                expanded = statusDropdownExpanded,
                                                                onDismissRequest = { statusDropdownExpanded = false }
                                                            ) {
                                                                statusOptions.forEach { opt ->
                                                                    DropdownMenuItem(
                                                                        text = {
                                                                            Row(
                                                                                modifier = Modifier.fillMaxWidth(),
                                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                                                verticalAlignment = Alignment.CenterVertically
                                                                            ) {
                                                                                Text(opt, modifier = Modifier.weight(1f), maxLines = 1)
                                                                                if (canManageStatuses) {
                                                                                    IconButton(
                                                                                        onClick = {
                                                                                            statusDropdownExpanded = false
                                                                                            onEditStatus(opt)
                                                                                        },
                                                                                        modifier = Modifier.size(32.dp)
                                                                                    ) {
                                                                                        Icon(
                                                                                            imageVector = Icons.Default.Edit,
                                                                                            contentDescription = "تعديل الحالة",
                                                                                            tint = MaterialTheme.colorScheme.primary,
                                                                                            modifier = Modifier.size(16.dp)
                                                                                        )
                                                                                    }
                                                                                }
                                                                                if (canManageStatuses) {
                                                                                    IconButton(
                                                                                        onClick = {
                                                                                            statusDropdownExpanded = false
                                                                                            onDeleteStatus(opt)
                                                                                        },
                                                                                        modifier = Modifier.size(32.dp)
                                                                                    ) {
                                                                                        Icon(
                                                                                            imageVector = Icons.Default.Delete,
                                                                                            contentDescription = "حذف الحالة",
                                                                                            tint = DangerRed,
                                                                                            modifier = Modifier.size(16.dp)
                                                                                        )
                                                                                    }
                                                                                }
                                                                            }
                                                                        },
                                                                        onClick = {
                                                                            onUpdate(
                                                                                serialRecord.copy(
                                                                                    status = opt,
                                                                                    statusDate = if (opt == "موجود") "" else serialRecord.statusDate
                                                                                )
                                                                            )
                                                                            statusDropdownExpanded = false
                                                                        }
                                                                    )
                                                                }
                                                                if (canManageStatuses) {
                                                                    DropdownMenuItem(
                                                                        text = {
                                                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                                                Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                                Text("+ إضافة حالة جديدة", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                                                            }
                                                                        },
                                                                        onClick = {
                                                                            statusDropdownExpanded = false
                                                                            onAddNewStatus()
                                                                        }
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                if (serialRecord.status.ifBlank { "موجود" } != "موجود") {
                    BasicTextField(
                        value = serialRecord.statusDate,
                    enabled = canEditInventory,
                        onValueChange = { onUpdate(serialRecord.copy(statusDate = it)) },
                        modifier = Modifier.width(172.dp).height(56.dp).testTag("serial_status_date_$unitNumber"),
                        singleLine = true,
                        interactionSource = statusDateInteractionSource,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        decorationBox = { innerTextField ->
                            OutlinedTextFieldDefaults.DecorationBox(
                                value = serialRecord.statusDate,
                                innerTextField = innerTextField,
                                enabled = canEditInventory,
                                singleLine = true,
                                visualTransformation = VisualTransformation.None,
                                interactionSource = statusDateInteractionSource,
                                label = { Text("تاريخ الحالة", fontSize = 11.sp) },
                                placeholder = { Text("yyyy/MM/dd", fontSize = 10.sp) },
                                trailingIcon = {
                                    IconButton(onClick = { showStatusDatePicker = true }) {
                                        Icon(Icons.Default.DateRange, contentDescription = "اختيار تاريخ الحالة")
                                    }
                                },
                                contentPadding = PaddingValues(start = 4.dp, top = 3.dp, end = 2.dp, bottom = 1.dp)
                            )
                        }
                    )
                }
                BasicTextField(
                    value = serialRecord.notes,
                    enabled = canEditInventory,
                    onValueChange = { onUpdate(serialRecord.copy(notes = it)) },
                    modifier = Modifier
                        .width(360.dp)
                        .height(56.dp)
                        .bringIntoViewRequester(notesBringIntoViewRequester)
                        .onFocusChanged { state ->
                            if (state.isFocused) serialInputScope.launch {
                                delay(300)
                                notesBringIntoViewRequester.bringIntoView()
                            }
                        }
                        .testTag("serial_notes_input_$unitNumber"),
                    singleLine = true,
                    interactionSource = notesInteractionSource,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    decorationBox = { innerTextField ->
                        OutlinedTextFieldDefaults.DecorationBox(
                            value = serialRecord.notes,
                            innerTextField = innerTextField,
                            enabled = canEditInventory,
                            singleLine = true,
                            visualTransformation = VisualTransformation.None,
                            interactionSource = notesInteractionSource,
                            label = { Text("ملاحظة", fontSize = 11.sp) },
                            placeholder = { Text("اكتب ملاحظة...", fontSize = 10.sp) },
                            contentPadding = PaddingValues(start = 4.dp, top = 5.dp, end = 4.dp, bottom = 2.dp)
                        )
                    }
                )
            }

            if (showStatusDatePicker && serialRecord.status.ifBlank { "موجود" } != "موجود") {
                val initialDate = runCatching {
                    SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).parse(serialRecord.statusDate)
                }.getOrNull()
                val calendar = Calendar.getInstance().apply {
                    if (initialDate != null) time = initialDate
                }
                DatePickerDialog(
                    context,
                    { _, year, month, day ->
                        val selected = Calendar.getInstance().apply {
                            set(Calendar.YEAR, year)
                            set(Calendar.MONTH, month)
                            set(Calendar.DAY_OF_MONTH, day)
                        }
                        onUpdate(
                            serialRecord.copy(
                                statusDate = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(selected.time)
                            )
                        )
                        showStatusDatePicker = false
                    },
                    calendar.get(Calendar.YEAR),
                    calendar.get(Calendar.MONTH),
                    calendar.get(Calendar.DAY_OF_MONTH)
                ).apply {
                    setOnDismissListener { showStatusDatePicker = false }
                }.show()
            }
        }
    }
}

private fun normalizeFuelCapacityInput(value: String): String {
    val normalizedDigits = buildString {
        value.forEach { char ->
            when (char) {
                in '٠'..'٩' -> append(('0'.code + (char.code - '٠'.code)).toChar())
                in '۰'..'۹' -> append(('0'.code + (char.code - '۰'.code)).toChar())
                '٫', ',' -> append('.')
                else -> if (char in '0'..'9' || char == '.') append(char)
            }
        }
    }
    val dotIndex = normalizedDigits.indexOf('.')
    return if (dotIndex < 0) normalizedDigits
    else normalizedDigits.substring(0, dotIndex + 1) +
        normalizedDigits.substring(dotIndex + 1).replace(".", "")
}

@Composable
private fun ItemSerialsExportDialog(
    warehouseName: String,
    itemName: String,
    itemUnit: String,
    appUserName: String,
    orgName: String,
    serials: List<ItemUnitSerialRecord>,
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
                    error.localizedMessage ?: "تعذر إنشاء تقرير الوحدات",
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

    val showSerial = remember { mutableStateOf(true) }
    val showItemName = remember { mutableStateOf(true) }
    val showStatus = remember { mutableStateOf(true) }
    val showNotes = remember { mutableStateOf(true) }
    val selectedReportStatuses = remember { mutableStateListOf<String>() }
    val availableReportStatuses = remember(serials) {
        serials.map { it.status.ifBlank { "موجود" } }.distinct().sorted()
    }
    val filteredReportSerials = remember(serials, selectedReportStatuses.toList()) {
        if (selectedReportStatuses.isEmpty()) serials
        else serials.filter { (it.status.ifBlank { "موجود" }) in selectedReportStatuses }
    }
    var reportSortKey by remember { mutableStateOf("serialNumber") }
    var reportSortAscending by remember { mutableStateOf(true) }
    val sortedReportSerials = remember(filteredReportSerials, reportSortKey, reportSortAscending, itemName) {
        filteredReportSerials.sortedWith(Comparator { left, right ->
            val comparison = when (reportSortKey) {
                "serialNumber" -> left.serialNumber.compareTo(right.serialNumber, ignoreCase = true)
                "status" -> left.status.ifBlank { "موجود" }.compareTo(right.status.ifBlank { "موجود" }, ignoreCase = true)
                else -> itemName.compareTo(itemName, ignoreCase = true)
            }
            if (comparison != 0) {
                if (reportSortAscending) comparison else -comparison
            } else {
                left.unitIndex.compareTo(right.unitIndex)
            }
        })
    }

    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()) }
    val dateStr = dateFormat.format(Date())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("معاينة وتصدير ترقيم الوحدات", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReportHeaderSettingsEditor(
                    settings = reportHeaderSettings,
                    onSettingsChange = { reportHeaderSettings = it },
                    organizationName = orgName,
                    reportTitle = "تقرير ترقيم وحدات: $itemName",
                )

                Text(
                    text = "صنف: $itemName | مخزن: $warehouseName",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )

                Text("تخصيص أعمدة التصدير والمعاينة:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Checkbox(checked = showSerial.value, onCheckedChange = { showSerial.value = it })
                        Text("رقم الصنف", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Checkbox(checked = showItemName.value, onCheckedChange = { showItemName.value = it })
                        Text("اسم الصنف", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Checkbox(checked = showStatus.value, onCheckedChange = { showStatus.value = it })
                        Text("الحالة", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Checkbox(checked = showNotes.value, onCheckedChange = { showNotes.value = it })
                        Text("الملاحظة", style = MaterialTheme.typography.labelSmall)
                    }
                }

                Text(
                    "تصفية حسب الحالة (يمكن اختيار حالة أو أكثر):",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedReportStatuses.isEmpty(),
                        onClick = { selectedReportStatuses.clear() },
                        label = { Text("جميع الحالات", fontSize = 10.sp) }
                    )
                    availableReportStatuses.forEach { status ->
                        val selected = status in selectedReportStatuses
                        FilterChip(
                            selected = selected,
                            onClick = {
                                if (selected) selectedReportStatuses.remove(status)
                                else selectedReportStatuses.add(status)
                            },
                            label = { Text(status, fontSize = 10.sp) }
                        )
                    }
                }

                Text("ترتيب حسب:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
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

                Text(
                    "السجلات المحددة: ${filteredReportSerials.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))

                // Table preview
                val horizontalScroll = rememberScrollState()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(horizontalScroll)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Column {
                        Row(modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer).padding(6.dp)) {
                            Text("م", modifier = Modifier.width(36.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            if (showItemName.value) Text("الصنف", modifier = Modifier.width(110.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            if (showSerial.value) Text("رقم الصنف", modifier = Modifier.width(110.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            if (showStatus.value) Text("الحالة", modifier = Modifier.width(80.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            if (showNotes.value) Text("الملاحظات", modifier = Modifier.width(120.dp), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }

                        sortedReportSerials.forEachIndexed { idx, s ->
                            Row(modifier = Modifier.padding(6.dp)) {
                                Text("${s.unitIndex}", modifier = Modifier.width(36.dp), fontSize = 11.sp)
                                if (showItemName.value) Text(itemName, modifier = Modifier.width(110.dp), fontSize = 11.sp)
                                if (showSerial.value) Text(s.serialNumber, modifier = Modifier.width(110.dp), fontSize = 11.sp)
                                if (showStatus.value) Text(s.status, modifier = Modifier.width(80.dp), fontSize = 11.sp)
                                if (showNotes.value) Text(s.notes.ifBlank { "-" }, modifier = Modifier.width(120.dp), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val reportRows = sortedReportSerials.map { s ->
                ReportGenerator.ReportRowData(
                    voucherNumber = s.serialNumber,
                    warehouseName = warehouseName,
                    itemName = itemName,
                    itemUnit = itemUnit,
                    beneficiaryName = s.status,
                    receiverName = "-",
                    disburserName = "-",
                    voucherDate = dateStr,
                    quantity = 1.0,
                    totalQuantity = 1.0,
                    minStockLevel = 0.0,
                    unitPrice = 0.0,
                    totalValue = 0.0
                )
            }

            val selectedCols = mutableSetOf(ReportGenerator.ReportColumn.SERIAL).apply {
                if (showSerial.value) add(ReportGenerator.ReportColumn.VOUCHER_NUMBER)
                if (showItemName.value) add(ReportGenerator.ReportColumn.ITEM_NAME)
                if (showStatus.value) add(ReportGenerator.ReportColumn.BENEFICIARY) // used for status in this export
                add(ReportGenerator.ReportColumn.WAREHOUSE)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = {
                        val exportRows = reportRows.toList()
                        val exportColumns = selectedCols.toSet()
                        val exportTitles = mapOf(
                            ReportGenerator.ReportColumn.VOUCHER_NUMBER to "رقم الصنف",
                            ReportGenerator.ReportColumn.BENEFICIARY to "حالة الصنف"
                        )
                        val exportTitle = "تقرير ترقيم وحدات: $itemName"
                        val exportHeader = reportHeaderSettings
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generatePdf(
                                    context = context,
                                    title = exportTitle,
                                    warehouseName = warehouseName,
                                    appUserName = appUserName,
                                    orgName = orgName,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    headerSettings = exportHeader
                                )
                            },
                            onCreated = { pdf -> ReportGenerator.viewFile(context, pdf, "application/pdf") }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) { Text("معاينة", fontSize = 11.sp) }

                Button(
                    onClick = {
                        val exportRows = reportRows.toList()
                        val exportColumns = selectedCols.toSet()
                        val exportTitles = mapOf(
                            ReportGenerator.ReportColumn.VOUCHER_NUMBER to "رقم الصنف",
                            ReportGenerator.ReportColumn.BENEFICIARY to "حالة الصنف"
                        )
                        val exportTitle = "تقرير ترقيم وحدات: $itemName"
                        val exportHeader = reportHeaderSettings
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generatePdf(
                                    context = context,
                                    title = exportTitle,
                                    warehouseName = warehouseName,
                                    appUserName = appUserName,
                                    orgName = orgName,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    headerSettings = exportHeader
                                )
                            },
                            onCreated = { pdf ->
                                ReportGenerator.shareFile(context, pdf, "application/pdf", "مشاركة ترقيم الوحدات PDF")
                                onDismiss()
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                ) { Text("PDF", fontSize = 11.sp) }

                Button(
                    onClick = {
                        val exportRows = reportRows.toList()
                        val exportColumns = selectedCols.toSet()
                        val exportTitles = mapOf(
                            ReportGenerator.ReportColumn.VOUCHER_NUMBER to "رقم الصنف",
                            ReportGenerator.ReportColumn.BENEFICIARY to "حالة الصنف"
                        )
                        val exportTitle = "تقرير ترقيم وحدات: $itemName"
                        val exportHeader = reportHeaderSettings
                        generateReportInBackground(
                            createFile = {
                                ReportGenerator.generateExcel(
                                    context = context,
                                    title = exportTitle,
                                    warehouseName = warehouseName,
                                    appUserName = appUserName,
                                    rows = exportRows,
                                    selectedColumns = exportColumns,
                                    customColumnTitles = exportTitles,
                                    orgName = orgName,
                                    headerSettings = exportHeader
                                )
                            },
                            onCreated = { excel ->
                                ReportGenerator.shareFile(context, excel, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "مشاركة ترقيم الوحدات Excel")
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
