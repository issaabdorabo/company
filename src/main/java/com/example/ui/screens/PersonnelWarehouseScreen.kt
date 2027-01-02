package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.PersonnelLookupOption
import com.example.data.model.PersonnelRecord
import com.example.data.model.Warehouse
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.PersonnelXlsxImporter
import com.example.util.PersonnelReportGenerator
import com.example.util.calculatePersonnelOutsideRates
import com.example.util.calculatePersonnelOutsideTotal
import com.example.util.parsePersonnelOutsideLimits
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun isIndividualPersonnelClassification(value: String): Boolean =
    value.trim().replace("ـ", "").replace(Regex("\\s+"), " ")
        .equals("فرد", ignoreCase = true)

private fun normalizePersonnelInteger(rawValue: String): String {
    val value = rawValue.trim()
    return Regex("^([+-]?\\d+)\\.0+$").matchEntire(value)?.groupValues?.get(1) ?: value
}

private fun normalizePersonnelExcelDate(rawValue: String): String {
    val value = rawValue.trim()
    val excelSerial = value.toDoubleOrNull() ?: return value
    if (!excelSerial.isFinite() || excelSerial < 1.0 || excelSerial > 2_958_465.0) return value
    val utc = TimeZone.getTimeZone("UTC")
    val calendar = Calendar.getInstance(utc, Locale.US).apply {
        clear()
        set(1899, Calendar.DECEMBER, 30, 0, 0, 0)
        add(Calendar.DAY_OF_YEAR, excelSerial.toInt())
    }
    return SimpleDateFormat("yyyy/MM/dd", Locale.US).apply {
        timeZone = utc
    }.format(calendar.time)
}

private val personnelExcelColumns = linkedMapOf(
    "رقم الفرد" to "personNumber",
    "التصنيف" to "classification",
    "الرتبة" to "rank",
    "اسم الفرد" to "personName",
    "حالة التسليح" to "armedStatus",
    "رقم السلاح" to "weaponNumber",
    "ملاحظة السلاح" to "weaponNote",
    "الوحدة الرئيسية" to "mainUnit",
    "الوحدة الفرعية" to "subUnit",
    "حالة الفرد" to "personStatus",
    "تاريخ الحالة" to "statusDate",
    "ملاحظة" to "notes"
)

private data class PendingPersonnelExcelCorrection(
    val rows: List<PersonnelRecord>,
    val availableFields: List<String>
)

private data class PersonnelSortColumn(val key: String, val title: String)

private val personnelSortColumns = listOf(
    PersonnelSortColumn("personNumber", "رقم الفرد"),
    PersonnelSortColumn("classification", "التصنيف"),
    PersonnelSortColumn("rank", "الرتبة"),
    PersonnelSortColumn("personName", "اسم الفرد"),
    PersonnelSortColumn("personStatus", "حالة الفرد"),
    PersonnelSortColumn("mainUnit", "الوحدة الرئيسية"),
    PersonnelSortColumn("subUnit", "الوحدة الفرعية"),
    PersonnelSortColumn("armedStatus", "حالة التسليح")
)

private fun personnelSortValue(person: PersonnelRecord, key: String): String = when (key) {
    "personNumber" -> person.personNumber
    "personName" -> person.personName
    "personStatus" -> person.personStatus
    "mainUnit" -> person.mainUnit
    "subUnit" -> person.subUnit
    "armedStatus" -> person.armedStatus
    "rank" -> person.rank
    "classification" -> person.classification
    else -> ""
}

internal fun comparePersonnelSortValues(first: String, second: String): Int {
    val firstNumber = first.trim().toLongOrNull()
    val secondNumber = second.trim().toLongOrNull()
    return if (firstNumber != null && secondNumber != null) {
        firstNumber.compareTo(secondNumber)
    } else {
        first.compareTo(second, ignoreCase = true)
    }
}

internal fun sortPersonnelRows(
    rows: List<PersonnelRecord>,
    sortOrders: List<Pair<String, Boolean>>
): List<PersonnelRecord> {
    return rows.sortedWith(Comparator { first, second ->
        for ((key, ascending) in sortOrders) {
            val result = comparePersonnelSortValues(
                personnelSortValue(first, key),
                personnelSortValue(second, key)
            )
            if (result != 0) return@Comparator if (ascending) result else -result
        }
        comparePersonnelSortValues(first.personNumber, second.personNumber)
    })
}

private fun personnelLookupUsageCount(
    records: List<PersonnelRecord>,
    option: PersonnelLookupOption
): Int = records.count { person ->
    when (option.optionType) {
        "MAIN_UNIT" -> person.mainUnit.equals(option.name, true)
        "SUB_UNIT" -> person.subUnit.equals(option.name, true)
        "PERSON_STATUS" -> person.personStatus.equals(option.name, true)
        "RANK" -> person.rank.equals(option.name, true)
        "CLASSIFICATION" -> person.classification.equals(option.name, true)
        else -> false
    }
}

