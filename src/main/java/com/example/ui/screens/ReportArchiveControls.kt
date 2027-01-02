package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.cloud.CloudMonthlyReportReference
import com.example.data.preferences.SavedReportArchive
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.ExcelWorkbookWriter
import com.example.util.ReportGenerator
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private data class ArchiveColumnSpec(
    val id: String,
    val title: String,
    val column: ReportGenerator.ReportColumn,
    val entityName: String? = null
)

/**
 * The first-model monthly inventory report uses a hexadecimal hash as its
 * category key. Exclude those references from this archive UI without
 * deleting the local files or cloud copies.
 */
private fun isFirstModelArchive(
    categoryKey: String,
    displayName: String = "",
    payload: String = ""
): Boolean {
    val normalizedKey = categoryKey.removePrefix("comparison::")
        .trim().uppercase(java.util.Locale.ROOT)
    val isMatrixHash = normalizedKey.matches(Regex("[0-9A-F]{1,8}"))
    val payloadJson = runCatching { JSONObject(payload) }.getOrNull()
    val reportType = payloadJson?.optString("reportType").orEmpty()
    val payloadTitle = listOf(
        payloadJson?.optString("title").orEmpty(),
        payloadJson?.optString("reportTitle").orEmpty(),
        payloadJson?.optString("displayName").orEmpty()
    ).joinToString(" ")
    val names = "$displayName $payloadTitle"
    return isMatrixHash ||
        normalizedKey.contains("MODEL_ONE") ||
        normalizedKey.contains("MATRIX") ||
        reportType.contains("matrix", ignoreCase = true) ||
        names.contains("النموذج الأول", ignoreCase = true) ||
        names.contains("تقرير جرد المخازن", ignoreCase = true)
}

