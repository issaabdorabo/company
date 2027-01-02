package com.example.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.PersonnelRecord
import com.example.data.model.PERSONNEL_WAREHOUSE_NAME
import com.example.data.model.Warehouse
import com.google.firebase.auth.FirebaseAuth
import com.example.data.preferences.SavedReportTemplate
import com.example.util.ReportHeaderSettings
import com.example.util.ReportHeaderSettingsStore
import com.example.ui.components.ReportHeaderSettingsEditor
import com.example.util.ReportGenerator
import com.example.ui.theme.DangerRed
import com.example.ui.theme.SuccessGreen
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.PersonnelReportGenerator
import com.example.util.PersonnelModelTwoReportGenerator
import com.example.util.buildPersonnelModelTwoTable
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val personnelReportColumnTitles = linkedMapOf(
    "sequence" to "م",
    "personNumber" to "رقم الفرد",
    "classification" to "التصنيف",
    "rank" to "الرتبة",
    "personName" to "اسم الفرد",
    "mainUnit" to "الوحدة الرئيسية",
    "subUnit" to "الوحدة الفرعية",
    "personStatus" to "حالة الفرد",
    "statusDate" to "تاريخ الحالة",
    "armedStatus" to "حالة التسليح",
    "weaponNumber" to "رقم السلاح",
    "weaponNote" to "ملاحظة السلاح",
    "notes" to "ملاحظة"
)

private val personnelReportSortKeys = listOf(
    "personNumber" to "رقم الفرد",
    "personName" to "اسم الفرد",
    "mainUnit" to "الوحدة الرئيسية",
    "subUnit" to "الوحدة الفرعية",
    "personStatus" to "حالة الفرد",
    "classification" to "التصنيف",
    "rank" to "الرتبة",
    "armedStatus" to "حالة التسليح"
)

private fun personnelReportField(person: PersonnelRecord, key: String): String = when (key) {
    "personNumber" -> person.personNumber
    "classification" -> person.classification
    "rank" -> person.rank
    "personName" -> person.personName
    "mainUnit" -> person.mainUnit
    "subUnit" -> person.subUnit
    "personStatus" -> person.personStatus
    "statusDate" -> person.statusDate
    "armedStatus" -> person.armedStatus
    "weaponNumber" -> person.weaponNumber
    "weaponNote" -> person.weaponNote
    "notes" -> person.notes
    else -> ""
}