@Composable
fun PersonnelWarehouseScreen(
    warehouse: Warehouse,
    viewModel: InventoryViewModel,
    onBack: () -> Unit,
    onOpenPersonnelReports: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val excelImportProgress by viewModel.excelImportProgress.collectAsState()
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val allRecords by viewModel.personnelRecords.collectAsState()
    val allOptions by viewModel.personnelLookupOptions.collectAsState()
    val warehouseGrant = remember(devicePermissions, warehouse.id) {
        devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == warehouse.id }
    }
    fun normalizePersonnelUnit(value: String): String =
        value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    val canViewPersonnelWarehouse = isMainDevice || devicePermissions.isMainDevice ||
        (devicePermissions.canViewAllWarehouses && devicePermissions.warehousePermissions.isEmpty()) ||
        warehouseGrant?.canView == true
    val restrictVisibleMainUnits = canViewPersonnelWarehouse && !isMainDevice &&
        !devicePermissions.isMainDevice && warehouseGrant?.restrictPersonnelMainUnits == true
    val allowedPersonnelMainUnits = remember(warehouseGrant, restrictVisibleMainUnits) {
        if (restrictVisibleMainUnits) warehouseGrant?.visiblePersonnelMainUnits.orEmpty()
            .map(::normalizePersonnelUnit).filter { it.isNotBlank() }.toSet()
        else emptySet()
    }
    val records = remember(allRecords, warehouse.id, devicePermissions, isMainDevice, allowedPersonnelMainUnits, canViewPersonnelWarehouse) {
        if (!canViewPersonnelWarehouse) emptyList() else allRecords.filter { person ->
            person.warehouseId == warehouse.id &&
                (!restrictVisibleMainUnits || normalizePersonnelUnit(person.mainUnit) in allowedPersonnelMainUnits)
        }.sortedBy { it.personNumber.lowercase() }
    }
    val options = remember(allOptions, warehouse.id, records, restrictVisibleMainUnits, allowedPersonnelMainUnits, canViewPersonnelWarehouse) {
        if (!canViewPersonnelWarehouse) {
            emptyList()
        } else {
            val warehouseOptions = allOptions.filter { it.warehouseId == warehouse.id }
            if (!restrictVisibleMainUnits) {
                warehouseOptions
            } else {
                val visibleSubUnits = records.map { it.subUnit }.filter { it.isNotBlank() }.toSet()
                val visibleStatuses = records.map { it.personStatus }.filter { it.isNotBlank() }.toSet()
                val visibleRanks = records.map { it.rank }.filter { it.isNotBlank() }.toSet()
                val visibleClassifications = records.map { it.classification }.filter { it.isNotBlank() }.toSet()
                warehouseOptions.filter { option ->
                    when (option.optionType) {
                        "MAIN_UNIT" -> normalizePersonnelUnit(option.name) in allowedPersonnelMainUnits
                        "SUB_UNIT" -> option.name in visibleSubUnits
                        "PERSON_STATUS" -> option.name in visibleStatuses
                        "RANK" -> option.name in visibleRanks
                        "CLASSIFICATION" -> option.name in visibleClassifications
                        "OUTSIDE_LIMIT" -> normalizePersonnelUnit(option.name.substringBefore('\u001F')) in allowedPersonnelMainUnits
                        else -> false
                    }
                }
            }
        }
    }
    val canManagePersonnel = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canAddPersonnel == true)
    val canEditPersonnelArming = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canEditPersonnelArming == true)
    val canCorrectPersonnelExcel = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canCorrectPersonnelExcel == true)
    val canCorrectPersonnelArmingExcel = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canCorrectPersonnelArmingExcel == true)
    val canSavePersonnelReports = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canSavePersonnelReports == true)
    val canSavePersonnelArmingReports = canViewPersonnelWarehouse &&
        (isMainDevice || devicePermissions.isMainDevice || warehouseGrant?.canSavePersonnelArmingReports == true)
    val isPersonnelPermissionOwner = isMainDevice || devicePermissions.isMainDevice
    val showPersonnelStatusInCards = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelStatusInCards != false
    val showPersonnelNotesInCards = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelNotesInCards != false
    val showPersonnelStatusInReports = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelStatusInReports != false
    val showPersonnelArmedStatusInCards = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelArmedStatusInCards != false
    val showPersonnelWeaponNumberInCards = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNumberInCards != false
    val showPersonnelWeaponNoteInCards = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNoteInCards != false
    val showPersonnelArmedStatusInEditor = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelArmedStatusInEditor != false
    val showPersonnelWeaponNumberInEditor = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNumberInEditor != false
    val showPersonnelWeaponNoteInEditor = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNoteInEditor != false
    val showPersonnelArmedStatusInReports = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelArmedStatusInReports != false
    val showPersonnelWeaponNumberInReports = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNumberInReports != false
    var showHomeOnly by remember { mutableStateOf(false) }
    val personnelListState = rememberLazyListState()
    val recordsForDisplay = remember(records, showHomeOnly, showPersonnelStatusInCards) {
        if (!showPersonnelStatusInCards) records
        else records.filter { it.personStatus.trim().equals("منزل", ignoreCase = true) == showHomeOnly }
    }
    // Form choices come from the saved lookup lists, not only from values already
    // used by existing people. Keep record values as a fallback for older imported data.
    val mainUnits = (options.filter { it.optionType == "MAIN_UNIT" }.map { it.name } +
        records.map { it.mainUnit })
        .map { it.trim() }.filter { it.isNotBlank() }.distinct().sorted()
    val subUnits = (options.filter { it.optionType == "SUB_UNIT" }.map { it.name } +
        records.map { it.subUnit })
        .map { it.trim() }.filter { it.isNotBlank() }.distinct().sorted()
    // Keep every saved/used status available in the Add Person editor, including "منزل".
    // The displayed list itself is still split by recordsForDisplay, so saving a person
    // with this status moves that person directly into the home-only section.
    val personStatuses = (
        options.filter { it.optionType == "PERSON_STATUS" }.map { it.name } +
            records.map { it.personStatus }
        ).map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .ifEmpty { listOf("موجود", "مفقود", "عاطل") }
        .plus("منزل")
        .distinct()
        .sorted()
    val ranks = (options.filter { it.optionType == "RANK" }.map { it.name } +
        records.map { it.rank })
        .map { it.trim() }.filter { it.isNotBlank() }.distinct()
        .filterNot { it.equals("جندي", ignoreCase = true) }.sorted()
    val classifications = (options.filter { it.optionType == "CLASSIFICATION" }.map { it.name } +
        records.map { it.classification }).filter { it.isNotBlank() }.distinct().sorted()
        .ifEmpty { listOf("فرد", "ضابط") }

    var searchQuery by remember { mutableStateOf("") }
    var selectedMainUnit by remember { mutableStateOf<String?>(null) }
    var selectedStatus by remember { mutableStateOf<String?>(null) }
    var selectedSubUnit by remember { mutableStateOf<String?>(null) }
    var selectedArmedStatus by remember { mutableStateOf<String?>(null) }
    val selectedPersonnelIds = remember(warehouse.id) { mutableStateListOf<Long>() }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    val sortOrders = remember { mutableStateListOf<Pair<String, Boolean>>() }
    LaunchedEffect(showHomeOnly) {
        selectedPersonnelIds.clear()
        selectedMainUnit = null
        selectedStatus = null
        selectedSubUnit = null
        selectedArmedStatus = null
        scope.launch { personnelListState.animateScrollToItem(0) }
    }
    LaunchedEffect(showPersonnelStatusInCards) {
        if (!showPersonnelStatusInCards) {
            selectedStatus = null
            showHomeOnly = false
            sortOrders.removeAll { it.first == "personStatus" }
        }
    }
    LaunchedEffect(showPersonnelArmedStatusInCards) {
        if (!showPersonnelArmedStatusInCards) {
            selectedArmedStatus = null
            sortOrders.removeAll { it.first == "armedStatus" }
        }
    }
    val mainUnitScopedRecords = remember(recordsForDisplay, selectedMainUnit) {
        if (selectedMainUnit == null) recordsForDisplay else recordsForDisplay.filter { normalizePersonnelUnit(it.mainUnit) == normalizePersonnelUnit(selectedMainUnit.orEmpty()) }
    }
    val availableSubUnitsForMain = remember(mainUnitScopedRecords) {
        mainUnitScopedRecords.map { it.subUnit }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val subUnitScopedRecords = remember(mainUnitScopedRecords, selectedSubUnit) {
        if (selectedSubUnit == null) mainUnitScopedRecords else mainUnitScopedRecords.filter { it.subUnit == selectedSubUnit }
    }
    val availableStatusesForScope = remember(subUnitScopedRecords, selectedMainUnit, selectedSubUnit) {
        if (selectedMainUnit == null && selectedSubUnit == null) personStatuses
        else subUnitScopedRecords.map { it.personStatus }.filter { it.isNotBlank() }.distinct().sorted()
    }
    var showSortFilters by remember { mutableStateOf(true) }
    var editorRecord by remember { mutableStateOf<PersonnelRecord?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var recordToDelete by remember { mutableStateOf<PersonnelRecord?>(null) }
    var showLookupDialog by remember { mutableStateOf(false) }
    var excelMode by remember { mutableStateOf("IMPORT") }
    var showExcelHeadersDialog by remember { mutableStateOf(false) }
    var pendingCorrection by remember { mutableStateOf<PendingPersonnelExcelCorrection?>(null) }
    val selectedCorrectionFields = remember { mutableStateListOf<String>() }
    var excelError by remember { mutableStateOf<String?>(null) }
    var pendingPersonnelExcelUri by remember { mutableStateOf<Uri?>(null) }
    var personnelExcelSheetNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var showPersonnelExcelSheetPicker by remember { mutableStateOf(false) }
    var showPersonnelReport by remember { mutableStateOf(false) }
    var showOutsideRatesDialog by remember { mutableStateOf(false) }
    var reportFileToSave by remember { mutableStateOf<File?>(null) }
    val outsideLimits = remember(options) { parsePersonnelOutsideLimits(options) }
    var showLookupDeleteConfirm by remember { mutableStateOf<PersonnelLookupOption?>(null) }
    var lookupDeleteError by remember { mutableStateOf<String?>(null) }
    var reportSaveError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(records.map { it.id }) {
        val validIds = records.mapTo(mutableSetOf()) { it.id }
        selectedPersonnelIds.removeAll { it !in validIds }
    }

    val filtered = remember(recordsForDisplay, searchQuery, selectedMainUnit, selectedStatus, selectedSubUnit, selectedArmedStatus, sortOrders.toList()) {
        val query = searchQuery.trim()
        sortPersonnelRows(
            recordsForDisplay.filter { person ->
                (query.isBlank() ||
                    person.personNumber.contains(query, ignoreCase = true) ||
                    (showPersonnelWeaponNumberInCards && person.weaponNumber.contains(query, ignoreCase = true)) ||
                    person.personName.contains(query, ignoreCase = true) ||
                    (showPersonnelNotesInCards && person.notes.contains(query, ignoreCase = true))) &&
                    (selectedMainUnit == null || normalizePersonnelUnit(person.mainUnit) == normalizePersonnelUnit(selectedMainUnit.orEmpty())) &&
                    (selectedStatus == null || person.personStatus == selectedStatus) &&
                    (selectedSubUnit == null || person.subUnit == selectedSubUnit) &&
                    (selectedArmedStatus == null || person.armedStatus == selectedArmedStatus)
            },
            sortOrders.toList()
        )
    }

    val pdfSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val source = reportFileToSave
        if (uri != null && source != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            source.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("تعذر فتح ملف الحفظ")
                    }
                }.onFailure { reportSaveError = it.localizedMessage ?: "تعذر حفظ ملف PDF" }
                reportFileToSave = null
            }
        } else reportFileToSave = null
    }

    val xlsxSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        val source = reportFileToSave
        if (uri != null && source != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            source.inputStream().use { input -> input.copyTo(output) }
                        } ?: error("تعذر فتح ملف الحفظ")
                    }
                }.onFailure { reportSaveError = it.localizedMessage ?: "تعذر حفظ ملف Excel المتوافق" }
                reportFileToSave = null
            }
        } else reportFileToSave = null
    }

    suspend fun importPersonnelExcelSheet(uri: Uri, sheetName: String?) {
        try {
            excelError = null
            val sheet = withContext(Dispatchers.IO) { PersonnelXlsxImporter.read(context, uri, sheetName) }
            val unknownHeaders = sheet.headers.filter { it.isNotBlank() && it !in personnelExcelColumns.keys }
            if (unknownHeaders.isNotEmpty()) {
                throw IllegalArgumentException(
                    "أسماء أعمدة غير معتمدة: ${unknownHeaders.joinToString("، ")}. استخدم الأسماء العربية الظاهرة في شاشة البشرية."
                )
            }
            val personNumberHeader = "رقم الفرد"
            if (personNumberHeader !in sheet.headers) {
                throw IllegalArgumentException("عمود «رقم الفرد» إلزامي، خصوصاً عند تصحيح البيانات.")
            }
            if (excelMode == "IMPORT") {
                val armingHeaders = setOf("حالة التسليح", "رقم السلاح", "ملاحظة السلاح")
                val optionalHeaders = armingHeaders + setOf("التصنيف", "الرتبة", "تاريخ الحالة", "ملاحظة")
                val missing = personnelExcelColumns.keys.filter { header ->
                    header !in sheet.headers && header !in optionalHeaders
                }
                if (missing.isNotEmpty()) {
                    throw IllegalArgumentException(
                        "لا يمكن الاستيراد لأن الأعمدة التالية غير موجودة أو لا تطابق الاسم المطلوب: ${missing.joinToString("، ")}"
                    )
                }
            }
            val canReadArmingFromSheet = if (excelMode == "IMPORT") canEditPersonnelArming else canCorrectPersonnelArmingExcel
            val rows = sheet.rows.mapNotNull { row ->
                val number = row[personNumberHeader].orEmpty().trim()
                if (number.isBlank()) return@mapNotNull null
                PersonnelRecord(
                    warehouseId = warehouse.id,
                    personNumber = normalizePersonnelInteger(number),
                    personName = row["اسم الفرد"].orEmpty(),
                    classification = row["التصنيف"].orEmpty().trim(),
                    rank = row["الرتبة"].orEmpty().trim(),
                    armedStatus = if (canReadArmingFromSheet) row["حالة التسليح"].orEmpty().ifBlank { "غير مسلح" } else "غير مسلح",
                    weaponNumber = if (canReadArmingFromSheet) normalizePersonnelInteger(row["رقم السلاح"].orEmpty()) else "",
                    weaponNote = if (canReadArmingFromSheet) row["ملاحظة السلاح"].orEmpty() else "",
                    mainUnit = row["الوحدة الرئيسية"].orEmpty(),
                    subUnit = row["الوحدة الفرعية"].orEmpty(),
                    personStatus = row["حالة الفرد"].orEmpty().ifBlank { "موجود" },
                    statusDate = normalizePersonnelExcelDate(row["تاريخ الحالة"].orEmpty()),
                    notes = row["ملاحظة"].orEmpty()
                )
            }
            if (rows.isEmpty()) throw IllegalArgumentException("لم يتم العثور على صفوف تحتوي على أرقام أفراد")
            if (excelMode == "IMPORT") {
                viewModel.importPersonnelRows(warehouse.id, rows)
            } else {
                val armingProperties = setOf("armedStatus", "weaponNumber", "weaponNote")
                val available = personnelExcelColumns
                    .filter { (header, property) ->
                        header in sheet.headers && property != "personNumber" &&
                            if (property in armingProperties) canCorrectPersonnelArmingExcel else canCorrectPersonnelExcel
                    }
                    .values.toList()
                if (available.isEmpty()) {
                    throw IllegalArgumentException("يجب أن يحتوي ملف التصحيح على عمود واحد على الأقل بجانب رقم الفرد")
                }
                selectedCorrectionFields.clear()
                pendingCorrection = PendingPersonnelExcelCorrection(rows, available)
            }
        } catch (error: Exception) {
            excelError = error.localizedMessage ?: "تعذر قراءة ملف Excel"
        }
    }

    val excelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { PersonnelXlsxImporter.listSheetNames(context, uri) }
            }.onSuccess { names ->
                if (names.isEmpty()) {
                    excelError = "لم يتم العثور على أوراق داخل ملف Excel."
                } else if (names.size == 1) {
                    importPersonnelExcelSheet(uri, names.first())
                } else {
                    pendingPersonnelExcelUri = uri
                    personnelExcelSheetNames = names
                    showPersonnelExcelSheetPicker = true
                }
            }.onFailure {
                excelError = it.localizedMessage ?: "تعذر قراءة أسماء أوراق Excel"
            }
        }
    }

    BackHandler { onBack() }

    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("البشرية", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("إدارة سجلات الأفراد وحالاتهم", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("${filtered.size} / ${recordsForDisplay.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                if (canManagePersonnel) {
                    Button(
                        onClick = { editorRecord = null; showEditor = true },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("إضافة فرد", fontSize = 12.sp, maxLines = 1)
                    }
                }
                if (showPersonnelStatusInCards) {
                    OutlinedButton(
                        onClick = { showHomeOnly = !showHomeOnly },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp)
                    ) {
                        Text(if (showHomeOnly) "عرض الفعلي" else "عرض المنزل", fontSize = 12.sp, maxLines = 1)
                    }
                }
                if (canManagePersonnel) {
                    OutlinedButton(
                        onClick = {
                            excelMode = "IMPORT"
                            showExcelHeadersDialog = true
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp)
                    ) {
                        Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("استيراد Excel", fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                if (canCorrectPersonnelExcel || canCorrectPersonnelArmingExcel) {
                    OutlinedButton(
                        onClick = {
                            excelMode = "CORRECT"
                            showExcelHeadersDialog = true
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp)
                    ) {
                        Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("تصحيح من Excel", fontSize = 12.sp, maxLines = 1)
                    }
                }
                if (isMainDevice) {
                    OutlinedButton(
                        onClick = { showLookupDialog = true },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp)
                    ) {
                        Icon(Icons.Default.ManageAccounts, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("إدارة القوائم", fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showOutsideRatesDialog = true },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("نسبة الخارج", fontSize = 12.sp, maxLines = 1)
                    }
                }
            }

            if (canManagePersonnel && filtered.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedPersonnelIds.isNotEmpty()) {
                        Text(
                            "تم تحديد ${selectedPersonnelIds.size} فرد",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        Text("إدارة التحديد", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                val visibleIds = filtered.map { it.id }
                                if (visibleIds.all { it in selectedPersonnelIds }) {
                                    selectedPersonnelIds.removeAll(visibleIds.toSet())
                                } else {
                                    visibleIds.forEach { if (it !in selectedPersonnelIds) selectedPersonnelIds.add(it) }
                                }
                            }
                        ) {
                            val allVisibleSelected = filtered.isNotEmpty() && filtered.all { it.id in selectedPersonnelIds }
                            Text(if (allVisibleSelected) "إلغاء تحديد الكل" else "تحديد الكل")
                        }
                        TextButton(onClick = { selectedPersonnelIds.clear() }) {
                            Text("إلغاء التحديد")
                        }
                        if (selectedPersonnelIds.isNotEmpty()) {
                            Button(onClick = { showBulkDeleteConfirm = true }) {
                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("حذف المحدد")
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = {
                    Text(
                        "بحث بـ" + buildList {
                            add("رقم الفرد")
                            if (showPersonnelWeaponNumberInCards) add("رقم السلاح")
                            add("الاسم")
                            if (showPersonnelNotesInCards) add("الملاحظة")
                        }.joinToString(" أو ")
                    )
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
            )
            if (canManagePersonnel && selectedPersonnelIds.isEmpty()) {
                Text(
                    "لتحديد فرد، اضغط مطولاً على بطاقته. يمكنك تحديد عدة بطاقات، ثم حذفها دفعة واحدة.",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val showBackToTop by remember {
                    derivedStateOf {
                        personnelListState.firstVisibleItemIndex > 4 ||
                            (personnelListState.firstVisibleItemIndex == 4 &&
                                personnelListState.firstVisibleItemScrollOffset > 420)
                    }
                }
                LazyColumn(
                    state = personnelListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    item(key = "personnel_main_unit_filter") {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("الوحدة الرئيسية", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp)) {
                                item {
                                    FilterChip(
                                        modifier = Modifier.height(32.dp),
                                        selected = selectedMainUnit == null,
                                        onClick = {
                                            selectedMainUnit = null
                                            selectedSubUnit = null
                                            selectedStatus = null
                                            selectedArmedStatus = null
                                            scope.launch { personnelListState.animateScrollToItem(0) }
                                        },
                                        label = { Text("الكل", fontSize = 11.sp) }
                                    )
                                }
                                items(mainUnits) { unit ->
                                    FilterChip(
                                        modifier = Modifier.height(32.dp),
                                        selected = selectedMainUnit == unit,
                                        onClick = {
                                            selectedMainUnit = if (selectedMainUnit == unit) null else unit
                                            selectedSubUnit = null
                                            selectedStatus = null
                                            selectedArmedStatus = null
                                            scope.launch { personnelListState.animateScrollToItem(0) }
                                        },
                                        label = { Text("$unit (${recordsForDisplay.count { it.mainUnit == unit }})", fontSize = 11.sp, maxLines = 1) }
                                    )
                                }
                            }
                        }
                    }
                    item(key = "personnel_subunit_filter") {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("الوحدة الفرعية", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp)) {
                                item {
                                    FilterChip(modifier = Modifier.height(32.dp), selected = selectedSubUnit == null,
                                        onClick = { selectedSubUnit = null; selectedStatus = null; selectedArmedStatus = null; scope.launch { personnelListState.animateScrollToItem(0) } },
                                        label = { Text("الكل", fontSize = 11.sp) })
                                }
                                items(availableSubUnitsForMain) { unit ->
                                    FilterChip(modifier = Modifier.height(32.dp), selected = selectedSubUnit == unit,
                                        onClick = { selectedSubUnit = if (selectedSubUnit == unit) null else unit; selectedStatus = null; selectedArmedStatus = null; scope.launch { personnelListState.animateScrollToItem(0) } },
                                        label = { Text("$unit (${mainUnitScopedRecords.count { it.subUnit == unit }})", fontSize = 11.sp, maxLines = 1) })
                                }
                            }
                        }
                    }
                    if (showPersonnelStatusInCards) item(key = "personnel_status_filter") {
                        if (showHomeOnly) {
                            FilterChip(
                                modifier = Modifier.height(32.dp),
                                selected = true,
                                onClick = { scope.launch { personnelListState.animateScrollToItem(0) } },
                                label = { Text("منزل (${recordsForDisplay.size})", fontSize = 11.sp, maxLines = 1) }
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text("حالة الفرد", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp)) {
                                    item {
                                        FilterChip(modifier = Modifier.height(32.dp), selected = selectedStatus == null,
                                            onClick = { selectedStatus = null; scope.launch { personnelListState.animateScrollToItem(0) } },
                                            label = { Text("الكل", fontSize = 11.sp) })
                                    }
                                    items(availableStatusesForScope) { status ->
                                        FilterChip(modifier = Modifier.height(32.dp), selected = selectedStatus == status,
                                            onClick = { selectedStatus = if (selectedStatus == status) null else status; scope.launch { personnelListState.animateScrollToItem(0) } },
                                            label = { Text("$status (${subUnitScopedRecords.count { it.personStatus == status }})", fontSize = 11.sp, maxLines = 1) })
                                    }
                                }
                            }
                        }
                    }
                    item(key = "personnel_arming_filter") {
                        if (!showHomeOnly && showPersonnelArmedStatusInCards) Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("حالة التسليح", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp)) {
                                item {
                                    FilterChip(modifier = Modifier.height(32.dp), selected = selectedArmedStatus == null,
                                        onClick = { selectedArmedStatus = null; scope.launch { personnelListState.animateScrollToItem(0) } },
                                        label = { Text("الكل", fontSize = 11.sp) })
                                }
                                items(listOf("مسلح", "غير مسلح")) { armed ->
                                    FilterChip(modifier = Modifier.height(32.dp), selected = selectedArmedStatus == armed,
                                        onClick = { selectedArmedStatus = if (selectedArmedStatus == armed) null else armed; scope.launch { personnelListState.animateScrollToItem(0) } },
                                        label = { Text("$armed (${subUnitScopedRecords.count { it.armedStatus == armed }})", fontSize = 11.sp, maxLines = 1) })
                                }
                            }
                        }
                    }
                    item(key = "personnel_multi_sort_filter") {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("ترتيب متعدد الأعمدة", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                TextButton(onClick = { showSortFilters = !showSortFilters; scope.launch { personnelListState.animateScrollToItem(0) } },
                                    contentPadding = PaddingValues(2.dp)) {
                                    Text(if (showSortFilters) "إخفاء" else "إظهار", fontSize = 11.sp)
                                }
                            }
                            if (showSortFilters) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp)) {
                                    items(personnelSortColumns.filterNot { column ->
                                        (column.key == "personStatus" && !showPersonnelStatusInCards) ||
                                            (column.key == "armedStatus" && !showPersonnelArmedStatusInCards)
                                    }) { column ->
                                        val order = sortOrders.firstOrNull { it.first == column.key }
                                        val label = when (order?.second) {
                                            true -> "${column.title} ↑"
                                            false -> "${column.title} ↓"
                                            null -> column.title
                                        }
                                        FilterChip(modifier = Modifier.height(32.dp), selected = order != null,
                                            onClick = {
                                                val index = sortOrders.indexOfFirst { it.first == column.key }
                                                when {
                                                    index < 0 -> sortOrders.add(column.key to true)
                                                    sortOrders[index].second -> sortOrders[index] = column.key to false
                                                    else -> sortOrders.removeAt(index)
                                                }
                                                scope.launch { personnelListState.animateScrollToItem(0) }
                                            },
                                            label = { Text(label, fontSize = 11.sp, maxLines = 1) })
                                    }
                                    item {
                                        FilterChip(modifier = Modifier.height(32.dp), selected = false,
                                            onClick = { sortOrders.clear(); scope.launch { personnelListState.animateScrollToItem(0) } },
                                            label = { Text("مسح الترتيب", fontSize = 11.sp, maxLines = 1) })
                                    }
                                }
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "personnel_empty_state") {
                            Box(modifier = Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                                Text("لا توجد سجلات أفراد مطابقة للبحث أو الفلاتر", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        items(filtered, key = { it.id }) { person ->
                            PersonnelRecordCard(
                                person = person,
                                canEdit = canManagePersonnel || canEditPersonnelArming,
                                canDelete = canManagePersonnel,
                                selected = person.id in selectedPersonnelIds,
                                selectionMode = selectedPersonnelIds.isNotEmpty(),
                                canSelect = canManagePersonnel,
                                onToggleSelection = {
                                    if (person.id in selectedPersonnelIds) selectedPersonnelIds.remove(person.id)
                                    else selectedPersonnelIds.add(person.id)
                                },
                                showStatus = showPersonnelStatusInCards,
                                showNotes = showPersonnelNotesInCards,
                                showArmedStatus = showPersonnelArmedStatusInCards,
                                showWeaponNumber = showPersonnelWeaponNumberInCards,
                                showWeaponNote = showPersonnelWeaponNoteInCards,
                                onEdit = { editorRecord = person; showEditor = true },
                                onDelete = if (canManagePersonnel && selectedPersonnelIds.isEmpty()) ({ recordToDelete = person }) else null
                            )
                        }
                    }
                }
                if (showBackToTop) {
                    FloatingActionButton(
                        onClick = { scope.launch { personnelListState.animateScrollToItem(0) } },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp).size(46.dp),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = "العودة إلى أول سجل")
                    }
                }
            }
        }
    }

    if (showEditor) {
        PersonnelEditorDialog(
            warehouseId = warehouse.id,
            initial = editorRecord,
            mainUnits = mainUnits,
            subUnits = subUnits,
            statuses = personStatuses,
            ranks = ranks,
            classifications = classifications,
            canManagePersonnel = canManagePersonnel,
            canEditPersonnelArming = canEditPersonnelArming,
            showArmedStatusInEditor = showPersonnelArmedStatusInEditor,
            showWeaponNumberInEditor = showPersonnelWeaponNumberInEditor,
            showWeaponNoteInEditor = showPersonnelWeaponNoteInEditor,
            onDismiss = { showEditor = false },
            onSave = { record ->
                viewModel.savePersonnelRecord(record) { showEditor = false }
            }
        )
    }

    if (showBulkDeleteConfirm) {
        val selectedCount = selectedPersonnelIds.size
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = { Text("حذف الأفراد المحددين") },
            text = {
                Text("هل تريد حذف $selectedCount سجل فرد من البشرية؟ لا يمكن التراجع عن هذا الإجراء.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val ids = selectedPersonnelIds.toSet()
                        showBulkDeleteConfirm = false
                        viewModel.deletePersonnelRecords(warehouse.id, ids) { deleted ->
                            if (deleted) selectedPersonnelIds.clear()
                        }
                    }
                ) { Text("تأكيد حذف المحدد") }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) { Text("إلغاء") }
            }
        )
    }

    if (recordToDelete != null) {
        val target = recordToDelete!!
        AlertDialog(
            onDismissRequest = { recordToDelete = null },
            title = { Text("حذف سجل الفرد") },
            text = { Text("هل تريد حذف سجل الفرد ${target.personName} ورقمه ${target.personNumber}؟") },
            confirmButton = {
                Button(onClick = {
                    viewModel.deletePersonnelRecord(target)
                    recordToDelete = null
                }) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { recordToDelete = null }) { Text("إلغاء") } }
        )
    }

    if (showOutsideRatesDialog) {
        PersonnelOutsideRatesDialog(
            records = records,
            mainUnits = mainUnits,
            limits = outsideLimits,
            onSaveLimit = { unit, limit -> viewModel.setPersonnelOutsideLimit(warehouse.id, unit, limit) },
            onDismiss = { showOutsideRatesDialog = false }
        )
    }

    if (showLookupDialog && isMainDevice) {
        PersonnelLookupDialog(
            warehouseId = warehouse.id,
            options = options,
            onDismiss = { showLookupDialog = false },
            onAdd = viewModel::savePersonnelLookupOption,
            usageCount = { personnelLookupUsageCount(records, it) },
            onDelete = viewModel::deletePersonnelLookupOption
        )
    }

    if (showPersonnelReport) {
        PersonnelReportDialog(
            records = records,
            mainUnits = mainUnits,
            subUnits = subUnits,
            statuses = personStatuses,
            canSaveAllColumns = canSavePersonnelReports,
            canSaveArmingOnly = canSavePersonnelArmingReports,
            showStatusInReports = showPersonnelStatusInReports,
            showNotesInReports = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelNotesInReports != false,
            showArmedStatusInReports = showPersonnelArmedStatusInReports,
            showWeaponNumberInReports = showPersonnelWeaponNumberInReports,
            showWeaponNoteInReports = isPersonnelPermissionOwner || warehouseGrant?.showPersonnelWeaponNoteInReports != false,
            onDismiss = { showPersonnelReport = false },
            onSavePdf = { title, headers, rows, landscape, includeTotals, totalPeopleCount ->
                viewModel.authorizePersonnelReportExport(
                    warehouseId = warehouse.id,
                    armingOnly = !canSavePersonnelReports
                ) {
                    scope.launch {
                        reportFileToSave = withContext(Dispatchers.IO) {
                            PersonnelReportGenerator.generatePdf(
                                context = context,
                                organizationName = "مخزني الذكي",
                                title = title,
                                userName = "مستخدم التطبيق",
                                headers = headers,
                                rows = rows,
                                landscape = landscape,
                                totalsEnabled = includeTotals,
                                totalPeopleCount = totalPeopleCount
                            )
                        }
                        pdfSaveLauncher.launch("تقرير_البشرية.pdf")
                    }
                }
            },
            onSaveCsv = { title, headers, rows, totalPeopleCount, summaryMode, includeTotals ->
                viewModel.authorizePersonnelReportExport(
                    warehouseId = warehouse.id,
                    armingOnly = !canSavePersonnelReports
                ) {
                    scope.launch {
                        reportFileToSave = withContext(Dispatchers.IO) {
                            PersonnelReportGenerator.generateXlsx(
                                context = context,
                                title = title,
                                organizationName = "مخزني الذكي",
                                userName = "مستخدم التطبيق",
                                headers = headers,
                                rows = rows,
                                totalPeopleCount = totalPeopleCount,
                                summaryMode = summaryMode,
                                totalsEnabled = includeTotals
                            )
                        }
                        xlsxSaveLauncher.launch("تقرير_البشرية.xlsx")
                    }
                }
            }
        )
    }

    reportSaveError?.let { message ->
        AlertDialog(
            onDismissRequest = { reportSaveError = null },
            title = { Text("تعذر حفظ التقرير") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { reportSaveError = null }) { Text("إغلاق") } }
        )
    }

    if (showExcelHeadersDialog) {
        val isCorrection = excelMode == "CORRECT"
        val armingHeaders = setOf("حالة التسليح", "رقم السلاح")
        val armingProperties = setOf("armedStatus", "weaponNumber")
        AlertDialog(
            onDismissRequest = { showExcelHeadersDialog = false },
            title = { Text(if (isCorrection) "أعمدة ملف تصحيح البشرية" else "أعمدة ملف استيراد البشرية") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("اكتب أسماء الأعمدة في الصف الأول من ملف Excel كما تظهر أدناه تماماً، دون تغيير أو اختصار.")
                    personnelExcelColumns.forEach { (header, property) ->
                        val optionalImportHeaders = armingHeaders + setOf("التصنيف", "الرتبة", "تاريخ الحالة", "ملاحظة")
                        val rule = when {
                            header == "رقم الفرد" -> "إلزامي"
                            isCorrection && property in armingProperties ->
                                if (canCorrectPersonnelArmingExcel) "مسموح للتصحيح" else "غير متاح بهذه الصلاحية"
                            isCorrection ->
                                if (canCorrectPersonnelExcel) "مسموح للتصحيح" else "غير متاح بهذه الصلاحية"
                            header in optionalImportHeaders -> "اختياري"
                            else -> "إلزامي"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(header, fontWeight = FontWeight.SemiBold)
                            Text(
                                rule,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    rule == "إلزامي" -> MaterialTheme.colorScheme.primary
                                    rule.startsWith("غير متاح") -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                    Text(
                        if (isCorrection) {
                            "للتصحيح: عمود «رقم الفرد» إلزامي للمطابقة، وأضف عموداً واحداً على الأقل من الحقول المسموح لك بتصحيحها. لن تتغير الحقول التي لم تحددها في الشاشة التالية."
                        } else {
                            "للاستيراد: يجب أن تتطابق أسماء الأعمدة الإلزامية حرفياً. «الرتبة» اختيارية، وحقلا التسليح اختياريان عندما لا تملك صلاحية تعديل التسليح."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("الملف المدعوم: Excel بصيغة ‎.xlsx", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Button(onClick = {
                    showExcelHeadersDialog = false
                    excelLauncher.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                }) { Text("اختيار ملف Excel") }
            },
            dismissButton = {
                TextButton(onClick = { showExcelHeadersDialog = false }) { Text("إلغاء") }
            }
        )
    }

    if (pendingCorrection != null) {
        val pending = pendingCorrection!!
        AlertDialog(
            onDismissRequest = { pendingCorrection = null },
            title = { Text("تحديد أعمدة التصحيح") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("سيتم البحث عن كل سجل بواسطة رقم الفرد الإلزامي، ولن تتغير إلا الحقول التي تحددها أدناه.")
                    pending.availableFields.forEach { property ->
                        val header = personnelExcelColumns.entries.firstOrNull { it.value == property }?.key ?: property
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = property in selectedCorrectionFields,
                                onCheckedChange = { checked ->
                                    if (checked) selectedCorrectionFields.add(property)
                                    else selectedCorrectionFields.remove(property)
                                }
                            )
                            Text(header)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = selectedCorrectionFields.isNotEmpty(),
                    onClick = {
                        viewModel.importPersonnelRows(
                            warehouseId = warehouse.id,
                            rows = pending.rows,
                            fieldsToCorrect = selectedCorrectionFields.toSet()
                        )
                        pendingCorrection = null
                    }
                ) { Text("تنفيذ التصحيح") }
            },
            dismissButton = { TextButton(onClick = { pendingCorrection = null }) { Text("إلغاء") } }
        )
    }

    if (showPersonnelExcelSheetPicker) {
        AlertDialog(
            onDismissRequest = {
                showPersonnelExcelSheetPicker = false
                pendingPersonnelExcelUri = null
                personnelExcelSheetNames = emptyList()
            },
            title = { Text("اختر ورقة Excel") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        if (excelMode == "IMPORT") "اختر الورقة التي تحتوي على سجلات الأفراد المراد استيرادها."
                        else "اختر الورقة التي تحتوي على سجلات الأفراد وبيانات التصحيح."
                    )
                    personnelExcelSheetNames.forEach { sheetName ->
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val uri = pendingPersonnelExcelUri
                                showPersonnelExcelSheetPicker = false
                                pendingPersonnelExcelUri = null
                                personnelExcelSheetNames = emptyList()
                                if (uri != null) scope.launch { importPersonnelExcelSheet(uri, sheetName) }
                            }
                        ) { Text(sheetName, modifier = Modifier.fillMaxWidth()) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showPersonnelExcelSheetPicker = false
                    pendingPersonnelExcelUri = null
                    personnelExcelSheetNames = emptyList()
                }) { Text("إلغاء") }
            }
        )
    }

    excelImportProgress?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("استيراد بيانات Excel") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (progress >= 100) "اكتمل الاستيراد" else "جارٍ استيراد سجلات البشرية...")
                    LinearProgressIndicator(
                        progress = { (progress.coerceIn(0, 100) / 100f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "$progress%",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            confirmButton = {}
        )
    }

    excelError?.let { message ->
        AlertDialog(
            onDismissRequest = { excelError = null },
            title = { Text("تعذر استيراد ملف Excel") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { excelError = null }) { Text("إغلاق") } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonnelRecordCard(
    person: PersonnelRecord,
    canEdit: Boolean,
    canDelete: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    canSelect: Boolean,
    onToggleSelection: () -> Unit,
    showStatus: Boolean = true,
    showNotes: Boolean = true,
    showArmedStatus: Boolean = true,
    showWeaponNumber: Boolean = true,
    showWeaponNote: Boolean = true,
    onEdit: () -> Unit,
    onDelete: (() -> Unit)?
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                enabled = canSelect,
                onClick = { if (selectionMode) onToggleSelection() },
                onLongClick = { onToggleSelection() }
            ),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surface
        ),
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 4.dp else 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    if (canSelect && (selectionMode || selected)) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = { onToggleSelection() },
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Text(person.personNumber, fontWeight = FontWeight.ExtraBold, color = Color(0xFF2563EB))
                    if (person.classification.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(person.classification, style = MaterialTheme.typography.bodySmall, color = Color(0xFF4C1D95), fontWeight = FontWeight.ExtraBold)
                    }
                    if (person.rank.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(person.rank, style = MaterialTheme.typography.bodySmall, color = Color(0xFF166534), fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        person.personName,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
                if (!selectionMode) {
                    Row {
                        if (canEdit) {
                            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "تعديل") }
                        }
                        if (canDelete && onDelete != null) {
                            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "حذف", tint = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            if (showArmedStatus) {
                Text("حالة السلاح: ${person.armedStatus}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            if (showWeaponNumber) {
                Text(
                    "رقم السلاح: ${person.weaponNumber.ifBlank { "غير مسجل" }}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    softWrap = true,
                    overflow = TextOverflow.Clip
                )
            }
            if (showWeaponNote && person.weaponNote.isNotBlank()) {
                Text("ملاحظة السلاح: ${person.weaponNote}", style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Clip)
            }
            val unitAndStatus = buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) {
                    append("الوحدة: ${person.mainUnit.ifBlank { "غير محددة" }} / ${person.subUnit.ifBlank { "غير محددة" }}")
                }
                if (showStatus && person.personStatus.isNotBlank()) {
                    append(" • حالة الفرد: ")
                    withStyle(SpanStyle(
                        color = if (person.personStatus == "موجود") MaterialTheme.colorScheme.onSurface else Color(0xFFB91C1C),
                        fontWeight = FontWeight.Bold
                    )) { append(person.personStatus) }
                }
                if (showStatus && person.personStatus != "موجود" && person.statusDate.isNotBlank()) {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append(" • التاريخ: ${person.statusDate}") }
                }
                if (showNotes && person.notes.isNotBlank()) {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) {
                        append(if (person.notes.length > 38) "\nملاحظة: " else " • ملاحظة: ")
                        append(person.notes)
                    }
                }
            }
            Text(
                unitAndStatus,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonnelEditorDialog(
    warehouseId: Long,
    initial: PersonnelRecord?,
    mainUnits: List<String>,
    subUnits: List<String>,
    statuses: List<String>,
    ranks: List<String>,
    classifications: List<String>,
    canManagePersonnel: Boolean,
    canEditPersonnelArming: Boolean,
    showArmedStatusInEditor: Boolean = true,
    showWeaponNumberInEditor: Boolean = true,
    showWeaponNoteInEditor: Boolean = true,
    onDismiss: () -> Unit,
    onSave: (PersonnelRecord) -> Unit
) {
    var number by remember(initial?.id) { mutableStateOf(initial?.personNumber.orEmpty()) }
    var classification by remember(initial?.id) { mutableStateOf(initial?.classification.orEmpty()) }
    var rank by remember(initial?.id) { mutableStateOf(if (isIndividualPersonnelClassification(initial?.classification.orEmpty())) "جندي" else initial?.rank.orEmpty()) }
    var name by remember(initial?.id) { mutableStateOf(initial?.personName.orEmpty()) }
    var armedStatus by remember(initial?.id) { mutableStateOf(initial?.armedStatus ?: "غير مسلح") }
    var weaponNumber by remember(initial?.id) { mutableStateOf(initial?.weaponNumber.orEmpty()) }
    var weaponNote by remember(initial?.id) { mutableStateOf(initial?.weaponNote.orEmpty()) }
    var mainUnit by remember(initial?.id) { mutableStateOf(initial?.mainUnit.orEmpty()) }
    var subUnit by remember(initial?.id) { mutableStateOf(initial?.subUnit.orEmpty()) }
    var personStatus by remember(initial?.id) { mutableStateOf(initial?.personStatus ?: "موجود") }
    var statusDate by remember(initial?.id) { mutableStateOf(initial?.statusDate.orEmpty()) }
    var notes by remember(initial?.id) { mutableStateOf(initial?.notes.orEmpty()) }
    var validationError by remember(initial?.id) { mutableStateOf("") }
    var showStatusDatePicker by remember { mutableStateOf(false) }
    var showUnsavedConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(classification) {
        if (isIndividualPersonnelClassification(classification)) {
            rank = "جندي"
        } else if (classification.trim().equals("ضابط", ignoreCase = true) &&
            rank.trim().equals("جندي", ignoreCase = true)
        ) {
            rank = ""
        }
    }
    val hasUnsavedChanges = if (initial == null) {
        number.isNotBlank() || classification.isNotBlank() || rank.isNotBlank() || name.isNotBlank() ||
            weaponNumber.isNotBlank() || weaponNote.isNotBlank() || mainUnit.isNotBlank() || subUnit.isNotBlank() ||
            notes.isNotBlank() || statusDate.isNotBlank() ||
            armedStatus != "غير مسلح" || personStatus != "موجود"
    } else {
        number != initial.personNumber || classification != initial.classification || rank != initial.rank || name != initial.personName ||
            armedStatus != initial.armedStatus || weaponNumber != initial.weaponNumber || weaponNote != initial.weaponNote ||
            mainUnit != initial.mainUnit || subUnit != initial.subUnit ||
            personStatus != initial.personStatus || statusDate != initial.statusDate ||
            notes != initial.notes
    }
    fun requestDismiss() {
        if (hasUnsavedChanges) showUnsavedConfirm = true else onDismiss()
    }
    fun savePersonnelRecord() {
        when {
            number.isBlank() -> validationError = "رقم الفرد إلزامي"
            classification.isBlank() -> validationError = "التصنيف إلزامي"
            rank.isBlank() -> validationError = "الرتبة إلزامية"
            name.isBlank() -> validationError = "اسم الفرد إلزامي"
            mainUnit.isBlank() -> validationError = "الوحدة الرئيسية إلزامية"
            subUnit.isBlank() -> validationError = "الوحدة الفرعية إلزامية"
            personStatus.isBlank() -> validationError = "حالة الفرد إلزامية"
            else -> onSave(
                (initial ?: PersonnelRecord(
                    warehouseId = warehouseId,
                    personNumber = normalizePersonnelInteger(number),
                    personName = name
                )).copy(
                    personNumber = normalizePersonnelInteger(number),
                    classification = classification.trim(),
                    rank = if (isIndividualPersonnelClassification(classification)) "جندي" else rank.trim(),
                    personName = name.trim(),
                    armedStatus = armedStatus,
                    weaponNumber = if (armedStatus == "مسلح") normalizePersonnelInteger(weaponNumber) else "",
                    weaponNote = weaponNote.trim(),
                    mainUnit = mainUnit,
                    subUnit = subUnit,
                    personStatus = personStatus,
                    statusDate = if (personStatus != "موجود" && statusDate.isBlank()) {
                        SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date())
                    } else statusDate,
                    notes = notes,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }
    BackHandler(enabled = true) { requestDismiss() }

    AlertDialog(
        onDismissRequest = { requestDismiss() },
        title = { Text(if (initial == null) "إضافة فرد" else "تعديل بيانات الفرد") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = number,
                        onValueChange = { number = it.filter(Char::isDigit); validationError = "" },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canManagePersonnel,
                        singleLine = true,
                        label = { Text("رقم الفرد *") },
                        leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
                item {
                    PersonnelChoiceField(
                        "التصنيف",
                        classification,
                        classifications,
                        Icons.Default.Badge,
                        enabled = canManagePersonnel
                    ) { selectedClassification ->
                        classification = selectedClassification
                        when {
                            isIndividualPersonnelClassification(selectedClassification) -> rank = "جندي"
                            selectedClassification.trim().equals("ضابط", ignoreCase = true) -> {
                                if (rank.trim().equals("جندي", ignoreCase = true)) rank = ""
                            }
                            else -> rank = ""
                        }
                        validationError = ""
                    }
                }
                item {
                    val isSoldierClassification = isIndividualPersonnelClassification(classification)
                    val isOfficerClassification = classification.trim().equals("ضابط", ignoreCase = true)
                    val rankChoices = ranks.filterNot { it.equals("جندي", ignoreCase = true) }
                    if (isSoldierClassification) {
                        OutlinedTextField(
                            value = "جندي",
                            onValueChange = {},
                            modifier = Modifier.fillMaxWidth(),
                            enabled = false,
                            readOnly = true,
                            singleLine = true,
                            label = { Text("الرتبة *") },
                            leadingIcon = { Icon(Icons.Default.MilitaryTech, contentDescription = null) }
                        )
                        Text(
                            "تم تعيين رتبة جندي تلقائياً حسب التصنيف.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        PersonnelChoiceField(
                            "الرتبة",
                            rank,
                            rankChoices,
                            Icons.Default.MilitaryTech,
                            enabled = canManagePersonnel && isOfficerClassification && rankChoices.isNotEmpty()
                        ) { rank = it; validationError = "" }
                    }
                    if (!isSoldierClassification && isOfficerClassification && rankChoices.isEmpty()) {
                        Text(
                            "لا توجد رتب محفوظة بعد. أضف الرتب من إدارة القوائم.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; validationError = "" },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canManagePersonnel,
                        singleLine = true,
                        label = { Text("اسم الفرد *") },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) }
                    )
                }
                item { PersonnelChoiceField("الوحدة الرئيسية", mainUnit, mainUnits, Icons.Default.Apartment, canManagePersonnel) { mainUnit = it } }
                item { PersonnelChoiceField("الوحدة الفرعية", subUnit, subUnits, Icons.Default.AccountTree, canManagePersonnel) { subUnit = it } }
                item {
                    PersonnelChoiceField("حالة الفرد", personStatus, statuses, Icons.Default.Groups, canManagePersonnel) { selected ->
                        personStatus = selected
                        if (selected == "موجود") {
                            statusDate = ""
                        } else if (selected.isNotBlank()) {
                            statusDate = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date())
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = statusDate,
                        onValueChange = { statusDate = it },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canManagePersonnel,
                        singleLine = true,
                        label = { Text("تاريخ الحالة") },
                        placeholder = { Text("مثال: 2026/12/08") },
                        leadingIcon = { Icon(Icons.Default.Event, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { showStatusDatePicker = true }) {
                                Icon(Icons.Default.CalendarMonth, contentDescription = "اختيار التاريخ")
                            }
                        }
                    )
                }
                if (showArmedStatusInEditor) {
                    item {
                        PersonnelChoiceField("حالة السلاح", armedStatus, listOf("مسلح", "غير مسلح"),
                            Icons.Default.MilitaryTech, enabled = canEditPersonnelArming) { selected ->
                            armedStatus = selected
                            if (selected == "غير مسلح") weaponNumber = ""
                            validationError = ""
                        }
                    }
                }
                if (showWeaponNumberInEditor) {
                    item {
                        OutlinedTextField(
                            value = weaponNumber,
                            onValueChange = { weaponNumber = it.filter(Char::isDigit); validationError = "" },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = canEditPersonnelArming,
                            singleLine = true,
                            label = { Text("رقم السلاح") },
                            placeholder = { Text("أدخل رقم السلاح كاملاً") },
                            leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                }
                if (showWeaponNoteInEditor) {
                    item {
                        OutlinedTextField(
                            value = weaponNote,
                            onValueChange = { weaponNote = it; validationError = "" },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = canEditPersonnelArming,
                            minLines = 2,
                            maxLines = 3,
                            label = { Text("ملاحظة السلاح") },
                            leadingIcon = { Icon(Icons.Default.Notes, contentDescription = null) }
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canManagePersonnel,
                        minLines = 2,
                        maxLines = 4,
                        label = { Text("ملاحظة") },
                        leadingIcon = { Icon(Icons.Default.Notes, contentDescription = null) }
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { savePersonnelRecord() }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = { requestDismiss() }) { Text("رجوع") } }
    )
    if (validationError.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { validationError = "" },
            title = { Text("بيانات إلزامية") },
            text = {
                Text(
                    validationError,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.error
                )
            },
            confirmButton = {
                TextButton(onClick = { validationError = "" }) { Text("حسناً") }
            }
        )
    }
    if (showUnsavedConfirm) {
        AlertDialog(
            onDismissRequest = { showUnsavedConfirm = false },
            title = { Text("تغييرات غير محفوظة") },
            text = { Text("هل تريد حفظ تعديلات بيانات الفرد قبل الخروج؟") },
            confirmButton = {
                Button(onClick = {
                    showUnsavedConfirm = false
                    savePersonnelRecord()
                }) { Text("حفظ والخروج") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        showUnsavedConfirm = false
                        onDismiss()
                    }) { Text("خروج دون حفظ") }
                    TextButton(onClick = { showUnsavedConfirm = false }) { Text("متابعة التعديل") }
                }
            }
        )
    }
    if (showStatusDatePicker) {
        val pickerState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showStatusDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        statusDate = SimpleDateFormat("yyyy/MM/dd", Locale.US).format(java.util.Date(millis))
                    }
                    showStatusDatePicker = false
                }) { Text("تحديد") }
            },
            dismissButton = { TextButton(onClick = { showStatusDatePicker = false }) { Text("إلغاء") } }
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
private fun PersonnelChoiceField(
    label: String,
    value: String,
    options: List<String>,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onSelect: (String) -> Unit
) {
    var expanded by remember(label, value, options) { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value.ifBlank { "اختر $label" }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("بدون تحديد") },
                onClick = { onSelect(""); expanded = false }
            )
            options.distinct().forEach { option ->
                DropdownMenuItem(text = { Text(option) }, onClick = { onSelect(option); expanded = false })
            }
        }
    }
}

@Composable
private fun PersonnelOutsideRatesDialog(
    records: List<PersonnelRecord>,
    mainUnits: List<String>,
    limits: Map<String, Int>,
    onSaveLimit: (String, Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val values = remember(mainUnits, limits) {
        mutableStateMapOf<String, String>().apply {
            mainUnits.forEach { unit -> this[unit] = limits[unit]?.toString().orEmpty() }
        }
    }
    val total = remember(records) { calculatePersonnelOutsideTotal(records) }
    val rates = remember(records) { calculatePersonnelOutsideRates(records).associateBy { it.mainUnit } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("نسبة الخارج والحدود المسموحة", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "جميع الفروع: ${total.outside} من ${total.total} • ${total.percentage}%",
                    fontWeight = FontWeight.Bold,
                    color = if (total.outside > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                mainUnits.forEach { unit ->
                    val rate = rates[unit]
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(unit, fontWeight = FontWeight.Bold)
                            Text(
                                "الخارج: ${rate?.outside ?: 0} / ${rate?.total ?: 0} • النسبة: ${rate?.percentage ?: 0}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedTextField(
                                    value = values[unit].orEmpty(),
                                    onValueChange = { values[unit] = it.filter(Char::isDigit).take(3) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    label = { Text("الحد المسموح %") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                                Button(
                                    enabled = values[unit].orEmpty().toIntOrNull()?.let { it in 0..100 } == true,
                                    onClick = { onSaveLimit(unit, values[unit]?.toIntOrNull()) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) { Text("حفظ") }
                                if (unit in limits) {
                                    IconButton(onClick = {
                                        values[unit] = ""
                                        onSaveLimit(unit, null)
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "إلغاء الحد", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            limits[unit]?.let { limit ->
                                Text(
                                    "الحد الحالي: $limit% ${if ((rate?.percentage ?: 0) > limit) "— تجاوز مسموح" else "— ضمن الحد"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if ((rate?.percentage ?: 0) > limit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                            } ?: Text(
                                "لم يتم تحديد حد لهذه الوحدة بعد",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (mainUnits.isEmpty()) Text("أضف وحدات رئيسية وسجلات أفراد أولاً.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

@Composable
private fun PersonnelLookupDialog(
    warehouseId: Long,
    options: List<PersonnelLookupOption>,
    onDismiss: () -> Unit,
    onAdd: (Long, String, String) -> Unit,
    usageCount: (PersonnelLookupOption) -> Int,
    onDelete: (PersonnelLookupOption) -> Unit
) {
    var selectedType by remember { mutableStateOf("MAIN_UNIT") }
    var newName by remember { mutableStateOf("") }
    var optionPendingDelete by remember { mutableStateOf<PersonnelLookupOption?>(null) }
    var blockedDeleteMessage by remember { mutableStateOf<String?>(null) }
    val typeOptions = listOf(
        "MAIN_UNIT" to "الوحدة الرئيسية",
        "SUB_UNIT" to "الوحدة الفرعية",
        "PERSON_STATUS" to "حالة الفرد",
        "RANK" to "الرتبة",
        "CLASSIFICATION" to "التصنيف"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إدارة قوائم البشرية") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                PersonnelChoiceField("نوع القائمة", typeOptions.first { it.first == selectedType }.second, typeOptions.map { it.second }) { label ->
                    selectedType = typeOptions.firstOrNull { it.second == label }?.first ?: selectedType
                }
                OutlinedTextField(value = newName, onValueChange = { newName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("اسم الخيار الجديد") })
                Text("الخيارات المسجلة", fontWeight = FontWeight.Bold)
                LazyColumn(modifier = Modifier.height(220.dp)) {
                    items(options.filter { it.optionType == selectedType }, key = { it.id }) { option ->
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(option.name, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                val usedCount = usageCount(option)
                                if (usedCount > 0) {
                                    blockedDeleteMessage = "لا يمكن حذف «${option.name}» لأنه مستخدم في $usedCount سجل فرد. عدّل سجلات الأفراد المرتبطة أولاً."
                                } else {
                                    optionPendingDelete = option
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف ${option.name}", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = newName.isNotBlank(),
                onClick = {
                    onAdd(warehouseId, selectedType, newName.trim())
                    newName = ""
                }
            ) { Text("إضافة خيار") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )

    if (optionPendingDelete != null) {
        val target = optionPendingDelete!!
        AlertDialog(
            onDismissRequest = { optionPendingDelete = null },
            title = { Text("تأكيد حذف خيار") },
            text = { Text("هل تريد حذف الخيار «${target.name}» من القائمة؟") },
            confirmButton = {
                Button(onClick = {
                    onDelete(target)
                    optionPendingDelete = null
                }) { Text("تأكيد الحذف") }
            },
            dismissButton = { TextButton(onClick = { optionPendingDelete = null }) { Text("إلغاء") } }
        )
    }

    blockedDeleteMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { blockedDeleteMessage = null },
            title = { Text("لا يمكن حذف الخيار") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { blockedDeleteMessage = null }) { Text("إغلاق") } }
        )
    }
}

private val personnelReportColumns = linkedMapOf(
    "sequence" to "م",
    "personNumber" to "رقم الفرد",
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

private fun personnelReportValue(person: PersonnelRecord, key: String): String = when (key) {
    "personNumber" -> person.personNumber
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
private fun PersonnelReportDialog(
    records: List<PersonnelRecord>,
    mainUnits: List<String>,
    subUnits: List<String>,
    statuses: List<String>,
    canSaveAllColumns: Boolean,
    canSaveArmingOnly: Boolean,
    showStatusInReports: Boolean = true,
    showNotesInReports: Boolean = true,
    showArmedStatusInReports: Boolean = true,
    showWeaponNumberInReports: Boolean = true,
    showWeaponNoteInReports: Boolean = true,
    onDismiss: () -> Unit,
    onSavePdf: (String, List<String>, List<List<String>>, Boolean, Boolean, Int) -> Unit,
    onSaveCsv: (String, List<String>, List<List<String>>, Int, Boolean, Boolean) -> Unit
) {
    val selectedColumns = remember {
        mutableStateListOf("personNumber", "rank", "personName", "mainUnit", "subUnit", "personStatus", "statusDate", "armedStatus", "weaponNumber", "weaponNote", "notes")
    }
    val selectedMain = remember { mutableStateListOf<String>() }
    val selectedSub = remember { mutableStateListOf<String>() }
    val selectedStatus = remember { mutableStateListOf<String>() }
    val selectedArmed = remember { mutableStateListOf<String>() }
    val pivotColumns = remember { mutableStateListOf<String>() }
    val sortOrders = remember { mutableStateListOf<Pair<String, Boolean>>() }
    var title by remember { mutableStateOf("تقرير أفراد البشرية") }
    var summary by remember { mutableStateOf(false) }
    var landscape by remember { mutableStateOf(true) }
    var totals by remember { mutableStateOf(true) }
    var countTitle by remember { mutableStateOf("العدد") }
    var headerOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    LaunchedEffect(showStatusInReports, showArmedStatusInReports) {
        if (!showStatusInReports) {
            selectedStatus.clear()
            sortOrders.removeAll { it.first == "personStatus" }
        }
        if (!showArmedStatusInReports) {
            selectedArmed.clear()
            sortOrders.removeAll { it.first == "armedStatus" }
        }
    }
    val armedOnly = !canSaveAllColumns && canSaveArmingOnly
    val limitedColumns = listOf("sequence", "personNumber", "rank", "personName", "armedStatus", "weaponNumber", "weaponNote")
    val columns = (if (armedOnly) limitedColumns.filter { it == "sequence" || it in selectedColumns } else selectedColumns.toList())
        .filterNot {
            (it == "personStatus" || it == "statusDate") && !showStatusInReports ||
                it == "notes" && !showNotesInReports ||
                it == "armedStatus" && !showArmedStatusInReports ||
                it == "weaponNumber" && !showWeaponNumberInReports ||
                it == "weaponNote" && !showWeaponNoteInReports
        }
    val pivot = pivotColumns.filter { it in columns }
    val sortedFiltered = remember(records, selectedMain.toList(), selectedSub.toList(), selectedStatus.toList(), selectedArmed.toList(), sortOrders.toList()) {
        sortPersonnelRows(
            records.filter { person ->
                (selectedMain.isEmpty() || person.mainUnit in selectedMain) &&
                    (selectedSub.isEmpty() || person.subUnit in selectedSub) &&
                    (selectedStatus.isEmpty() || person.personStatus in selectedStatus) &&
                    (selectedArmed.isEmpty() || person.armedStatus in selectedArmed)
            },
            sortOrders.toList()
        )
    }
    val reportData = remember(sortedFiltered, columns, pivot, summary, headerOverrides, countTitle) {
        if (!summary) {
            val headers = columns.map { key ->
                headerOverrides[key]?.takeIf { it.isNotBlank() } ?: personnelReportColumns[key].orEmpty()
            }
            val rows = sortedFiltered.mapIndexed { index, person ->
                columns.map { key ->
                    if (key == "sequence") (index + 1).toString() else personnelReportValue(person, key)
                }
            }
            headers to rows
        } else {
            val groupCols = columns.filterNot { it in pivot }
            val pivotValues = pivot.flatMap { key ->
                sortedFiltered.map { personnelReportValue(it, key) }
                    .filter { it.isNotBlank() }.distinct().sorted().map { value -> key to value }
            }
            val groups = if (groupCols.isEmpty()) listOf(emptyList<String>() to sortedFiltered) else {
                sortedFiltered.groupBy { p -> groupCols.map { personnelReportValue(p, it) } }
                    .entries.map { it.key to it.value }
            }
            val headers = groupCols.map { headerOverrides[it]?.ifBlank { null } ?: personnelReportColumns[it].orEmpty() } +
                pivotValues.map { pair -> pair.second } + countTitle
            val rows = groups.map { group ->
                val pivotCounts = pivotValues.map { pair ->
                    group.second.count { personnelReportValue(it, pair.first) == pair.second }.toString()
                }
                group.first + pivotCounts + group.second.size.toString()
            }
            headers to rows
        }
    }

    fun toggle(list: MutableList<String>, value: String) {
        if (value in list) list.remove(value) else list.add(value)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("تقارير البشرية", fontWeight = FontWeight.Bold)
                Text(
                    if (armedOnly) "صلاحية التسليح: يعرض التقرير م، رقم الفرد، الرتبة، الاسم، حالة التسليح، ورقم السلاح فقط"
                    else "معاينة مباشرة وإعداد الأعمدة والفلاتر",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = title, onValueChange = { title = it }, modifier = Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("عنوان التقرير") },
                    leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) }
                )
                Text("الوحدة الرئيسية", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { FilterChip(selected = selectedMain.isEmpty(), onClick = { selectedMain.clear() }, label = { Text("الكل") }) }
                    items(mainUnits) { v -> FilterChip(selected = v in selectedMain, onClick = { toggle(selectedMain, v) }, label = { Text(v, fontSize = 11.sp) }) }
                }
                Text("الوحدة الفرعية", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { FilterChip(selected = selectedSub.isEmpty(), onClick = { selectedSub.clear() }, label = { Text("الكل") }) }
                    items(subUnits) { v -> FilterChip(selected = v in selectedSub, onClick = { toggle(selectedSub, v) }, label = { Text(v, fontSize = 11.sp) }) }
                }
                if (showStatusInReports) {
                    Text("حالة الفرد", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        item { FilterChip(selected = selectedStatus.isEmpty(), onClick = { selectedStatus.clear() }, label = { Text("الكل") }) }
                        items(statuses) { v -> FilterChip(selected = v in selectedStatus, onClick = { toggle(selectedStatus, v) }, label = { Text(v, fontSize = 11.sp) }) }
                    }
                }
                if (showArmedStatusInReports) {
                    Text("حالة التسليح", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        item { FilterChip(selected = selectedArmed.isEmpty(), onClick = { selectedArmed.clear() }, label = { Text("الكل") }) }
                        items(listOf("مسلح", "غير مسلح")) { v -> FilterChip(selected = v in selectedArmed, onClick = { toggle(selectedArmed, v) }, label = { Text(v, fontSize = 11.sp) }) }
                    }
                }
                if (!armedOnly) {
                    Text("نوع التقرير", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = !summary, onClick = { summary = false }, label = { Text("تفصيلي") })
                        FilterChip(selected = summary, onClick = { summary = true }, label = { Text("إجمالي") })
                    }
                }
                Text("الأعمدة", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                if (armedOnly) {
                    Text("حدد الأعمدة التي تريد إظهارها في تقرير التسليح المحدود.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    limitedColumns.filterNot { it == "sequence" }.forEach { key ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = key in selectedColumns, onCheckedChange = { checked ->
                                if (checked) { if (key !in selectedColumns) selectedColumns.add(key) }
                                else selectedColumns.remove(key)
                            })
                            Text(personnelReportColumns[key].orEmpty(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    personnelReportColumns.filterNot { (key, _) ->
                        (key == "personStatus" || key == "statusDate") && !showStatusInReports ||
                            key == "notes" && !showNotesInReports ||
                            key == "armedStatus" && !showArmedStatusInReports ||
                            key == "weaponNumber" && !showWeaponNumberInReports ||
                            key == "weaponNote" && !showWeaponNoteInReports
                    }.forEach { entry ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = entry.key in selectedColumns, onCheckedChange = { checked ->
                                if (checked) selectedColumns.add(entry.key) else selectedColumns.remove(entry.key)
                                pivotColumns.remove(entry.key)
                            })
                            Text(entry.value, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("تعديل عناوين الأعمدة", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    columns.forEach { key ->
                        OutlinedTextField(
                            value = headerOverrides[key] ?: personnelReportColumns[key].orEmpty(),
                            onValueChange = { headerOverrides = headerOverrides + (key to it) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("عنوان " + personnelReportColumns[key].orEmpty()) }
                        )
                    }
                    if (summary) {
                        Text("تحويل الفئات إلى أعمدة", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        listOf("mainUnit", "subUnit", "personStatus", "armedStatus").filter { it in columns }.forEach { key ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = key in pivot, onCheckedChange = { checked ->
                                    if (checked) pivotColumns.add(key) else pivotColumns.remove(key)
                                })
                                Text(personnelReportColumns[key].orEmpty(), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (summary) {
                    OutlinedTextField(
                        value = countTitle, onValueChange = { countTitle = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("عنوان عمود العدد") }
                    )
                }
                Text("الفرز حسب الأعمدة", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(personnelSortColumns.filterNot { col ->
                        (col.key == "personStatus" && !showStatusInReports) ||
                            (col.key == "armedStatus" && !showArmedStatusInReports)
                    }) { col ->
                        val order = sortOrders.firstOrNull { it.first == col.key }
                        val chip = when (order?.second) {
                            true -> col.title + " ↑"
                            false -> col.title + " ↓"
                            null -> col.title
                        }
                        FilterChip(selected = order != null, onClick = {
                            val index = sortOrders.indexOfFirst { it.first == col.key }
                            when {
                                index < 0 -> sortOrders.add(col.key to true)
                                sortOrders[index].second -> sortOrders[index] = col.key to false
                                else -> sortOrders.removeAt(index)
                            }
                        }, label = { Text(chip, fontSize = 11.sp, maxLines = 1) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = landscape, onClick = { landscape = true }, label = { Text("ورقة عرضية") })
                    FilterChip(selected = !landscape, onClick = { landscape = false }, label = { Text("ورقة طولية") })
                    FilterChip(selected = totals, onClick = { totals = !totals }, label = { Text("سطر إجمالي") })
                }
                androidx.compose.material3.HorizontalDivider()
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("معاينة التقرير", fontWeight = FontWeight.Bold)
                    Text(reportData.second.size.toString() + " صف", style = MaterialTheme.typography.labelSmall)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(reportData.first) { h ->
                        Text(h, modifier = Modifier.width(118.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                    }
                }
                reportData.second.take(12).forEachIndexed { index, row ->
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(row) { value -> Text(value.ifBlank { "—" }, modifier = Modifier.width(118.dp), style = MaterialTheme.typography.bodySmall, maxLines = 2) }
                    }
                    if (index < minOf(11, reportData.second.lastIndex)) {
                        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                if (reportData.second.isEmpty()) Text("لا توجد سجلات مطابقة للفلاتر.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (canSaveAllColumns || canSaveArmingOnly) {
                    OutlinedButton(
                        enabled = reportData.first.isNotEmpty(),
                        onClick = { onSaveCsv(title.ifBlank { "تقرير البشرية" }, reportData.first, reportData.second, sortedFiltered.size, summary, totals) }
                    ) {
                        Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Excel")
                    }
                    Button(
                        enabled = reportData.first.isNotEmpty(),
                        onClick = { onSavePdf(title.ifBlank { "تقرير البشرية" }, reportData.first, reportData.second, landscape, totals, sortedFiltered.size) }
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("PDF")
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}