@Composable
internal fun ReportArchiveControls(
    viewModel: InventoryViewModel,
    ownerKey: String,
    reportType: String,
    categoryKey: String,
    categoryName: String,
    reportTitle: String,
    rows: List<ReportGenerator.ReportRowData>,
    selectedColumns: Set<ReportGenerator.ReportColumn>,
    columnOrder: List<ReportGenerator.ReportColumn>,
    entityColumns: List<String> = emptyList(),
    columnEntityValues: Map<ReportGenerator.ReportColumn, List<String>> = emptyMap(),
    snapshotHeaders: List<String>? = null,
    snapshotColumnIds: List<String>? = null,
    snapshotRows: List<List<String>>? = null,
    snapshotRowKeys: List<String>? = null,
    onSaveTemplate: (() -> Unit)? = null,
    onShowSavedTemplates: (() -> Unit)? = null,
    savedTemplateCount: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cloudReferences by viewModel.monthlyReportCloudReferences.collectAsState()
    val cloudBusy by viewModel.monthlyReportCloudBusy.collectAsState()
    val cloudError by viewModel.monthlyReportCloudError.collectAsState()
    val downloadedJson by viewModel.downloadedMonthlyReportJson.collectAsState()
    var localArchives by remember { mutableStateOf<List<SavedReportArchive>>(emptyList()) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showArchivesDialog by remember { mutableStateOf(false) }
    var showOverwriteDialog by remember { mutableStateOf(false) }
    var showComparePicker by remember { mutableStateOf(false) }
    var showCompareColumns by remember { mutableStateOf(false) }
    var showCompareResult by remember { mutableStateOf(false) }
    var showArchivePreview by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showArchiveColumnSettings by remember { mutableStateOf(false) }
    var showUploadOverwriteDialog by remember { mutableStateOf(false) }
    var pendingUploadArchive by remember { mutableStateOf<SavedReportArchive?>(null) }
    var archiveTab by remember { mutableStateOf(0) }
    var archiveCategoryFilter by remember { mutableStateOf("ALL") }
    var archiveName by remember { mutableStateOf("") }
    var archiveMonth by remember { mutableStateOf(java.text.SimpleDateFormat("M", java.util.Locale.ROOT).format(java.util.Date()).toIntOrNull() ?: 1) }
    var archiveYear by remember { mutableStateOf(java.text.SimpleDateFormat("yyyy", java.util.Locale.ROOT).format(java.util.Date()).toIntOrNull() ?: 2027) }
    var monthMenuExpanded by remember { mutableStateOf(false) }
    var yearMenuExpanded by remember { mutableStateOf(false) }
    var storageMode by remember { mutableStateOf("LOCAL") }
    var pendingPayload by remember { mutableStateOf("") }
    var previewTitle by remember { mutableStateOf("") }
    var pendingPageOrientation by remember { mutableStateOf("LANDSCAPE") }
    var pendingCompareCategoryKey by remember { mutableStateOf("") }
    var pendingArchiveColumnHeaders by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingArchiveColumnIds by remember { mutableStateOf<List<String>>(emptyList()) }
    val pendingArchiveColumnOrder = remember { androidx.compose.runtime.mutableStateListOf<Int>() }
    val pendingArchiveSelectedColumns = remember { androidx.compose.runtime.mutableStateListOf<Int>() }
    var pendingCategoryKey by remember { mutableStateOf(categoryKey) }
    var pendingCategoryName by remember { mutableStateOf(categoryName) }
    var pendingIsComparison by remember { mutableStateOf(false) }
    var pendingLocalId by remember { mutableStateOf("") }
    var pendingRenameLocal by remember { mutableStateOf<SavedReportArchive?>(null) }
    var pendingRenameCloud by remember { mutableStateOf<CloudMonthlyReportReference?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var pendingDeleteLocal by remember { mutableStateOf<SavedReportArchive?>(null) }
    var pendingDeleteCloud by remember { mutableStateOf<CloudMonthlyReportReference?>(null) }
    var pendingCompareOld by remember { mutableStateOf<String?>(null) }
    var pendingCompareNew by remember { mutableStateOf<String?>(null) }
    var compareColumnIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var comparisonArchive by remember { mutableStateOf<SavedReportArchive?>(null) }
    var pendingCloudAction by remember { mutableStateOf<Pair<CloudMonthlyReportReference, String>?>(null) }

    fun refreshLocal() {
        scope.launch {
            localArchives = runCatching {
                viewModel.getSavedReportArchives(ownerKey, reportType)
            }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(ownerKey, reportType) {
        localArchives = runCatching { viewModel.getSavedReportArchives(ownerKey, reportType) }
            .getOrDefault(emptyList())
    }

    LaunchedEffect(showArchivesDialog) {
        if (showArchivesDialog) {
            refreshLocal()
            viewModel.refreshMonthlyReportReferences(context)
        }
    }

    fun currentSnapshotPayload(): String {
        if (snapshotHeaders != null && snapshotRows != null) {
            require(snapshotHeaders.isNotEmpty()) { "لا توجد أعمدة لحفظ التقرير" }
            val allColumnIds = snapshotColumnIds?.takeIf { it.size == snapshotHeaders.size }
                ?: snapshotHeaders.indices.map { "column:$it" }
            val visibleSnapshotIndices = snapshotHeaders.indices.toList()
            val columnIds = allColumnIds
            val rowKeys = JSONArray()
            val savedRows = JSONArray()
            val occurrenceByKey = mutableMapOf<String, Int>()
            snapshotRows.forEachIndexed { rowIndex, row ->
                if (row.firstOrNull()?.trim()?.startsWith("الإجمالي") == true) return@forEachIndexed
                val suppliedKey = snapshotRowKeys?.getOrNull(rowIndex)?.trim().orEmpty()
                val baseKey = suppliedKey.ifBlank {
                    "snapshot:${row.getOrNull(0).orEmpty()}|${row.getOrNull(1).orEmpty()}"
                }
                val occurrence = occurrenceByKey.getOrDefault(baseKey, 0)
                occurrenceByKey[baseKey] = occurrence + 1
                rowKeys.put("$baseKey#$occurrence")
                savedRows.put(JSONArray().apply {
                    snapshotHeaders.indices.forEach { columnIndex ->
                        put(row.getOrNull(columnIndex).orEmpty())
                    }
                })
            }
            return JSONObject().apply {
                put("schemaVersion", 1)
                put("title", reportTitle)
                put("categoryKey", categoryKey)
                put("categoryName", categoryName)
                put("columns", JSONArray().apply { columnIds.forEach { put(it) } })
                put("headers", JSONArray().apply { snapshotHeaders.forEach { put(it) } })
                put("rows", savedRows)
                put("rowKeys", rowKeys)
                put("createdAt", System.currentTimeMillis())
            }.toString()
        }
        val ordered = columnOrder.filter { it in selectedColumns }
        val specs = mutableListOf<ArchiveColumnSpec>()
        ordered.forEach { column ->
            val expanded = when (column) {
                ReportGenerator.ReportColumn.BENEFICIARY -> entityColumns
                else -> columnEntityValues[column].orEmpty()
            }
            if (expanded.isNotEmpty()) {
                expanded.forEach { entity ->
                    specs.add(ArchiveColumnSpec("${column.id}::${entity}", entity, column, entity))
                }
            } else {
                specs.add(ArchiveColumnSpec(column.id, column.titleAr, column))
            }
        }
        if (entityColumns.isNotEmpty() && ReportGenerator.ReportColumn.BENEFICIARY !in ordered) {
            entityColumns.forEach { entity ->
                specs.add(ArchiveColumnSpec("beneficiary::${entity}", entity, ReportGenerator.ReportColumn.BENEFICIARY, entity))
            }
        }
        val sourceRows = rows.filterNot { it.isTotalRow }
        val occurrenceByKey = mutableMapOf<String, Int>()
        val rowKeys = JSONArray()
        val savedRows = JSONArray()
        sourceRows.forEachIndexed { rowIndex, row ->
            val baseKey = row.comparisonKey.trim().ifBlank {
                "fallback:${row.itemName}|${row.warehouseName}|${row.subUnit}|${row.voucherNumber}"
            }
            val occurrence = occurrenceByKey.getOrDefault(baseKey, 0)
            occurrenceByKey[baseKey] = occurrence + 1
            rowKeys.put("$baseKey#$occurrence")
            savedRows.put(JSONArray().apply {
                specs.forEach { spec ->
                    put(
                        spec.entityName?.let {
                            ReportGenerator.reportDimensionCellText(row, spec.column, it)
                        } ?: ReportGenerator.reportCellText(row, spec.column, rowIndex)
                    )
                }
            })
        }
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("title", reportTitle)
            put("categoryKey", categoryKey)
            put("categoryName", categoryName)
            put("columns", JSONArray().apply { specs.forEach { put(it.id) } })
            put("headers", JSONArray().apply { specs.forEach { put(it.title) } })
            put("rows", savedRows)
            put("rowKeys", rowKeys)
            put("createdAt", System.currentTimeMillis())
        }.toString()
    }

    fun rowsFromPayload(payload: String): List<List<String>> {
        val json = JSONObject(payload)
        val array = json.optJSONArray("rows") ?: JSONArray()
        return (0 until array.length()).map { rowIndex ->
            val row = array.optJSONArray(rowIndex) ?: JSONArray()
            (0 until row.length()).map { row.optString(it) }
        }
    }

    fun stringsFromJson(json: JSONObject, key: String): List<String> {
        val array = json.optJSONArray(key) ?: JSONArray()
        return (0 until array.length()).map { array.optString(it) }
    }

    fun orientationForPayload(payload: String): String =
        runCatching { JSONObject(payload).optString("pageOrientation", "LANDSCAPE").uppercase() }
            .getOrDefault("LANDSCAPE")
            .let { if (it == "PORTRAIT") "PORTRAIT" else "LANDSCAPE" }

    fun previewArchive(payload: String, title: String) {
        pendingPayload = payload
        previewTitle = title
        pendingPageOrientation = orientationForPayload(payload)
        showArchivePreview = true
    }

    fun payloadWithSelectedOrientation(): String =
        runCatching { JSONObject(pendingPayload).put("pageOrientation", pendingPageOrientation).toString() }
            .getOrDefault(pendingPayload)

    fun exportArchive(payload: String, title: String, pdf: Boolean) {
        runCatching {
            val json = JSONObject(payload)
            val headers = stringsFromJson(json, "headers")
            val rows = rowsFromPayload(payload)
            val orientation = orientationForPayload(payload)
            val file = if (pdf) {
                ReportGenerator.generateSnapshotPdf(
                    context = context,
                    title = title,
                    headers = headers,
                    rows = rows,
                    pageOrientation = if (orientation == "PORTRAIT")
                        ReportGenerator.PageOrientation.PORTRAIT
                    else ReportGenerator.PageOrientation.LANDSCAPE
                )
            } else {
                ExcelWorkbookWriter.create(
                    context = context,
                    title = title,
                    headers = headers,
                    rows = rows,
                    pageOrientation = orientation.lowercase()
                )
            }
            ReportGenerator.shareFile(
                context,
                file,
                if (pdf) "application/pdf" else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                if (pdf) "حفظ أو مشاركة التقرير PDF" else "حفظ أو مشاركة التقرير Excel"
            )
        }.onFailure {
            Toast.makeText(context, it.localizedMessage ?: "تعذر تصدير التقرير", Toast.LENGTH_LONG).show()
        }
    }

    fun openArchiveColumnSettings() {
        val json = runCatching { JSONObject(pendingPayload) }.getOrNull()
        val headers = json?.let { stringsFromJson(it, "headers") }.orEmpty()
        if (headers.isEmpty()) {
            Toast.makeText(context, "لا توجد أعمدة قابلة للتعديل في هذا التقرير", Toast.LENGTH_SHORT).show()
            return
        }
        val ids = json?.let { stringsFromJson(it, "columns") }.orEmpty()
        pendingArchiveColumnHeaders = headers
        pendingArchiveColumnIds = if (ids.size == headers.size) ids else headers.indices.map { "column:$it" }
        pendingArchiveColumnOrder.clear()
        pendingArchiveColumnOrder.addAll(headers.indices)
        pendingArchiveSelectedColumns.clear()
        pendingArchiveSelectedColumns.addAll(headers.indices)
        showArchiveColumnSettings = true
    }

    fun applyArchiveColumnSettings() {
        val selectedIndices = pendingArchiveColumnOrder.filter { it in pendingArchiveSelectedColumns }
        if (selectedIndices.isEmpty()) {
            Toast.makeText(context, "اختر عموداً واحداً على الأقل", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val json = JSONObject(pendingPayload)
            val oldHeaders = stringsFromJson(json, "headers")
            val oldColumns = stringsFromJson(json, "columns")
            val oldRows = rowsFromPayload(pendingPayload)
            val newRows = JSONArray().apply {
                oldRows.forEach { row ->
                    put(JSONArray().apply {
                        selectedIndices.forEach { index -> put(row.getOrElse(index) { "" }) }
                    })
                }
            }
            json.put("headers", JSONArray().apply { selectedIndices.forEach { put(oldHeaders[it]) } })
            json.put("columns", JSONArray().apply { selectedIndices.forEach { put(oldColumns.getOrElse(it) { "column:$it" }) } })
            json.put("rows", newRows)
            pendingPayload = json.toString()
        }.onSuccess {
            showArchiveColumnSettings = false
            Toast.makeText(context, "تم تطبيق إعدادات الأعمدة على التقرير", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, it.localizedMessage ?: "تعذر تطبيق إعدادات الأعمدة", Toast.LENGTH_LONG).show()
        }
    }

    fun beginSave(payload: String, name: String, key: String, label: String, comparison: Boolean) {
        pendingPayload = payload
        previewTitle = name
        pendingPageOrientation = orientationForPayload(payload)
        archiveName = name
        pendingCategoryKey = key
        pendingCategoryName = label
        pendingIsComparison = comparison
        pendingLocalId = ""
        archiveMonth = java.text.SimpleDateFormat("M", java.util.Locale.ROOT).format(java.util.Date()).toIntOrNull() ?: 1
        archiveYear = java.text.SimpleDateFormat("yyyy", java.util.Locale.ROOT).format(java.util.Date()).toIntOrNull() ?: 2027
        storageMode = "LOCAL"
        showSaveDialog = true
        // Start refreshing cloud references before the user chooses cloud storage,
        // so the overwrite check sees the latest Google Drive entries.
        viewModel.refreshMonthlyReportReferences(context)
    }

    fun savePendingArchive() {
        pendingPayload = payloadWithSelectedOrientation()
        val cleanName = archiveName.trim().take(120)
        if (cleanName.isBlank()) {
            Toast.makeText(context, "أدخل اسماً للتقرير", Toast.LENGTH_SHORT).show()
            return
        }
        val localDuplicate = localArchives.firstOrNull {
            it.categoryKey.equals(pendingCategoryKey, true) &&
                it.month == archiveMonth && it.year == archiveYear &&
                it.isComparison == pendingIsComparison && it.name.equals(cleanName, true)
        }
        val cloudDuplicate = cloudReferences.firstOrNull {
            it.categoryKey.equals(pendingCategoryKey, true) &&
                it.month == archiveMonth && it.year == archiveYear && it.name.equals(cleanName, true)
        }
        val mustConfirm = (storageMode != "CLOUD" && localDuplicate != null) ||
            (storageMode != "LOCAL" && cloudDuplicate != null)
        if (mustConfirm) {
            showOverwriteDialog = true
            return
        }
        scope.launch {
            val archive = SavedReportArchive(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                categoryKey = pendingCategoryKey,
                month = archiveMonth,
                year = archiveYear,
                payload = pendingPayload,
                updatedAt = System.currentTimeMillis(),
                isComparison = pendingIsComparison
            )
            if (storageMode == "LOCAL" || storageMode == "BOTH") {
                runCatching { viewModel.saveReportArchive(ownerKey, reportType, archive) }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "تعذر حفظ التقرير محلياً", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                refreshLocal()
            }
            if (storageMode == "CLOUD" || storageMode == "BOTH") {
                viewModel.uploadMonthlyReportReference(
                    context,
                    cleanName,
                    pendingCategoryName,
                    pendingCategoryKey,
                    archiveMonth,
                    archiveYear,
                    pendingPayload
                )
            }
            showSaveDialog = false
            if (pendingIsComparison) showCompareResult = false
            Toast.makeText(
                context,
                if (storageMode == "BOTH") "تم حفظ التقرير محلياً وبدأ رفعه سحابياً"
                else if (storageMode == "CLOUD") "بدأ رفع التقرير إلى Google Drive"
                else "تم حفظ التقرير محلياً",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun confirmSaveAndReplace() {
        pendingPayload = payloadWithSelectedOrientation()
        scope.launch {
            val cleanName = archiveName.trim().take(120)
            val localDuplicate = localArchives.firstOrNull {
                it.categoryKey.equals(pendingCategoryKey, true) &&
                    it.month == archiveMonth && it.year == archiveYear &&
                    it.isComparison == pendingIsComparison && it.name.equals(cleanName, true)
            }
            val archive = SavedReportArchive(
                id = localDuplicate?.id ?: UUID.randomUUID().toString(),
                name = cleanName,
                categoryKey = pendingCategoryKey,
                month = archiveMonth,
                year = archiveYear,
                payload = pendingPayload,
                updatedAt = System.currentTimeMillis(),
                isComparison = pendingIsComparison
            )
            if (storageMode == "LOCAL" || storageMode == "BOTH") {
                runCatching { viewModel.saveReportArchive(ownerKey, reportType, archive) }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "تعذر حفظ التقرير محلياً", Toast.LENGTH_LONG).show()
                        showOverwriteDialog = false
                        return@launch
                    }
                refreshLocal()
            }
            if (storageMode == "CLOUD" || storageMode == "BOTH") {
                viewModel.uploadMonthlyReportReference(
                    context,
                    cleanName,
                    pendingCategoryName,
                    pendingCategoryKey,
                    archiveMonth,
                    archiveYear,
                    pendingPayload
                )
            }
            showOverwriteDialog = false
            showSaveDialog = false
            if (pendingIsComparison) showCompareResult = false
            Toast.makeText(context, "تم تأكيد استبدال النسخة المحددة وبدأ الحفظ", Toast.LENGTH_LONG).show()
        }
    }

    fun startCloudAction(item: CloudMonthlyReportReference, action: String) {
        if (action == "LOCAL") {
            val alreadyDownloaded = localArchives.any { local ->
                local.categoryKey.equals(item.categoryKey, ignoreCase = true) &&
                    local.month == item.month && local.year == item.year &&
                    local.name.equals(item.name, ignoreCase = true) &&
                    local.isComparison == item.categoryKey.startsWith("comparison::")
            }
            if (alreadyDownloaded) {
                Toast.makeText(context, "هذا التقرير موجود محلياً بالفعل؛ لم يتم تنزيل نسخة مكررة.", Toast.LENGTH_LONG).show()
                return
            }
            Toast.makeText(context, "جارٍ تنزيل التقرير وحفظه محلياً…", Toast.LENGTH_SHORT).show()
        }
        pendingCloudAction = item to action
        viewModel.clearDownloadedMonthlyReportJson()
        viewModel.downloadMonthlyReportReference(context, item)
    }

    LaunchedEffect(cloudBusy, pendingCloudAction, cloudError) {
        if (!cloudBusy && pendingCloudAction != null && !cloudError.isNullOrBlank()) {
            pendingCloudAction = null
        }
    }

    LaunchedEffect(downloadedJson, pendingCloudAction) {
        val pending = pendingCloudAction
        val payload = downloadedJson
        if (pending != null && !payload.isNullOrBlank()) {
            val (item, action) = pending
            when (action) {
                "PDF" -> exportArchive(payload, item.name, true)
                "EXCEL" -> exportArchive(payload, item.name, false)
                "PREVIEW" -> previewArchive(payload, item.name)
                "LOCAL" -> {
                    val local = SavedReportArchive(
                        id = UUID.randomUUID().toString(),
                        name = item.name,
                        categoryKey = item.categoryKey,
                        month = item.month,
                        year = item.year,
                        payload = payload,
                        updatedAt = System.currentTimeMillis(),
                        isComparison = item.categoryKey.startsWith("comparison::")
                    )
                    scope.launch {
                        runCatching { viewModel.saveReportArchive(ownerKey, reportType, local) }
                            .onSuccess {
                                refreshLocal()
                                Toast.makeText(context, "تم تنزيل التقرير السحابي وحفظ نسخة محلية منه", Toast.LENGTH_LONG).show()
                            }
                            .onFailure {
                                Toast.makeText(context, it.localizedMessage ?: "تعذر حفظ النسخة المحلية", Toast.LENGTH_LONG).show()
                            }
                    }
                }
            }
            pendingCloudAction = null
            viewModel.clearDownloadedMonthlyReportJson()
        }
    }

    val monthNames = listOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر")
    fun localCategoryName(item: SavedReportArchive): String =
        runCatching { JSONObject(item.payload).optString("categoryName") }.getOrDefault("")
    val cloudReports = cloudReferences.filterNot {
        it.categoryKey.startsWith("comparison::") ||
            isFirstModelArchive(it.categoryKey, it.category)
    }
    val cloudComparisons = cloudReferences.filter {
        it.categoryKey.startsWith("comparison::") &&
            !isFirstModelArchive(it.categoryKey, it.category)
    }
    val ordinaryLocal = localArchives.filterNot {
        it.isComparison || isFirstModelArchive(it.categoryKey, localCategoryName(it), it.payload)
    }
    val localComparisons = localArchives.filter {
        it.isComparison && !isFirstModelArchive(it.categoryKey, localCategoryName(it), it.payload)
    }

    fun baseCategoryKey(key: String): String = key.removePrefix("comparison::").trim().uppercase(java.util.Locale.ROOT)
    fun categoryGroupKey(key: String, preferredName: String = ""): String {
        val normalized = baseCategoryKey(key)
        val isMatrixCategoryHash = normalized.matches(Regex("[0-9A-F]{1,8}"))
        return if (normalized.contains("MODEL_ONE") || normalized.contains("MATRIX") ||
            isMatrixCategoryHash || preferredName.contains("النموذج الأول", ignoreCase = true)
        ) "MODEL_ONE" else normalized
    }
    fun archiveCategoryLabel(key: String, preferredName: String = ""): String {
        val normalized = baseCategoryKey(key)
        return when {
            normalized.contains("MODEL_ONE") || normalized.contains("MATRIX") || normalized.matches(Regex("[0-9A-F]{1,8}")) -> "النموذج الأول"
            normalized == "ALL_STOCK" -> "المخزون العام"
            normalized == "IN_STOCK" -> "المخزون الموجود"
            normalized == "OUT_OF_STOCK" -> "المخزون المنتهي"
            normalized == "LOW_STOCK" -> "الأصناف التي تحتاج إعادة طلب"
            normalized == "EXCLUDED_STOCK" -> "المستبعدات"
            normalized == "DELETED_ITEMS" -> "المحذوفات"
            normalized == "DELETED_EXCLUDED" -> "المحذوف من المستبعدات"
            normalized == "INWARD" -> "أوامر الوارد"
            normalized == "DISBURSEMENT" -> "المنصرف للجهات"
            normalized == "ITEM_FLOW" -> "حركة الأصناف"
            normalized == "AMMUNITION" -> "كشف الذخائر"
            normalized == "FUEL_REQUIRED" -> "حساب وقود الآليات"
            normalized == "PERSONNEL" -> "تقارير البشرية"
            preferredName.isNotBlank() && !Regex("[A-Za-z]{3,}").containsMatchIn(preferredName) -> preferredName
            else -> "تقارير أخرى"
        }
    }
    val activeCategoryCounts = when (archiveTab) {
        0 -> ordinaryLocal.groupingBy { categoryGroupKey(it.categoryKey, localCategoryName(it)) }.eachCount()
        1 -> cloudReports.groupingBy { categoryGroupKey(it.categoryKey, it.category) }.eachCount()
        else -> (localComparisons.map { categoryGroupKey(it.categoryKey, localCategoryName(it)) } +
            cloudComparisons.map { categoryGroupKey(it.categoryKey, it.category) }).groupingBy { it }.eachCount()
    }
    val activeCategoryKeys = activeCategoryCounts.keys.sortedBy { archiveCategoryLabel(it) }
    LaunchedEffect(archiveTab, activeCategoryKeys) {
        if (archiveCategoryFilter != "ALL" && archiveCategoryFilter !in activeCategoryKeys) {
            archiveCategoryFilter = "ALL"
        }
    }
    val filteredOrdinaryLocal = ordinaryLocal.filter { archiveCategoryFilter == "ALL" || categoryGroupKey(it.categoryKey, localCategoryName(it)) == archiveCategoryFilter }
    val filteredCloudReports = cloudReports.filter { archiveCategoryFilter == "ALL" || categoryGroupKey(it.categoryKey, it.category) == archiveCategoryFilter }
    val filteredLocalComparisons = localComparisons.filter { archiveCategoryFilter == "ALL" || categoryGroupKey(it.categoryKey, localCategoryName(it)) == archiveCategoryFilter }
    val filteredCloudComparisons = cloudComparisons.filter { archiveCategoryFilter == "ALL" || categoryGroupKey(it.categoryKey, it.category) == archiveCategoryFilter }

    fun performArchiveCloudUpload(item: SavedReportArchive) {
        val reportCategory = localCategoryName(item).ifBlank { archiveCategoryLabel(item.categoryKey) }
        val normalizedPayload = runCatching {
            JSONObject(item.payload).put("pageOrientation", orientationForPayload(item.payload)).toString()
        }.getOrDefault(item.payload)
        viewModel.uploadMonthlyReportReference(
            context = context,
            reportName = item.name,
            category = reportCategory,
            categoryKey = item.categoryKey,
            month = item.month,
            year = item.year,
            reportJson = normalizedPayload
        )
        Toast.makeText(context, "بدأ رفع التقرير إلى Google Drive…", Toast.LENGTH_LONG).show()
    }

    fun startArchiveCloudUpload(item: SavedReportArchive) {
        val duplicate = cloudReferences.firstOrNull {
            it.categoryKey.equals(item.categoryKey, ignoreCase = true) &&
                it.month == item.month && it.year == item.year
        }
        if (duplicate != null) {
            pendingUploadArchive = item
            showUploadOverwriteDialog = true
        } else {
            performArchiveCloudUpload(item)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = { beginSave(currentSnapshotPayload(), reportTitle, categoryKey, categoryName, false) }
            ) { Text("حفظ التقرير") }
            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = {
                    showArchivesDialog = true
                    viewModel.refreshMonthlyReportReferences(context)
                    refreshLocal()
                }
            ) { Text("التقارير المحفوظة") }
        }
        if (onSaveTemplate != null && onShowSavedTemplates != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(modifier = Modifier.weight(1f), onClick = onSaveTemplate) {
                    Text("حفظ طريقة التقرير")
                }
                OutlinedButton(modifier = Modifier.weight(1f), onClick = onShowSavedTemplates) {
                    Text("الطرق المحفوظة ($savedTemplateCount)")
                }
            }
        }
        if (cloudBusy) {
            Text("جاري مزامنة قائمة التقارير السحابية…", style = MaterialTheme.typography.labelSmall)
        }
        cloudError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
    }

    if (showSaveDialog && !showArchivePreview) {
        AlertDialog(
            onDismissRequest = { if (!cloudBusy) showSaveDialog = false },
            title = { Text(if (pendingIsComparison) "حفظ جدول المقارنة" else "حفظ التقرير") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = archiveName,
                        onValueChange = { archiveName = it },
                        label = { Text("اسم التقرير") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = { openArchiveColumnSettings() }, modifier = Modifier.fillMaxWidth()) {
                        Text("إعداد إظهار الأعمدة وترتيبها")
                    }
                    Text("اتجاه ورقة التقرير", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilterChip(
                            selected = pendingPageOrientation == "PORTRAIT",
                            onClick = { pendingPageOrientation = "PORTRAIT" },
                            label = { Text("ورقة طولية") }
                        )
                        FilterChip(
                            selected = pendingPageOrientation == "LANDSCAPE",
                            onClick = { pendingPageOrientation = "LANDSCAPE" },
                            label = { Text("ورقة عرضية") }
                        )
                    }
                    OutlinedButton(
                        onClick = { showArchivePreview = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("معاينة التقرير") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("الشهر", style = MaterialTheme.typography.labelSmall)
                            OutlinedButton(onClick = { monthMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(monthNames.getOrElse(archiveMonth - 1) { "الشهر" })
                            }
                            DropdownMenu(expanded = monthMenuExpanded, onDismissRequest = { monthMenuExpanded = false }) {
                                monthNames.forEachIndexed { index, month ->
                                    DropdownMenuItem(text = { Text(month) }, onClick = { archiveMonth = index + 1; monthMenuExpanded = false })
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("السنة", style = MaterialTheme.typography.labelSmall)
                            OutlinedButton(onClick = { yearMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(archiveYear.toString())
                            }
                            DropdownMenu(expanded = yearMenuExpanded, onDismissRequest = { yearMenuExpanded = false }) {
                                (java.time.Year.now().value - 15..java.time.Year.now().value + 5).reversed().forEach { year ->
                                    DropdownMenuItem(text = { Text(year.toString()) }, onClick = { archiveYear = year; yearMenuExpanded = false })
                                }
                            }
                        }
                    }
                    Text("مكان الحفظ", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                        FilterChip(selected = storageMode == "LOCAL", onClick = { storageMode = "LOCAL" }, label = { Text("محلي") })
                        FilterChip(
                            selected = storageMode == "CLOUD",
                            onClick = {
                                storageMode = "CLOUD"
                                viewModel.refreshMonthlyReportReferences(context)
                            },
                            label = { Text("سحابي") }
                        )
                        FilterChip(
                            selected = storageMode == "BOTH",
                            onClick = {
                                storageMode = "BOTH"
                                viewModel.refreshMonthlyReportReferences(context)
                            },
                            label = { Text("كلاهما") }
                        )
                    }
                    Text(
                        "يُحفظ محتوى التقرير كما هو في تاريخ الحفظ، ولا تتغير النسخة التاريخية عند تعديل المخزون لاحقاً.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (storageMode != "LOCAL") {
                        Text("يلزم ربط حساب Google ومنح صلاحية النسخ الاحتياطي السحابي.", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { savePendingArchive() }, enabled = !cloudBusy) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showSaveDialog = false }, enabled = !cloudBusy) { Text("إلغاء") } }
        )
    }

    if (showArchiveColumnSettings) {
        AlertDialog(
            onDismissRequest = { showArchiveColumnSettings = false },
            title = { Text("إعداد أعمدة التقرير وترتيبها") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("حدد الأعمدة التي تريد حفظها، واستخدم السهمين لتغيير ترتيبها.")
                    pendingArchiveColumnOrder.forEachIndexed { index, columnIndex ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Checkbox(
                                checked = columnIndex in pendingArchiveSelectedColumns,
                                onCheckedChange = { checked ->
                                    if (checked && columnIndex !in pendingArchiveSelectedColumns) pendingArchiveSelectedColumns.add(columnIndex)
                                    else if (!checked && pendingArchiveSelectedColumns.size > 1) pendingArchiveSelectedColumns.remove(columnIndex)
                                }
                            )
                            Text(
                                pendingArchiveColumnHeaders.getOrElse(columnIndex) { "عمود ${columnIndex + 1}" },
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            TextButton(
                                enabled = index > 0,
                                onClick = {
                                    val moved = pendingArchiveColumnOrder.removeAt(index)
                                    pendingArchiveColumnOrder.add(index - 1, moved)
                                }
                            ) { Text("↑") }
                            TextButton(
                                enabled = index < pendingArchiveColumnOrder.lastIndex,
                                onClick = {
                                    val moved = pendingArchiveColumnOrder.removeAt(index)
                                    pendingArchiveColumnOrder.add(index + 1, moved)
                                }
                            ) { Text("↓") }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { applyArchiveColumnSettings() }) { Text("تطبيق") } },
            dismissButton = { TextButton(onClick = { showArchiveColumnSettings = false }) { Text("إلغاء") } }
        )
    }

    if (showUploadOverwriteDialog) {
        AlertDialog(
            onDismissRequest = {
                showUploadOverwriteDialog = false
                pendingUploadArchive = null
            },
            title = { Text("تأكيد استبدال التقرير السحابي") },
            text = { Text("يوجد تقرير محفوظ سحابياً من الفئة نفسها. هل تريد رفع هذه النسخة واستبدال التقرير السحابي الموجود؟") },
            confirmButton = {
                Button(onClick = {
                    pendingUploadArchive?.let(::performArchiveCloudUpload)
                    pendingUploadArchive = null
                    showUploadOverwriteDialog = false
                }) { Text("استبدال ورفع") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showUploadOverwriteDialog = false
                    pendingUploadArchive = null
                }) { Text("إلغاء") }
            }
        )
    }

    if (showOverwriteDialog) {
        AlertDialog(
            onDismissRequest = { showOverwriteDialog = false },
            title = { Text("تأكيد استبدال التقرير") },
            text = { Text("يوجد تقرير بالاسم والشهر والسنة المحددة. هل تريد استبدال النسخة المحفوظة؟") },
            confirmButton = { Button(onClick = { confirmSaveAndReplace() }) { Text("استبدال") } },
            dismissButton = { TextButton(onClick = { showOverwriteDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showArchivesDialog) {
        AlertDialog(
            onDismissRequest = { showArchivesDialog = false },
            title = { Text("التقارير المحفوظة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TabRow(selectedTabIndex = archiveTab) {
                        Tab(selected = archiveTab == 0, onClick = { archiveTab = 0; archiveCategoryFilter = "ALL" }, text = { Text("المراجع المحلية") })
                        Tab(selected = archiveTab == 1, onClick = { archiveTab = 1; archiveCategoryFilter = "ALL" }, text = { Text("Google Drive") })
                        Tab(selected = archiveTab == 2, onClick = { archiveTab = 2; archiveCategoryFilter = "ALL" }, text = { Text("المقارنات المحفوظة") })
                    }
                    if (activeCategoryKeys.isNotEmpty()) {
                        val selectedCategoryTab = if (archiveCategoryFilter == "ALL") 0
                            else (activeCategoryKeys.indexOf(archiveCategoryFilter) + 1).coerceAtLeast(0)
                        ScrollableTabRow(selectedTabIndex = selectedCategoryTab, edgePadding = 0.dp) {
                            Tab(
                                selected = archiveCategoryFilter == "ALL",
                                onClick = { archiveCategoryFilter = "ALL" },
                                text = { Text("الكل (${activeCategoryCounts.values.sum()})", maxLines = 1) }
                            )
                            activeCategoryKeys.forEach { key ->
                                Tab(
                                    selected = archiveCategoryFilter == key,
                                    onClick = { archiveCategoryFilter = key },
                                    text = { Text("${archiveCategoryLabel(key)} (${activeCategoryCounts[key] ?: 0})", maxLines = 1) }
                                )
                            }
                        }
                    }
                    when (archiveTab) {
                        0 -> {
                            if (ordinaryLocal.isEmpty()) Text("لا توجد تقارير محفوظة محلياً.")
                            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                                items(filteredOrdinaryLocal, key = { it.id }) { item ->
                                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                        Text(item.name, fontWeight = FontWeight.Bold)
                                        Text("${monthNames.getOrElse(item.month - 1) { item.month.toString() }} ${item.year} • ${archiveCategoryLabel(item.categoryKey, localCategoryName(item))}", style = MaterialTheme.typography.labelSmall)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(onClick = { previewArchive(item.payload, item.name) }) {
                                                Icon(Icons.Default.Visibility, contentDescription = "معاينة التقرير")
                                            }
                                            IconButton(onClick = { exportArchive(item.payload, item.name, true) }) {
                                                Icon(Icons.Default.PictureAsPdf, contentDescription = "تصدير PDF")
                                            }
                                            IconButton(onClick = { exportArchive(item.payload, item.name, false) }) {
                                                Icon(Icons.Default.TableChart, contentDescription = "تصدير Excel")
                                            }
                                            IconButton(onClick = {
                                                pendingCompareOld = item.id
                                                pendingCompareNew = null
                                                pendingCompareCategoryKey = item.categoryKey
                                                showComparePicker = true
                                            }) {
                                                Icon(Icons.Default.CompareArrows, contentDescription = "مقارنة التقرير")
                                            }
                                            IconButton(onClick = { startArchiveCloudUpload(item) }) {
                                                Icon(Icons.Default.CloudUpload, contentDescription = "حفظ التقرير سحابياً")
                                            }
                                            IconButton(onClick = {
                                                pendingRenameLocal = item
                                                pendingRenameCloud = null
                                                renameValue = item.name
                                                showRenameDialog = true
                                            }) {
                                                Icon(Icons.Default.Edit, contentDescription = "إعادة تسمية التقرير")
                                            }
                                            IconButton(onClick = {
                                                pendingDeleteLocal = item
                                                pendingDeleteCloud = null
                                                showDeleteDialog = true
                                            }) {
                                                Icon(Icons.Default.Delete, contentDescription = "حذف التقرير")
                                            }
                                        }
                                    }
                androidx.compose.material3.HorizontalDivider()
                                }
                            }
                        }
                        1 -> {
                            if (cloudReports.isEmpty()) Text("لا توجد تقارير سحابية محفوظة أو لم تكتمل المزامنة بعد.")
                            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                                items(filteredCloudReports, key = { it.id }) { item ->
                                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                        Text(item.name, fontWeight = FontWeight.Bold)
                                        Text("${monthNames.getOrElse(item.month - 1) { item.month.toString() }} ${item.year} • ${archiveCategoryLabel(item.categoryKey, item.category)}", style = MaterialTheme.typography.labelSmall)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(onClick = { startCloudAction(item, "PREVIEW") }) {
                                                Icon(Icons.Default.Visibility, contentDescription = "معاينة التقرير")
                                            }
                                            IconButton(onClick = { startCloudAction(item, "PDF") }) {
                                                Icon(Icons.Default.PictureAsPdf, contentDescription = "تصدير PDF")
                                            }
                                            IconButton(onClick = { startCloudAction(item, "EXCEL") }) {
                                                Icon(Icons.Default.TableChart, contentDescription = "تصدير Excel")
                                            }
                                            IconButton(onClick = { startCloudAction(item, "LOCAL") }) {
                                                Icon(Icons.Default.CloudDownload, contentDescription = "تنزيل التقرير محلياً")
                                            }
                                            IconButton(onClick = {
                                                pendingRenameCloud = item
                                                pendingRenameLocal = null
                                                renameValue = item.name
                                                showRenameDialog = true
                                            }) {
                                                Icon(Icons.Default.Edit, contentDescription = "إعادة تسمية التقرير")
                                            }
                                            IconButton(onClick = {
                                                pendingDeleteCloud = item
                                                pendingDeleteLocal = null
                                                showDeleteDialog = true
                                            }) {
                                                Icon(Icons.Default.Delete, contentDescription = "حذف التقرير")
                                            }
                                            if (pendingCloudAction?.first?.id == item.id && cloudBusy) {
                                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                            }
                                        }
                                    }
                                    androidx.compose.material3.HorizontalDivider()
                                }
                            }
                            cloudError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                        else -> {
                            if (localComparisons.isEmpty() && cloudComparisons.isEmpty()) Text("لا توجد جداول مقارنة محفوظة.")
                            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                                items(filteredLocalComparisons, key = { "local-${it.id}" }) { item ->
                                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                        Text(item.name, fontWeight = FontWeight.Bold)
                                        Text("محفوظ محلياً • ${item.month}/${item.year}", style = MaterialTheme.typography.labelSmall)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(onClick = { previewArchive(item.payload, item.name) }) {
                                                Icon(Icons.Default.Visibility, contentDescription = "معاينة المقارنة")
                                            }
                                            IconButton(onClick = { exportArchive(item.payload, item.name, true) }) {
                                                Icon(Icons.Default.PictureAsPdf, contentDescription = "تصدير المقارنة PDF")
                                            }
                                            IconButton(onClick = { exportArchive(item.payload, item.name, false) }) {
                                                Icon(Icons.Default.TableChart, contentDescription = "تصدير المقارنة Excel")
                                            }
                                            IconButton(onClick = { startArchiveCloudUpload(item) }) {
                                                Icon(Icons.Default.CloudUpload, contentDescription = "حفظ المقارنة سحابياً")
                                            }
                                            IconButton(onClick = {
                                                pendingRenameLocal = item
                                                pendingRenameCloud = null
                                                renameValue = item.name
                                                showRenameDialog = true
                                            }) {
                                                Icon(Icons.Default.Edit, contentDescription = "إعادة تسمية المقارنة")
                                            }
                                            IconButton(onClick = {
                                                pendingDeleteLocal = item
                                                pendingDeleteCloud = null
                                                showDeleteDialog = true
                                            }) {
                                                Icon(Icons.Default.Delete, contentDescription = "حذف المقارنة")
                                            }
                                        }
                                    }
                                    androidx.compose.material3.HorizontalDivider()
                                }
                                items(filteredCloudComparisons, key = { "cloud-${it.id}" }) { item ->
                                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                        Text(item.name, fontWeight = FontWeight.Bold)
                                        Text("محفوظ سحابياً • ${item.month}/${item.year}", style = MaterialTheme.typography.labelSmall)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(onClick = { startCloudAction(item, "PREVIEW") }) {
                                                Icon(Icons.Default.Visibility, contentDescription = "معاينة المقارنة")
                                            }
                                            IconButton(onClick = { startCloudAction(item, "PDF") }) {
                                                Icon(Icons.Default.PictureAsPdf, contentDescription = "تصدير المقارنة PDF")
                                            }
                                            IconButton(onClick = { startCloudAction(item, "EXCEL") }) {
                                                Icon(Icons.Default.TableChart, contentDescription = "تصدير المقارنة Excel")
                                            }
                                            IconButton(onClick = { startCloudAction(item, "LOCAL") }) {
                                                Icon(Icons.Default.CloudDownload, contentDescription = "تنزيل المقارنة محلياً")
                                            }
                                            IconButton(onClick = {
                                                pendingRenameCloud = item
                                                pendingRenameLocal = null
                                                renameValue = item.name
                                                showRenameDialog = true
                                            }) {
                                                Icon(Icons.Default.Edit, contentDescription = "إعادة تسمية المقارنة")
                                            }
                                            IconButton(onClick = {
                                                pendingDeleteCloud = item
                                                pendingDeleteLocal = null
                                                showDeleteDialog = true
                                            }) {
                                                Icon(Icons.Default.Delete, contentDescription = "حذف المقارنة")
                                            }
                                            if (pendingCloudAction?.first?.id == item.id && cloudBusy) {
                                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                            }
                                        }
                                    }
                                    androidx.compose.material3.HorizontalDivider()
                                }
                            }
                        }
                    }
                    Text(
                        "للمقارنة مع تقرير سحابي، نزّله أولاً إلى الجهاز ثم اختره من تبويب المحلي.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (cloudBusy) Text("جاري تنفيذ عملية سحابية…", style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = { TextButton(onClick = { showArchivesDialog = false }) { Text("إغلاق") } }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("إعادة تسمية التقرير") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    label = { Text("الاسم الجديد") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val local = pendingRenameLocal
                    val cloud = pendingRenameCloud
                    if (local != null) {
                        scope.launch {
                            runCatching { viewModel.renameReportArchive(ownerKey, reportType, local.id, renameValue) }
                                .onSuccess { refreshLocal(); showRenameDialog = false }
                                .onFailure { Toast.makeText(context, it.localizedMessage ?: "تعذرت إعادة التسمية", Toast.LENGTH_LONG).show() }
                        }
                    } else if (cloud != null) {
                        viewModel.renameMonthlyReportReference(context, cloud, renameValue)
                        showRenameDialog = false
                    }
                }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("تأكيد الحذف") },
            text = { Text("هل تريد حذف التقرير المحفوظ؟ لا يمكن التراجع عن هذه العملية.") },
            confirmButton = {
                Button(onClick = {
                    val local = pendingDeleteLocal
                    val cloud = pendingDeleteCloud
                    if (local != null) {
                        scope.launch {
                            runCatching { viewModel.deleteReportArchive(ownerKey, reportType, local.id) }
                                .onSuccess { refreshLocal(); showDeleteDialog = false }
                                .onFailure { Toast.makeText(context, it.localizedMessage ?: "تعذر حذف التقرير", Toast.LENGTH_LONG).show() }
                        }
                    } else if (cloud != null) {
                        viewModel.deleteMonthlyReportReference(context, cloud)
                        showDeleteDialog = false
                    }
                }) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showComparePicker) {
        val candidates = ordinaryLocal.filter {
            it.categoryKey.equals(pendingCompareCategoryKey, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showComparePicker = false },
            title = { Text("اختيار تقرير من الفئة نفسها للمقارنة") },
            text = {
                Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    Text("الفئة: ${archiveCategoryLabel(pendingCompareCategoryKey)}")
                    Text("اختر تقريراً آخر من الفئة نفسها؛ سيحدد التطبيق الأقدم والأحدث تلقائياً حسب الشهر والسنة.")
                    candidates.sortedWith(compareBy<SavedReportArchive>({ it.year }, { it.month }, { it.updatedAt })).forEach { item ->
                        val checked = pendingCompareOld == item.id || pendingCompareNew == item.id
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { selected ->
                                    if (selected) {
                                        when {
                                            pendingCompareOld == null -> pendingCompareOld = item.id
                                            pendingCompareNew == null && pendingCompareOld != item.id -> pendingCompareNew = item.id
                                            else -> {
                                                pendingCompareOld = pendingCompareNew
                                                pendingCompareNew = item.id
                                            }
                                        }
                                    } else if (pendingCompareOld == item.id) {
                                        pendingCompareOld = pendingCompareNew
                                        pendingCompareNew = null
                                    } else if (pendingCompareNew == item.id) {
                                        pendingCompareNew = null
                                    }
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.SemiBold)
                                Text("${item.month}/${item.year} • ${archiveCategoryLabel(item.categoryKey, localCategoryName(item))}", style = MaterialTheme.typography.labelSmall)
                            }
                            Text(if (checked) "محدد" else "اختر", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = pendingCompareOld != null && pendingCompareNew != null && pendingCompareOld != pendingCompareNew,
                    onClick = {
                        val first = candidates.firstOrNull { it.id == pendingCompareOld }
                        val second = candidates.firstOrNull { it.id == pendingCompareNew }
                        if (first != null && second != null) {
                            val oldJson = JSONObject(first.payload)
                            val newJson = JSONObject(second.payload)
                            val oldCols = stringsFromJson(oldJson, "columns")
                            val newCols = stringsFromJson(newJson, "columns")
                            val common = newCols.filter { it in oldCols && it !in setOf("serial", "sequence", "m", "row_number", "rowNumber", "index") }
                            val oldCat = oldJson.optString("categoryKey", first.categoryKey)
                            val newCat = newJson.optString("categoryKey", second.categoryKey)
                            if (oldCat != newCat) {
                                Toast.makeText(context, "اختر تقريرين من نوع التقرير نفسه", Toast.LENGTH_LONG).show()
                            } else if (common.isEmpty()) {
                                Toast.makeText(context, "لا توجد أعمدة مشتركة قابلة للمقارنة", Toast.LENGTH_LONG).show()
                            } else {
                                compareColumnIds = common.toSet()
                                showComparePicker = false
                                showCompareColumns = true
                            }
                        }
                    }
                ) { Text("التالي") }
            },
            dismissButton = { TextButton(onClick = { showComparePicker = false }) { Text("إلغاء") } }
        )
    }

    if (showCompareColumns) {
        val pickedFirst = localArchives.firstOrNull { it.id == pendingCompareOld }
        val pickedSecond = localArchives.firstOrNull { it.id == pendingCompareNew }
        val orderedReports = listOfNotNull(pickedFirst, pickedSecond).sortedWith(
            compareBy<SavedReportArchive>({ it.year }, { it.month }, { it.updatedAt }, { it.id })
        )
        val old = orderedReports.firstOrNull()
        val new = orderedReports.lastOrNull()
        val newJson = new?.let { runCatching { JSONObject(it.payload) }.getOrNull() }
        val headers = newJson?.let { stringsFromJson(it, "headers") }.orEmpty()
        val columnIds = newJson?.let { stringsFromJson(it, "columns") }.orEmpty()
        AlertDialog(
            onDismissRequest = { showCompareColumns = false; showComparePicker = true },
            title = { Text("أعمدة المقارنة") },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("حدد الحقول التي تريد فحص اختلافها بين التقريرين. سيضاف عمود الترتيب تلقائياً في الناتج.")
                    columnIds.forEachIndexed { index, id ->
                        val title = headers.getOrElse(index) { id }
                        if (id !in setOf("serial", "sequence", "m", "row_number", "rowNumber", "index") && title != "م") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = id in compareColumnIds,
                                    onCheckedChange = { checked ->
                                        compareColumnIds = if (checked) compareColumnIds + id else compareColumnIds - id
                                    }
                                )
                                Text(title)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = compareColumnIds.isNotEmpty(), onClick = {
                    if (old != null && new != null) {
                        val oldJson = JSONObject(old.payload)
                        val newJson = JSONObject(new.payload)
                        val oldColumns = stringsFromJson(oldJson, "columns")
                        val newColumns = stringsFromJson(newJson, "columns")
                        val oldHeaders = stringsFromJson(oldJson, "headers")
                        val newHeaders = stringsFromJson(newJson, "headers")
                        val oldRows = rowsFromPayload(old.payload)
                        val newRows = rowsFromPayload(new.payload)
                        val oldKeys = stringsFromJson(oldJson, "rowKeys")
                        val newKeys = stringsFromJson(newJson, "rowKeys")
                        val oldIndex = oldColumns.withIndex().associate { it.value to it.index }
                        val newIndex = newColumns.withIndex().associate { it.value to it.index }
                        val selected = newColumns.filter { it in compareColumnIds && it in oldIndex }
                        val oldByKey = oldKeys.withIndex().associate { it.value to it.index }
                        val newKeySet = newKeys.toSet()
                        val outputRows = JSONArray()
                        val outputKeys = JSONArray()

                        newRows.forEachIndexed { rowIndex, row ->
                            val key = newKeys.getOrNull(rowIndex) ?: "new-row-$rowIndex"
                            val oldRowIndex = oldByKey[key]
                            val changes = mutableListOf<String>()
                            val resultCells = (mutableListOf((outputRows.length() + 1).toString()) + selected.map { id ->
                                val newValue = row.getOrElse(newIndex[id] ?: -1) { "" }
                                if (oldRowIndex == null) {
                                    newValue
                                } else {
                                    val oldValue = oldRows.getOrNull(oldRowIndex)?.getOrElse(oldIndex[id] ?: -1) { "" }.orEmpty()
                                    if (oldValue != newValue) {
                                        val heading = newHeaders.getOrElse(newIndex[id] ?: -1) { id }
                                        changes.add("تم تعديل $heading من «$oldValue» إلى «$newValue»")
                                    }
                                    newValue
                                }
                            }).toMutableList()
                            if (oldRowIndex == null) changes.add("تم إضافة هذا الصنف")
                            if (changes.isNotEmpty()) {
                                resultCells.add(changes.joinToString("؛ "))
                                outputRows.put(JSONArray(resultCells))
                                outputKeys.put(key)
                            }
                        }

                        oldRows.forEachIndexed { rowIndex, row ->
                            val key = oldKeys.getOrNull(rowIndex) ?: "old-row-$rowIndex"
                            if (key !in newKeySet) {
                                val resultCells = (mutableListOf((outputRows.length() + 1).toString()) + selected.map { id ->
                                    row.getOrElse(oldIndex[id] ?: -1) { "" }
                                }).toMutableList()
                                resultCells.add("تم حذف هذا الصنف")
                                outputRows.put(JSONArray(resultCells))
                                outputKeys.put(key)
                            }
                        }
                        val outputHeaders = listOf("م") + selected.map { id ->
                            newHeaders.getOrElse(newIndex[id] ?: -1) { id }
                        } + "الفارق"
                        val outputPayload = JSONObject().apply {
                            put("schemaVersion", 1)
                            put("title", "مقارنة ${new.name} مع ${old.name}")
                            put("categoryKey", "comparison::${new.categoryKey}")
                            put("categoryName", "جدول مقارنة")
                            put("columns", JSONArray().apply { put("sequence"); selected.forEach { put(it) }; put("difference") })
                            put("headers", JSONArray(outputHeaders))
                            put("rows", outputRows)
                            put("rowKeys", outputKeys)
                            put("comparisonOldName", old.name)
                            put("comparisonNewName", new.name)
                            put("createdAt", System.currentTimeMillis())
                        }.toString()
                        comparisonArchive = SavedReportArchive(
                            id = UUID.randomUUID().toString(),
                            name = "مقارنة ${new.name} مع ${old.name}",
                            categoryKey = "comparison::${new.categoryKey}",
                            month = new.month,
                            year = new.year,
                            payload = outputPayload,
                            updatedAt = System.currentTimeMillis(),
                            isComparison = true
                        )
                        showCompareColumns = false
                        showCompareResult = true
                    }
                }) { Text("إنشاء المقارنة") }
            },
            dismissButton = { TextButton(onClick = { showCompareColumns = false; showComparePicker = true }) { Text("رجوع") } }
        )
    }

    if (showCompareResult && !showSaveDialog && !showArchivePreview) {
        val comparison = comparisonArchive
        val json = comparison?.let { runCatching { JSONObject(it.payload) }.getOrNull() }
        val headers = json?.let { stringsFromJson(it, "headers") }.orEmpty()
        val rows = comparison?.let { rowsFromPayload(it.payload) }.orEmpty()
        val horizontalScroll = rememberScrollState()
        Dialog(
            onDismissRequest = { showCompareResult = false; showCompareColumns = true },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("معاينة نتيجة المقارنة", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(comparison?.name.orEmpty(), style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { showCompareResult = false; showCompareColumns = true }) { Text("رجوع") }
                }
                Text("عدد التغييرات: ${rows.size}", fontWeight = FontWeight.Bold)
                if (rows.isEmpty()) {
                    Text("لم يتم العثور على تغييرات في الأعمدة المختارة.")
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        item(key = "comparison-table-header") {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .horizontalScroll(horizontalScroll)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                headers.forEachIndexed { index, header ->
                                    Text(
                                        header,
                                        modifier = Modifier.width(if (index == 0) 58.dp else 160.dp).padding(9.dp),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        softWrap = true
                                    )
                                }
                            }
                        }
                        itemsIndexed(rows, key = { index, _ -> "comparison-row-$index" }) { index, row ->
                            val status = row.lastOrNull().orEmpty()
                            val rowBackground = when {
                                status.contains("تم حذف") -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                                status.contains("تم إضافة") -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                                index % 2 == 0 -> MaterialTheme.colorScheme.surface
                                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .horizontalScroll(horizontalScroll)
                                    .background(rowBackground)
                            ) {
                                headers.forEachIndexed { columnIndex, _ ->
                                    Text(
                                        row.getOrElse(columnIndex) { "" }.ifBlank { "—" },
                                        modifier = Modifier.width(if (columnIndex == 0) 58.dp else 160.dp).padding(9.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        softWrap = true
                                    )
                                }
                            }
                            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { comparison?.let { exportArchive(it.payload, it.name, true) } }) { Text("PDF") }
                    TextButton(onClick = { comparison?.let { exportArchive(it.payload, it.name, false) } }) { Text("Excel") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            comparison?.let {
                                beginSave(it.payload, it.name, it.categoryKey, "جدول مقارنة", true)
                            }
                        }
                    ) { Text("حفظ المقارنة") }
                }
            }
        }
    }

    if (showArchivePreview) {
        val previewJson = runCatching { JSONObject(pendingPayload) }.getOrNull()
        val headers = previewJson?.let { stringsFromJson(it, "headers") }.orEmpty()
        val rows = runCatching { rowsFromPayload(pendingPayload) }.getOrDefault(emptyList())
        val orientationPayload = payloadWithSelectedOrientation()
        val horizontalScroll = rememberScrollState()
        Dialog(
            onDismissRequest = { showArchivePreview = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("معاينة التقرير", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(previewTitle, style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { showArchivePreview = false }) { Text("رجوع") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = pendingPageOrientation == "PORTRAIT",
                        onClick = { pendingPageOrientation = "PORTRAIT" },
                        label = { Text("ورقة طولية") }
                    )
                    FilterChip(
                        selected = pendingPageOrientation == "LANDSCAPE",
                        onClick = { pendingPageOrientation = "LANDSCAPE" },
                        label = { Text("ورقة عرضية") }
                    )
                    Spacer(Modifier.weight(1f))
                    Text("${rows.size} سجل", style = MaterialTheme.typography.labelSmall)
                }
                if (headers.isEmpty()) {
                    Text("لا توجد أعمدة لعرضها في هذا التقرير.")
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        item(key = "archive-preview-header") {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .horizontalScroll(horizontalScroll)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                            ) {
                                headers.forEachIndexed { index, header ->
                                    Text(
                                        header,
                                        modifier = Modifier.width(if (index == 0) 70.dp else 160.dp).padding(9.dp),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        softWrap = true
                                    )
                                }
                            }
                        }
                        itemsIndexed(rows, key = { index, _ -> "archive-preview-row-$index" }) { index, row ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .horizontalScroll(horizontalScroll)
                                    .background(
                                        if (index % 2 == 0) MaterialTheme.colorScheme.surface
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                    )
                            ) {
                                headers.forEachIndexed { columnIndex, _ ->
                                    Text(
                                        row.getOrElse(columnIndex) { "" }.ifBlank { "—" },
                                        modifier = Modifier.width(if (columnIndex == 0) 70.dp else 160.dp).padding(9.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        softWrap = true
                                    )
                                }
                            }
                            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { exportArchive(orientationPayload, previewTitle, true) }) { Text("PDF") }
                    TextButton(onClick = { exportArchive(orientationPayload, previewTitle, false) }) { Text("Excel") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { showArchivePreview = false }) { Text("رجوع") }
                }
            }
        }
    }
}