@Composable
private fun PersonnelReportFilterRow(
    title: String,
    choices: List<String>,
    selected: List<String>,
    onChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(3.dp), contentPadding = PaddingValues(vertical = 1.dp)) {
            item {
                FilterChip(
                    modifier = Modifier.height(32.dp),
                    selected = selected.isEmpty(),
                    onClick = { onChange("") },
                    label = { Text("الكل", fontSize = 11.sp) }
                )
            }
            items(choices) { choice ->
                FilterChip(
                    modifier = Modifier.height(32.dp),
                    selected = choice in selected,
                    onClick = { onChange(choice) },
                    label = { Text(choice, fontSize = 11.sp, maxLines = 1) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PersonnelReportsTabScreen(
    viewModel: InventoryViewModel,
    snapshotWarehouses: List<Warehouse>,
    onShowInventoryReports: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reportHeaderSettings by remember(context) {
        mutableStateOf(ReportHeaderSettingsStore.load(context))
    }
    val allRecords by viewModel.personnelRecords.collectAsState()
    val allOptions by viewModel.personnelLookupOptions.collectAsState()
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val userName by viewModel.userName.collectAsState()
    val organizationName by viewModel.orgName.collectAsState()

    val personnelWarehouse = remember(snapshotWarehouses, allRecords, allOptions) {
        snapshotWarehouses
            .asSequence()
            .filter { it.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true) }
            .maxWithOrNull(
                compareBy<Warehouse>(
                    { warehouse -> allRecords.count { it.warehouseId == warehouse.id } },
                    { warehouse -> allOptions.count { it.warehouseId == warehouse.id } },
                    { it.createdAt },
                    { it.id }
                )
            )
    }
    val warehouseGrant = remember(devicePermissions, personnelWarehouse?.id) {
        devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == personnelWarehouse?.id }
    }
    val canViewPersonnelWarehouse = isMainDevice || devicePermissions.isMainDevice ||
        (devicePermissions.canViewAllWarehouses && devicePermissions.warehousePermissions.isEmpty()) ||
        warehouseGrant?.canView == true
    val restrictVisibleMainUnits = canViewPersonnelWarehouse && !isMainDevice &&
        !devicePermissions.isMainDevice && warehouseGrant?.restrictPersonnelMainUnits == true
    val allowedPersonnelMainUnits = remember(warehouseGrant, restrictVisibleMainUnits) {
        if (restrictVisibleMainUnits) warehouseGrant?.visiblePersonnelMainUnits.orEmpty().toSet() else emptySet()
    }
    val records = remember(allRecords, personnelWarehouse?.id, devicePermissions, isMainDevice, allowedPersonnelMainUnits, canViewPersonnelWarehouse) {
        if (!canViewPersonnelWarehouse) emptyList() else personnelWarehouse?.let { warehouse ->
            allRecords.filter { person ->
                person.warehouseId == warehouse.id &&
                    (!restrictVisibleMainUnits || person.mainUnit in allowedPersonnelMainUnits)
            }
        }.orEmpty()
    }
    val isPersonnelPermissionOwner = isMainDevice || devicePermissions.isMainDevice
    val showPersonnelStatusColumn = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelStatusInReports != false
    val showPersonnelNotesColumn = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelNotesInReports != false
    val showPersonnelArmedStatusColumn = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelArmedStatusInReports != false
    val showPersonnelWeaponNumberColumn = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNumberInReports != false
    val showPersonnelWeaponNoteColumn = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNoteInReports != false
    val canShowPersonnelHomeOnlyToggle = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelHomeOnlyToggle != false

    var showHomeOnly by remember { mutableStateOf(false) }
    val recordsForReport = remember(records, showHomeOnly, showPersonnelStatusColumn) {
        if (!showPersonnelStatusColumn) records
        else records.filter { it.personStatus.trim().equals("منزل", ignoreCase = true) == showHomeOnly }
    }
    val options = remember(allOptions, personnelWarehouse?.id, records, restrictVisibleMainUnits, allowedPersonnelMainUnits, canViewPersonnelWarehouse) {
        if (!canViewPersonnelWarehouse) emptyList() else {
            val warehouseOptions = allOptions.filter { it.warehouseId == personnelWarehouse?.id }
            if (!restrictVisibleMainUnits) warehouseOptions else {
                val visibleSubUnits = records.map { it.subUnit }.filter { it.isNotBlank() }.toSet()
                val visibleStatuses = records.map { it.personStatus }.filter { it.isNotBlank() }.toSet()
                val visibleRanks = records.map { it.rank }.filter { it.isNotBlank() }.toSet()
                warehouseOptions.filter { option ->
                    when (option.optionType) {
                        "MAIN_UNIT" -> option.name in allowedPersonnelMainUnits
                        "SUB_UNIT" -> option.name in visibleSubUnits
                        "PERSON_STATUS" -> option.name in visibleStatuses
                        "RANK" -> option.name in visibleRanks
                        "OUTSIDE_LIMIT" -> option.name.substringBefore('\u001F').trim() in allowedPersonnelMainUnits
                        else -> false
                    }
                }
            }
        }
    }
    val mainUnits = remember(recordsForReport, restrictVisibleMainUnits) {
        recordsForReport.map { it.mainUnit }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val subUnits = remember(recordsForReport) {
        recordsForReport.map { it.subUnit }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val statuses = remember(recordsForReport, showHomeOnly) {
        if (showHomeOnly) listOf("منزل")
        else recordsForReport.map { it.personStatus }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val modelTwoStatuses = remember(options, statuses) {
        (options.filter { it.optionType == "PERSON_STATUS" }.map { it.name } + statuses)
            .filterNot { it.equals("منزل", true) }
            .filter { it.isNotBlank() }
            .distinct()
    }
    val canViewPersonnelDetailedModel = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canViewPersonnelDetailedModel == true)
    val canSaveAllColumns = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canSavePersonnelReports == true)
    val canSaveArmingOnly = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canSavePersonnelArmingReports == true)
    val armingOnly = !canSaveAllColumns && canSaveArmingOnly
    val columnOrder = remember {
        mutableStateListOf("sequence", "personNumber", "classification", "rank", "personName", "mainUnit", "subUnit", "personStatus", "statusDate", "armedStatus", "weaponNumber", "weaponNote", "notes")
    }
    val selectedColumns = remember {
        mutableStateListOf("sequence", "personNumber", "classification", "rank", "personName", "mainUnit", "subUnit", "personStatus", "statusDate", "armedStatus", "weaponNumber", "weaponNote", "notes")
    }
    var selectedHeaderKey by remember { mutableStateOf<String?>(null) }
    var showColumnSettings by remember { mutableStateOf(false) }
    val columnWidths = remember {
        mutableStateMapOf<String, Int>().apply {
            put("sequence", 64); put("personNumber", 88); put("classification", 90); put("rank", 82); put("personName", 124)
            put("mainUnit", 124); put("subUnit", 124); put("personStatus", 112); put("statusDate", 112)
            put("armedStatus", 112); put("weaponNumber", 144); put("weaponNote", 140); put("notes", 150)
        }
    }
    val selectedMainUnits = remember { mutableStateListOf<String>() }
    val selectedSubUnits = remember { mutableStateListOf<String>() }
    val selectedStatuses = remember { mutableStateListOf<String>() }
    val selectedArmed = remember { mutableStateListOf<String>() }
    val sortOrders = remember { mutableStateListOf<Pair<String, Boolean>>() }

    LaunchedEffect(showHomeOnly, showPersonnelStatusColumn, showPersonnelArmedStatusColumn) {
        selectedMainUnits.clear()
        selectedSubUnits.clear()
        if (showHomeOnly || !showPersonnelStatusColumn) {
            selectedStatuses.clear()
        }
        if (showHomeOnly || !showPersonnelArmedStatusColumn) {
            selectedArmed.clear()
        }
        if (!showPersonnelStatusColumn) sortOrders.removeAll { it.first == "personStatus" }
        if (!showPersonnelArmedStatusColumn) sortOrders.removeAll { it.first == "armedStatus" }
    }
    LaunchedEffect(showPersonnelStatusColumn) {
        if (!showPersonnelStatusColumn) showHomeOnly = false
    }
    val recordsScopedToMainUnits = remember(recordsForReport, selectedMainUnits.toList()) {
        if (selectedMainUnits.isEmpty()) recordsForReport
        else recordsForReport.filter { it.mainUnit in selectedMainUnits }
    }
    val availableSubUnits = remember(recordsScopedToMainUnits) {
        recordsScopedToMainUnits.map { it.subUnit }.filter { it.isNotBlank() }.distinct().sorted()
    }
    LaunchedEffect(availableSubUnits) {
        val retained = selectedSubUnits.filter { it in availableSubUnits }
        if (retained != selectedSubUnits.toList()) {
            selectedSubUnits.clear()
            selectedSubUnits.addAll(retained)
        }
    }
    val recordsScopedToMainAndSubUnits = remember(recordsScopedToMainUnits, selectedSubUnits.toList()) {
        if (selectedSubUnits.isEmpty()) recordsScopedToMainUnits
        else recordsScopedToMainUnits.filter { it.subUnit in selectedSubUnits }
    }
    val availablePersonStatuses = remember(recordsScopedToMainAndSubUnits, selectedMainUnits.toList(), selectedSubUnits.toList(), statuses) {
        if (selectedMainUnits.isEmpty() && selectedSubUnits.isEmpty()) statuses
        else recordsScopedToMainAndSubUnits.map { it.personStatus }.filter { it.isNotBlank() }.distinct().sorted()
    }
    LaunchedEffect(availablePersonStatuses) {
        val retained = selectedStatuses.filter { it in availablePersonStatuses }
        if (retained != selectedStatuses.toList()) {
            selectedStatuses.clear()
            selectedStatuses.addAll(retained)
        }
    }
    val pivotColumns = remember { mutableStateListOf<String>() }
    val pivotColumnOrders = remember { mutableStateMapOf<String, List<String>>() }
    val selectedSummaryColumns = remember {
        mutableStateListOf("mainUnitTotal", "subUnitTotal", "presentTotal", "outsideTotal")
    }
    var title by remember { mutableStateOf("تقرير أفراد مخزن البشرية") }
    var showSaveTemplateDialog by remember { mutableStateOf(false) }
    var showTemplatesDialog by remember { mutableStateOf(false) }
    var templateName by remember { mutableStateOf("") }
    var templates by remember { mutableStateOf<List<SavedReportTemplate>>(emptyList()) }
    var pendingDeleteTemplate by remember { mutableStateOf<SavedReportTemplate?>(null) }
    val templateOwnerKey = FirebaseAuth.getInstance().currentUser?.uid ?: userName.trim().ifBlank { "local" }
    var summaryMode by remember { mutableStateOf(false) }

    LaunchedEffect(armingOnly) {
        if (armingOnly) summaryMode = false
    }
    var landscape by remember { mutableStateOf(true) }
    var repeatColumnHeaders by remember { mutableStateOf(true) }
    var totalsEnabled by remember { mutableStateOf(true) }
    val selectedTotalColumnIndices = remember { mutableStateListOf<Int>() }
    val selectedTotalColumnModes = remember { mutableStateMapOf<Int, String>() }
    var totalColumnModesInitialized by remember { mutableStateOf(false) }
    var expandedTotalColumnMenu by remember { mutableStateOf<Int?>(null) }
    val totalLabelSpan = 2

    fun setPersonnelTotalMode(columnIndex: Int, mode: String) {
        selectedTotalColumnModes[columnIndex] = mode
        if (mode == "SUM") {
            if (columnIndex !in selectedTotalColumnIndices) selectedTotalColumnIndices.add(columnIndex)
        } else {
            selectedTotalColumnIndices.remove(columnIndex)
        }
        expandedTotalColumnMenu = null
    }
    var showHeaderEditors by remember { mutableStateOf(false) }
    var headerOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingFile by remember { mutableStateOf<File?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val modelTwoMonthNames = listOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
    )
    var showPersonnelModelTwoDialog by remember { mutableStateOf(false) }
    var modelTwoMonthIndex by remember { mutableStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.MONTH)) }
    var modelTwoYear by remember { mutableStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) }
    var modelTwoShowSignatures by remember { mutableStateOf(true) }
    var modelTwoMonthMenuExpanded by remember { mutableStateOf(false) }
    var modelTwoYearMenuExpanded by remember { mutableStateOf(false) }
    var showModelTwoSignatureEditor by remember { mutableStateOf(false) }
    var showPersonnelModelTwoPreview by remember { mutableStateOf(false) }
    val modelTwoSignaturePrefs = remember(context) {
        context.getSharedPreferences("personnel_detailed_model_signatures", Context.MODE_PRIVATE)
    }
    val modelTwoSignatureRanks = remember(context) {
        mutableStateListOf<String>().apply {
            repeat(4) { index -> add(modelTwoSignaturePrefs.getString("rank_$index", "").orEmpty()) }
        }
    }
    val modelTwoSignatureNames = remember(context) {
        mutableStateListOf<String>().apply {
            repeat(4) { index -> add(modelTwoSignaturePrefs.getString("name_$index", "").orEmpty()) }
        }
    }
    val modelTwoSignatureRoles = remember(context) {
        mutableStateListOf<String>().apply {
            repeat(4) { index -> add(modelTwoSignaturePrefs.getString("role_$index", "").orEmpty()) }
        }
    }
    var modelTwoSignatureFontSize by remember(context) {
        mutableStateOf(modelTwoSignaturePrefs.getFloat("fontSize", 12f).coerceIn(10f, 20f))
    }
    var modelTwoSignatureLineSpacing by remember(context) {
        mutableStateOf(modelTwoSignaturePrefs.getFloat("lineSpacing", 5f).coerceIn(0f, 16f))
    }
    var modelTwoSignatureTopSpacing by remember(context) {
        mutableStateOf(modelTwoSignaturePrefs.getFloat("topSpacing", 20f).coerceIn(8f, 40f))
    }
    var modelTwoSignatureBold by remember(context) {
        mutableStateOf(modelTwoSignaturePrefs.getBoolean("bold", true))
    }
    var modelTwoSignaturePlacement by remember(context) {
        mutableStateOf(modelTwoSignaturePrefs.getString("placement", "LAST") ?: "LAST")
    }
    var modelTwoTitleFontSize by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getFloat("titleFontSize", 19f).coerceIn(10f, 30f)) }
    var modelTwoHeaderFontSize by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getFloat("headerFontSize", 10f).coerceIn(7f, 18f)) }
    var modelTwoDataFontSize by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getFloat("dataFontSize", 9f).coerceIn(6f, 16f)) }
    var modelTwoTotalFontSize by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getFloat("totalFontSize", 9f).coerceIn(6f, 18f)) }
    var modelTwoRowHeight by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getFloat("rowHeight", 24f).coerceIn(18f, 44f)) }
    var modelTwoFontFamily by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getString("fontFamily", "sans-serif") ?: "sans-serif") }
    var modelTwoTitleBold by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getBoolean("titleBold", true)) }
    var modelTwoHeaderBold by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getBoolean("headerBold", true)) }
    var modelTwoItemNameBold by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getBoolean("itemNameBold", true)) }
    var modelTwoDataBold by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getBoolean("dataBold", false)) }
    var modelTwoTotalBold by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getBoolean("totalBold", true)) }
    var modelTwoRepeatTitle by remember(context) { mutableStateOf(modelTwoSignaturePrefs.getString("repeatTitle", "ALL") ?: "ALL") }
    var modelTwoTitleColor by remember(context) { mutableStateOf(Color(modelTwoSignaturePrefs.getInt("titleColor", android.graphics.Color.BLACK))) }
    var modelTwoHeaderColor by remember(context) { mutableStateOf(Color(modelTwoSignaturePrefs.getInt("headerColor", android.graphics.Color.BLACK))) }
    var modelTwoDataColor by remember(context) { mutableStateOf(Color(modelTwoSignaturePrefs.getInt("dataColor", android.graphics.Color.BLACK))) }
    var modelTwoTotalColor by remember(context) { mutableStateOf(Color(modelTwoSignaturePrefs.getInt("totalColor", android.graphics.Color.BLACK))) }
    var modelTwoSignatureTextColor by remember(context) { mutableStateOf(Color(modelTwoSignaturePrefs.getInt("signatureColor", android.graphics.Color.BLACK))) }
    var modelTwoFontMenuTarget by remember { mutableStateOf("") }
    var modelTwoFontFamilyMenuExpanded by remember { mutableStateOf(false) }
    var modelTwoPreviewColorTarget by remember { mutableStateOf("signature") }

    val limitedColumns = listOf("sequence", "personNumber", "rank", "personName", "armedStatus", "weaponNumber", "weaponNote")
    val activeColumns = (if (armingOnly) limitedColumns else columnOrder.filter { it in selectedColumns })
        .filterNot {
            (it == "personStatus" || it == "statusDate") && !showPersonnelStatusColumn ||
                it == "notes" && !showPersonnelNotesColumn ||
                it == "armedStatus" && !showPersonnelArmedStatusColumn ||
                it == "weaponNumber" && !showPersonnelWeaponNumberColumn ||
                it == "weaponNote" && !showPersonnelWeaponNoteColumn
        }
    val activePivot = pivotColumns.filter { it in activeColumns }
    val filtered = remember(recordsForReport, selectedMainUnits.toList(), selectedSubUnits.toList(), selectedStatuses.toList(), selectedArmed.toList(), sortOrders.toList()) {
        val matching = recordsForReport.filter { person ->
            (selectedMainUnits.isEmpty() || person.mainUnit in selectedMainUnits) &&
                (selectedSubUnits.isEmpty() || person.subUnit in selectedSubUnits) &&
                (selectedStatuses.isEmpty() || person.personStatus in selectedStatuses) &&
                (selectedArmed.isEmpty() || person.armedStatus in selectedArmed)
        }
        matching.sortedWith(Comparator { first, second ->
            for ((key, ascending) in sortOrders) {
                val a = personnelReportField(first, key)
                val b = personnelReportField(second, key)
                val result = a.toLongOrNull()?.let { left ->
                    b.toLongOrNull()?.let { right -> left.compareTo(right) }
                } ?: a.compareTo(b, ignoreCase = true)
                if (result != 0) return@Comparator if (ascending) result else -result
            }
            first.personNumber.compareTo(second.personNumber, ignoreCase = true)
        })
    }

    fun orderedPivotValues(key: String, availableValues: List<String>): List<String> {
        val savedOrder = pivotColumnOrders[key].orEmpty()
        return savedOrder.filter { it in availableValues } + availableValues.filterNot { it in savedOrder }
    }

    fun previewColumnWidth(key: String): Int {
        val baseKey = key.substringBefore('\u001F')
        return columnWidths[key] ?: columnWidths[baseKey] ?: 124
    }

    fun buildTemplatePayload(): String = JSONObject().apply {
        put("title", title)
        put("summaryMode", summaryMode)
        put("landscape", landscape)
        put("repeatColumnHeaders", repeatColumnHeaders)
        put("totalsEnabled", totalsEnabled)
        put("totalColumnIndices", JSONArray(selectedTotalColumnIndices.toList()))
        put("totalColumnModes", JSONObject().apply {
            selectedTotalColumnModes.forEach { (index, mode) -> put(index.toString(), mode) }
        })
        put("totalLabelSpan", 2)
        put("selectedColumns", JSONArray(selectedColumns.toList()))
        put("columnOrder", JSONArray(columnOrder.toList()))
        put("selectedMainUnits", JSONArray(selectedMainUnits.toList()))
        put("selectedSubUnits", JSONArray(selectedSubUnits.toList()))
        put("selectedStatuses", JSONArray(selectedStatuses.toList()))
        put("selectedArmed", JSONArray(selectedArmed.toList()))
        put("pivotColumns", JSONArray(pivotColumns.toList()))
        put("pivotColumnOrders", JSONObject().apply {
            pivotColumnOrders.forEach { (key, values) -> put(key, JSONArray(values)) }
        })
        put("summaryColumns", JSONArray(selectedSummaryColumns.toList()))
        put("reportHeaderSettings", JSONObject().apply {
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
        put("headerOverrides", JSONObject().apply { headerOverrides.forEach { (key, value) -> put(key, value) } })
        put("sortOrders", JSONArray().apply {
            sortOrders.forEach { (key, ascending) ->
                put(JSONObject().apply { put("key", key); put("ascending", ascending) })
            }
        })
        put("columnWidths", JSONObject().apply { columnWidths.forEach { (key, value) -> put(key, value) } })
    }.toString()

    fun applyTemplatePayload(payload: String) {
        val json = JSONObject(payload)
        title = json.optString("title", title)
        summaryMode = json.optBoolean("summaryMode", false)
        landscape = json.optBoolean("landscape", true)
        repeatColumnHeaders = json.optBoolean("repeatColumnHeaders", true)
        totalsEnabled = json.optBoolean("totalsEnabled", true)
        // Older templates stored only the set of columns that displayed a sum.
        selectedTotalColumnIndices.clear()
        val restoredTotalIndices = json.optJSONArray("totalColumnIndices") ?: JSONArray()
        selectedTotalColumnIndices.addAll((0 until restoredTotalIndices.length()).map { restoredTotalIndices.optInt(it, -1) }.filter { it >= 0 })
        selectedTotalColumnModes.clear()
        val restoredModes = json.optJSONObject("totalColumnModes")
        if (restoredModes != null) {
            restoredModes.keys().forEach { key ->
                key.toIntOrNull()?.let { index -> selectedTotalColumnModes[index] = restoredModes.optString(key, "HIDDEN") }
            }
        } else {
            selectedTotalColumnIndices.forEach { selectedTotalColumnModes[it] = "SUM" }
        }
        totalColumnModesInitialized = json.has("totalColumnIndices") || restoredModes != null

        fun strings(key: String): List<String> {
            val array = json.optJSONArray(key) ?: JSONArray()
            return (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
        }
        val restoredColumns = strings("selectedColumns")
        selectedColumns.clear()
        if (restoredColumns.isNotEmpty()) selectedColumns.addAll(restoredColumns)
        val restoredOrder = strings("columnOrder")
        if (restoredOrder.isNotEmpty()) {
            columnOrder.clear()
            columnOrder.addAll((restoredOrder + personnelReportColumnTitles.keys).distinct())
        }
        selectedMainUnits.clear(); selectedMainUnits.addAll(strings("selectedMainUnits"))
        selectedSubUnits.clear(); selectedSubUnits.addAll(strings("selectedSubUnits"))
        selectedStatuses.clear(); selectedStatuses.addAll(strings("selectedStatuses"))
        selectedArmed.clear(); selectedArmed.addAll(strings("selectedArmed"))
        pivotColumns.clear(); pivotColumns.addAll(strings("pivotColumns"))
        pivotColumnOrders.clear()
        val restoredPivotOrders = json.optJSONObject("pivotColumnOrders")
        if (restoredPivotOrders != null) {
            restoredPivotOrders.keys().forEach { key ->
                val values = restoredPivotOrders.optJSONArray(key) ?: JSONArray()
                pivotColumnOrders[key] = (0 until values.length()).map { values.optString(it) }.filter { it.isNotBlank() }
            }
        }
        selectedSummaryColumns.clear()
        selectedSummaryColumns.addAll(strings("summaryColumns").ifEmpty { listOf("mainUnitTotal", "subUnitTotal", "presentTotal", "outsideTotal") })
        val header = json.optJSONObject("reportHeaderSettings")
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
        val overrides = json.optJSONObject("headerOverrides") ?: JSONObject()
        headerOverrides = buildMap {
            overrides.keys().forEach { key -> put(key, overrides.optString(key)) }
        }
        sortOrders.clear()
        val sortArray = json.optJSONArray("sortOrders") ?: JSONArray()
        for (i in 0 until sortArray.length()) {
            sortArray.optJSONObject(i)?.let { row ->
                val key = row.optString("key")
                if (key.isNotBlank()) sortOrders.add(key to row.optBoolean("ascending", true))
            }
        }
        val widths = json.optJSONObject("columnWidths") ?: JSONObject()
        widths.keys().forEach { key ->
            val width = widths.optInt(key, 0)
            if (width > 0) columnWidths[key] = width.coerceIn(56, 280)
        }
    }

    LaunchedEffect(templateOwnerKey) {
        templates = runCatching { viewModel.getSavedReportTemplates(templateOwnerKey, "personnel") }.getOrDefault(emptyList())
    }

    val reportData: Pair<List<String>, List<List<String>>> = remember(
        filtered, activeColumns, activePivot, summaryMode, selectedSummaryColumns.toList(), headerOverrides,
        pivotColumnOrders.toMap()
    ) {
        if (!summaryMode) {
            val headers = activeColumns.map { key ->
                headerOverrides[key]?.takeIf { it.isNotBlank() } ?: personnelReportColumnTitles[key].orEmpty()
            }
            val rows: List<List<String>> = filtered.mapIndexed { index, person ->
                activeColumns.map { key ->
                    if (key == "sequence") (index + 1).toString() else personnelReportField(person, key)
                }
            }
            headers to rows
        } else {
            val pivotValuesByKey = activePivot.associateWith { key ->
                orderedPivotValues(key, filtered.map { personnelReportField(it, key) }.filter { it.isNotBlank() }.distinct().sorted())
            }
            val groupKeys = activeColumns.filterNot { it in activePivot || it == "sequence" }
            val groups = if (groupKeys.isEmpty()) {
                listOf(emptyList<String>() to filtered)
            } else {
                filtered.groupBy { person -> groupKeys.map { personnelReportField(person, it) } }
                    .entries.sortedBy { it.key.joinToString("\u0000") }
                    .map { it.key to it.value }
            }
            val summaryMain = "mainUnitTotal" in selectedSummaryColumns && "mainUnit" in groupKeys
            val summarySub = "subUnitTotal" in selectedSummaryColumns && "subUnit" in groupKeys
            val summaryPresent = showPersonnelStatusColumn && "presentTotal" in selectedSummaryColumns
            val summaryOutside = showPersonnelStatusColumn && "outsideTotal" in selectedSummaryColumns

            val headers = buildList {
                activeColumns.forEach { key ->
                    if (key == "sequence") {
                        add("م")
                    } else if (key in activePivot) {
                        pivotValuesByKey[key].orEmpty().forEach { value -> add(value) }
                    } else {
                        add(headerOverrides[key]?.takeIf { it.isNotBlank() } ?: personnelReportColumnTitles[key].orEmpty())
                        if (key == "mainUnit" && summaryMain) add("إجمالي الوحدة الرئيسية")
                        if (key == "subUnit" && summarySub) add("إجمالي الوحدة الفرعية")
                    }
                }
                if (summaryPresent) add("إجمالي الموجود")
                if (summaryOutside) add("إجمالي الخارج")
            }
            val rows: List<List<String>> = groups.mapIndexed { rowIndex, (groupValues, groupRecords) ->
                val first = groupRecords.firstOrNull()
                buildList<String> {
                    activeColumns.forEach { key ->
                        if (key == "sequence") {
                            add((rowIndex + 1).toString())
                        } else if (key in activePivot) {
                            pivotValuesByKey[key].orEmpty().forEach { value ->
                                add(groupRecords.count { personnelReportField(it, key) == value }.toString())
                            }
                        } else {
                            add(groupValues.getOrNull(groupKeys.indexOf(key)).orEmpty())
                            if (key == "mainUnit" && summaryMain) {
                                add(filtered.count { it.mainUnit == first?.mainUnit }.toString())
                            }
                            if (key == "subUnit" && summarySub) {
                                add(filtered.count { it.mainUnit == first?.mainUnit && it.subUnit == first?.subUnit }.toString())
                            }
                        }
                    }
                    if (summaryPresent) add(groupRecords.count { it.personStatus == "موجود" }.toString())
                    if (summaryOutside) add(groupRecords.count { it.personStatus != "موجود" }.toString())
                }
            }
            headers to rows
        }
    }

    val reportPreviewColumnKeys = remember(
        reportData.first, activeColumns, activePivot, summaryMode, selectedSummaryColumns.toList(), filtered,
        pivotColumnOrders.toMap()
    ) {
        buildList {
            activeColumns.forEach { key ->
                if (summaryMode && key in activePivot) {
                    val values = orderedPivotValues(key, filtered.map { personnelReportField(it, key) }.filter { it.isNotBlank() }.distinct().sorted())
                    values.forEach { value -> add("$key\u001F$value") }
                } else {
                    add(key)
                    if (summaryMode && key == "mainUnit" && "mainUnitTotal" in selectedSummaryColumns && key !in activePivot) add(key)
                    if (summaryMode && key == "subUnit" && "subUnitTotal" in selectedSummaryColumns && key !in activePivot) add(key)
                }
            }
            if (summaryMode && "presentTotal" in selectedSummaryColumns) add("personStatus")
            if (summaryMode && "outsideTotal" in selectedSummaryColumns) add("personStatus")
        }.take(reportData.first.size)
    }
    val numericTotalColumnIndices = remember(reportData.first, reportData.second, reportPreviewColumnKeys) {
        val identifierColumns = setOf("sequence", "personNumber", "weaponNumber")
        reportData.first.indices.filter { index ->
            val key = reportPreviewColumnKeys.getOrNull(index)?.substringBefore('\u001F').orEmpty()
            key !in identifierColumns && reportData.second.any { row -> row.getOrNull(index)?.toDoubleOrNull() != null }
        }
    }
    LaunchedEffect(reportData.first, numericTotalColumnIndices) {
        if (!totalColumnModesInitialized) {
            reportData.first.indices.forEach { index ->
                selectedTotalColumnModes[index] = if (index in numericTotalColumnIndices) "SUM" else "HIDDEN"
            }
            selectedTotalColumnIndices.clear()
            selectedTotalColumnIndices.addAll(numericTotalColumnIndices)
            totalColumnModesInitialized = true
        } else {
            reportData.first.indices.forEach { index ->
                if (index !in selectedTotalColumnModes) {
                    selectedTotalColumnModes[index] = if (index in numericTotalColumnIndices) "SUM" else "HIDDEN"
                }
            }
            selectedTotalColumnModes.keys.toList().filter { it !in reportData.first.indices }.forEach {
                selectedTotalColumnModes.remove(it)
            }
            selectedTotalColumnIndices.clear()
            selectedTotalColumnIndices.addAll(selectedTotalColumnModes.filterValues { it == "SUM" }.keys)
        }
    }
    val effectiveTotalLabelIndex = 0
    val reportRowsWithTotals: List<List<String>> = remember(
        reportData, totalsEnabled, summaryMode, activePivot, filtered, reportPreviewColumnKeys,
        selectedTotalColumnModes.toMap(), totalLabelSpan
    ) {
        val sourceRows: List<List<String>> = reportData.second
        if (!totalsEnabled || sourceRows.isEmpty()) {
            sourceRows
        } else {
            val pivotHeaders = activePivot.flatMap { key ->
                filtered.map { personnelReportField(it, key) }.filter { it.isNotBlank() }.distinct()
            }.toSet()
            val totalLabelIndex = effectiveTotalLabelIndex
            fun totalForColumn(index: Int): String {
                val values = sourceRows.mapNotNull { it.getOrNull(index)?.toDoubleOrNull() }
                val sum = values.sum()
                return if (sum % 1.0 == 0.0) sum.toLong().toString() else "%.2f".format(sum)
            }
            fun averageForColumn(index: Int): String {
                val values = sourceRows.mapNotNull { it.getOrNull(index)?.toDoubleOrNull() }
                return values.takeIf { it.isNotEmpty() }?.average()?.let { "%.2f".format(it) }.orEmpty()
            }
            val presentCount = filtered.count { it.personStatus == "موجود" }
            val outsideCount = filtered.size - presentCount
            val totalRow: List<String> = reportData.first.mapIndexed { index, header ->
                val key = reportPreviewColumnKeys.getOrNull(index)?.substringBefore('\u001F').orEmpty()
                val mode = selectedTotalColumnModes[index] ?: "HIDDEN"
                when {
                    index == totalLabelIndex -> "الإجمالي"
                    index in (totalLabelIndex + 1) until (totalLabelIndex + totalLabelSpan) -> ""
                    mode == "HIDDEN" -> ""
                    mode == "COUNT" -> sourceRows.count { !it.getOrNull(index).isNullOrBlank() }.toString()
                    mode == "AVERAGE" && index in numericTotalColumnIndices -> averageForColumn(index)
                    mode != "SUM" -> ""
                    summaryMode && header == "إجمالي الوحدة الرئيسية" -> filtered.size.toString()
                    summaryMode && header == "إجمالي الوحدة الفرعية" -> filtered.size.toString()
                    summaryMode && header == "إجمالي الموجود" -> presentCount.toString()
                    summaryMode && header == "إجمالي الخارج" -> outsideCount.toString()
                    summaryMode && key in activePivot && header in pivotHeaders ->
                        filtered.count { personnelReportField(it, key) == header }.toString()
                    index in numericTotalColumnIndices -> totalForColumn(index)
                    else -> ""
                }
            }
            sourceRows + listOf(totalRow)
        }
    }
    // The live preview always shows every row. PDF pagination is handled by the generator.
    val reportRowsForPreview: List<List<String>> = reportRowsWithTotals

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val source = pendingFile
        if (uri != null && source != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            source.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("تعذر فتح ملف PDF للحفظ")
                    }
                }.onFailure { saveError = it.localizedMessage ?: "تعذر حفظ PDF" }
                pendingFile = null
            }
        } else pendingFile = null
    }
    val excelLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        val source = pendingFile
        if (uri != null && source != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            source.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("تعذر فتح ملف Excel للحفظ")
                    }
                }.onSuccess {
                    runCatching {
                        ReportGenerator.viewFile(
                            context,
                            source,
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        )
                    }.onFailure {
                        ReportGenerator.shareFile(
                            context,
                            source,
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "فتح تقرير البشرية باستخدام تطبيق Excel"
                        )
                    }
                }.onFailure { saveError = it.localizedMessage ?: "تعذر حفظ Excel" }
                pendingFile = null
            }
        } else pendingFile = null
    }

    fun toggleFilter(values: MutableList<String>, value: String) {
        if (value.isBlank()) values.clear()
        else if (value in values) values.remove(value) else values.add(value)
    }

    fun moveColumn(key: String, direction: Int) {
        val separatorIndex = key.indexOf('\u001F')
        if (separatorIndex >= 0) {
            val baseKey = key.substring(0, separatorIndex)
            val selectedValue = key.substring(separatorIndex + 1)
            val availableValues = filtered.map { personnelReportField(it, baseKey) }.filter { it.isNotBlank() }.distinct().sorted()
            val currentOrder = orderedPivotValues(baseKey, availableValues).toMutableList()
            val from = currentOrder.indexOf(selectedValue)
            val to = (from + direction).coerceIn(0, currentOrder.lastIndex)
            if (from >= 0 && from != to) {
                val moving = currentOrder.removeAt(from)
                currentOrder.add(to, moving)
                pivotColumnOrders[baseKey] = currentOrder
            }
            return
        }
        val from = columnOrder.indexOf(key)
        val to = (from + direction).coerceIn(0, columnOrder.lastIndex)
        if (from >= 0 && from != to) {
            val moving = columnOrder.removeAt(from)
            columnOrder.add(to, moving)
        }
    }

    fun previewReportPdf() {
        val warehouseId = personnelWarehouse?.id
        if (warehouseId == null) {
            saveError = "لم يتم العثور على مخزن البشرية"
            return
        }
        if (!canSaveAllColumns && !canSaveArmingOnly) {
            saveError = "لا تملك صلاحية معاينة تقارير البشرية"
            return
        }
        if (reportData.first.isEmpty()) {
            saveError = "اختر عموداً واحداً على الأقل"
            return
        }
        viewModel.authorizePersonnelReportExport(warehouseId, armingOnly = armingOnly) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        PersonnelReportGenerator.generatePdf(
                            context = context,
                            organizationName = organizationName.ifBlank { "مخزني الذكي" },
                            title = title.ifBlank { "تقرير البشرية" },
                            userName = userName.ifBlank { "مستخدم التطبيق" },
                            headers = reportData.first,
                            rows = reportRowsWithTotals,
                            landscape = landscape,
                            totalsEnabled = false,
                            totalPeopleCount = filtered.size,
                            columnWidths = reportPreviewColumnKeys.map { previewColumnWidth(it).toFloat() },
                            totalLabelSpan = totalLabelSpan,
                            headerSettings = reportHeaderSettings,
                            repeatColumnHeaders = repeatColumnHeaders
                        )
                    }
                }.onSuccess { file ->
                    runCatching { ReportGenerator.viewFile(context, file, "application/pdf") }
                        .onFailure { saveError = it.localizedMessage ?: "تعذر فتح معاينة التقرير" }
                }.onFailure { saveError = it.localizedMessage ?: "تعذر إنشاء معاينة التقرير" }
            }
        }
    }

    fun exportPersonnelModelTwo(asPdf: Boolean, previewOnly: Boolean = false) {
        val warehouseId = personnelWarehouse?.id
        if (!showPersonnelStatusColumn) {
            saveError = "النموذج التفصيلي يعتمد على حالة الفرد؛ لا يمكن عرضه مع إخفاء هذه الحالة."
            return
        }
        if (warehouseId == null) {
            saveError = "لم يتم العثور على مخزن البشرية"
            return
        }
        if (!canViewPersonnelDetailedModel && !canSaveAllColumns) {
            saveError = "لا تملك صلاحية عرض التقرير التفصيلي للبشرية"
            return
        }
        if (!previewOnly && !canSaveAllColumns) {
            saveError = "صلاحية عرض النموذج التفصيلي لا تمنح صلاحية حفظه؛ اطلب صلاحية حفظ تقارير البشرية"
            return
        }
        if (filtered.isEmpty()) {
            saveError = "لا توجد سجلات أفراد مطابقة للفلاتر الحالية"
            return
        }
        val generateReport: () -> Unit = {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val units = filtered.map { it.mainUnit }.filter { it.isNotBlank() }.distinct().sorted()
                        if (asPdf) {
                            PersonnelModelTwoReportGenerator.generatePdf(
                                context = context,
                                records = filtered,
                                mainUnits = units,
                                statuses = modelTwoStatuses,
                                monthIndex = modelTwoMonthIndex,
                                year = modelTwoYear,
                                showSignatures = modelTwoShowSignatures,
                                signatureRanks = modelTwoSignatureRanks.toList(),
                                signatureNames = modelTwoSignatureNames.toList(),
                                signatureRoles = modelTwoSignatureRoles.toList(),
                                signatureFontSize = modelTwoSignatureFontSize,
                                signatureLineSpacing = modelTwoSignatureLineSpacing,
                                signatureTopSpacing = modelTwoSignatureTopSpacing,
                                signatureBold = modelTwoSignatureBold,
                                signaturePlacement = modelTwoSignaturePlacement,
                                titleFontSize = modelTwoTitleFontSize,
                                headerFontSize = modelTwoHeaderFontSize,
                                bodyFontSize = modelTwoDataFontSize,
                                totalFontSize = modelTwoTotalFontSize,
                                rowHeight = modelTwoRowHeight,
                                fontFamily = modelTwoFontFamily,
                                titleBold = modelTwoTitleBold,
                                headerBold = modelTwoHeaderBold,
                                itemNameBold = modelTwoItemNameBold,
                                dataBold = modelTwoDataBold,
                                totalBold = modelTwoTotalBold,
                                titleColor = modelTwoTitleColor.toArgb(),
                                headerColor = modelTwoHeaderColor.toArgb(),
                                bodyColor = modelTwoDataColor.toArgb(),
                                totalColor = modelTwoTotalColor.toArgb(),
                                signatureTextColor = modelTwoSignatureTextColor.toArgb(),
                                repeatTitlePlacement = modelTwoRepeatTitle
                            )
                        } else {
                            PersonnelModelTwoReportGenerator.generateXlsx(
                                context = context,
                                records = filtered,
                                mainUnits = units,
                                statuses = modelTwoStatuses,
                                monthIndex = modelTwoMonthIndex,
                                year = modelTwoYear,
                                showSignatures = modelTwoShowSignatures,
                                signatureRanks = modelTwoSignatureRanks.toList(),
                                signatureNames = modelTwoSignatureNames.toList(),
                                signatureRoles = modelTwoSignatureRoles.toList()
                            )
                        }
                    }
                }.onSuccess { file ->
                    if (previewOnly) {
                        runCatching { ReportGenerator.viewFile(context, file, "application/pdf") }
                            .onFailure { saveError = it.localizedMessage ?: "تعذر فتح معاينة التقرير التفصيلي" }
                    } else {
                        pendingFile = file
                        if (asPdf) pdfLauncher.launch("الجاهزية_العددية_البشرية.pdf")
                        else excelLauncher.launch("الجاهزية_العددية_البشرية.xlsx")
                    }
                }.onFailure { error ->
                    saveError = error.localizedMessage ?: "تعذر إنشاء التقرير التفصيلي للبشرية"
                }
            }
        }
        if (previewOnly && !canSaveAllColumns) {
            generateReport()
        } else {
            viewModel.authorizePersonnelReportExport(
                warehouseId = warehouseId,
                armingOnly = false,
                onAllowed = generateReport
            )
        }
    }

    fun exportReport(asPdf: Boolean) {
        val warehouseId = personnelWarehouse?.id
        if (warehouseId == null) {
            saveError = "لم يتم العثور على مخزن البشرية"
            return
        }
        if (!canSaveAllColumns && !canSaveArmingOnly) {
            saveError = "لا تملك صلاحية حفظ تقارير البشرية"
            return
        }
        if (reportData.first.isEmpty()) {
            saveError = "اختر عموداً واحداً على الأقل"
            return
        }
        viewModel.authorizePersonnelReportExport(warehouseId, armingOnly = armingOnly) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        if (asPdf) {
                            PersonnelReportGenerator.generatePdf(
                                context = context,
                                organizationName = organizationName.ifBlank { "مخزني الذكي" },
                                title = title.ifBlank { "تقرير البشرية" },
                                userName = userName.ifBlank { "مستخدم التطبيق" },
                                headers = reportData.first,
                                rows = reportRowsWithTotals,
                                landscape = landscape,
                                totalsEnabled = false,
                                totalPeopleCount = filtered.size,
                                columnWidths = reportPreviewColumnKeys.map { previewColumnWidth(it).toFloat() },
                                totalLabelSpan = totalLabelSpan,
                                headerSettings = reportHeaderSettings,
                                repeatColumnHeaders = repeatColumnHeaders
                            )
                        } else {
                            PersonnelReportGenerator.generateXlsx(
                                context = context,
                                title = title.ifBlank { "تقرير البشرية" },
                                organizationName = organizationName.ifBlank { "مخزني الذكي" },
                                userName = userName.ifBlank { "مستخدم التطبيق" },
                                headers = reportData.first,
                                rows = reportRowsWithTotals,
                                totalPeopleCount = filtered.size,
                                summaryMode = summaryMode,
                                totalsEnabled = false,
                                headerSettings = reportHeaderSettings
                            )
                        }
                    }
                }.onSuccess { file ->
                    pendingFile = file
                    if (asPdf) pdfLauncher.launch("تقرير_البشرية.pdf")
                    else excelLauncher.launch("تقرير_البشرية.xlsx")
                }.onFailure { error ->
                    saveError = error.localizedMessage ?: "تعذر إنشاء التقرير"
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        TabRow(selectedTabIndex = 1) {
            Tab(selected = false, onClick = onShowInventoryReports, text = { Text("تقارير المخزون") })
            Tab(selected = true, onClick = {}, text = { Text("البشرية") })
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("تقارير مخزن البشرية", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("إعداد الأعمدة والفلاتر والمعاينة المباشرة", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${filtered.size} سجل", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (showPersonnelStatusColumn && canShowPersonnelHomeOnlyToggle) {
                    OutlinedButton(
                        onClick = { showHomeOnly = !showHomeOnly },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                    ) { Text(if (showHomeOnly) "عرض الفعلي" else "عرض المنزل", fontSize = 11.sp, maxLines = 1) }
                }
            }
        }
        ReportHeaderSettingsEditor(
            settings = reportHeaderSettings,
            onSettingsChange = { reportHeaderSettings = it },
            organizationName = organizationName,
            reportTitle = title
        )

                PersonnelReportFilterRow("الوحدة الرئيسية", mainUnits, selectedMainUnits) { toggleFilter(selectedMainUnits, it) }
        PersonnelReportFilterRow("الوحدة الفرعية", availableSubUnits, selectedSubUnits) { toggleFilter(selectedSubUnits, it) }
        if (showPersonnelStatusColumn) {
            if (showHomeOnly) {
                FilterChip(
                    modifier = Modifier.height(32.dp),
                    selected = true,
                    onClick = {},
                    label = { Text("منزل (${recordsForReport.size})") }
                )
            } else {
                PersonnelReportFilterRow("حالة الفرد", availablePersonStatuses.filterNot { it.equals("منزل", true) }, selectedStatuses) { toggleFilter(selectedStatuses, it) }
            }
        }
        if (!showHomeOnly && showPersonnelArmedStatusColumn) {
            PersonnelReportFilterRow("حالة التسليح", listOf("مسلح", "غير مسلح"), selectedArmed) { toggleFilter(selectedArmed, it) }
        }

        if (!armingOnly) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            FilterChip(
                modifier = Modifier.height(32.dp),
                selected = !summaryMode,
                onClick = { summaryMode = false },
                label = { Text("تفصيلي") }
            )
            FilterChip(
                modifier = Modifier.height(32.dp),
                selected = summaryMode,
                onClick = { summaryMode = true },
                label = { Text("إجمالي") }
            )
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { showColumnSettings = !showColumnSettings },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                if (showColumnSettings) "إخفاء إعدادات الأعمدة وترتيبها"
                else "إظهار إعدادات الأعمدة وترتيبها"
            )
        }
        if (showColumnSettings) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("إعدادات الأعمدة وترتيبها", fontWeight = FontWeight.Bold)
                if (armingOnly) {
                    Text("الأعمدة الثابتة: م • رقم الفرد • الرتبة • اسم الفرد • حالة التسليح • رقم السلاح.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    columnOrder.mapNotNull { key ->
                        personnelReportColumnTitles[key]?.let { label -> key to label }
                    }.filterNot { (key, _) ->
                            (key == "personStatus" || key == "statusDate") && !showPersonnelStatusColumn ||
                                key == "notes" && !showPersonnelNotesColumn ||
                                key == "armedStatus" && !showPersonnelArmedStatusColumn ||
                                key == "weaponNumber" && !showPersonnelWeaponNumberColumn ||
                                key == "weaponNote" && !showPersonnelWeaponNoteColumn
                        }
                        .forEachIndexed { index, (key, label) ->
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Checkbox(
                                        checked = key in selectedColumns,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                if (key !in selectedColumns) selectedColumns.add(key)
                                            } else {
                                                selectedColumns.remove(key)
                                                pivotColumns.remove(key)
                                            }
                                        }
                                    )
                                    Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    TextButton(
                                        enabled = index > 0,
                                        onClick = { moveColumn(key, -1) },
                                        contentPadding = PaddingValues(horizontal = 3.dp, vertical = 2.dp)
                                    ) { Text("↑", fontWeight = FontWeight.Bold) }
                                    TextButton(
                                        enabled = index < columnOrder.lastIndex,
                                        onClick = { moveColumn(key, 1) },
                                        contentPadding = PaddingValues(horizontal = 3.dp, vertical = 2.dp)
                                    ) { Text("↓", fontWeight = FontWeight.Bold) }
                                    IconButton(
                                        onClick = { columnWidths[key] = (previewColumnWidth(key) - 8).coerceAtLeast(56) },
                                        modifier = Modifier.size(32.dp)
                                    ) { Icon(Icons.Default.Remove, contentDescription = "تقليل عرض عمود $label", modifier = Modifier.size(17.dp)) }
                                    Text(previewColumnWidth(key).toString(), modifier = Modifier.width(32.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                                    IconButton(
                                        onClick = { columnWidths[key] = (previewColumnWidth(key) + 8).coerceAtMost(280) },
                                        modifier = Modifier.size(32.dp)
                                    ) { Icon(Icons.Default.Add, contentDescription = "زيادة عرض عمود $label", modifier = Modifier.size(17.dp)) }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }
                        }
                    if (summaryMode) {
                        HorizontalDivider()
                        Text("الأعمدة الإجمالية الإضافية", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        val summaryOptions = listOf(
                            "mainUnitTotal" to "إجمالي الوحدة الرئيسية",
                            "subUnitTotal" to "إجمالي الوحدة الفرعية",
                            "presentTotal" to "إجمالي الموجود",
                            "outsideTotal" to "إجمالي الخارج"
                        )
                        summaryOptions.chunked(2).forEach { pair ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                pair.forEach { (key, label) ->
                                    val available = when (key) {
                                        "mainUnitTotal" -> "mainUnit" in activeColumns && "mainUnit" !in activePivot
                                        "subUnitTotal" -> "subUnit" in activeColumns && "subUnit" !in activePivot
                                        "presentTotal", "outsideTotal" -> showPersonnelStatusColumn
                                        else -> true
                                    }
                                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = key in selectedSummaryColumns,
                                            enabled = available,
                                            onCheckedChange = { checked ->
                                                if (checked) {
                                                    if (key !in selectedSummaryColumns) selectedSummaryColumns.add(key)
                                                } else selectedSummaryColumns.remove(key)
                                            }
                                        )
                                        Text(label, style = MaterialTheme.typography.bodySmall, color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        Text("يظهر إجمالي الوحدة الرئيسية بعد عمودها مباشرة، وإجمالي الوحدة الفرعية بعد عمودها مباشرة.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("تحويل الفئات إلى أعمدة", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        listOf("mainUnit", "subUnit", "personStatus", "armedStatus").filter { it in activeColumns }.forEach { key ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = key in pivotColumns,
                                    onCheckedChange = { checked ->
                                        if (checked) pivotColumns.add(key) else pivotColumns.remove(key)
                                    }
                                )
                                Text(personnelReportColumnTitles[key].orEmpty(), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("تعديل أسماء الأعمدة", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = { showHeaderEditors = !showHeaderEditors }) {
                            Text(if (showHeaderEditors) "إخفاء" else "إظهار")
                        }
                    }
                    if (showHeaderEditors) {
                        activeColumns.chunked(2).forEach { pair ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { key ->
                                    OutlinedTextField(
                                        value = headerOverrides[key] ?: personnelReportColumnTitles[key].orEmpty(),
                                        onValueChange = { headerOverrides = headerOverrides + (key to it) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        label = { Text(personnelReportColumnTitles[key].orEmpty(), fontSize = 10.sp) }
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            }
        }

        if (summaryMode) {
            Text("الفرز حسب الأعمدة", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                items(personnelReportSortKeys.filterNot { (key, _) ->
                    (key == "personStatus" && !showPersonnelStatusColumn) ||
                        (key == "armedStatus" && !showPersonnelArmedStatusColumn)
                }) { (key, label) ->
                    val order = sortOrders.firstOrNull { it.first == key }
                    FilterChip(
                        modifier = Modifier.height(32.dp),
                        selected = order != null,
                        onClick = {
                            val index = sortOrders.indexOfFirst { it.first == key }
                            when {
                                index < 0 -> sortOrders.add(key to true)
                                sortOrders[index].second -> sortOrders[index] = key to false
                                else -> sortOrders.removeAt(index)
                            }
                        },
                        label = { Text(when (order?.second) { true -> "$label ↑"; false -> "$label ↓"; null -> label }, fontSize = 10.sp) }
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
            Column(modifier = Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = { templateName = ""; showSaveTemplateDialog = true },
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 7.dp)
                    ) { Text("حفظ طريقة التقرير", fontSize = 11.sp) }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = { showTemplatesDialog = true },
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 7.dp)
                    ) { Text("الطرق المحفوظة (${templates.size})", fontSize = 11.sp) }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        modifier = Modifier.weight(1f).height(34.dp),
                        selected = landscape,
                        onClick = { landscape = true },
                        label = { Text("عرضية", fontSize = 10.sp) }
                    )
                    FilterChip(
                        modifier = Modifier.weight(1f).height(34.dp),
                        selected = !landscape,
                        onClick = { landscape = false },
                        label = { Text("طولية", fontSize = 10.sp) }
                    )
                    FilterChip(
                        modifier = Modifier.weight(1.15f).height(34.dp),
                        selected = repeatColumnHeaders,
                        onClick = { repeatColumnHeaders = !repeatColumnHeaders },
                        label = {
                            Text(
                                if (repeatColumnHeaders) "تكرار العنوان"
                                else "إخفاء العنوان",
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    )
                    FilterChip(
                        modifier = Modifier.weight(1f).height(34.dp),
                        selected = totalsEnabled,
                        onClick = { totalsEnabled = !totalsEnabled },
                        label = { Text("الإجمالي", fontSize = 10.sp) }
                    )
                }
                if (totalsEnabled && reportData.first.isNotEmpty()) {
                    Text("اختر إعداد الإجمالي لكل عمود", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(reportData.first.indices.toList()) { columnIndex ->
                            val mode = selectedTotalColumnModes[columnIndex] ?: "HIDDEN"
                            Box {
                                FilterChip(
                                    selected = mode != "HIDDEN",
                                    onClick = { expandedTotalColumnMenu = columnIndex },
                                    label = { Text(reportData.first.getOrNull(columnIndex).orEmpty(), fontSize = 10.sp, maxLines = 1) }
                                )
                                DropdownMenu(
                                    expanded = expandedTotalColumnMenu == columnIndex,
                                    onDismissRequest = { expandedTotalColumnMenu = null }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("إظهار المجموع") },
                                        enabled = columnIndex in numericTotalColumnIndices,
                                        onClick = { setPersonnelTotalMode(columnIndex, "SUM") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("إظهار عدد الأفراد") },
                                        onClick = { setPersonnelTotalMode(columnIndex, "COUNT") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("إظهار المتوسط الحسابي") },
                                        enabled = columnIndex in numericTotalColumnIndices,
                                        onClick = { setPersonnelTotalMode(columnIndex, "AVERAGE") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("إخفاء الإجمالي") },
                                        onClick = { setPersonnelTotalMode(columnIndex, "HIDDEN") }
                                    )
                                }
                            }
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = reportData.first.isNotEmpty() && (canSaveAllColumns || canSaveArmingOnly),
                        onClick = { previewReportPdf() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("معاينة", fontSize = 11.sp)
                    }
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = reportData.first.isNotEmpty() && (canSaveAllColumns || canSaveArmingOnly),
                        onClick = { exportReport(asPdf = true) },
                        colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("PDF", fontSize = 11.sp)
                    }
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = reportData.first.isNotEmpty() && (canSaveAllColumns || canSaveArmingOnly),
                        onClick = { exportReport(asPdf = false) },
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 9.dp)
                    ) {
                        Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Excel", fontSize = 11.sp)
                    }
                }
                if (canViewPersonnelDetailedModel && showPersonnelStatusColumn) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = filtered.isNotEmpty(),
                        onClick = { showPersonnelModelTwoDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("نموذج تفصيلي")
                    }
                }
                if (canViewPersonnelDetailedModel && !showPersonnelStatusColumn) {
                    Text("النموذج التفصيلي يتطلب إظهار صلاحية حالة الفرد.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                }
                if (!canSaveAllColumns && !canSaveArmingOnly && !canViewPersonnelDetailedModel) {
                    Text("ليس لديك صلاحية حفظ تقارير البشرية.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().aspectRatio(if (landscape) 842f / 595f else 595f / 842f),
            shape = RoundedCornerShape(12.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(9.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("معاينة التقرير", fontWeight = FontWeight.Bold)
                    Text(
                        "${reportRowsWithTotals.size} صف",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (reportData.first.isEmpty()) {
                    Text("اختر عموداً واحداً على الأقل لعرض المعاينة.", style = MaterialTheme.typography.bodySmall)
                } else if (reportData.second.isEmpty()) {
                    Text("لا توجد سجلات مطابقة للفلاتر.", style = MaterialTheme.typography.bodySmall)
                } else {
                    val previewHorizontalScroll = rememberScrollState()
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        stickyHeader(key = "personnel-preview-header") {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(previewHorizontalScroll)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .padding(vertical = 4.dp, horizontal = 4.dp)
                            ) {
                                reportData.first.forEachIndexed { headerIndex, header ->
                                    val key = reportPreviewColumnKeys.getOrElse(headerIndex) { activeColumns.lastOrNull() ?: "notes" }
                                    val width = previewColumnWidth(key)
                                    Column(
                                        modifier = Modifier.width(width.dp).padding(horizontal = 2.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        if (selectedHeaderKey == key) {
                                            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                                    Box(
                                                        modifier = Modifier.size(24.dp).clickable {
                                                            columnWidths[key] = (previewColumnWidth(key) - 8).coerceAtLeast(56)
                                                        },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(Icons.Default.Remove, contentDescription = "تقليل عرض العمود", modifier = Modifier.size(16.dp))
                                                    }
                                                    Box(
                                                        modifier = Modifier.size(24.dp).clickable {
                                                            columnWidths[key] = (previewColumnWidth(key) + 8).coerceAtMost(280)
                                                        },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(Icons.Default.Add, contentDescription = "زيادة عرض العمود", modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                                    Box(
                                                        modifier = Modifier.size(24.dp).clickable { moveColumn(key, -1) },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(Icons.Default.ArrowBack, contentDescription = "نقل العمود إلى اليسار", modifier = Modifier.size(16.dp))
                                                    }
                                                    Box(
                                                        modifier = Modifier.size(24.dp).clickable { moveColumn(key, 1) },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(Icons.Default.ArrowForward, contentDescription = "نقل العمود إلى اليمين", modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                            }
                                        }
                                        Text(
                                            header,
                                            modifier = Modifier.fillMaxWidth().combinedClickable(
                                                onClick = { selectedHeaderKey = null },
                                                onLongClick = { selectedHeaderKey = if (selectedHeaderKey == key) null else key }
                                            ).padding(horizontal = 3.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                        itemsIndexed(
                            items = reportRowsForPreview,
                            key = { index, row -> "personnel-preview-row-$index-${row.getOrNull(1).orEmpty()}" }
                        ) { index, row ->
                            val isTotalRow = totalsEnabled &&
                                index == reportRowsForPreview.lastIndex &&
                                row == reportRowsWithTotals.lastOrNull()
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(previewHorizontalScroll)
                                    .combinedClickable(onClick = {}, onLongClick = { selectedHeaderKey = null })
                                    .background(
                                        if (isTotalRow) MaterialTheme.colorScheme.secondaryContainer
                                        else if (index % 2 == 0) MaterialTheme.colorScheme.surface
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                    )
                                    .padding(vertical = 7.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val mergedLabelIndex = if (isTotalRow) {
                                    row.indexOfFirst { it.startsWith("الإجمالي") }.takeIf { it >= 0 }
                                } else null
                                val mergedSpan = if (mergedLabelIndex != null) {
                                    totalLabelSpan.coerceIn(1, row.size - mergedLabelIndex)
                                } else 1
                                row.forEachIndexed { cellIndex, value ->
                                    if (mergedLabelIndex != null &&
                                        cellIndex > mergedLabelIndex &&
                                        cellIndex < mergedLabelIndex + mergedSpan
                                    ) return@forEachIndexed
                                    val key = reportPreviewColumnKeys.getOrElse(cellIndex) {
                                        activeColumns.lastOrNull() ?: "notes"
                                    }
                                    val cellWidth = if (cellIndex == mergedLabelIndex) {
                                        reportPreviewColumnKeys.drop(cellIndex).take(mergedSpan)
                                            .sumOf { previewColumnWidth(it) }
                                    } else previewColumnWidth(key)
                                    Text(
                                        value.ifBlank { "—" },
                                        modifier = Modifier.width(cellWidth.dp).padding(horizontal = 4.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (isTotalRow) FontWeight.Bold else FontWeight.Normal,
                                        textAlign = TextAlign.Center,
                                        maxLines = if (key == "personName") 1 else 3,
                                        softWrap = key != "personName",
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }


    }

    if (showPersonnelModelTwoDialog) {
        AlertDialog(
            onDismissRequest = { showPersonnelModelTwoDialog = false },
            title = { Text("إعداد التقرير التفصيلي") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { modelTwoMonthMenuExpanded = true }
                            ) { Text(modelTwoMonthNames[modelTwoMonthIndex], maxLines = 1) }
                            DropdownMenu(
                                expanded = modelTwoMonthMenuExpanded,
                                onDismissRequest = { modelTwoMonthMenuExpanded = false }
                            ) {
                                modelTwoMonthNames.forEachIndexed { index, month ->
                                    DropdownMenuItem(
                                        text = { Text(month) },
                                        onClick = {
                                            modelTwoMonthIndex = index
                                            modelTwoMonthMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { modelTwoYearMenuExpanded = true }
                            ) { Text(modelTwoYear.toString()) }
                            DropdownMenu(
                                expanded = modelTwoYearMenuExpanded,
                                onDismissRequest = { modelTwoYearMenuExpanded = false }
                            ) {
                                val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                                (1950..currentYear + 1).forEach { yearValue ->
                                    DropdownMenuItem(
                                        text = { Text(yearValue.toString()) },
                                        onClick = {
                                            modelTwoYear = yearValue
                                            modelTwoYearMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { modelTwoShowSignatures = !modelTwoShowSignatures }
                    ) {
                        Text(if (modelTwoShowSignatures) "إخفاء التواقيع الأربعة" else "إظهار التواقيع الأربعة")
                    }
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { showModelTwoSignatureEditor = true }
                    ) {
                        Text("بيانات مسميات التوقيع والمعاينة المباشرة")
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = filtered.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 7.dp),
                        onClick = {
                            showPersonnelModelTwoDialog = false
                            showPersonnelModelTwoPreview = true
                        }
                    ) { Text("معاينة مباشرة", fontSize = 10.sp) }
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = canSaveAllColumns && filtered.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 7.dp),
                        onClick = {
                            showPersonnelModelTwoDialog = false
                            exportPersonnelModelTwo(asPdf = true)
                        }
                    ) { Text("حفظ PDF", fontSize = 10.sp) }
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = canSaveAllColumns && filtered.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 7.dp),
                        onClick = {
                            showPersonnelModelTwoDialog = false
                            exportPersonnelModelTwo(asPdf = false)
                        }
                    ) { Text("حفظ Excel", fontSize = 10.sp) }
                }
                if (!canSaveAllColumns) {
                    Text(
                        "يمكنك معاينة النموذج بهذا الإذن فقط. حفظ PDF أو Excel يتطلب صلاحية حفظ تقارير البشرية بجميع الأعمدة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showPersonnelModelTwoDialog = false }) { Text("إغلاق") }
            }
        )
    }


    if (showPersonnelModelTwoPreview) {
        val previewUnits = filtered.map { it.mainUnit }.filter { it.isNotBlank() }.distinct().sorted()
        val previewTable = buildPersonnelModelTwoTable(filtered, previewUnits, modelTwoStatuses)
        val previewFontFamily = when (modelTwoFontFamily) {
            "serif" -> FontFamily.Serif
            "monospace" -> FontFamily.Monospace
            else -> FontFamily.SansSerif
        }
        val previewSignatures = (0 until 4).mapNotNull { index ->
            val rank = modelTwoSignatureRanks[index].trim()
            val name = modelTwoSignatureNames[index].trim()
            val role = modelTwoSignatureRoles[index].trim()
            if (rank.isBlank() && name.isBlank() && role.isBlank()) null else Triple(rank, name, role)
        }
        val previewPalette = listOf(
            Color.Black, Color(0xFF1D4ED8), Color(0xFF166534), Color(0xFF7C2D12),
            Color(0xFF6B21A8), Color(0xFF374151), Color(0xFFB91C1C), Color(0xFF0F766E)
        )
        val tableCellWidth = 76.dp
        Dialog(
            onDismissRequest = { showPersonnelModelTwoPreview = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize().padding(6.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("المعاينة المباشرة — النموذج التفصيلي", fontWeight = FontWeight.Bold)
                            Text(
                                "الجاهزية العددية البشرية لشهر ${modelTwoMonthNames[modelTwoMonthIndex]} $modelTwoYear",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { showPersonnelModelTwoPreview = false }) { Text("إغلاق") }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("الحجم", style = MaterialTheme.typography.labelSmall)
                        val fontTargets = listOf(
                            Triple("title", "العنوان", modelTwoTitleFontSize.toInt()),
                            Triple("header", "العناوين", modelTwoHeaderFontSize.toInt()),
                            Triple("data", "البيانات", modelTwoDataFontSize.toInt()),
                            Triple("total", "الإجمالي", modelTwoTotalFontSize.toInt()),
                            Triple("signature", "التوقيع", modelTwoSignatureFontSize.toInt())
                        )
                        fontTargets.forEach { (target, label, size) ->
                            Box {
                                IconButton(onClick = { modelTwoFontMenuTarget = target }) {
                                    Icon(Icons.Default.FormatSize, contentDescription = "حجم خط $label")
                                }
                                DropdownMenu(
                                    expanded = modelTwoFontMenuTarget == target,
                                    onDismissRequest = { modelTwoFontMenuTarget = "" }
                                ) {
                                    val range = when (target) {
                                        "title" -> 10..30
                                        "header" -> 7..18
                                        "data" -> 6..16
                                        "signature" -> 10..20
                                        else -> 6..18
                                    }
                                    range.forEach { value ->
                                        DropdownMenuItem(text = { Text("$value") }, onClick = {
                                            when (target) {
                                                "title" -> { modelTwoTitleFontSize = value.toFloat(); modelTwoSignaturePrefs.edit().putFloat("titleFontSize", modelTwoTitleFontSize).apply() }
                                                "header" -> { modelTwoHeaderFontSize = value.toFloat(); modelTwoSignaturePrefs.edit().putFloat("headerFontSize", modelTwoHeaderFontSize).apply() }
                                                "data" -> { modelTwoDataFontSize = value.toFloat(); modelTwoSignaturePrefs.edit().putFloat("dataFontSize", modelTwoDataFontSize).apply() }
                                                "total" -> { modelTwoTotalFontSize = value.toFloat(); modelTwoSignaturePrefs.edit().putFloat("totalFontSize", modelTwoTotalFontSize).apply() }
                                                "signature" -> { modelTwoSignatureFontSize = value.toFloat(); modelTwoSignaturePrefs.edit().putFloat("fontSize", modelTwoSignatureFontSize).apply() }
                                            }
                                            modelTwoFontMenuTarget = ""
                                        })
                                    }
                                }
                            }
                            Text("$label $size", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        @Composable
                        fun BoldSwitch(label: String, checked: Boolean, onClick: () -> Unit) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(onClick = onClick) {
                                    Icon(
                                        Icons.Default.FormatBold,
                                        contentDescription = "تبديل الخط العريض: $label",
                                        tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        BoldSwitch("العنوان", modelTwoTitleBold) {
                            modelTwoTitleBold = !modelTwoTitleBold
                            modelTwoSignaturePrefs.edit().putBoolean("titleBold", modelTwoTitleBold).apply()
                        }
                        BoldSwitch("العناوين", modelTwoHeaderBold) {
                            modelTwoHeaderBold = !modelTwoHeaderBold
                            modelTwoSignaturePrefs.edit().putBoolean("headerBold", modelTwoHeaderBold).apply()
                        }
                        BoldSwitch("أسماء الوحدات", modelTwoItemNameBold) {
                            modelTwoItemNameBold = !modelTwoItemNameBold
                            modelTwoSignaturePrefs.edit().putBoolean("itemNameBold", modelTwoItemNameBold).apply()
                        }
                        BoldSwitch("البيانات", modelTwoDataBold) {
                            modelTwoDataBold = !modelTwoDataBold
                            modelTwoSignaturePrefs.edit().putBoolean("dataBold", modelTwoDataBold).apply()
                        }
                        BoldSwitch("الإجمالي", modelTwoTotalBold) {
                            modelTwoTotalBold = !modelTwoTotalBold
                            modelTwoSignaturePrefs.edit().putBoolean("totalBold", modelTwoTotalBold).apply()
                        }
                        BoldSwitch("التوقيعات", modelTwoSignatureBold) {
                            modelTwoSignatureBold = !modelTwoSignatureBold
                            modelTwoSignaturePrefs.edit().putBoolean("bold", modelTwoSignatureBold).apply()
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text("نوع الخط", style = MaterialTheme.typography.labelSmall)
                        Box {
                            OutlinedButton(onClick = { modelTwoFontFamilyMenuExpanded = true }) {
                                Text(when (modelTwoFontFamily) {
                                    "serif" -> "Serif"
                                    "monospace" -> "Monospace"
                                    else -> "Sans"
                                })
                            }
                            DropdownMenu(
                                expanded = modelTwoFontFamilyMenuExpanded,
                                onDismissRequest = { modelTwoFontFamilyMenuExpanded = false }
                            ) {
                                listOf("sans-serif" to "Sans", "serif" to "Serif", "monospace" to "Monospace").forEach { (value, label) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = {
                                        modelTwoFontFamily = value
                                        modelTwoSignaturePrefs.edit().putString("fontFamily", value).apply()
                                        modelTwoFontFamilyMenuExpanded = false
                                    })
                                }
                            }
                        }
                        Text("لون النص", style = MaterialTheme.typography.labelSmall)
                        listOf(
                            "signature" to "التوقيع",
                            "title" to "العنوان",
                            "header" to "الرؤوس",
                            "data" to "البيانات",
                            "total" to "الإجمالي"
                        ).forEach { (target, label) ->
                            FilterChip(
                                selected = modelTwoPreviewColorTarget == target,
                                onClick = { modelTwoPreviewColorTarget = target },
                                label = { Text(label, fontSize = 10.sp) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        previewPalette.forEach { color ->
                            Box(
                                modifier = Modifier.size(28.dp)
                                    .background(color, RoundedCornerShape(6.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                                    .clickable {
                                        when (modelTwoPreviewColorTarget) {
                                            "signature" -> { modelTwoSignatureTextColor = color; modelTwoSignaturePrefs.edit().putInt("signatureColor", color.toArgb()).apply() }
                                            "title" -> { modelTwoTitleColor = color; modelTwoSignaturePrefs.edit().putInt("titleColor", color.toArgb()).apply() }
                                            "header" -> { modelTwoHeaderColor = color; modelTwoSignaturePrefs.edit().putInt("headerColor", color.toArgb()).apply() }
                                            "data" -> { modelTwoDataColor = color; modelTwoSignaturePrefs.edit().putInt("dataColor", color.toArgb()).apply() }
                                            "total" -> { modelTwoTotalColor = color; modelTwoSignaturePrefs.edit().putInt("totalColor", color.toArgb()).apply() }
                                        }
                                    }
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("ارتفاع الصفوف: ${modelTwoRowHeight.toInt()} dp", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.weight(1f))
                        Text("تكرار العنوان", style = MaterialTheme.typography.labelSmall)
                        FilterChip(
                            selected = modelTwoRepeatTitle == "FIRST",
                            onClick = { modelTwoRepeatTitle = "FIRST"; modelTwoSignaturePrefs.edit().putString("repeatTitle", modelTwoRepeatTitle).apply() },
                            label = { Text("الأولى") }
                        )
                        FilterChip(
                            selected = modelTwoRepeatTitle == "ALL",
                            onClick = { modelTwoRepeatTitle = "ALL"; modelTwoSignaturePrefs.edit().putString("repeatTitle", modelTwoRepeatTitle).apply() },
                            label = { Text("الكل") }
                        )
                    }
                    Slider(
                        value = modelTwoRowHeight,
                        onValueChange = { modelTwoRowHeight = it; modelTwoSignaturePrefs.edit().putFloat("rowHeight", it).apply() },
                        valueRange = 18f..44f,
                        steps = 12
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text("التواقيع:", style = MaterialTheme.typography.labelSmall)
                        FilterChip(
                            selected = modelTwoShowSignatures,
                            onClick = { modelTwoShowSignatures = !modelTwoShowSignatures },
                            label = { Text(if (modelTwoShowSignatures) "ظاهرة" else "مخفية") }
                        )
                        listOf("FIRST" to "الأولى", "ALL" to "الكل", "LAST" to "الأخيرة").forEach { (value, label) ->
                            FilterChip(
                                selected = modelTwoSignaturePlacement == value,
                                onClick = { modelTwoSignaturePlacement = value; modelTwoSignaturePrefs.edit().putString("placement", value).apply() },
                                label = { Text(label) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("المسافة بين أسطر التوقيع: ${modelTwoSignatureLineSpacing.toInt()} dp", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { showModelTwoSignatureEditor = true }) { Text("تعديل المسميات") }
                    }
                    Slider(
                        value = modelTwoSignatureLineSpacing,
                        onValueChange = { modelTwoSignatureLineSpacing = it; modelTwoSignaturePrefs.edit().putFloat("lineSpacing", it).apply() },
                        valueRange = 0f..16f,
                        steps = 8
                    )

                    val horizontalTableScroll = rememberScrollState()
                    Text(
                        "الجاهزية العددية البشرية لشهر ${modelTwoMonthNames[modelTwoMonthIndex]} $modelTwoYear",
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = modelTwoTitleFontSize.sp,
                        color = modelTwoTitleColor,
                        fontWeight = if (modelTwoTitleBold) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = previewFontFamily,
                        textAlign = TextAlign.Center
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(horizontalTableScroll)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("م", modifier = Modifier.width(42.dp).padding(4.dp), fontSize = modelTwoHeaderFontSize.sp,
                            color = modelTwoHeaderColor, fontWeight = if (modelTwoHeaderBold) FontWeight.Bold else FontWeight.Normal,
                            fontFamily = previewFontFamily, textAlign = TextAlign.Center)
                        Text("الوحدة الرئيسية", modifier = Modifier.width(136.dp).padding(4.dp), fontSize = modelTwoHeaderFontSize.sp,
                            color = modelTwoHeaderColor, fontWeight = if (modelTwoHeaderBold) FontWeight.Bold else FontWeight.Normal,
                            fontFamily = previewFontFamily, textAlign = TextAlign.Center)
                        previewTable.groups.forEach { group ->
                            val groupWidth = tableCellWidth.value * (group.third - group.second + 1)
                            Text(group.first, modifier = Modifier.width(groupWidth.dp).padding(4.dp), fontSize = modelTwoHeaderFontSize.sp,
                                color = modelTwoHeaderColor, fontWeight = if (modelTwoHeaderBold) FontWeight.Bold else FontWeight.Normal,
                                fontFamily = previewFontFamily, textAlign = TextAlign.Center)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(horizontalTableScroll)
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f))
                    ) {
                        previewTable.subHeaders.forEachIndexed { index, label ->
                            val width = when (index) { 0 -> 42.dp; 1 -> 136.dp; else -> tableCellWidth }
                            Text(label, modifier = Modifier.width(width).padding(4.dp), fontSize = modelTwoHeaderFontSize.sp,
                                color = modelTwoHeaderColor, fontWeight = if (modelTwoHeaderBold) FontWeight.Bold else FontWeight.Normal,
                                fontFamily = previewFontFamily, textAlign = TextAlign.Center)
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        itemsIndexed(previewTable.rows, key = { index, row -> "personnel-model-two-row-$index-${row.getOrNull(1).orEmpty()}" }) { index, row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(horizontalTableScroll)
                                    .heightIn(min = modelTwoRowHeight.dp)
                                    .background(if (index % 2 == 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                row.forEachIndexed { column, value ->
                                    val width = when (column) { 0 -> 42.dp; 1 -> 136.dp; else -> tableCellWidth }
                                    Text(
                                        value.ifBlank { "—" },
                                        modifier = Modifier.width(width).padding(horizontal = 3.dp, vertical = 4.dp),
                                        fontSize = modelTwoDataFontSize.sp,
                                        color = modelTwoDataColor,
                                        fontWeight = when {
                                            column == 1 && modelTwoItemNameBold -> FontWeight.Bold
                                            modelTwoDataBold -> FontWeight.Bold
                                            else -> FontWeight.Normal
                                        },
                                        fontFamily = previewFontFamily,
                                        textAlign = TextAlign.Center,
                                        maxLines = if (reportPreviewColumnKeys.getOrNull(column)?.substringBefore('\u001F') == "weaponNumber") 12 else 3,
                                        overflow = if (reportPreviewColumnKeys.getOrNull(column)?.substringBefore('\u001F') == "weaponNumber") TextOverflow.Clip else TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        item(key = "personnel-model-two-totals") {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(horizontalTableScroll)
                                    .heightIn(min = modelTwoRowHeight.dp)
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                previewTable.totals.forEachIndexed { column, value ->
                                    val width = when (column) { 0 -> 42.dp; 1 -> 136.dp; else -> tableCellWidth }
                                    Text(
                                        value.ifBlank { "—" },
                                        modifier = Modifier.width(width).padding(4.dp),
                                        fontSize = modelTwoTotalFontSize.sp,
                                        color = modelTwoTotalColor,
                                        fontWeight = if (modelTwoTotalBold) FontWeight.Bold else FontWeight.Normal,
                                        fontFamily = previewFontFamily,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                    if (modelTwoShowSignatures) {
                        HorizontalDivider()
                        if (previewSignatures.isEmpty()) {
                            Text("لا توجد مسميات توقيع مضافة؛ مساحة التوقيعات متاحة للجدول.", style = MaterialTheme.typography.labelSmall)
                        } else {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                previewSignatures.forEach { (rank, name, role) ->
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(modelTwoSignatureLineSpacing.dp)
                                    ) {
                                        listOf(rank, name, role).filter { it.isNotBlank() }.forEach { label ->
                                            Text(
                                                label,
                                                fontSize = modelTwoSignatureFontSize.sp,
                                                color = modelTwoSignatureTextColor,
                                                fontWeight = if (modelTwoSignatureBold) FontWeight.Bold else FontWeight.Normal,
                                                fontFamily = previewFontFamily,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { showPersonnelModelTwoPreview = false; showPersonnelModelTwoDialog = true },
                            modifier = Modifier.weight(1f)) { Text("العودة للإعدادات") }
                        Button(onClick = {
                            showPersonnelModelTwoPreview = false
                            exportPersonnelModelTwo(asPdf = true)
                        }, enabled = canSaveAllColumns, modifier = Modifier.weight(1f)) { Text("حفظ PDF") }
                    }
                }
            }
        }
    }

    if (showModelTwoSignatureEditor) {
        Dialog(onDismissRequest = { showModelTwoSignatureEditor = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(max = 700.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("تخصيص مسميات التواقيع الأربعة", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showModelTwoSignatureEditor = false }) { Text("إغلاق") }
                    }
                    Text(
                        "أدخل الرتبة والاسم والصفة لكل توقيع. تُحفظ الإعدادات على هذا الجهاز وتنعكس مباشرة في المعاينة وملف التقرير.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        repeat(4) { index ->
                            Card(modifier = Modifier.width(220.dp)) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(9.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text("التوقيع ${index + 1}", fontWeight = FontWeight.Bold)
                                    OutlinedTextField(
                                        value = modelTwoSignatureRanks[index],
                                        onValueChange = {
                                            modelTwoSignatureRanks[index] = it
                                            modelTwoSignaturePrefs.edit().putString("rank_$index", it).apply()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text("الرتبة") }
                                    )
                                    OutlinedTextField(
                                        value = modelTwoSignatureNames[index],
                                        onValueChange = {
                                            modelTwoSignatureNames[index] = it
                                            modelTwoSignaturePrefs.edit().putString("name_$index", it).apply()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text("الاسم") }
                                    )
                                    OutlinedTextField(
                                        value = modelTwoSignatureRoles[index],
                                        onValueChange = {
                                            modelTwoSignatureRoles[index] = it
                                            modelTwoSignaturePrefs.edit().putString("role_$index", it).apply()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text("الصفة") }
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Text("المعاينة المباشرة", fontWeight = FontWeight.Bold)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        val activeSignatureIndexes = (0 until 4).filter { index ->
                            modelTwoSignatureRanks[index].isNotBlank() ||
                                modelTwoSignatureNames[index].isNotBlank() ||
                                modelTwoSignatureRoles[index].isNotBlank()
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            activeSignatureIndexes.forEach { index ->
                                Column(
                                    modifier = Modifier.width(145.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(modelTwoSignatureLineSpacing.dp)
                                ) {
                                    listOf(modelTwoSignatureRanks[index], modelTwoSignatureNames[index], modelTwoSignatureRoles[index])
                                        .filter { it.isNotBlank() }
                                        .forEach { label ->
                                            Text(
                                                label,
                                                fontSize = modelTwoSignatureFontSize.sp,
                                                color = modelTwoSignatureTextColor,
                                                fontWeight = if (modelTwoSignatureBold) FontWeight.Bold else FontWeight.Normal,
                                                textAlign = TextAlign.Center,
                                                maxLines = 2
                                            )
                                        }
                                }
                            }
                            if (activeSignatureIndexes.isEmpty()) {
                                Text("لا توجد مسميات توقيع مضافة.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    Text("حجم خط مسميات التوقيع: ${modelTwoSignatureFontSize.toInt()}", fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = modelTwoSignatureFontSize,
                        onValueChange = {
                            modelTwoSignatureFontSize = it
                            modelTwoSignaturePrefs.edit().putFloat("fontSize", it).apply()
                        },
                        valueRange = 10f..20f,
                        steps = 9
                    )
                    Text("المسافة بين أسطر التوقيع: ${modelTwoSignatureLineSpacing.toInt()}", fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = modelTwoSignatureLineSpacing,
                        onValueChange = {
                            modelTwoSignatureLineSpacing = it
                            modelTwoSignaturePrefs.edit().putFloat("lineSpacing", it).apply()
                        },
                        valueRange = 0f..16f,
                        steps = 7
                    )
                    Text("المسافة بين الجدول والتواقيع: ${modelTwoSignatureTopSpacing.toInt()}", fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = modelTwoSignatureTopSpacing,
                        onValueChange = {
                            modelTwoSignatureTopSpacing = it
                            modelTwoSignaturePrefs.edit().putFloat("topSpacing", it).apply()
                        },
                        valueRange = 8f..40f,
                        steps = 15
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = modelTwoSignatureBold,
                            onCheckedChange = {
                                modelTwoSignatureBold = it
                                modelTwoSignaturePrefs.edit().putBoolean("bold", it).apply()
                            }
                        )
                        Text("استخدام خط عريض للتواقيع")
                    }
                    Text("لون مسميات التوقيع", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(Color.Black, Color(0xFF1D4ED8), Color(0xFF166534), Color(0xFF7C2D12), Color(0xFF6B21A8)).forEach { color ->
                            Box(Modifier.size(30.dp).background(color, RoundedCornerShape(6.dp)).clickable {
                                modelTwoSignatureTextColor = color
                                modelTwoSignaturePrefs.edit().putInt("signatureColor", color.toArgb()).apply()
                            })
                        }
                    }
                    Text("موضع التواقيع في التقرير", fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "FIRST" to "الصفحة الأولى",
                            "ALL" to "جميع الصفحات",
                            "LAST" to "الصفحة الأخيرة"
                        ).forEach { (value, label) ->
                            FilterChip(
                                selected = modelTwoSignaturePlacement == value,
                                onClick = {
                                    modelTwoSignaturePlacement = value
                                    modelTwoSignaturePrefs.edit().putString("placement", value).apply()
                                },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { showModelTwoSignatureEditor = false }
                    ) { Text("تم حفظ الإعدادات") }
                }
            }
        }
    }
    }

    if (showSaveTemplateDialog) {
        AlertDialog(
            onDismissRequest = { showSaveTemplateDialog = false },
            title = { Text("حفظ طريقة التقرير") },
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
                        val payload = buildTemplatePayload()
                        scope.launch {
                            runCatching {
                                viewModel.saveReportTemplate(templateOwnerKey, "personnel", name, payload)
                                templates = viewModel.getSavedReportTemplates(templateOwnerKey, "personnel")
                                showSaveTemplateDialog = false
                            }.onFailure { saveError = it.localizedMessage ?: "تعذر حفظ طريقة التقرير" }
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
            title = { Text("طرق تقارير البشرية المحفوظة") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (templates.isEmpty()) {
                        Text("لا توجد طرق محفوظة لهذا المستخدم بعد.")
                    } else {
                        templates.forEach { template ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(template.name, fontWeight = FontWeight.Bold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                runCatching { applyTemplatePayload(template.payload) }
                                                    .onFailure { saveError = it.localizedMessage ?: "تعذر تطبيق الطريقة" }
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
                    scope.launch {
                        runCatching {
                            viewModel.deleteReportTemplate(templateOwnerKey, "personnel", name)
                            templates = viewModel.getSavedReportTemplates(templateOwnerKey, "personnel")
                        }.onFailure { saveError = it.localizedMessage ?: "تعذر حذف طريقة التقرير" }
                    }
                }) { Text("تأكيد الحذف") }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteTemplate = null }) { Text("إلغاء") } }
        )
    }

    saveError?.let { message ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            title = { Text("تعذر إنشاء التقرير") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { saveError = null }) { Text("إغلاق") } }
        )
    }
}
