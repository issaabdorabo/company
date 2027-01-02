package com.example.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.widget.Toast
import android.os.ParcelFileDescriptor
import com.example.util.makeCenteredToast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Tab
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.cloud.CloudMonthlyReportReference
import com.example.data.model.Item
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemStock
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.ExcelWorkbookWriter
import com.example.util.ReportGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class MatrixRow(val item: Item, val counts: Map<Long, Map<String, Double>>)
private data class MatrixHeaderGroup(val label: String, val startIndex: Int, val endIndex: Int)

private const val MATRIX_RECEIVED_STATUS = "المستلم"
private const val MATRIX_OUTSIDE_READINESS_STATUS = "خارج الجاهزية"
private const val MATRIX_READY_STATUS = "جاهز"
private const val MATRIX_REMOVED_DEFAULT_STATUS = "موجود"
private val MATRIX_DERIVED_STATUSES = listOf(
    MATRIX_RECEIVED_STATUS,
    MATRIX_OUTSIDE_READINESS_STATUS
)
/**
 * Matrix report references use a hexadecimal category key generated from the
 * selected category. Keep these visible in the dedicated Google Drive tab even
 * when an identical local copy is already present.
 */
private fun isFirstModelMatrixReport(categoryKey: String, category: String = ""): Boolean {
    val key = categoryKey.removePrefix("comparison::").trim().uppercase(Locale.ROOT)
    return key.matches(Regex("[0-9A-F]{1,8}")) ||
        category.contains("النموذج الأول", ignoreCase = true) ||
        category.contains("تقرير جرد المخازن", ignoreCase = true)
}

private data class LocalMonthlyMatrixReport(
    val file: File,
    val json: JSONObject,
    val displayName: String,
    val category: String,
    val categoryKey: String,
    val month: Int,
    val year: Int
)
private data class MatrixComparison(
    val title: String,
    val category: String,
    val categoryKey: String,
    val month: Int,
    val year: Int,
    val headers: List<String>,
    val headerRows: List<List<String>>,
    val groups: List<MatrixHeaderGroup>,
    val statuses: List<String>,
    val headerMergeRanges: List<String>,
    val columnFillArgb: Map<Int, String>,
    val rows: List<List<String>>,
    val totals: List<String>,
    val ranks: List<String>,
    val names: List<String>,
    val roles: List<String>
)

private data class SavedMatrixComparison(
    val id: String,
    val title: String,
    val category: String,
    val categoryKey: String,
    val month: Int,
    val year: Int,
    val payload: String,
    val updatedAt: Long
)

private fun matrixComparisonDirectory(context: Context): File =
    File(context.filesDir, "monthly_matrix_comparisons").apply { mkdirs() }

private fun loadSavedMatrixComparisons(context: Context): List<SavedMatrixComparison> =
    matrixComparisonDirectory(context).listFiles { file -> file.isFile && file.extension.equals("json", true) }
        .orEmpty()
        .mapNotNull { file -> runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            SavedMatrixComparison(
                id = json.optString("id").ifBlank { file.nameWithoutExtension },
                title = json.optString("reportTitle").ifBlank { json.optString("reportName") },
                category = json.optString("category"),
                categoryKey = json.optString("categoryKey"),
                month = json.optInt("month"),
                year = json.optInt("year"),
                payload = json.toString(),
                updatedAt = json.optLong("updatedAt", file.lastModified())
            )
        }.getOrNull() }
        .sortedByDescending { it.updatedAt }

private fun saveMatrixComparison(context: Context, rawJson: String): SavedMatrixComparison {
    val json = JSONObject(rawJson)
    val categoryKey = json.optString("categoryKey").ifBlank { matrixCategoryKey(json.optString("category")) }
    val month = json.optInt("month")
    val year = json.optInt("year")
    require(json.optString("category").isNotBlank() && month in 1..12 && year in 2000..2200) {
        "بيانات الفئة أو الشهر أو السنة غير مكتملة لحفظ المقارنة."
    }
    val id = json.optString("id").ifBlank { UUID.randomUUID().toString() }
    val now = System.currentTimeMillis()
    json.put("id", id)
    json.put("categoryKey", categoryKey)
    json.put("reportType", "inventory_matrix_comparison")
    json.put("isComparison", true)
    json.put("updatedAt", now)
    val file = File(matrixComparisonDirectory(context), "comparison_$id.json")
    file.writeText(json.toString(), Charsets.UTF_8)
    return SavedMatrixComparison(id, json.optString("reportTitle"), json.optString("category"), categoryKey, month, year, json.toString(), now)
}

private fun deleteSavedMatrixComparison(context: Context, comparison: SavedMatrixComparison): Boolean =
    File(matrixComparisonDirectory(context), "comparison_${comparison.id}.json").let { !it.exists() || it.delete() }

private fun matrixStatusPdfColor(index: Int): Int = android.graphics.Color.rgb(248, 250, 252)

private const val MATRIX_TOTAL_FILL = 0xFFDDE8F4
private val MATRIX_MONTH_NAMES = listOf(
    "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
    "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
)

private fun matrixCategoryKey(category: String): String =
    Integer.toHexString(category.trim().lowercase(Locale.ROOT).hashCode())

private fun matrixLocalDirectory(context: Context): File =
    File(context.filesDir, "monthly_report_references").apply { mkdirs() }

private fun parseMatrixReport(json: JSONObject, file: File): LocalMonthlyMatrixReport {
    val category = json.optString("category").trim()
    val legacyMonth = Regex("""(\d{4})-(\d{1,2})""").find(json.optString("month"))
    val month = json.optInt("month").takeIf { it in 1..12 }
        ?: legacyMonth?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
    val year = json.optInt("year").takeIf { it in 2000..2200 }
        ?: legacyMonth?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    val categoryKey = json.optString("categoryKey").ifBlank { matrixCategoryKey(category) }

    // Upgrade references created by the earlier layout: [sequence, item, unit, ...status columns].
    if (json.optJSONArray("headerRows") == null) {
        val oldHeaders = jsonArrayStrings(json, "headers")
        if (oldHeaders.getOrNull(2)?.trim() == "الوحدة" && oldHeaders.size > 3) {
            data class LegacyColumn(val group: String, val status: String)
            val legacyColumns = oldHeaders.drop(3).map { header ->
                val parts = header.split("\n", limit = 2)
                LegacyColumn(parts.getOrNull(0).orEmpty(), parts.getOrNull(1).orEmpty())
            }
            val newHeaders = listOf("م", "اسم الصنف") +
                legacyColumns.map { it.group + " — " + it.status }
            val groups = buildList {
                var start = 0
                while (start < legacyColumns.size) {
                    val label = legacyColumns[start].group
                    var end = start
                    while (end + 1 < legacyColumns.size && legacyColumns[end + 1].group == label) end++
                    add(MatrixHeaderGroup(label, start + 2, end + 2))
                    start = end + 1
                }
            }
            val groupHeader = MutableList(newHeaders.size) { "" }.apply {
                this[0] = "م"
                this[1] = "اسم الصنف"
                groups.forEach { this[it.startIndex] = it.label }
            }
            val statusHeader = MutableList(newHeaders.size) { "" }.apply {
                legacyColumns.forEachIndexed { index, column -> this[index + 2] = column.status }
            }
            val migratedRows = jsonRows(json).map { row ->
                if (row.size > 2) row.take(2) + row.drop(3) else row
            }
            val oldTotals = jsonArrayStrings(json, "totals")
            val migratedTotals = if (oldTotals.size > 2) oldTotals.take(2) + oldTotals.drop(3) else oldTotals

            fun columnName(index: Int): String {
                var value = index + 1
                val name = StringBuilder()
                while (value > 0) {
                    val remainder = (value - 1) % 26
                    name.append(('A'.code + remainder).toChar())
                    value = (value - 1) / 26
                }
                return name.reverse().toString()
            }
            val merges = buildList {
                add("A2:A3")
                add("B2:B3")
                groups.forEach { add(columnName(it.startIndex) + "2:" + columnName(it.endIndex) + "2") }
            }
            val distinctStatuses = legacyColumns.map { it.status }.distinct()
            val statusColors = distinctStatuses.mapIndexed { index, status ->
                status to String.format(Locale.US, "%08X", matrixStatusPdfColor(index))
            }.toMap()
            json.put("headers", JSONArray(newHeaders))
            json.put("headerRows", JSONArray(listOf(groupHeader, statusHeader).map { JSONArray(it) }))
            json.put("headerGroups", JSONArray(groups.map {
                JSONObject().put("label", it.label).put("start", it.startIndex).put("end", it.endIndex)
            }))
            json.put("headerMergeRanges", JSONArray(merges))
            json.put("rows", JSONArray(migratedRows.map { JSONArray(it) }))
            json.put("totals", JSONArray(migratedTotals))
            json.put("columnFillArgb", JSONObject().apply {
                legacyColumns.forEachIndexed { index, column ->
                    put((index + 2).toString(), statusColors[column.status].orEmpty())
                }
            })
            if (json.optString("reportTitle").isBlank()) json.put("reportTitle", json.optString("title"))
        }
    }

    json.put("categoryKey", categoryKey)
    if (json.optInt("month") !in 1..12 && month in 1..12) json.put("month", month)
    if (json.optInt("year") !in 2000..2200 && year in 2000..2200) json.put("year", year)
    if (json.optString("reportName").isBlank() && month in 1..12 && year in 2000..2200) {
        json.put("reportName", category + " - " + monthDisplay(month, year))
    }
    if (json.optLong("revision", 0L) <= 0L) {
        json.put("revision", file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis())
    }

    return LocalMonthlyMatrixReport(
        file = file,
        json = json,
        displayName = json.optString("reportName").ifBlank { category + " - " + monthDisplay(month, year) },
        category = category,
        categoryKey = categoryKey,
        month = month,
        year = year
    )
}

private fun loadLocalMatrixReports(context: Context): List<LocalMonthlyMatrixReport> =
    matrixLocalDirectory(context).listFiles { file -> file.isFile && file.extension.equals("json", true) }
        .orEmpty()
        .mapNotNull { file -> runCatching { parseMatrixReport(JSONObject(file.readText(Charsets.UTF_8)), file) }.getOrNull() }
        .groupBy { localReportKey(it) }
        .values
        .mapNotNull { versions -> versions.maxByOrNull { it.file.lastModified() } }
        .sortedWith(compareByDescending<LocalMonthlyMatrixReport> { it.year }.thenByDescending { it.month }.thenBy { it.category })

private fun deleteLocalMatrixReport(context: Context, report: LocalMonthlyMatrixReport): Boolean {
    val directory = matrixLocalDirectory(context)
    val matchingFiles = directory.listFiles { file -> file.isFile && file.extension.equals("json", true) }
        .orEmpty()
        .filter { file ->
            runCatching {
                val candidate = parseMatrixReport(JSONObject(file.readText(Charsets.UTF_8)), file)
                candidate.categoryKey == report.categoryKey &&
                    candidate.month == report.month &&
                    candidate.year == report.year
            }.getOrDefault(false)
        }
    val targets = matchingFiles.ifEmpty { listOf(report.file) }
    var deletedAll = true
    targets.forEach { file ->
        if (file.exists() && !file.delete()) deletedAll = false
    }
    return deletedAll
}

private fun saveLocalMatrixReport(context: Context, rawJson: String): LocalMonthlyMatrixReport {
    val json = JSONObject(rawJson)
    val category = json.optString("category").trim()
    val categoryKey = json.optString("categoryKey").ifBlank { matrixCategoryKey(category) }
    val month = json.optInt("month")
    val year = json.optInt("year")
    require(category.isNotBlank() && month in 1..12 && year in 2000..2200) {
        "بيانات الفئة أو الشهر أو السنة غير مكتملة."
    }
    val fileName = "matrix_" + year + "_" + month.toString().padStart(2, '0') + "_" + categoryKey + ".json"
    val file = File(matrixLocalDirectory(context), fileName)
    json.put("categoryKey", categoryKey)
    if (json.optLong("revision", 0L) <= 0L) json.put("revision", System.currentTimeMillis())
    file.writeText(json.toString(), Charsets.UTF_8)
    return parseMatrixReport(json, file)
}

private fun jsonArrayStrings(json: JSONObject, key: String): List<String> {
    val array = json.optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { array.optString(it) }
}

private fun jsonRows(json: JSONObject, key: String = "rows"): List<List<String>> {
    val outer = json.optJSONArray(key) ?: return emptyList()
    return (0 until outer.length()).map { rowIndex ->
        val row = outer.optJSONArray(rowIndex) ?: JSONArray()
        (0 until row.length()).map { row.optString(it) }
    }
}

private fun jsonHeaderRows(json: JSONObject): List<List<String>> {
    val outer = json.optJSONArray("headerRows") ?: return listOf(jsonArrayStrings(json, "headers"))
    return (0 until outer.length()).map { rowIndex ->
        val row = outer.optJSONArray(rowIndex) ?: JSONArray()
        (0 until row.length()).map { row.optString(it) }
    }
}

private fun jsonHeaderGroups(json: JSONObject): List<MatrixHeaderGroup> {
    val array = json.optJSONArray("headerGroups") ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val item = array.optJSONObject(index) ?: return@mapNotNull null
        MatrixHeaderGroup(item.optString("label"), item.optInt("start"), item.optInt("end"))
    }
}


private fun jsonColumnColors(json: JSONObject): Map<Int, String> {
    val colors = json.optJSONObject("columnFillArgb") ?: return emptyMap()
    return colors.keys().asSequence().mapNotNull { key ->
        key.toIntOrNull()?.let { index -> index to colors.optString(key) }
    }.toMap()
}

private fun jsonColorStrings(json: JSONObject, key: String): Map<Int, String> {
    val colors = json.optJSONObject(key) ?: return emptyMap()
    return colors.keys().asSequence().mapNotNull { name ->
        name.toIntOrNull()?.let { index -> index to colors.optString(name) }
    }.toMap()
}

private fun jsonColorInts(json: JSONObject, key: String): Map<Int, Int> =
    jsonColorStrings(json, key).mapNotNull { (index, value) ->
        runCatching {
            val hex = value.removePrefix("#")
            index to android.graphics.Color.parseColor("#" + hex)
        }.getOrNull()
    }.toMap()

private fun jsonNamedColorStrings(json: JSONObject, key: String): Map<String, String> {
    val colors = json.optJSONObject(key) ?: return emptyMap()
    return colors.keys().asSequence().mapNotNull { name ->
        val value = colors.optString(name).removePrefix("#")
        if (value.matches(Regex("[0-9A-Fa-f]{8}"))) name to value else null
    }.toMap()
}

private fun jsonNamedColorInts(json: JSONObject, key: String): Map<String, Int> =
    jsonNamedColorStrings(json, key).mapNotNull { (name, value) ->
        runCatching { name to android.graphics.Color.parseColor("#$value") }.getOrNull()
    }.toMap()

private fun jsonColorInt(json: JSONObject, key: String, default: Int): Int {
    val hex = json.optString(key).removePrefix("#")
    if (!hex.matches(Regex("[0-9A-Fa-f]{8}"))) return default
    return runCatching { android.graphics.Color.parseColor("#" + hex) }.getOrDefault(default)
}

private fun jsonSignatures(json: JSONObject, property: String): List<String> {
    val array = json.optJSONArray("signatures") ?: JSONArray()
    return (0 until 5).map { index -> array.optJSONObject(index)?.optString(property).orEmpty() }
}

private fun localReportKey(report: LocalMonthlyMatrixReport): String =
    report.categoryKey + "|" + report.year + "|" + report.month

private fun monthDisplay(month: Int, year: Int): String =
    (MATRIX_MONTH_NAMES.getOrNull(month - 1) ?: month.toString()) + " " + year

private fun buildMatrixComparison(
    first: LocalMonthlyMatrixReport,
    second: LocalMonthlyMatrixReport
): MatrixComparison {
    val firstHeaders = jsonArrayStrings(first.json, "headers")
    val secondHeaders = jsonArrayStrings(second.json, "headers")
    val firstRows = jsonRows(first.json).associateBy { it.getOrNull(1).orEmpty() }
    val secondRows = jsonRows(second.json).associateBy { it.getOrNull(1).orEmpty() }
    val itemNames = (firstRows.keys + secondRows.keys).filter { it.isNotBlank() }.distinct().sorted()
    val headerIndexInFirst = secondHeaders.map { firstHeaders.indexOf(it) }
    val resultHeaders = secondHeaders.ifEmpty { firstHeaders }
    val rows = itemNames.mapIndexed { rowIndex, itemName ->
        val oldRow = firstRows[itemName].orEmpty()
        val newRow = secondRows[itemName].orEmpty()
        buildList {
            add((rowIndex + 1).toString())
            add(itemName)
            for (column in 2 until resultHeaders.size) {
                val oldColumn = headerIndexInFirst.getOrNull(column) ?: -1
                val oldValue = oldRow.getOrNull(oldColumn)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                val newValue = newRow.getOrNull(column)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                add(formatMatrixCount(newValue - oldValue))
            }
        }
    }
    val totals = resultHeaders.indices.map { column ->
        if (column == 0) "الإجمالي"
        else if (column == 1) ""
        else formatMatrixCount(rows.sumOf { it.getOrNull(column)?.toDoubleOrNull() ?: 0.0 })
    }
    return MatrixComparison(
        title = "الفروقات (التقرير الثاني ناقص الأول): " + first.displayName + " / " + second.displayName,
        category = second.category,
        categoryKey = second.categoryKey,
        month = second.month,
        year = second.year,
        headers = resultHeaders,
        headerRows = jsonHeaderRows(second.json),
        groups = jsonHeaderGroups(second.json),
        statuses = jsonArrayStrings(second.json, "statuses"),
        headerMergeRanges = jsonArrayStrings(second.json, "headerMergeRanges"),
        columnFillArgb = jsonColumnColors(second.json),
        rows = rows,
        totals = totals,
        ranks = jsonSignatures(second.json, "rank"),
        names = jsonSignatures(second.json, "name"),
        roles = jsonSignatures(second.json, "role")
    )
}

private fun formatMatrixCount(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.US, "%.2f", value)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WarehouseMatrixReportDialog(
    viewModel: InventoryViewModel,
    warehouses: List<Warehouse>,
    items: List<Item>,
    stocks: List<WarehouseItemStock>,
    serials: List<ItemUnitSerialRecord>,
    categories: List<String>,
    statuses: List<String>,
    ownerKey: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val signaturePrefs = remember(context) {
        context.getSharedPreferences("monthly_inventory_matrix_signatures", Context.MODE_PRIVATE)
    }
    val cloudReferences by viewModel.monthlyReportCloudReferences.collectAsState()
    val cloudBusy by viewModel.monthlyReportCloudBusy.collectAsState()
    val cloudError by viewModel.monthlyReportCloudError.collectAsState()
    val downloadedReportJson by viewModel.downloadedMonthlyReportJson.collectAsState()

    var reportTitle by remember { mutableStateOf("تقرير جرد المخازن") }
    var landscape by remember { mutableStateOf(true) }
    var category by remember { mutableStateOf(categories.firstOrNull().orEmpty()) }
    var onlyItemsWithStock by remember(category) { mutableStateOf(false) }
    var categoryMenu by remember { mutableStateOf(false) }
    var monthMenu by remember { mutableStateOf(false) }
    var yearMenu by remember { mutableStateOf(false) }
    var statusToReorder by remember { mutableStateOf<String?>(null) }
    var identityFill by remember { mutableStateOf(Color(MATRIX_TOTAL_FILL)) }
    val statusHeaderFills = remember { mutableStateMapOf<Int, Color>() }
    val statusLabelColorFills = remember { mutableStateMapOf<String, Color>() }
    val statusDataColorFills = remember { mutableStateMapOf<String, Color>() }
    val columnFills = remember { mutableStateMapOf<Int, Color>() }
    val today = remember { Calendar.getInstance() }
    var selectedMonth by remember { mutableStateOf(today.get(Calendar.MONTH) + 1) }
    var selectedYear by remember { mutableStateOf(today.get(Calendar.YEAR).toString()) }
    val selectedWarehouses = remember {
        mutableStateListOf<Long>().apply {
            addAll(warehouses.filterNot { it.name.trim() == "البشرية" }.map { it.id })
        }
    }
    val statusOrderPrefs = remember(context) {
        context.getSharedPreferences("monthly_inventory_matrix_status_order", Context.MODE_PRIVATE)
    }
    val categoryDesignPrefs = remember(context) {
        context.getSharedPreferences("monthly_inventory_matrix_category_designs", Context.MODE_PRIVATE)
    }
    val categoryDesignKey = remember(category) { "design_" + matrixCategoryKey(category) }
    // "موجود" is a legacy default option. Keep it available in historical serial
    // data, but do not offer it as a selectable report state.
    val isAmmunitionCategory = category.trim().contains("ذخائر", ignoreCase = true)
    val selectableStatuses = remember(statuses, category) {
        if (isAmmunitionCategory) {
            // Ammunition has a quantity column, not serial readiness/status columns.
            listOf(MATRIX_RECEIVED_STATUS)
        } else {
            val derivedKeys = MATRIX_DERIVED_STATUSES.map(::normalizeReportStatusKey).toSet()
            val removedDefaultKey = normalizeReportStatusKey(MATRIX_REMOVED_DEFAULT_STATUS)
            val regularStatuses = statuses.map { it.trim() }
                .filter { it.isNotBlank() }
                .filterNot {
                    val key = normalizeReportStatusKey(it)
                    key == removedDefaultKey || key in derivedKeys
                }
                .distinctBy(::normalizeReportStatusKey)
                .sorted()
            listOf(MATRIX_RECEIVED_STATUS) + regularStatuses + MATRIX_OUTSIDE_READINESS_STATUS
        }
    }
    val savedStatusOrder = remember(selectableStatuses, category) {
        statusOrderPrefs.getString("order_" + matrixCategoryKey(category), "").orEmpty()
            .split("|").filter { it in selectableStatuses }
    }
    // Selection and display order are separate states. Reordering one status must
    // never change which status a checkbox refers to.
    val statusOrder = remember(selectableStatuses, savedStatusOrder) {
        mutableStateListOf<String>().apply {
            val regularStatuses = selectableStatuses.filterNot { it in MATRIX_DERIVED_STATUSES }
            val savedRegular = savedStatusOrder.filterNot { it in MATRIX_DERIVED_STATUSES }
            add(MATRIX_RECEIVED_STATUS)
            addAll((savedRegular + regularStatuses).distinct())
            add(MATRIX_OUTSIDE_READINESS_STATUS)
        }
    }
    val selectedStatuses = remember(selectableStatuses) {
        mutableStateListOf<String>().apply { addAll(selectableStatuses) }
    }
    LaunchedEffect(category, statusOrder.toList()) {
        statusOrderPrefs.edit().putString("order_" + matrixCategoryKey(category), statusOrder.joinToString("|")).apply()
    }
    val signatureRanks = remember { mutableStateListOf<String>().apply { repeat(5) { index -> add(signaturePrefs.getString("rank_$index", "").orEmpty()) } } }
    val signatureNames = remember { mutableStateListOf<String>().apply { repeat(5) { index -> add(signaturePrefs.getString("name_$index", "").orEmpty()) } } }
    val signatureRoles = remember { mutableStateListOf<String>().apply { repeat(5) { index -> add(signaturePrefs.getString("role_$index", "").orEmpty()) } } }
    var signaturePagePlacement by remember { mutableStateOf(signaturePrefs.getString("pagePlacement", "ALL") ?: "ALL") }
    var signatureFontSize by remember {
        mutableStateOf(signaturePrefs.getFloat("fontSize", 10f).coerceIn(10f, 20f))
    }
    var titleFontSize by remember { mutableStateOf(signaturePrefs.getFloat("titleFontSize", 14f).coerceIn(10f, 30f)) }
    var headingFontSize by remember { mutableStateOf(signaturePrefs.getFloat("headingFontSize", 18f).coerceIn(8f, 24f)) }
    var itemNameFontSize by remember { mutableStateOf(signaturePrefs.getFloat("itemNameFontSize", 14f).coerceIn(8f, 24f)) }
    var tableDataFontSize by remember { mutableStateOf(signaturePrefs.getFloat("tableDataFontSize", 14f).coerceIn(8f, 24f)) }
    var totalFontSize by remember { mutableStateOf(signaturePrefs.getFloat("totalFontSize", 16f).coerceIn(8f, 24f)) }
    var textFontFamily by remember { mutableStateOf(signaturePrefs.getString("fontFamily", "monospace") ?: "monospace") }
    var titleBold by remember { mutableStateOf(signaturePrefs.getBoolean("titleBold", true)) }
    var signatureBold by remember { mutableStateOf(signaturePrefs.getBoolean("signatureBold", true)) }
    var headingsBold by remember { mutableStateOf(signaturePrefs.getBoolean("headingsBold", false)) }
    var itemNamesBold by remember { mutableStateOf(signaturePrefs.getBoolean("itemNamesBold", true)) }
    var tableDataBold by remember { mutableStateOf(signaturePrefs.getBoolean("tableDataBold", false)) }
    var totalsBold by remember { mutableStateOf(signaturePrefs.getBoolean("totalsBold", true)) }
    var reportRowHeight by remember {
        mutableStateOf(signaturePrefs.getFloat("rowHeight", 40f).coerceIn(18f, 42f))
    }
    var titleRepeatPlacement by remember {
        mutableStateOf(signaturePrefs.getString("titleRepeatPlacement", "ALL") ?: "ALL")
    }
    var fontMenuTarget by remember { mutableStateOf("") }
    var fontFamilyMenuExpanded by remember { mutableStateOf(false) }
    var colorTarget by remember { mutableStateOf("signature") }
    var titleTextColor by remember { mutableStateOf(Color(signaturePrefs.getInt("titleTextColor", android.graphics.Color.BLACK))) }
    var headingTextColor by remember { mutableStateOf(Color(signaturePrefs.getInt("headingTextColor", android.graphics.Color.BLACK))) }
    var itemNameTextColor by remember { mutableStateOf(Color(signaturePrefs.getInt("itemNameTextColor", android.graphics.Color.BLACK))) }
    var tableDataTextColor by remember { mutableStateOf(Color(signaturePrefs.getInt("tableDataTextColor", android.graphics.Color.BLACK))) }
    var totalTextColor by remember { mutableStateOf(Color(signaturePrefs.getInt("totalTextColor", android.graphics.Color.BLACK))) }
    var signatureTextColor by remember { mutableStateOf(Color(signaturePrefs.getInt("signatureTextColor", android.graphics.Color.BLACK))) }
    val textColorPalette = remember {
        listOf(
            Color.Black, Color(0xFF1D4ED8), Color(0xFF166534), Color(0xFF7C2D12),
            Color(0xFF6B21A8), Color(0xFF374151), Color(0xFFB91C1C), Color(0xFF0F766E)
        )
    }
    var addingSignatureIndex by remember { mutableStateOf<Int?>(null) }
    var showSignatureFields by remember { mutableStateOf(false) }
    var showWarehouseChoices by remember { mutableStateOf(false) }
    var showStatusChoices by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf("setup") }
    var isSaving by remember { mutableStateOf(false) }
    var localReports by remember { mutableStateOf(loadLocalMatrixReports(context)) }
    var pendingLocalReportSaveJson by remember { mutableStateOf<String?>(null) }
    var pendingLocalReportSaveToCloud by remember { mutableStateOf(false) }
    var pendingLocalReportOverwrite by remember { mutableStateOf(false) }
    var pendingLocalOverwriteName by remember { mutableStateOf("") }
    var showLocalSaveConfirmation by remember { mutableStateOf(false) }
    var showLocalOverwriteConfirmation by remember { mutableStateOf(false) }
    var isSavingLocalReport by remember { mutableStateOf(false) }
    var pendingLocalReportDelete by remember { mutableStateOf<LocalMonthlyMatrixReport?>(null) }
    var pendingCloudReportDelete by remember { mutableStateOf<CloudMonthlyReportReference?>(null) }
    var pendingCategoryDesignDelete by remember { mutableStateOf<String?>(null) }
    val compareSelection = remember { mutableStateListOf<String>() }
    var comparison by remember { mutableStateOf<MatrixComparison?>(null) }
    var savedComparisons by remember(context) { mutableStateOf(loadSavedMatrixComparisons(context)) }
    var localArchiveCategoryFilter by remember { mutableStateOf("ALL") }
    var cloudArchiveCategoryFilter by remember { mutableStateOf("ALL") }
    var comparisonArchiveCategoryFilter by remember { mutableStateOf("ALL") }

    fun requestLocalReportSave(rawJson: String, uploadToCloud: Boolean = false) {
        pendingLocalReportSaveJson = rawJson
        pendingLocalReportSaveToCloud = uploadToCloud
        pendingLocalReportOverwrite = false
        showLocalSaveConfirmation = true
    }

    fun savePendingLocalReport() {
        val raw = pendingLocalReportSaveJson ?: return
        val uploadToCloud = pendingLocalReportSaveToCloud
        val isOverwrite = pendingLocalReportOverwrite
        if (isSavingLocalReport) return
        isSavingLocalReport = true
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { saveLocalMatrixReport(context, raw) }
                localReports = withContext(Dispatchers.IO) { loadLocalMatrixReports(context) }
                makeCenteredToast(
                    context,
                    if (isOverwrite) "تم استبدال النسخة المحلية السابقة: ${saved.displayName}"
                    else "تم حفظ التقرير محلياً: ${saved.displayName}",
                    Toast.LENGTH_LONG
                ).show()
                if (uploadToCloud) {
                    viewModel.uploadMonthlyReportReference(
                        context = context,
                        reportName = saved.displayName,
                        category = saved.category,
                        categoryKey = saved.categoryKey,
                        month = saved.month,
                        year = saved.year,
                        reportJson = saved.json.toString()
                    )
                }
            } catch (error: Exception) {
                makeCenteredToast(
                    context,
                    error.localizedMessage ?: "تعذر حفظ التقرير محلياً",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                pendingLocalReportSaveJson = null
                pendingLocalReportSaveToCloud = false
                pendingLocalReportOverwrite = false
                pendingLocalOverwriteName = ""
                isSavingLocalReport = false
            }
        }
    }

    fun confirmLocalReportSave() {
        val raw = pendingLocalReportSaveJson ?: return
        showLocalSaveConfirmation = false
        scope.launch {
            try {
                val candidate = JSONObject(raw)
                val categoryKey = candidate.optString("categoryKey")
                    .ifBlank { matrixCategoryKey(candidate.optString("category")) }
                val month = candidate.optInt("month")
                val year = candidate.optInt("year")
                val existing = withContext(Dispatchers.IO) {
                    loadLocalMatrixReports(context).firstOrNull {
                        it.categoryKey == categoryKey && it.month == month && it.year == year
                    }
                }
                if (existing != null) {
                    pendingLocalOverwriteName = existing.displayName
                    pendingLocalReportOverwrite = true
                    showLocalOverwriteConfirmation = true
                } else {
                    pendingLocalReportOverwrite = false
                    savePendingLocalReport()
                }
            } catch (error: Exception) {
                pendingLocalReportSaveJson = null
                pendingLocalReportSaveToCloud = false
                makeCenteredToast(
                    context,
                    error.localizedMessage ?: "تعذر التحقق من النسخ المحلية",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    LaunchedEffect(downloadedReportJson) {
        val raw = downloadedReportJson ?: return@LaunchedEffect
        val saveResult = runCatching {
            withContext(Dispatchers.IO) { saveLocalMatrixReport(context, raw) }
        }
        if (saveResult.isSuccess) {
            localReports = withContext(Dispatchers.IO) { loadLocalMatrixReports(context) }
            makeCenteredToast(context, "تم تنزيل تقرير الجرد وحفظه محلياً.", Toast.LENGTH_LONG).show()
        } else {
            makeCenteredToast(
                context,
                saveResult.exceptionOrNull()?.localizedMessage ?: "تعذر حفظ التقرير المنزّل محلياً.",
                Toast.LENGTH_LONG
            ).show()
        }
        viewModel.clearDownloadedMonthlyReportJson()
    }

    LaunchedEffect(signaturePrefs) {
        if (signaturePrefs.getInt("matrixTypographyPresetVersion", 0) < 1) {
            titleFontSize = 14f
            headingFontSize = 18f
            itemNameFontSize = 14f
            tableDataFontSize = 14f
            totalFontSize = 16f
            signatureFontSize = 10f
            textFontFamily = "monospace"
            titleBold = true
            headingsBold = false
            itemNamesBold = true
            tableDataBold = false
            totalsBold = true
            signatureBold = true
            reportRowHeight = 40f
            titleRepeatPlacement = "ALL"
            signaturePagePlacement = "ALL"
            titleTextColor = Color.Black
            headingTextColor = Color.Black
            itemNameTextColor = Color.Black
            tableDataTextColor = Color.Black
            totalTextColor = Color.Black
            signatureTextColor = Color.Black
            signaturePrefs.edit()
                .putInt("matrixTypographyPresetVersion", 1)
                .putFloat("titleFontSize", 14f)
                .putFloat("headingFontSize", 18f)
                .putFloat("itemNameFontSize", 14f)
                .putFloat("tableDataFontSize", 14f)
                .putFloat("totalFontSize", 16f)
                .putFloat("fontSize", 10f)
                .putString("fontFamily", "monospace")
                .putBoolean("titleBold", true)
                .putBoolean("headingsBold", false)
                .putBoolean("itemNamesBold", true)
                .putBoolean("tableDataBold", false)
                .putBoolean("totalsBold", true)
                .putBoolean("signatureBold", true)
                .putFloat("rowHeight", 40f)
                .putString("titleRepeatPlacement", "ALL")
                .putString("pagePlacement", "ALL")
                .putInt("titleTextColor", android.graphics.Color.BLACK)
                .putInt("headingTextColor", android.graphics.Color.BLACK)
                .putInt("itemNameTextColor", android.graphics.Color.BLACK)
                .putInt("tableDataTextColor", android.graphics.Color.BLACK)
                .putInt("totalTextColor", android.graphics.Color.BLACK)
                .putInt("signatureTextColor", android.graphics.Color.BLACK)
                .apply()
        }
    }

    LaunchedEffect(categories) {
        if (category !in categories) category = categories.firstOrNull().orEmpty()
    }

    LaunchedEffect(category, statuses, warehouses) {
        if (category.isBlank()) return@LaunchedEffect
        val saved = runCatching { JSONObject(categoryDesignPrefs.getString(categoryDesignKey, "{}").orEmpty()) }
            .getOrElse { JSONObject() }
        if (saved.length() == 0) return@LaunchedEffect
        if (saved.optInt("matrixTypographyPresetVersion", 0) < 1) {
            saved.put("matrixTypographyPresetVersion", 1)
            saved.put("signaturePagePlacement", "ALL")
            saved.put("signatureFontSize", 10.0)
            saved.put("titleFontSize", 14.0)
            saved.put("headingFontSize", 18.0)
            saved.put("itemNameFontSize", 14.0)
            saved.put("tableDataFontSize", 14.0)
            saved.put("totalFontSize", 16.0)
            saved.put("fontFamily", "monospace")
            saved.put("titleBold", true)
            saved.put("signatureBold", true)
            saved.put("headingsBold", false)
            saved.put("itemNamesBold", true)
            saved.put("tableDataBold", false)
            saved.put("totalsBold", true)
            saved.put("rowHeight", 40.0)
            saved.put("titleRepeatPlacement", "ALL")
            saved.put("titleTextColor", android.graphics.Color.BLACK)
            saved.put("headingTextColor", android.graphics.Color.BLACK)
            saved.put("itemNameTextColor", android.graphics.Color.BLACK)
            saved.put("tableDataTextColor", android.graphics.Color.BLACK)
            saved.put("totalTextColor", android.graphics.Color.BLACK)
            saved.put("signatureTextColor", android.graphics.Color.BLACK)
            categoryDesignPrefs.edit().putString(categoryDesignKey, saved.toString()).apply()
        }
        saved.optString("reportTitle").takeIf { it.isNotBlank() }?.let { reportTitle = it }
        if (saved.has("landscape")) landscape = saved.optBoolean("landscape", true)
        if (saved.has("onlyItemsWithStock")) onlyItemsWithStock = saved.optBoolean("onlyItemsWithStock", false)
        saved.optJSONArray("warehouses")?.let { array ->
            val validIds = warehouses.filterNot { it.name.trim() == "البشرية" }.map { it.id }.toSet()
            val restored = (0 until array.length()).map { array.optLong(it) }.filter { it in validIds }
            if (restored.isNotEmpty()) {
                selectedWarehouses.clear()
                selectedWarehouses.addAll(restored)
            }
        }
        saved.optJSONArray("statuses")?.let { array ->
            val restored = (0 until array.length()).map { array.optString(it) }
                .filter { it in selectableStatuses }
            if (restored.isNotEmpty()) {
                selectedStatuses.clear()
                selectedStatuses.addAll(restored)
                // Upgrade older saved category designs so both calculated columns
                // are enabled once; subsequent saves preserve the user's choices.
                if (saved.optInt("computedStatusVersion", 0) < 1) {
                    selectedStatuses.addAll(MATRIX_DERIVED_STATUSES.filterNot { it in selectedStatuses })
                }
            }
        }
        saved.optJSONArray("statusOrder")?.let { array ->
            val restored = (0 until array.length()).map { array.optString(it) }
                .filter { it in selectableStatuses }
            if (restored.isNotEmpty()) {
                val regularStatuses = selectableStatuses.filterNot { it in MATRIX_DERIVED_STATUSES }
                val restoredRegular = restored.filterNot { it in MATRIX_DERIVED_STATUSES }
                statusOrder.clear()
                statusOrder.add(MATRIX_RECEIVED_STATUS)
                statusOrder.addAll((restoredRegular + regularStatuses).distinct())
                statusOrder.add(MATRIX_OUTSIDE_READINESS_STATUS)
            }
        }
        if (saved.has("identityFill")) identityFill = Color(saved.optInt("identityFill", MATRIX_TOTAL_FILL.toInt()))
        fun restoreColorMap(key: String): Map<Int, Color> {
            val json = saved.optJSONObject(key) ?: return emptyMap()
            return json.keys().asSequence().mapNotNull { item ->
                item.toIntOrNull()?.let { index -> index to Color(json.optInt(item)) }
            }.toMap()
        }
        statusHeaderFills.clear(); statusHeaderFills.putAll(restoreColorMap("statusHeaderFills"))
        columnFills.clear(); columnFills.putAll(restoreColorMap("columnFills"))
        fun restoreNamedColorMap(key: String): Map<String, Color> {
            val json = saved.optJSONObject(key) ?: return emptyMap()
            return json.keys().asSequence().associateWith { Color(json.optInt(it)) }
        }
        statusLabelColorFills.clear(); statusLabelColorFills.putAll(restoreNamedColorMap("statusLabelColorFills"))
        statusDataColorFills.clear(); statusDataColorFills.putAll(restoreNamedColorMap("statusDataColorFills"))
        signaturePagePlacement = saved.optString("signaturePagePlacement", "ALL").ifBlank { "ALL" }
        signaturePrefs.edit().putString("pagePlacement", signaturePagePlacement).apply()
        if (saved.has("signatureFontSize")) {
            signatureFontSize = saved.optDouble("signatureFontSize", 12.0).toFloat().coerceIn(10f, 20f)
            signaturePrefs.edit().putFloat("fontSize", signatureFontSize).apply()
        }
        titleFontSize = saved.optDouble("titleFontSize", titleFontSize.toDouble()).toFloat().coerceIn(10f, 30f)
        headingFontSize = saved.optDouble("headingFontSize", headingFontSize.toDouble()).toFloat().coerceIn(8f, 24f)
        itemNameFontSize = saved.optDouble("itemNameFontSize", itemNameFontSize.toDouble()).toFloat().coerceIn(8f, 24f)
        tableDataFontSize = saved.optDouble("tableDataFontSize", tableDataFontSize.toDouble()).toFloat().coerceIn(8f, 24f)
        totalFontSize = saved.optDouble("totalFontSize", totalFontSize.toDouble()).toFloat().coerceIn(8f, 24f)
        textFontFamily = saved.optString("fontFamily", textFontFamily).takeIf { it in setOf("sans-serif", "serif", "monospace") } ?: "monospace"
        titleBold = saved.optBoolean("titleBold", titleBold)
        signatureBold = saved.optBoolean("signatureBold", signatureBold)
        headingsBold = saved.optBoolean("headingsBold", headingsBold)
        itemNamesBold = saved.optBoolean("itemNamesBold", itemNamesBold)
        tableDataBold = saved.optBoolean("tableDataBold", tableDataBold)
        totalsBold = saved.optBoolean("totalsBold", totalsBold)
        reportRowHeight = saved.optDouble("rowHeight", reportRowHeight.toDouble()).toFloat().coerceIn(18f, 42f)
        titleRepeatPlacement = saved.optString("titleRepeatPlacement", titleRepeatPlacement)
            .takeIf { it == "FIRST" || it == "ALL" } ?: "ALL"
        titleTextColor = Color(saved.optInt("titleTextColor", titleTextColor.toArgb()))
        headingTextColor = Color(saved.optInt("headingTextColor", headingTextColor.toArgb()))
        itemNameTextColor = Color(saved.optInt("itemNameTextColor", itemNameTextColor.toArgb()))
        tableDataTextColor = Color(saved.optInt("tableDataTextColor", tableDataTextColor.toArgb()))
        totalTextColor = Color(saved.optInt("totalTextColor", totalTextColor.toArgb()))
        signatureTextColor = Color(saved.optInt("signatureTextColor", signatureTextColor.toArgb()))
        signaturePrefs.edit()
            .putFloat("fontSize", signatureFontSize)
            .putFloat("titleFontSize", titleFontSize)
            .putFloat("headingFontSize", headingFontSize)
            .putFloat("itemNameFontSize", itemNameFontSize)
            .putFloat("tableDataFontSize", tableDataFontSize)
            .putFloat("totalFontSize", totalFontSize)
            .putString("fontFamily", textFontFamily)
            .putBoolean("titleBold", titleBold)
            .putBoolean("signatureBold", signatureBold)
            .putBoolean("headingsBold", headingsBold)
            .putBoolean("itemNamesBold", itemNamesBold)
            .putBoolean("tableDataBold", tableDataBold)
            .putBoolean("totalsBold", totalsBold)
            .putFloat("rowHeight", reportRowHeight)
            .putString("titleRepeatPlacement", titleRepeatPlacement)
            .putInt("titleTextColor", titleTextColor.toArgb())
            .putInt("headingTextColor", headingTextColor.toArgb())
            .putInt("itemNameTextColor", itemNameTextColor.toArgb())
            .putInt("tableDataTextColor", tableDataTextColor.toArgb())
            .putInt("totalTextColor", totalTextColor.toArgb())
            .putInt("signatureTextColor", signatureTextColor.toArgb())
            .apply()
        val signatures = saved.optJSONArray("signatures")
        if (signatures != null) {
            repeat(5) { index ->
                val row = signatures.optJSONObject(index) ?: JSONObject()
                signatureRanks[index] = row.optString("rank")
                signatureNames[index] = row.optString("name")
                signatureRoles[index] = row.optString("role")
            }
        }
    }

    val chosenWarehouses = warehouses.filter {
        it.id in selectedWarehouses && it.name.trim() != "البشرية"
    }
    // Keep the calculated summary states pinned: "المستلم" is always first
    // and "خارج الجاهزية" is always last, regardless of saved/custom ordering.
    val chosenStatuses = if (isAmmunitionCategory) {
        listOf(MATRIX_RECEIVED_STATUS)
    } else {
        buildList {
            if (MATRIX_RECEIVED_STATUS in selectedStatuses) add(MATRIX_RECEIVED_STATUS)
            addAll(
                statusOrder.filter {
                    it in selectableStatuses &&
                        it in selectedStatuses &&
                        it !in MATRIX_DERIVED_STATUSES
                }
            )
            if (MATRIX_OUTSIDE_READINESS_STATUS in selectedStatuses) add(MATRIX_OUTSIDE_READINESS_STATUS)
        }.distinct()
    }
    fun displayMatrixStatus(status: String): String =
        if (isAmmunitionCategory && status == MATRIX_RECEIVED_STATUS) "الكمية" else status
    val chosenItems = items.filter { it.category.ifBlank { "عام" } == category }
    val stockByPair = stocks.associateBy { it.warehouseId to it.itemId }
    val rows = remember(chosenItems, chosenWarehouses, chosenStatuses, serials, stocks, onlyItemsWithStock) {
        chosenItems.map { item ->
            val byWarehouse = chosenWarehouses.associate { warehouse ->
                val stock = stockByPair[warehouse.id to item.id]
                val activeSerials = serials.filter {
                    it.warehouseId == warehouse.id && it.itemId == item.id && !it.isExcluded && it.disbursedVoucherId == null
                }
                // "المستلم" is every current unit/quantity. "خارج الجاهزية" is
                // the received amount less the units explicitly marked "جاهز".
                // The result is calculated per warehouse, then used by the total columns.
                // The warehouse table stores one row per unit for non-serialised
                // categories too. Use those rows whenever present; fall back to the
                // aggregate balance only for legacy items without unit-row details.
                val hasUnitRows = activeSerials.isNotEmpty()
                val receivedCount = if (hasUnitRows) {
                    activeSerials.sumOf { it.quantity.coerceAtLeast(0).toDouble() }
                } else {
                    (stock?.currentStock ?: 0.0).coerceAtLeast(0.0)
                }
                val readyCount = activeSerials.asSequence()
                    .filter { reportStatusMatches(it.status, MATRIX_READY_STATUS) }
                    .sumOf { it.quantity.coerceAtLeast(0).toDouble() }
                val counts = chosenStatuses.associateWith { status ->
                    when {
                        reportStatusMatches(status, MATRIX_RECEIVED_STATUS) -> receivedCount
                        reportStatusMatches(status, MATRIX_OUTSIDE_READINESS_STATUS) ->
                            (receivedCount - readyCount).coerceAtLeast(0.0)
                        else -> activeSerials.asSequence()
                            .filter { reportStatusMatches(it.status, status) }
                            .sumOf { it.quantity.coerceAtLeast(0).toDouble() }
                    }
                }
                warehouse.id to counts
            }
            MatrixRow(item, byWarehouse)
        }.filter { row ->
            !onlyItemsWithStock || chosenWarehouses.any { warehouse ->
                val hasActiveUnitRows = serials.any { record ->
                    record.warehouseId == warehouse.id && record.itemId == row.item.id &&
                        !record.isExcluded && record.disbursedVoucherId == null
                }
                hasActiveUnitRows ||
                    (stockByPair[warehouse.id to row.item.id]?.currentStock ?: 0.0) > 0.0001
            }
        }
    }

    // The report's logical order is right-to-left: sequence, item name, warehouse groups, grand total.
    val warehouseColumnGroups = buildList {
        var nextColumn = 2
        chosenWarehouses.forEach { warehouse ->
            if (chosenStatuses.isNotEmpty()) {
                add(MatrixHeaderGroup(warehouse.name, nextColumn, nextColumn + chosenStatuses.lastIndex))
                nextColumn += chosenStatuses.size
            }
        }
    }
    val totalStartColumn = 2 + chosenWarehouses.size * chosenStatuses.size
    val totalGroup = MatrixHeaderGroup("الإجمالي", totalStartColumn, totalStartColumn + chosenStatuses.lastIndex)
    val headers = buildList {
        add("م")
        add("اسم الصنف")
        chosenWarehouses.forEach { warehouse -> chosenStatuses.forEach { status -> add(warehouse.name + " — " + displayMatrixStatus(status)) } }
        chosenStatuses.forEach { add("الإجمالي — " + displayMatrixStatus(it)) }
    }
    val groupHeaderRow = MutableList(headers.size) { "" }.apply {
        this[0] = "م"
        this[1] = "اسم الصنف"
        warehouseColumnGroups.forEach { this[it.startIndex] = it.label }
        if (chosenStatuses.isNotEmpty()) this[totalGroup.startIndex] = totalGroup.label
    }
    val statusHeaderRow = MutableList(headers.size) { "" }.apply {
        chosenWarehouses.forEachIndexed { warehouseIndex, _ ->
            chosenStatuses.forEachIndexed { statusIndex, status ->
                this[2 + warehouseIndex * chosenStatuses.size + statusIndex] = displayMatrixStatus(status)
            }
        }
        chosenStatuses.forEachIndexed { statusIndex, status ->
            this[totalStartColumn + statusIndex] = displayMatrixStatus(status)
        }
    }
    val matrixHeaderRows = listOf(groupHeaderRow, statusHeaderRow)
    val matrixHeaderGroups = warehouseColumnGroups + listOf(totalGroup)
    val verticalHeaderColumns = (2 until headers.size).toSet()
    fun colorToArgb(color: Color): String = String.format(Locale.US, "%08X", color.toArgb())
    val columnFillArgb = columnFills.mapValues { (_, color) -> colorToArgb(color) }
    val statusHeaderFillArgb = statusHeaderFills.mapValues { (_, color) -> colorToArgb(color) }
    val statusLabelColorArgb = statusLabelColorFills.mapValues { (_, color) -> colorToArgb(color) }
    val statusDataColorArgb = statusDataColorFills.mapValues { (_, color) -> colorToArgb(color) }
    val statusLabelColorByColumnArgb = statusHeaderRow.mapIndexedNotNull { index, status ->
        statusLabelColorArgb[status]?.let { index to it }
    }.toMap()
    val statusDataColorByColumnArgb = statusHeaderRow.mapIndexedNotNull { index, status ->
        statusDataColorArgb[status]?.let { index to it }
    }.toMap()
    fun formatMatrixDetailCount(value: Double): String =
        if (kotlin.math.abs(value) < 0.0001) "" else formatMatrixCount(value)

    val tableRows = rows.mapIndexed { index, row ->
        buildList {
            add((index + 1).toString())
            add(row.item.name)
            chosenWarehouses.forEach { warehouse ->
                chosenStatuses.forEach { status ->
                    add(formatMatrixDetailCount(row.counts[warehouse.id]?.get(status) ?: 0.0))
                }
            }
            // The right-most totals columns intentionally keep zero values visible.
            chosenStatuses.forEach { status ->
                add(formatMatrixCount(chosenWarehouses.sumOf { row.counts[it.id]?.get(status) ?: 0.0 }))
            }
        }
    }
    val totals = headers.indices.map { column ->
        if (column == 0) "الإجمالي"
        else if (column == 1) ""
        else formatMatrixCount(tableRows.sumOf { it.getOrNull(column)?.toDoubleOrNull() ?: 0.0 })
    }

    fun excelColumn(index: Int): String {
        var number = index + 1
        val name = StringBuilder()
        while (number > 0) {
            val remainder = (number - 1) % 26
            name.append(('A'.code + remainder).toChar())
            number = (number - 1) / 26
        }
        return name.reverse().toString()
    }
    val headerMergeRanges = buildList {
        repeat(2) { index -> add(excelColumn(index) + "2:" + excelColumn(index) + "3") }
        matrixHeaderGroups.forEach { group ->
            add(excelColumn(group.startIndex) + "2:" + excelColumn(group.endIndex) + "2")
        }
    }

    fun saveCurrentCategoryDesign() {
        if (category.isBlank()) {
            makeCenteredToast(context, "اختر الفئة أولاً.", Toast.LENGTH_SHORT).show()
            return
        }
        val design = JSONObject().apply {
            put("matrixTypographyPresetVersion", 1)
            put("category", category)
            put("reportTitle", reportTitle)
            put("landscape", landscape)
            put("onlyItemsWithStock", onlyItemsWithStock)
            put("warehouses", JSONArray(selectedWarehouses.toList()))
            put("statuses", JSONArray(chosenStatuses))
            put("computedStatusVersion", 1)
            put("statusOrder", JSONArray(statusOrder.toList()))
            put("identityFill", identityFill.toArgb())
            put("statusHeaderFills", JSONObject().apply { statusHeaderFills.forEach { (key, value) -> put(key.toString(), value.toArgb()) } })
            put("columnFills", JSONObject().apply { columnFills.forEach { (key, value) -> put(key.toString(), value.toArgb()) } })
            put("statusLabelColorFills", JSONObject().apply { statusLabelColorFills.forEach { (key, value) -> put(key, value.toArgb()) } })
            put("statusDataColorFills", JSONObject().apply { statusDataColorFills.forEach { (key, value) -> put(key, value.toArgb()) } })
            put("signaturePagePlacement", signaturePagePlacement)
            put("signatureFontSize", signatureFontSize.toDouble())
            put("titleFontSize", titleFontSize.toDouble())
            put("headingFontSize", headingFontSize.toDouble())
            put("itemNameFontSize", itemNameFontSize.toDouble())
            put("tableDataFontSize", tableDataFontSize.toDouble())
            put("totalFontSize", totalFontSize.toDouble())
            put("fontFamily", textFontFamily)
            put("titleBold", titleBold)
            put("signatureBold", signatureBold)
            put("headingsBold", headingsBold)
            put("itemNamesBold", itemNamesBold)
            put("tableDataBold", tableDataBold)
            put("totalsBold", totalsBold)
            put("rowHeight", reportRowHeight.toDouble())
            put("titleRepeatPlacement", titleRepeatPlacement)
            put("titleTextColor", titleTextColor.toArgb())
            put("headingTextColor", headingTextColor.toArgb())
            put("itemNameTextColor", itemNameTextColor.toArgb())
            put("tableDataTextColor", tableDataTextColor.toArgb())
            put("totalTextColor", totalTextColor.toArgb())
            put("signatureTextColor", signatureTextColor.toArgb())
            put("signatures", JSONArray((0 until 5).map { index ->
                JSONObject().put("rank", signatureRanks[index]).put("name", signatureNames[index]).put("role", signatureRoles[index])
            }))
        }
        categoryDesignPrefs.edit().putString(categoryDesignKey, design.toString()).apply()
        makeCenteredToast(context, "تم حفظ تصميم فئة «$category».", Toast.LENGTH_LONG).show()
    }

    fun buildCurrentReportJson(): String {
        val year = selectedYear.toIntOrNull() ?: error("أدخل سنة صحيحة.")
        require(year in 2000..2200) { "السنة يجب أن تكون بين 2000 و2200." }
        require(selectedMonth in 1..12) { "اختر شهراً صحيحاً." }
        require(reportTitle.isNotBlank()) { "أدخل اسم التقرير." }
        require(category.isNotBlank()) { "اختر الفئة أولاً." }
        require(chosenWarehouses.isNotEmpty()) { "اختر مخزناً واحداً على الأقل." }
        require(chosenStatuses.isNotEmpty()) { "اختر حالة واحدة على الأقل." }
        val categoryKey = matrixCategoryKey(category)
        val reportName = category + " - " + monthDisplay(selectedMonth, year)
        return JSONObject().apply {
            put("reportType", "inventory_matrix_monthly")
            put("reportTitle", reportTitle.trim())
            put("landscape", landscape)
            put("onlyItemsWithStock", onlyItemsWithStock)
            put("reportName", reportName)
            put("category", category)
            put("categoryKey", categoryKey)
            put("month", selectedMonth)
            put("year", year)
            put("identityFillArgb", colorToArgb(identityFill))
            put("statusHeaderFillArgb", JSONObject().apply {
                statusHeaderFillArgb.forEach { (column, color) -> put(column.toString(), color) }
            })
            put("statusHeaderColorArgb", JSONObject().apply {
                statusLabelColorArgb.forEach { (status, color) -> put(status, color) }
            })
            put("statusDataColorArgb", JSONObject().apply {
                statusDataColorArgb.forEach { (status, color) -> put(status, color) }
            })
            put("revision", System.currentTimeMillis())
            put("monthKey", year.toString() + "-" + selectedMonth.toString().padStart(2, '0'))
            put("warehouses", JSONArray(chosenWarehouses.map { JSONObject().put("id", it.id).put("name", it.name) }))
            put("statuses", JSONArray(chosenStatuses))
            put("headers", JSONArray(headers))
            put("headerRows", JSONArray(matrixHeaderRows.map { JSONArray(it) }))
            put("headerGroups", JSONArray(matrixHeaderGroups.map {
                JSONObject().put("label", it.label).put("start", it.startIndex).put("end", it.endIndex)
            }))
            put("headerMergeRanges", JSONArray(headerMergeRanges))
            put("columnFillArgb", JSONObject().apply { columnFillArgb.forEach { (column, color) -> put(column.toString(), color) } })
            put("rows", JSONArray(tableRows.map { JSONArray(it) }))
            put("totals", JSONArray(totals))
            put("signaturePagePlacement", signaturePagePlacement)
            put("signatureFontSize", signatureFontSize.toDouble())
            put("titleFontSize", titleFontSize.toDouble())
            put("headingFontSize", headingFontSize.toDouble())
            put("itemNameFontSize", itemNameFontSize.toDouble())
            put("tableDataFontSize", tableDataFontSize.toDouble())
            put("totalFontSize", totalFontSize.toDouble())
            put("fontFamily", textFontFamily)
            put("titleBold", titleBold)
            put("signatureBold", signatureBold)
            put("headingsBold", headingsBold)
            put("itemNamesBold", itemNamesBold)
            put("tableDataBold", tableDataBold)
            put("totalsBold", totalsBold)
            put("rowHeight", reportRowHeight.toDouble())
            put("titleRepeatPlacement", titleRepeatPlacement)
            put("titleTextColor", titleTextColor.toArgb())
            put("headingTextColor", headingTextColor.toArgb())
            put("itemNameTextColor", itemNameTextColor.toArgb())
            put("tableDataTextColor", tableDataTextColor.toArgb())
            put("totalTextColor", totalTextColor.toArgb())
            put("signatureTextColor", signatureTextColor.toArgb())
            put("signatures", JSONArray((0 until 5).map { index ->
                JSONObject().put("rank", signatureRanks[index]).put("name", signatureNames[index]).put("role", signatureRoles[index])
            }))
        }.toString()
    }

    fun createPdfForReport(json: JSONObject): File {
        val reportHeaders = jsonArrayStrings(json, "headers")
        val reportHeaderRows = jsonHeaderRows(json)
        val reportGroups = jsonHeaderGroups(json)
        val reportRows = jsonRows(json)
        val reportTotals = jsonArrayStrings(json, "totals")
        return MatrixReportFiles.createPdf(
            context,
            json.optString("reportTitle").ifBlank { json.optString("reportName") },
            reportHeaders,
            reportHeaderRows,
            reportGroups,
            reportRows,
            reportTotals,
            jsonSignatures(json, "rank"),
            jsonSignatures(json, "name"),
            jsonSignatures(json, "role"),
            identityFillArgb = jsonColorInt(json, "identityFillArgb", android.graphics.Color.rgb(221, 232, 244)),
            statusHeaderFillArgb = jsonColorInts(json, "statusHeaderFillArgb"),
            columnFillArgb = jsonColorInts(json, "columnFillArgb"),
            statusHeaderColorArgb = jsonNamedColorInts(json, "statusColorArgb") +
                jsonNamedColorInts(json, "statusHeaderColorArgb"),
            statusDataColorArgb = jsonNamedColorInts(json, "statusColorArgb") +
                jsonNamedColorInts(json, "statusDataColorArgb"),
            landscape = json.optBoolean("landscape", true),
            signaturePagePlacement = json.optString("signaturePagePlacement", "ALL"),
            signatureFontSize = json.optDouble("signatureFontSize", 10.0).toFloat().coerceIn(10f, 20f),
            titleFontSize = json.optDouble("titleFontSize", 14.0).toFloat().coerceIn(10f, 30f),
            headingFontSize = json.optDouble("headingFontSize", 18.0).toFloat().coerceIn(8f, 24f),
            itemNameFontSize = json.optDouble("itemNameFontSize", 14.0).toFloat().coerceIn(8f, 24f),
            tableDataFontSize = json.optDouble("tableDataFontSize", 14.0).toFloat().coerceIn(8f, 24f),
            totalFontSize = json.optDouble("totalFontSize", 16.0).toFloat().coerceIn(8f, 24f),
            textFontFamily = json.optString("fontFamily", "monospace"),
            titleBold = json.optBoolean("titleBold", true),
            signatureBold = json.optBoolean("signatureBold", true),
            headingsBold = json.optBoolean("headingsBold", false),
            itemNamesBold = json.optBoolean("itemNamesBold", true),
            tableDataBold = json.optBoolean("tableDataBold", false),
            totalsBold = json.optBoolean("totalsBold", true),
            rowHeight = json.optDouble("rowHeight", 40.0).toFloat().coerceIn(18f, 42f),
            titleRepeatPlacement = json.optString("titleRepeatPlacement", "ALL"),
            titleTextColor = json.optInt("titleTextColor", android.graphics.Color.BLACK),
            headingTextColor = json.optInt("headingTextColor", android.graphics.Color.BLACK),
            itemNameTextColor = json.optInt("itemNameTextColor", android.graphics.Color.BLACK),
            tableDataTextColor = json.optInt("tableDataTextColor", android.graphics.Color.BLACK),
            totalTextColor = json.optInt("totalTextColor", android.graphics.Color.BLACK),
            signatureTextColor = json.optInt("signatureTextColor", android.graphics.Color.BLACK)
        )
    }

    fun createExcelForReport(json: JSONObject): File {
        val reportHeaders = jsonArrayStrings(json, "headers")
        val reportRows = jsonRows(json)
        val reportTotals = jsonArrayStrings(json, "totals")
        val merges = jsonArrayStrings(json, "headerMergeRanges")
        val legacyStatusColors = jsonNamedColorStrings(json, "statusColorArgb")
        val savedStatusHeaderColors = legacyStatusColors + jsonNamedColorStrings(json, "statusHeaderColorArgb")
        val savedStatusDataColors = legacyStatusColors + jsonNamedColorStrings(json, "statusDataColorArgb")
        val savedStatusHeaders = jsonHeaderRows(json).getOrNull(1).orEmpty()
        val savedStatusHeaderColumnColors = savedStatusHeaders.mapIndexedNotNull { index, status ->
            savedStatusHeaderColors[status]?.let { index to it }
        }.toMap()
        val savedStatusDataColumnColors = savedStatusHeaders.mapIndexedNotNull { index, status ->
            savedStatusDataColors[status]?.let { index to it }
        }.toMap()
        return ExcelWorkbookWriter.create(
            context = context,
            title = json.optString("reportTitle").ifBlank { json.optString("reportName") },
            headers = reportHeaders,
            rows = reportRows + listOf(reportTotals),
            totalRowIndices = setOf(reportRows.size),
            headerRows = jsonHeaderRows(json),
            headerMergeRanges = merges,
            verticalHeaderColumns = (2 until reportHeaders.size).toSet(),
            columnFillArgb = jsonColumnColors(json) + savedStatusDataColumnColors,
            headerFillArgb = jsonColorStrings(json, "statusHeaderFillArgb") + savedStatusHeaderColumnColors,
            totalFillArgb = json.optString("identityFillArgb").takeIf { it.matches(Regex("[0-9A-Fa-f]{8}")) }
                ?: "FFDDE8F4"
        )
    }

    // Show all saved monthly matrix reports locally. In Google Drive, always
    // show first-model references even when their local and cloud revisions match.
    val remoteOnlyReports = remember(cloudReferences, localReports) {
        cloudReferences.filter { remote ->
            if (isFirstModelMatrixReport(remote.categoryKey, remote.category)) {
                true
            } else {
                val local = localReports.firstOrNull {
                    it.categoryKey == remote.categoryKey && it.month == remote.month && it.year == remote.year
                }
                if (local == null) {
                    true
                } else {
                    val localRevision = local.json.optLong("revision", 0L)
                    when {
                        remote.revision > 0L && localRevision > 0L ->
                            remote.revision != localRevision
                        remote.updatedAtMillis > 0L ->
                            remote.updatedAtMillis > local.file.lastModified()
                        else -> false
                    }
                }
            }
        }
    }

    val localMatrixCategoryCounts = remember(localReports) { localReports.groupingBy { it.categoryKey }.eachCount() }
    val localMatrixCategoryKeys = localMatrixCategoryCounts.keys.sortedBy { key ->
        localReports.firstOrNull { it.categoryKey == key }?.category.orEmpty()
    }
    val pendingCloudUploadReports = remember(localReports, cloudReferences) {
        localReports.filter { local ->
            cloudReferences.none {
                it.categoryKey == local.categoryKey && it.month == local.month && it.year == local.year &&
                    it.revision > 0L && it.revision == local.json.optLong("revision", 0L)
            }
        }
    }
    val cloudMatrixCategoryCounts = remember(remoteOnlyReports) {
        remoteOnlyReports.groupingBy { it.categoryKey }.eachCount()
    }
    val cloudMatrixCategoryKeys = cloudMatrixCategoryCounts.keys.sortedBy { key ->
        remoteOnlyReports.firstOrNull { it.categoryKey == key }?.category.orEmpty()
    }
    val savedComparisonCategoryCounts = remember(savedComparisons) { savedComparisons.groupingBy { it.categoryKey }.eachCount() }
    val savedComparisonCategoryKeys = savedComparisonCategoryCounts.keys.sortedBy { key ->
        savedComparisons.firstOrNull { it.categoryKey == key }?.category.orEmpty()
    }
    LaunchedEffect(localMatrixCategoryKeys) {
        if (localArchiveCategoryFilter != "ALL" && localArchiveCategoryFilter !in localMatrixCategoryKeys) {
            localArchiveCategoryFilter = "ALL"
        }
    }
    LaunchedEffect(cloudMatrixCategoryKeys) {
        if (cloudArchiveCategoryFilter != "ALL" && cloudArchiveCategoryFilter !in cloudMatrixCategoryKeys) {
            cloudArchiveCategoryFilter = "ALL"
        }
    }
    LaunchedEffect(savedComparisonCategoryKeys) {
        if (comparisonArchiveCategoryFilter != "ALL" && comparisonArchiveCategoryFilter !in savedComparisonCategoryKeys) {
            comparisonArchiveCategoryFilter = "ALL"
        }
    }
    val filteredLocalMatrixReports = localReports.filter {
        localArchiveCategoryFilter == "ALL" || it.categoryKey == localArchiveCategoryFilter
    }
    val filteredRemoteMatrixReports = remoteOnlyReports.filter {
        cloudArchiveCategoryFilter == "ALL" || it.categoryKey == cloudArchiveCategoryFilter
    }
    val filteredSavedComparisons = savedComparisons.filter {
        comparisonArchiveCategoryFilter == "ALL" || it.categoryKey == comparisonArchiveCategoryFilter
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(6.dp),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("النموذج الأول", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("تقرير جرد المخازن", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onDismiss) { Text("إغلاق") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MatrixNavButton("الإعدادات", page == "setup") { page = "setup" }
                    MatrixNavButton("المعاينة المباشرة", page == "preview") { page = "preview" }
                    MatrixNavButton("التصاميم المحفوظة", page == "designs") {
                        page = "designs"
                    }
                    MatrixNavButton("المراجع المحلية", page == "saved") {
                        localReports = loadLocalMatrixReports(context)
                        page = "saved"
                        viewModel.refreshMonthlyReportReferences(context)
                    }
                    MatrixNavButton("Google Drive", page == "cloud") {
                        page = "cloud"
                        viewModel.refreshMonthlyReportReferences(context)
                    }
                    MatrixNavButton("المقارنات المحفوظة (${savedComparisons.size})", page == "savedComparisons") {
                        savedComparisons = loadSavedMatrixComparisons(context)
                        page = "savedComparisons"
                    }
                }

                when (page) {
                    "setup" -> {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = reportTitle,
                                onValueChange = { reportTitle = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("اسم التقرير الذي يظهر في أعلى الصفحة") },
                                singleLine = true
                            )
                            Text("اتجاه الورقة", fontWeight = FontWeight.Bold)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    modifier = Modifier.weight(1f),
                                    selected = landscape,
                                    onClick = { landscape = true },
                                    label = { Text("أفقي") }
                                )
                                FilterChip(
                                    modifier = Modifier.weight(1f),
                                    selected = !landscape,
                                    onClick = { landscape = false },
                                    label = { Text("عمودي") }
                                )
                            }
                            Text("الفئة", fontWeight = FontWeight.Bold)
                            Box {
                                OutlinedButton(onClick = { categoryMenu = true }) {
                                    Text(category.ifBlank { "اختر الفئة" })
                                }
                                DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                                    categories.forEach { value ->
                                        DropdownMenuItem(
                                            text = { Text(value) },
                                            onClick = { category = value; categoryMenu = false }
                                        )
                                    }
                                }
                            }
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { saveCurrentCategoryDesign() },
                                enabled = category.isNotBlank()
                            ) { Text("حفظ تصميم هذه الفئة") }
                            Text("الأصناف في التقرير", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = !onlyItemsWithStock,
                                    onClick = { onlyItemsWithStock = false },
                                    label = { Text("كافة الأصناف") }
                                )
                                FilterChip(
                                    selected = onlyItemsWithStock,
                                    onClick = { onlyItemsWithStock = true },
                                    label = { Text("الأصناف ذات المخزون فقط") }
                                )
                            }
                            Text("الفترة المرجعية للجرد الشهري", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(modifier = Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { monthMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                        Text(MATRIX_MONTH_NAMES[selectedMonth - 1])
                                    }
                                    DropdownMenu(expanded = monthMenu, onDismissRequest = { monthMenu = false }) {
                                        MATRIX_MONTH_NAMES.forEachIndexed { index, monthName ->
                                            DropdownMenuItem(
                                                text = { Text(monthName) },
                                                onClick = { selectedMonth = index + 1; monthMenu = false }
                                            )
                                        }
                                    }
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { yearMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(selectedYear) }
                                    DropdownMenu(expanded = yearMenu, onDismissRequest = { yearMenu = false }) {
                                        ((today.get(Calendar.YEAR) - 10)..(today.get(Calendar.YEAR) + 5)).forEach { year ->
                                            DropdownMenuItem(text = { Text(year.toString()) }, onClick = { selectedYear = year.toString(); yearMenu = false })
                                        }
                                    }
                                }
                            }
                            Text("المخازن المختارة (" + chosenWarehouses.size + ")", fontWeight = FontWeight.Bold)
                            OutlinedButton(onClick = { showWarehouseChoices = !showWarehouseChoices }) {
                                Text(if (showWarehouseChoices) "إخفاء قائمة المخازن" else "اختيار المخازن")
                            }
                            if (showWarehouseChoices) {
                                warehouses.filterNot { it.name.trim() == "البشرية" }.forEach { warehouse ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            if (warehouse.id in selectedWarehouses) selectedWarehouses.remove(warehouse.id)
                                            else selectedWarehouses.add(warehouse.id)
                                        },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = warehouse.id in selectedWarehouses,
                                            onCheckedChange = { checked ->
                                                if (checked) selectedWarehouses.add(warehouse.id) else selectedWarehouses.remove(warehouse.id)
                                            }
                                        )
                                        Text(warehouse.name)
                                    }
                                }
                            }
                            Text(
                                (if (isAmmunitionCategory) "أعمدة الكمية المختارة (" else "الحالات المختارة (") +
                                    chosenStatuses.size + ")",
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedButton(onClick = { showStatusChoices = !showStatusChoices }) {
                                Text(if (showStatusChoices) "إخفاء الحالات" else "اختيار الحالات")
                            }
                            if (showStatusChoices) {
                                statusOrder.filter { it in selectableStatuses }.forEach { status ->
                                    key(status) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = status in selectedStatuses,
                                                onCheckedChange = { checked ->
                                                    if (checked && status !in selectedStatuses) selectedStatuses.add(status)
                                                    else if (!checked && status in selectedStatuses) selectedStatuses.remove(status)
                                                }
                                            )
                                            Text(
                                                displayMatrixStatus(status),
                                                modifier = Modifier.padding(start = 8.dp).combinedClickable(
                                                    onClick = {
                                                        if (status in selectedStatuses) selectedStatuses.remove(status)
                                                        else selectedStatuses.add(status)
                                                    },
                                                    onLongClick = { statusToReorder = status }
                                                ),
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (statusToReorder == status && status !in MATRIX_DERIVED_STATUSES) {
                                                TextButton(onClick = {
                                                    val i = statusOrder.indexOf(status)
                                                    // Never allow regular states to move above "المستلم".
                                                    if (i > 1) {
                                                        val moved = statusOrder.removeAt(i)
                                                        statusOrder.add(i - 1, moved)
                                                    }
                                                }) { Text("↑") }
                                                TextButton(onClick = {
                                                    val i = statusOrder.indexOf(status)
                                                    // Never allow regular states to move below "خارج الجاهزية".
                                                    if (i in 1 until (statusOrder.lastIndex - 1).coerceAtLeast(1)) {
                                                        val moved = statusOrder.removeAt(i)
                                                        statusOrder.add(i + 1, moved)
                                                    }
                                                }) { Text("↓") }
                                                TextButton(onClick = { statusToReorder = null }) { Text("تم") }
                                            }
                                        }
                                    }
                                }
                                Text("اضغط مطولاً على الحالة لإظهار أزرار تقديمها أو تأخيرها في ترتيب التقرير.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = { showSignatureFields = !showSignatureFields }) {
                                Text(if (showSignatureFields) "إخفاء بيانات مسميات التوقيع" else "بيانات مسميات التوقيع")
                            }
                            if (showSignatureFields) {
                                val populatedSignatureIndexes = (0 until 5).filter { index ->
                                    signatureRanks[index].isNotBlank() ||
                                        signatureNames[index].isNotBlank() ||
                                        signatureRoles[index].isNotBlank()
                                }
                                val visibleSignatureIndexes = (populatedSignatureIndexes + listOfNotNull(addingSignatureIndex))
                                    .distinct().sorted()
                                Text("موضع التوقيعات في التقرير", fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    listOf(
                                        "FIRST" to "الورقة الأولى",
                                        "ALL" to "جميع الأوراق",
                                        "LAST" to "الورقة الأخيرة"
                                    ).forEach { (value, label) ->
                                        FilterChip(
                                            selected = signaturePagePlacement == value,
                                            onClick = {
                                                signaturePagePlacement = value
                                                signaturePrefs.edit().putString("pagePlacement", value).apply()
                                            },
                                            label = { Text(label, fontSize = 11.sp) }
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    visibleSignatureIndexes.forEach { index ->
                                        Card(modifier = Modifier.width(190.dp)) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text("التوقيع " + (index + 1), fontWeight = FontWeight.Bold)
                                                OutlinedTextField(
                                                    value = signatureRanks[index],
                                                    onValueChange = {
                                                        signatureRanks[index] = it
                                                        signaturePrefs.edit().putString("rank_$index", it).apply()
                                                        if (it.isNotBlank()) addingSignatureIndex = null
                                                        else if (signatureNames[index].isBlank() && signatureRoles[index].isBlank()) addingSignatureIndex = null
                                                    },
                                                    modifier = Modifier.fillMaxWidth(),
                                                    label = { Text("الرتبة") },
                                                    singleLine = true
                                                )
                                                OutlinedTextField(
                                                    value = signatureNames[index],
                                                    onValueChange = {
                                                        signatureNames[index] = it
                                                        signaturePrefs.edit().putString("name_$index", it).apply()
                                                        if (it.isNotBlank()) addingSignatureIndex = null
                                                        else if (signatureRanks[index].isBlank() && signatureRoles[index].isBlank()) addingSignatureIndex = null
                                                    },
                                                    modifier = Modifier.fillMaxWidth(),
                                                    label = { Text("الاسم") },
                                                    singleLine = true
                                                )
                                                OutlinedTextField(
                                                    value = signatureRoles[index],
                                                    onValueChange = {
                                                        signatureRoles[index] = it
                                                        signaturePrefs.edit().putString("role_$index", it).apply()
                                                        if (it.isNotBlank()) addingSignatureIndex = null
                                                        else if (signatureRanks[index].isBlank() && signatureNames[index].isBlank()) addingSignatureIndex = null
                                                    },
                                                    modifier = Modifier.fillMaxWidth(),
                                                    label = { Text("الصفة") },
                                                    singleLine = true
                                                )
                                            }
                                        }
                                    }
                                }
                                if (populatedSignatureIndexes.size < 5) {
                                    OutlinedButton(
                                        onClick = {
                                            addingSignatureIndex = (0 until 5).firstOrNull { it !in populatedSignatureIndexes }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("إضافة مسمى توقيع") }
                                }
                            }
                            Text(
                                "سيتم حفظ أسماء التوقيعات تلقائياً لاستخدامها في التقارير القادمة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "اسم مرجع الشهر: " + category + " - " + monthDisplay(selectedMonth, selectedYear.toIntOrNull() ?: today.get(Calendar.YEAR)),
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "عدد الأصناف: " + rows.size + " — البشرية مستبعدة — لا يظهر عمود الوحدة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = reportTitle.isNotBlank() && category.isNotBlank() &&
                                    chosenWarehouses.isNotEmpty() && chosenStatuses.isNotEmpty() &&
                                    selectedYear.length == 4,
                                onClick = { page = "preview" },
                                modifier = Modifier.weight(1f)
                            ) { Text("المعاينة المباشرة") }
                            OutlinedButton(
                                enabled = category.isNotBlank() && selectedYear.length == 4 && chosenWarehouses.isNotEmpty() && chosenStatuses.isNotEmpty(),
                                onClick = {
                                    runCatching { buildCurrentReportJson() }
                                        .onSuccess { raw -> requestLocalReportSave(raw) }
                                        .onFailure { error -> makeCenteredToast(context, error.localizedMessage ?: "تعذر إنشاء مرجع الشهر", Toast.LENGTH_LONG).show() }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("حفظ محلي") }
                        }
                    }

                    "preview" -> {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            @Composable
                            fun FontSizeControl(
                                target: String,
                                label: String,
                                size: Int,
                                range: IntRange,
                                onSelect: (Int) -> Unit
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text("$label $size", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    Box {
                                        IconButton(onClick = { fontMenuTarget = target }) {
                                            Icon(Icons.Default.FormatSize, contentDescription = "اختيار حجم خط $label")
                                        }
                                        DropdownMenu(
                                            expanded = fontMenuTarget == target,
                                            onDismissRequest = { fontMenuTarget = "" }
                                        ) {
                                            range.forEach { value ->
                                                DropdownMenuItem(text = { Text("$value") }, onClick = {
                                                    onSelect(value)
                                                    fontMenuTarget = ""
                                                })
                                            }
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FontSizeControl("title", "العنوان", titleFontSize.toInt(), 10..30) {
                                    titleFontSize = it.toFloat(); signaturePrefs.edit().putFloat("titleFontSize", titleFontSize).apply()
                                }
                                FontSizeControl("heading", "العناوين", headingFontSize.toInt(), 8..24) {
                                    headingFontSize = it.toFloat(); signaturePrefs.edit().putFloat("headingFontSize", headingFontSize).apply()
                                }
                                FontSizeControl("item", "الأصناف", itemNameFontSize.toInt(), 8..24) {
                                    itemNameFontSize = it.toFloat(); signaturePrefs.edit().putFloat("itemNameFontSize", itemNameFontSize).apply()
                                }
                                FontSizeControl("data", "البيانات", tableDataFontSize.toInt(), 8..24) {
                                    tableDataFontSize = it.toFloat(); signaturePrefs.edit().putFloat("tableDataFontSize", tableDataFontSize).apply()
                                }
                                FontSizeControl("total", "الإجمالي", totalFontSize.toInt(), 8..24) {
                                    totalFontSize = it.toFloat(); signaturePrefs.edit().putFloat("totalFontSize", totalFontSize).apply()
                                }
                                FontSizeControl("signature", "التوقيع", signatureFontSize.toInt(), 10..20) {
                                    signatureFontSize = it.toFloat(); signaturePrefs.edit().putFloat("fontSize", signatureFontSize).apply()
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("ارتفاع الصفوف: ${reportRowHeight.toInt()}", style = MaterialTheme.typography.labelSmall)
                                Spacer(Modifier.weight(1f))
                                Slider(
                                    modifier = Modifier.weight(1.5f),
                                    value = reportRowHeight,
                                    onValueChange = { reportRowHeight = it; signaturePrefs.edit().putFloat("rowHeight", it).apply() },
                                    valueRange = 18f..42f,
                                    steps = 11
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                @Composable
                                fun StyleToggle(label: String, checked: Boolean, onClick: () -> Unit) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        IconButton(onClick = onClick) {
                                            Icon(
                                                Icons.Default.FormatBold,
                                                contentDescription = "تبديل الخط العريض: $label",
                                                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                                StyleToggle("العنوان", titleBold) {
                                    titleBold = !titleBold; signaturePrefs.edit().putBoolean("titleBold", titleBold).apply()
                                }
                                StyleToggle("العناوين", headingsBold) {
                                    headingsBold = !headingsBold; signaturePrefs.edit().putBoolean("headingsBold", headingsBold).apply()
                                }
                                StyleToggle("أسماء الأصناف", itemNamesBold) {
                                    itemNamesBold = !itemNamesBold; signaturePrefs.edit().putBoolean("itemNamesBold", itemNamesBold).apply()
                                }
                                StyleToggle("البيانات", tableDataBold) {
                                    tableDataBold = !tableDataBold; signaturePrefs.edit().putBoolean("tableDataBold", tableDataBold).apply()
                                }
                                StyleToggle("الإجمالي", totalsBold) {
                                    totalsBold = !totalsBold; signaturePrefs.edit().putBoolean("totalsBold", totalsBold).apply()
                                }
                                StyleToggle("التوقيعات", signatureBold) {
                                    signatureBold = !signatureBold; signaturePrefs.edit().putBoolean("signatureBold", signatureBold).apply()
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text("نوع الخط", style = MaterialTheme.typography.labelSmall)
                                Box {
                                    OutlinedButton(onClick = { fontFamilyMenuExpanded = true }) {
                                        Text(when (textFontFamily) {
                                            "serif" -> "Serif"
                                            "monospace" -> "Monospace"
                                            else -> "Sans"
                                        })
                                    }
                                    DropdownMenu(
                                        expanded = fontFamilyMenuExpanded,
                                        onDismissRequest = { fontFamilyMenuExpanded = false }
                                    ) {
                                        listOf("sans-serif" to "Sans", "serif" to "Serif", "monospace" to "Monospace").forEach { (value, label) ->
                                            DropdownMenuItem(text = { Text(label) }, onClick = {
                                                textFontFamily = value
                                                signaturePrefs.edit().putString("fontFamily", value).apply()
                                                fontFamilyMenuExpanded = false
                                            })
                                        }
                                    }
                                }
                                Text("لون النص", style = MaterialTheme.typography.labelSmall)
                                listOf(
                                    "signature" to "التوقيع",
                                    "title" to "العنوان",
                                    "heading" to "الرؤوس",
                                    "item" to "الأصناف",
                                    "data" to "البيانات",
                                    "total" to "الإجمالي"
                                ).forEach { (target, label) ->
                                    FilterChip(
                                        selected = colorTarget == target,
                                        onClick = { colorTarget = target },
                                        label = { Text(label, fontSize = 10.sp, maxLines = 1) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                textColorPalette.forEach { color ->
                                    Box(
                                        modifier = Modifier.size(28.dp)
                                            .background(color, RoundedCornerShape(6.dp))
                                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                                            .clickable {
                                                when (colorTarget) {
                                                    "signature" -> { signatureTextColor = color; signaturePrefs.edit().putInt("signatureTextColor", color.toArgb()).apply() }
                                                    "title" -> { titleTextColor = color; signaturePrefs.edit().putInt("titleTextColor", color.toArgb()).apply() }
                                                    "heading" -> { headingTextColor = color; signaturePrefs.edit().putInt("headingTextColor", color.toArgb()).apply() }
                                                    "item" -> { itemNameTextColor = color; signaturePrefs.edit().putInt("itemNameTextColor", color.toArgb()).apply() }
                                                    "data" -> { tableDataTextColor = color; signaturePrefs.edit().putInt("tableDataTextColor", color.toArgb()).apply() }
                                                    "total" -> { totalTextColor = color; signaturePrefs.edit().putInt("totalTextColor", color.toArgb()).apply() }
                                                }
                                            }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("تكرار العنوان", style = MaterialTheme.typography.labelSmall)
                                FilterChip(selected = titleRepeatPlacement == "FIRST", onClick = {
                                    titleRepeatPlacement = "FIRST"; signaturePrefs.edit().putString("titleRepeatPlacement", titleRepeatPlacement).apply()
                                }, label = { Text("الأولى") })
                                FilterChip(selected = titleRepeatPlacement == "ALL", onClick = {
                                    titleRepeatPlacement = "ALL"; signaturePrefs.edit().putString("titleRepeatPlacement", titleRepeatPlacement).apply()
                                }, label = { Text("الكل") })
                            }
                            MatrixTablePreview(
                                modifier = Modifier.weight(1f),
                                landscape = landscape,
                                reportTitle = reportTitle,
                                reportSubtitle = category + " — " + chosenWarehouses.size + " مخزن — " +
                                    chosenStatuses.size + " حالة — " +
                                    monthDisplay(selectedMonth, selectedYear.toIntOrNull() ?: today.get(Calendar.YEAR)),
                                headers = headers,
                                groups = matrixHeaderGroups,
                                statuses = chosenStatuses,
                                rows = tableRows,
                                totals = totals,
                                ranks = signatureRanks.toList(),
                                names = signatureNames.toList(),
                                roles = signatureRoles.toList(),
                                signaturePagePlacement = signaturePagePlacement,
                                signatureFontSize = signatureFontSize,
                                titleFontSize = titleFontSize,
                                headingFontSize = headingFontSize,
                                itemNameFontSize = itemNameFontSize,
                                tableDataFontSize = tableDataFontSize,
                                totalFontSize = totalFontSize,
                                textFontFamily = textFontFamily,
                                titleBold = titleBold,
                                signatureBold = signatureBold,
                                headingsBold = headingsBold,
                                itemNamesBold = itemNamesBold,
                                tableDataBold = tableDataBold,
                                totalsBold = totalsBold,
                                rowHeight = reportRowHeight,
                                titleRepeatPlacement = titleRepeatPlacement,
                                titleTextColor = titleTextColor,
                                headingTextColor = headingTextColor,
                                itemNameTextColor = itemNameTextColor,
                                tableDataTextColor = tableDataTextColor,
                                totalTextColor = totalTextColor,
                                signatureTextColor = signatureTextColor,
                                identityFill = identityFill,
                                statusHeaderFills = statusHeaderFills.toMap(),
                                statusLabelColorFills = statusLabelColorFills.toMap(),
                                statusDataColorFills = statusDataColorFills.toMap(),
                                columnFills = columnFills.toMap(),
                                onIdentityColor = { color -> identityFill = color },
                                onStatusLabelOnly = { status, color ->
                                    statusLabelColorFills[status] = color
                                    statusDataColorFills.remove(status)
                                },
                                onStatusLabelAndData = { status, color ->
                                    statusLabelColorFills[status] = color
                                    statusDataColorFills[status] = color
                                },
                                onColumnColor = { column, color -> columnFills[column] = color }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(onClick = { page = "setup" }) { Text("رجوع") }
                            Button(
                                enabled = !isSaving,
                                onClick = {
                                    scope.launch {
                                        isSaving = true
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                MatrixReportFiles.createPdf(
                                                    context, reportTitle, headers, matrixHeaderRows, matrixHeaderGroups,
                                                    tableRows, totals, signatureRanks, signatureNames, signatureRoles,
                                                    identityFillArgb = identityFill.toArgb(),
                                                    statusHeaderFillArgb = statusHeaderFills.mapValues { it.value.toArgb() },
                                                    columnFillArgb = columnFills.mapValues { it.value.toArgb() },
                                                     statusHeaderColorArgb = statusLabelColorFills.mapValues { it.value.toArgb() },
                                                     statusDataColorArgb = statusDataColorFills.mapValues { it.value.toArgb() },
                                                     landscape = landscape,
                                                     signaturePagePlacement = signaturePagePlacement,
                                                     signatureFontSize = signatureFontSize,
                                                     titleFontSize = titleFontSize,
                                                     headingFontSize = headingFontSize,
                                                     itemNameFontSize = itemNameFontSize,
                                                     tableDataFontSize = tableDataFontSize,
                                                     totalFontSize = totalFontSize,
                                                     textFontFamily = textFontFamily,
                                                     titleBold = titleBold,
                                                     signatureBold = signatureBold,
                                                     headingsBold = headingsBold,
                                                     itemNamesBold = itemNamesBold,
                                                     tableDataBold = tableDataBold,
                                                     totalsBold = totalsBold,
                                                     rowHeight = reportRowHeight,
                                                     titleRepeatPlacement = titleRepeatPlacement,
                                                     titleTextColor = titleTextColor.toArgb(),
                                                     headingTextColor = headingTextColor.toArgb(),
                                                     itemNameTextColor = itemNameTextColor.toArgb(),
                                                     tableDataTextColor = tableDataTextColor.toArgb(),
                                                     totalTextColor = totalTextColor.toArgb(),
                                                     signatureTextColor = signatureTextColor.toArgb()
                                                )
                                            }
                                        }.onSuccess { ReportGenerator.viewFile(context, it, "application/pdf") }
                                            .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء المعاينة", Toast.LENGTH_LONG).show() }
                                        isSaving = false
                                    }
                                }
                            ) { Text("معاينة PDF") }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                MatrixReportFiles.createPdf(
                                                    context, reportTitle, headers, matrixHeaderRows, matrixHeaderGroups,
                                                    tableRows, totals, signatureRanks, signatureNames, signatureRoles,
                                                    identityFillArgb = identityFill.toArgb(),
                                                    statusHeaderFillArgb = statusHeaderFills.mapValues { it.value.toArgb() },
                                                    columnFillArgb = columnFills.mapValues { it.value.toArgb() },
                                                     statusHeaderColorArgb = statusLabelColorFills.mapValues { it.value.toArgb() },
                                                     statusDataColorArgb = statusDataColorFills.mapValues { it.value.toArgb() },
                                                     landscape = landscape,
                                                     signaturePagePlacement = signaturePagePlacement,
                                                     signatureFontSize = signatureFontSize,
                                                     titleFontSize = titleFontSize,
                                                     headingFontSize = headingFontSize,
                                                     itemNameFontSize = itemNameFontSize,
                                                     tableDataFontSize = tableDataFontSize,
                                                     totalFontSize = totalFontSize,
                                                     textFontFamily = textFontFamily,
                                                     titleBold = titleBold,
                                                     signatureBold = signatureBold,
                                                     headingsBold = headingsBold,
                                                     itemNamesBold = itemNamesBold,
                                                     tableDataBold = tableDataBold,
                                                     totalsBold = totalsBold,
                                                     rowHeight = reportRowHeight,
                                                     titleRepeatPlacement = titleRepeatPlacement,
                                                     titleTextColor = titleTextColor.toArgb(),
                                                     headingTextColor = headingTextColor.toArgb(),
                                                     itemNameTextColor = itemNameTextColor.toArgb(),
                                                     tableDataTextColor = tableDataTextColor.toArgb(),
                                                     totalTextColor = totalTextColor.toArgb(),
                                                     signatureTextColor = signatureTextColor.toArgb()
                                                )
                                            }
                                        }.onSuccess { ReportGenerator.shareFile(context, it, "application/pdf", "حفظ تقرير الجرد PDF") }
                                            .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء PDF", Toast.LENGTH_LONG).show() }
                                    }
                                }
                            ) { Text("حفظ PDF") }
                            TextButton(
                                onClick = {
                                    runCatching {
                                        ExcelWorkbookWriter.create(
                                            context = context,
                                            title = reportTitle,
                                            headers = headers,
                                            rows = tableRows + listOf(totals),
                                            totalRowIndices = setOf(tableRows.size),
                                            headerRows = matrixHeaderRows,
                                            headerMergeRanges = headerMergeRanges,
                                            verticalHeaderColumns = verticalHeaderColumns,
                                            columnFillArgb = columnFillArgb + statusDataColorByColumnArgb,
                                            headerFillArgb = statusHeaderFillArgb + statusLabelColorByColumnArgb,
                                            totalFillArgb = colorToArgb(identityFill)
                                        )
                                    }.onSuccess {
                                        ReportGenerator.shareFile(context, it, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "حفظ تقرير الجرد Excel")
                                    }.onFailure {
                                        makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء Excel", Toast.LENGTH_LONG).show()
                                    }
                                }
                            ) { Text("حفظ Excel") }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TextButton(onClick = {
                                runCatching { buildCurrentReportJson() }
                                    .onSuccess { raw -> requestLocalReportSave(raw) }
                                    .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء المرجع", Toast.LENGTH_LONG).show() }
                            }) { Text("حفظ مرجع محلي") }
                            TextButton(
                                enabled = !isSavingLocalReport && !cloudBusy,
                                onClick = {
                                    runCatching { buildCurrentReportJson() }
                                        .onSuccess { raw -> requestLocalReportSave(raw, uploadToCloud = true) }
                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء المرجع", Toast.LENGTH_LONG).show() }
                                }
                            ) { Text("حفظ محلي + سحابي") }
                        }
                    }

                    "designs" -> {
                        val savedDesignCategories = categories.filter { savedCategory ->
                            categoryDesignPrefs.contains("design_" + matrixCategoryKey(savedCategory))
                        }
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("التصاميم المحفوظة حسب الفئة", fontWeight = FontWeight.Bold)
                            if (savedDesignCategories.isEmpty()) {
                                Text("لا توجد تصاميم محفوظة حتى الآن.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                savedDesignCategories.forEach { savedCategory ->
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(savedCategory, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                            TextButton(onClick = {
                                                category = savedCategory
                                                page = "setup"
                                            }) { Text("استخدام") }
                                            TextButton(onClick = { pendingCategoryDesignDelete = savedCategory }) {
                                                Text("حذف")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "saved" -> {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("مراجع الجرد الشهرية المحفوظة على هذا الجهاز", fontWeight = FontWeight.Bold)
                            if (cloudBusy) Text("جارٍ تنفيذ عملية سحابية...")
                            if (!cloudError.isNullOrBlank()) {
                                Text(cloudError.orEmpty(), color = MaterialTheme.colorScheme.error)
                            }
                            if (localReports.isEmpty()) {
                                Text("لا توجد مراجع شهرية محفوظة محلياً بعد.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (localMatrixCategoryKeys.isNotEmpty()) {
                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    Tab(
                                        selected = localArchiveCategoryFilter == "ALL",
                                        onClick = { localArchiveCategoryFilter = "ALL" },
                                        text = { Text("الكل (${localReports.size})", maxLines = 1) }
                                    )
                                    localMatrixCategoryKeys.forEach { key ->
                                        val label = localReports.firstOrNull { it.categoryKey == key }?.category.orEmpty()
                                        Tab(
                                            selected = localArchiveCategoryFilter == key,
                                            onClick = { localArchiveCategoryFilter = key },
                                            text = { Text("$label (${localMatrixCategoryCounts[key] ?: 0})", maxLines = 1) }
                                        )
                                    }
                                }
                            }
                            filteredLocalMatrixReports.forEach { report ->
                                val cloudCopy = cloudReferences.firstOrNull {
                                    it.categoryKey == report.categoryKey &&
                                        it.month == report.month &&
                                        it.year == report.year
                                }
                                val isUploaded = cloudCopy != null &&
                                    cloudCopy.revision > 0L &&
                                    cloudCopy.revision == report.json.optLong("revision", 0L)
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(report.displayName, fontWeight = FontWeight.Bold)
                                        Text("الفئة: " + report.category + " — " + monthDisplay(report.month, report.year), style = MaterialTheme.typography.bodySmall)
                                        Text(if (isUploaded) "محفوظ محلياً وسحابياً" else "محفوظ محلياً فقط", style = MaterialTheme.typography.labelSmall, color = if (isUploaded) Color(0xFF25824A) else MaterialTheme.colorScheme.onSurfaceVariant)
                                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            IconButton(onClick = {
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { createPdfForReport(report.json) } }
                                                        .onSuccess { ReportGenerator.viewFile(context, it, "application/pdf") }
                                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذرت معاينة المرجع", Toast.LENGTH_LONG).show() }
                                                }
                                            }) { Icon(Icons.Default.Visibility, contentDescription = "معاينة " + report.displayName) }
                                            IconButton(onClick = {
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { createPdfForReport(report.json) } }
                                                        .onSuccess { ReportGenerator.shareFile(context, it, "application/pdf", "حفظ " + report.displayName + " PDF") }
                                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء PDF", Toast.LENGTH_LONG).show() }
                                                }
                                            }) { Icon(Icons.Default.PictureAsPdf, contentDescription = "حفظ PDF") }
                                            IconButton(onClick = {
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { createExcelForReport(report.json) } }
                                                        .onSuccess { ReportGenerator.shareFile(context, it, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "حفظ " + report.displayName + " Excel") }
                                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء Excel", Toast.LENGTH_LONG).show() }
                                                }
                                            }) { Icon(Icons.Default.TableChart, contentDescription = "حفظ Excel") }
                                            TextButton(onClick = {
                                                if (report.file.name in compareSelection) compareSelection.remove(report.file.name)
                                                else if (compareSelection.size < 2) compareSelection.add(report.file.name)
                                            }) { Text(if (report.file.name in compareSelection) "تم التحديد" else "قارن") }
                                            if (!isUploaded) {
                                                TextButton(onClick = {
                                                    viewModel.uploadMonthlyReportReference(
                                                        context, report.displayName, report.category, report.categoryKey,
                                                        report.month, report.year, report.json.toString()
                                                    )
                                                }) { Text("رفع إلى Drive") }
                                            }
                                            TextButton(
                                                onClick = { pendingLocalReportDelete = report }
                                            ) { Text("حذف محلي") }
                                            if (cloudCopy != null) {
                                                TextButton(
                                                    enabled = !cloudBusy,
                                                    onClick = { pendingCloudReportDelete = cloudCopy }
                                                ) { Text("حذف سحابي") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { localReports = loadLocalMatrixReports(context); compareSelection.clear(); viewModel.refreshMonthlyReportReferences(context) }) { Text("تحديث") }
                            Button(
                                enabled = compareSelection.size == 2,
                                onClick = {
                                    val chosen = compareSelection.mapNotNull { key -> localReports.firstOrNull { it.file.name == key } }
                                    if (chosen.size == 2 && chosen[0].categoryKey == chosen[1].categoryKey) {
                                        comparison = buildMatrixComparison(chosen[0], chosen[1])
                                        page = "compare"
                                    } else {
                                        makeCenteredToast(context, "اختر تقريرين من الفئة نفسها للمقارنة.", Toast.LENGTH_LONG).show()
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("مقارنة التقريرين المحددين") }
                        }
                    }

                    "compare" -> {
                        val result = comparison
                        if (result == null) {
                            Text("اختر تقريرين من قائمة المراجع المحلية أولاً.")
                        } else {
                            Column(
                                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(result.title, fontWeight = FontWeight.Bold)
                                Text("القيمة الموجبة تعني زيادة، والسالبة تعني نقصاً.", style = MaterialTheme.typography.bodySmall)
                                MatrixTablePreview(
                                    reportTitle = result.title,
                                    reportSubtitle = "مقارنة بين التقريرين — القيمة الموجبة تعني زيادة والسالبة تعني نقصاً",
                                    headers = result.headers,
                                    groups = result.groups,
                                    statuses = result.statuses,
                                    rows = result.rows,
                                    totals = result.totals,
                                    ranks = emptyList(),
                                    names = emptyList(),
                                    roles = emptyList()
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { page = "saved" }) { Text("العودة للمراجع") }
                            Button(onClick = {
                                val r = comparison ?: return@Button
                                runCatching {
                                    ExcelWorkbookWriter.create(
                                        context, r.title, r.headers, r.rows + listOf(r.totals),
                                        totalRowIndices = setOf(r.rows.size),
                                        headerRows = r.headerRows,
                                        headerMergeRanges = r.headerMergeRanges,
                                        verticalHeaderColumns = (2 until r.headers.size).toSet(),
                                        columnFillArgb = r.columnFillArgb,
                                        totalFillArgb = "FFDDE8F4"
                                    )
                                }.onSuccess {
                                    ReportGenerator.shareFile(context, it, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "حفظ فروقات الجرد Excel")
                                }.onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء ملف الفروقات", Toast.LENGTH_LONG).show() }
                            }) { Text("حفظ الفروقات Excel") }
                            OutlinedButton(onClick = {
                                val r = comparison ?: return@OutlinedButton
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            MatrixReportFiles.createPdf(
                                                context, r.title, r.headers, r.headerRows, r.groups,
                                                r.rows, r.totals, r.ranks, r.names, r.roles,
                                                identityFillArgb = Color(MATRIX_TOTAL_FILL).toArgb(),
                                                landscape = landscape
                                            )
                                        }
                                    }.onSuccess { ReportGenerator.shareFile(context, it, "application/pdf", "حفظ فروقات الجرد PDF") }
                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء ملف الفروقات PDF", Toast.LENGTH_LONG).show() }
                                }
                            }) { Text("حفظ الفروقات PDF") }
                            Button(
                                onClick = {
                                    val r = comparison ?: return@Button
                                    val payload = JSONObject().apply {
                                        put("reportType", "inventory_matrix_comparison")
                                        put("reportTitle", r.title)
                                        put("reportName", "مقارنة - ${r.category} - ${monthDisplay(r.month, r.year)}")
                                        put("category", r.category)
                                        put("categoryKey", r.categoryKey)
                                        put("month", r.month)
                                        put("year", r.year)
                                        put("landscape", landscape)
                                        put("headers", JSONArray(r.headers))
                                        put("headerRows", JSONArray(r.headerRows.map { JSONArray(it) }))
                                        put("headerGroups", JSONArray(r.groups.map {
                                            JSONObject().put("label", it.label).put("start", it.startIndex).put("end", it.endIndex)
                                        }))
                                        put("statuses", JSONArray(r.statuses))
                                        put("headerMergeRanges", JSONArray(r.headerMergeRanges))
                                        put("columnFillArgb", JSONObject().apply {
                                            r.columnFillArgb.forEach { (key, value) -> put(key.toString(), value) }
                                        })
                                        put("rows", JSONArray(r.rows.map { JSONArray(it) }))
                                        put("totals", JSONArray(r.totals))
                                        put("identityFillArgb", "FFDDE8F4")
                                        put("signaturePagePlacement", "FIRST")
                                    }.toString()
                                    scope.launch {
                                        runCatching { withContext(Dispatchers.IO) { saveMatrixComparison(context, payload) } }
                                            .onSuccess { saved ->
                                                savedComparisons = loadSavedMatrixComparisons(context)
                                                comparisonArchiveCategoryFilter = saved.categoryKey
                                                page = "savedComparisons"
                                                makeCenteredToast(context, "تم حفظ المقارنة ضمن فئة «${saved.category}».", Toast.LENGTH_LONG).show()
                                            }
                                            .onFailure {
                                                makeCenteredToast(context, it.localizedMessage ?: "تعذر حفظ المقارنة", Toast.LENGTH_LONG).show()
                                            }
                                    }
                                }
                            ) { Text("حفظ المقارنة") }
                        }
                    }

                    "savedComparisons" -> {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("المقارنات المحفوظة حسب الفئة", fontWeight = FontWeight.Bold)
                            if (savedComparisons.isEmpty()) {
                                Text("لا توجد مقارنات محفوظة حتى الآن.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (savedComparisonCategoryKeys.isNotEmpty()) {
                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    Tab(
                                        selected = comparisonArchiveCategoryFilter == "ALL",
                                        onClick = { comparisonArchiveCategoryFilter = "ALL" },
                                        text = { Text("الكل (${savedComparisons.size})", maxLines = 1) }
                                    )
                                    savedComparisonCategoryKeys.forEach { key ->
                                        val label = savedComparisons.firstOrNull { it.categoryKey == key }?.category.orEmpty()
                                        Tab(
                                            selected = comparisonArchiveCategoryFilter == key,
                                            onClick = { comparisonArchiveCategoryFilter = key },
                                            text = { Text("$label (${savedComparisonCategoryCounts[key] ?: 0})", maxLines = 1) }
                                        )
                                    }
                                }
                            }
                            filteredSavedComparisons.forEach { item ->
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(item.title, fontWeight = FontWeight.Bold)
                                        Text("الفئة: ${item.category} — ${monthDisplay(item.month, item.year)}", style = MaterialTheme.typography.bodySmall)
                                        Row(
                                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            IconButton(onClick = {
                                                val json = JSONObject(item.payload)
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { createPdfForReport(json) } }
                                                        .onSuccess { ReportGenerator.viewFile(context, it, "application/pdf") }
                                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذرت معاينة المقارنة", Toast.LENGTH_LONG).show() }
                                                }
                                            }) { Icon(Icons.Default.Visibility, contentDescription = "معاينة المقارنة") }
                                            IconButton(onClick = {
                                                val json = JSONObject(item.payload)
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { createPdfForReport(json) } }
                                                        .onSuccess { ReportGenerator.shareFile(context, it, "application/pdf", "حفظ المقارنة PDF") }
                                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء PDF", Toast.LENGTH_LONG).show() }
                                                }
                                            }) { Icon(Icons.Default.PictureAsPdf, contentDescription = "تصدير المقارنة PDF") }
                                            IconButton(onClick = {
                                                val json = JSONObject(item.payload)
                                                scope.launch {
                                                    runCatching { withContext(Dispatchers.IO) { createExcelForReport(json) } }
                                                        .onSuccess { ReportGenerator.shareFile(context, it, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "حفظ المقارنة Excel") }
                                                        .onFailure { makeCenteredToast(context, it.localizedMessage ?: "تعذر إنشاء Excel", Toast.LENGTH_LONG).show() }
                                                }
                                            }) { Icon(Icons.Default.TableChart, contentDescription = "تصدير المقارنة Excel") }
                                            TextButton(onClick = {
                                                scope.launch {
                                                    val deleted = withContext(Dispatchers.IO) { deleteSavedMatrixComparison(context, item) }
                                                    if (deleted) {
                                                        savedComparisons = loadSavedMatrixComparisons(context)
                                                        makeCenteredToast(context, "تم حذف المقارنة المحفوظة.", Toast.LENGTH_SHORT).show()
                                                    } else makeCenteredToast(context, "تعذر حذف المقارنة.", Toast.LENGTH_SHORT).show()
                                                }
                                            }) { Text("حذف") }
                                        }
                                    }
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { savedComparisons = loadSavedMatrixComparisons(context) }) { Text("تحديث") }
                            Button(onClick = { page = "saved" }, modifier = Modifier.weight(1f)) { Text("المراجع المحلية") }
                        }
                    }

                    "cloud" -> {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("مراجع الجرد الموجودة في Google Drive", fontWeight = FontWeight.Bold)
                            if (cloudBusy) Text("جارٍ الاتصال بـ Google Drive...")
                            if (!cloudError.isNullOrBlank()) Text(cloudError.orEmpty(), color = MaterialTheme.colorScheme.error)
                            if (remoteOnlyReports.isEmpty()) {
                                Text("لا توجد تقارير محفوظة في Google Drive لهذه الفئة.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (cloudMatrixCategoryKeys.isNotEmpty()) {
                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                    Tab(
                                        selected = cloudArchiveCategoryFilter == "ALL",
                                        onClick = { cloudArchiveCategoryFilter = "ALL" },
                                        text = { Text("الكل (${cloudMatrixCategoryCounts.values.sum()})", maxLines = 1) }
                                    )
                                    cloudMatrixCategoryKeys.forEach { key ->
                                        val label = remoteOnlyReports.firstOrNull { it.categoryKey == key }?.category.orEmpty()
                                        Tab(
                                            selected = cloudArchiveCategoryFilter == key,
                                            onClick = { cloudArchiveCategoryFilter = key },
                                            text = { Text("$label (${cloudMatrixCategoryCounts[key] ?: 0})", maxLines = 1) }
                                        )
                                    }
                                }
                            }
                            filteredRemoteMatrixReports.forEach { remote ->
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(remote.name, fontWeight = FontWeight.Bold)
                                        Text("الفئة: " + remote.category + " — " + monthDisplay(remote.month, remote.year), style = MaterialTheme.typography.bodySmall)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Button(
                                                enabled = !cloudBusy,
                                                onClick = { viewModel.downloadMonthlyReportReference(context, remote) },
                                                modifier = Modifier.weight(1f)
                                            ) { Text("تنزيل محلياً") }
                                            TextButton(
                                                enabled = !cloudBusy,
                                                onClick = { pendingCloudReportDelete = remote }
                                            ) { Text("حذف سحابي") }
                                        }
                                    }
                                }
                            }
                            Text("مراجع هذا الجهاز التي لم تُرفع إلى السحابة", fontWeight = FontWeight.Bold)
                            pendingCloudUploadReports.forEach { local ->
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                        Text(local.displayName, fontWeight = FontWeight.SemiBold)
                                        TextButton(
                                            enabled = !cloudBusy,
                                            onClick = {
                                                viewModel.uploadMonthlyReportReference(
                                                    context, local.displayName, local.category, local.categoryKey,
                                                    local.month, local.year, local.json.toString()
                                                )
                                            }
                                        ) { Text("رفع هذا التقرير إلى Google Drive") }
                                    }
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !cloudBusy,
                                onClick = { viewModel.refreshMonthlyReportReferences(context) }
                            ) { Text("تحديث القائمة") }
                            Button(onClick = { page = "saved" }, modifier = Modifier.weight(1f)) { Text("المراجع المحلية") }
                        }
                    }
                }
            }
        }
    }

    if (showLocalSaveConfirmation) {
        val pending = pendingLocalReportSaveJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val pendingName = pending?.optString("reportName").orEmpty()
        AlertDialog(
            onDismissRequest = {
                showLocalSaveConfirmation = false
                pendingLocalReportSaveJson = null
                pendingLocalReportSaveToCloud = false
            },
            title = { Text("تأكيد الحفظ المحلي") },
            text = {
                Text("هل تريد حفظ نسخة محلية من تقرير «${pendingName.ifBlank { "تقرير الجرد" }}»؟")
            },
            confirmButton = {
                Button(
                    enabled = !isSavingLocalReport,
                    onClick = { confirmLocalReportSave() }
                ) { Text("تأكيد الحفظ") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showLocalSaveConfirmation = false
                    pendingLocalReportSaveJson = null
                    pendingLocalReportSaveToCloud = false
                }) { Text("إلغاء") }
            }
        )
    }

    if (showLocalOverwriteConfirmation) {
        AlertDialog(
            onDismissRequest = {
                showLocalOverwriteConfirmation = false
                pendingLocalReportSaveJson = null
                pendingLocalReportSaveToCloud = false
                pendingLocalReportOverwrite = false
                pendingLocalOverwriteName = ""
            },
            title = { Text("تأكيد استبدال النسخة السابقة") },
            text = {
                Text("توجد نسخة محفوظة مسبقاً للشهر والسنة والفئة نفسها: «$pendingLocalOverwriteName». هل تريد استبدال النسخة السابقة بالنسخة الحالية؟")
            },
            confirmButton = {
                Button(
                    enabled = !isSavingLocalReport,
                    onClick = {
                        showLocalOverwriteConfirmation = false
                        savePendingLocalReport()
                    }
                ) { Text("استبدال النسخة السابقة") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showLocalOverwriteConfirmation = false
                    pendingLocalReportSaveJson = null
                    pendingLocalReportSaveToCloud = false
                    pendingLocalReportOverwrite = false
                    pendingLocalOverwriteName = ""
                }) { Text("إلغاء") }
            }
        )
    }

    pendingCategoryDesignDelete?.let { savedCategory ->
        AlertDialog(
            onDismissRequest = { pendingCategoryDesignDelete = null },
            title = { Text("حذف تصميم الفئة") },
            text = { Text("هل تريد حذف التصميم المحفوظ للفئة «$savedCategory»؟") },
            confirmButton = {
                TextButton(onClick = {
                    categoryDesignPrefs.edit().remove("design_" + matrixCategoryKey(savedCategory)).apply()
                    pendingCategoryDesignDelete = null
                    makeCenteredToast(context, "تم حذف تصميم الفئة.", Toast.LENGTH_SHORT).show()
                }) { Text("حذف التصميم") }
            },
            dismissButton = {
                TextButton(onClick = { pendingCategoryDesignDelete = null }) { Text("إلغاء") }
            }
        )
    }

    pendingLocalReportDelete?.let { report ->
        AlertDialog(
            onDismissRequest = { pendingLocalReportDelete = null },
            title = { Text("حذف التقرير محلياً") },
            text = {
                Text("سيتم حذف «${report.displayName}» من هذا الجهاز فقط. لن تتأثر النسخة الموجودة في Google Drive.")
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = report
                    pendingLocalReportDelete = null
                    scope.launch {
                        val deleted = runCatching {
                            withContext(Dispatchers.IO) { deleteLocalMatrixReport(context, target) }
                        }.getOrDefault(false)
                        if (deleted) {
                            localReports = withContext(Dispatchers.IO) { loadLocalMatrixReports(context) }
                            compareSelection.remove(target.file.name)
                            makeCenteredToast(context, "تم حذف التقرير محلياً.", Toast.LENGTH_LONG).show()
                        } else {
                            makeCenteredToast(context, "تعذر حذف التقرير المحلي.", Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text("حذف محلي") }
            },
            dismissButton = {
                TextButton(onClick = { pendingLocalReportDelete = null }) { Text("إلغاء") }
            }
        )
    }

    pendingCloudReportDelete?.let { report ->
        AlertDialog(
            onDismissRequest = { pendingCloudReportDelete = null },
            title = { Text("حذف التقرير سحابياً") },
            text = {
                Text("سيتم حذف «${report.name}» من Google Drive نهائياً. ستبقى النسخة المحلية على هذا الجهاز دون تغيير.")
            },
            confirmButton = {
                TextButton(
                    enabled = !cloudBusy,
                    onClick = {
                        val target = report
                        pendingCloudReportDelete = null
                        viewModel.deleteMonthlyReportReference(context, target)
                    }
                ) { Text("حذف سحابياً") }
            },
            dismissButton = {
                TextButton(onClick = { pendingCloudReportDelete = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun MatrixNavButton(text: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick) { Text(text) }
    }
}

private val MATRIX_PREVIEW_PALETTE = listOf(
    Color(0xFFFCE4D6), Color(0xFFFFE6CC), Color(0xFFFFF2CC), Color(0xFFD9EAD3),
    Color(0xFFD0E0E3), Color(0xFFCFE2F3), Color(0xFFD9D2E9), Color(0xFFEAD1DC),
    Color(0xFFF4CCCC), Color(0xFFE2F0D9), Color(0xFFE4DFEC), Color(0xFFF3F3F3),
    Color(0xFFEAF2F8), Color(0xFFF1E8D8), Color(0xFFE7E6E6), Color.White,
    Color(0xFFFFD9D9), Color(0xFFFFE0CC), Color(0xFFFFF0B3), Color(0xFFE6F4D7),
    Color(0xFFD9F0E5), Color(0xFFD2F0F0), Color(0xFFD9E8FF), Color(0xFFE5DEFF),
    Color(0xFFF5DDF0), Color(0xFFFFE5EC), Color(0xFFFBE5D6), Color(0xFFECE4D6),
    Color(0xFFE3E9D5), Color(0xFFDCEBDD), Color(0xFFD8E6E8), Color(0xFFDDEBF7),
    Color(0xFFE1E8F5), Color(0xFFE9E1F2), Color(0xFFF0E1E8), Color(0xFFF7E3DA),
    Color(0xFFFFEAC2), Color(0xFFF8F1C8), Color(0xFFEAF2D2), Color(0xFFD7EDE1),
    Color(0xFFCDE7E7), Color(0xFFD4E5F7), Color(0xFFDCDDF2), Color(0xFFEADCF0),
    Color(0xFFF3DCE3), Color(0xFFF5E8D4), Color(0xFFE4E4E4), Color(0xFFD5DCE5)
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MatrixColorPreviewCell(
    modifier: Modifier,
    fill: Color,
    borderColor: Color,
    longPressOnly: Boolean,
    onColorSelected: (Color) -> Unit,
    content: @Composable () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .background(fill)
            .border(0.7.dp, borderColor)
            .combinedClickable(
                onClick = { if (!longPressOnly) expanded = true },
                onLongClick = { expanded = true }
            ),
        contentAlignment = Alignment.Center
    ) {
        val fillBrightness = fill.red * 0.299f + fill.green * 0.587f + fill.blue * 0.114f
        CompositionLocalProvider(
            LocalContentColor provides if (fillBrightness > 0.58f) Color(0xFF17212B) else Color.White
        ) {
            content()
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Column(
                modifier = Modifier.padding(6.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MATRIX_PREVIEW_PALETTE.chunked(4).forEach { colors ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        colors.forEach { color ->
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(color, RoundedCornerShape(7.dp))
                                    .border(0.6.dp, Color.DarkGray, RoundedCornerShape(7.dp))
                                    .clickable {
                                        onColorSelected(color)
                                        expanded = false
                                    }
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class MatrixPreviewPaletteTarget(
    val kind: String,
    val status: String = "",
    val column: Int = -1
)

private fun renderMatrixPdfPages(file: File, targetWidth: Int = 900): List<Bitmap> {
    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    descriptor.use { parcel ->
        val renderer = PdfRenderer(parcel)
        renderer.use { pdf ->
            return buildList {
                for (pageIndex in 0 until pdf.pageCount) {
                    val page = pdf.openPage(pageIndex)
                    try {
                        val scale = targetWidth.toFloat() / page.width.toFloat()
                        val bitmapWidth = targetWidth.coerceAtLeast(1)
                        val bitmapHeight = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(
                            bitmapWidth,
                            bitmapHeight,
                            Bitmap.Config.ARGB_8888
                        )
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        val matrix = Matrix().apply { setScale(scale, scale) }
                        page.render(
                            bitmap,
                            null,
                            matrix,
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                        )
                        add(bitmap)
                    } finally {
                        page.close()
                    }
                }
            }
        }
    }
}

@Composable
private fun MatrixTablePreview(
    modifier: Modifier = Modifier.heightIn(min = 220.dp, max = 450.dp),
    landscape: Boolean = true,
    reportTitle: String,
    reportSubtitle: String,
    headers: List<String>,
    groups: List<MatrixHeaderGroup>,
    statuses: List<String>,
    rows: List<List<String>>,
    totals: List<String>,
    ranks: List<String>,
    names: List<String>,
    roles: List<String>,
    signaturePagePlacement: String = "ALL",
    signatureFontSize: Float = 10f,
    titleFontSize: Float = 14f,
    headingFontSize: Float = 18f,
    itemNameFontSize: Float = 14f,
    tableDataFontSize: Float = 14f,
    totalFontSize: Float = 16f,
    textFontFamily: String = "monospace",
    titleBold: Boolean = true,
    signatureBold: Boolean = true,
    headingsBold: Boolean = false,
    itemNamesBold: Boolean = true,
    tableDataBold: Boolean = false,
    totalsBold: Boolean = true,
    rowHeight: Float = 40f,
    titleRepeatPlacement: String = "ALL",
    titleTextColor: Color = Color.Black,
    headingTextColor: Color = Color.Black,
    itemNameTextColor: Color = Color.Black,
    tableDataTextColor: Color = Color.Black,
    totalTextColor: Color = Color.Black,
    signatureTextColor: Color = Color.Black,
    identityFill: Color = Color(0xFFEAF2F8),
    statusHeaderFills: Map<Int, Color> = emptyMap(),
    statusLabelColorFills: Map<String, Color> = emptyMap(),
    statusDataColorFills: Map<String, Color> = emptyMap(),
    columnFills: Map<Int, Color> = emptyMap(),
    onIdentityColor: (Color) -> Unit = {},
    onStatusLabelOnly: (String, Color) -> Unit = { _, _ -> },
    onStatusLabelAndData: (String, Color) -> Unit = { _, _ -> },
    onColumnColor: (Int, Color) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    var renderedPages by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var isRendering by remember { mutableStateOf(true) }
    var renderError by remember { mutableStateOf<String?>(null) }
    var pendingStatusColor by remember { mutableStateOf<Pair<String, Color>?>(null) }
    var paletteTarget by remember { mutableStateOf<MatrixPreviewPaletteTarget?>(null) }

    val pageWidth = if (landscape) 1190f else 842f
    val pageHeight = if (landscape) 842f else 1190f
    val margin = 22f
    val baseWidths = buildList {
        add(38f)
        add(148f)
        repeat((headers.size - 2).coerceAtLeast(0)) { add(52f) }
    }
    val widthScale = (pageWidth - margin * 2f) / baseWidths.sum().coerceAtLeast(1f)
    val columnWidths = baseWidths.map { it * widthScale }
    fun leftOf(column: Int): Float =
        pageWidth - margin - columnWidths.take(column + 1).sum()
    fun rightOf(column: Int): Float =
        pageWidth - margin - columnWidths.take(column).sum()

    val groupHeaderHeight = 38f
    val maxStatusLength = statuses.maxOfOrNull { it.length } ?: 0
    val statusHeaderHeight = maxOf(88f, (maxStatusLength * 5.5f + 24f).coerceAtMost(220f))
    val tableTop = 46f
    val dataTop = tableTop + groupHeaderHeight + statusHeaderHeight
    val rowsPerPage = (
        ((pageHeight - 112f - 12f - dataTop - rowHeight - 16f) / rowHeight.coerceAtLeast(1f)).toInt()
    ).coerceIn(1, 40)
    val previewStatusHeaderFills = remember(statusHeaderFills) {
        statusHeaderFills.mapValues { it.value.toArgb() }
    }
    val previewColumnFills = remember(columnFills) {
        columnFills.mapValues { it.value.toArgb() }
    }
    val previewStatusLabelColors = remember(statusLabelColorFills) {
        statusLabelColorFills.mapValues { it.value.toArgb() }
    }
    val previewStatusDataColors = remember(statusDataColorFills) {
        statusDataColorFills.mapValues { it.value.toArgb() }
    }
    val identityArgb = identityFill.toArgb()

    LaunchedEffect(
        landscape,
        reportTitle,
        headers,
        groups,
        statuses,
        rows,
        totals,
        ranks,
        names,
        roles,
        signaturePagePlacement,
        signatureFontSize,
        titleFontSize,
        headingFontSize,
        itemNameFontSize,
        tableDataFontSize,
        totalFontSize,
        textFontFamily,
        titleBold,
        signatureBold,
        headingsBold,
        itemNamesBold,
        tableDataBold,
        totalsBold,
        rowHeight,
        titleRepeatPlacement,
        titleTextColor,
        headingTextColor,
        itemNameTextColor,
        tableDataTextColor,
        totalTextColor,
        signatureTextColor,
        identityArgb,
        previewStatusHeaderFills,
        previewColumnFills,
        previewStatusLabelColors,
        previewStatusDataColors
    ) {
        isRendering = true
        renderError = null
        renderedPages = emptyList()
        val result = runCatching {
            withContext(Dispatchers.IO) {
                val pdfFile = MatrixReportFiles.createPdf(
                    context = context,
                    title = reportTitle,
                    headers = headers,
                    headerRows = listOf(
                        buildList {
                            add("م")
                            add("اسم الصنف")
                            groups.forEach { group ->
                                repeat((group.endIndex - group.startIndex + 1).coerceAtLeast(0)) {
                                    add(group.label)
                                }
                            }
                        },
                        headers.mapIndexed { index, value ->
                            if (index < 2) "" else value.substringAfter("— ", value).trim()
                        }
                    ),
                    groups = groups,
                    rows = rows,
                    totals = totals,
                    ranks = ranks,
                    names = names,
                    roles = roles,
                    identityFillArgb = identityArgb,
                    statusHeaderFillArgb = previewStatusHeaderFills,
                    columnFillArgb = previewColumnFills,
                    statusHeaderColorArgb = previewStatusLabelColors,
                    statusDataColorArgb = previewStatusDataColors,
                    landscape = landscape,
                    signaturePagePlacement = signaturePagePlacement,
                    signatureFontSize = signatureFontSize,
                    titleFontSize = titleFontSize,
                    headingFontSize = headingFontSize,
                    itemNameFontSize = itemNameFontSize,
                    tableDataFontSize = tableDataFontSize,
                    totalFontSize = totalFontSize,
                    textFontFamily = textFontFamily,
                    titleBold = titleBold,
                    signatureBold = signatureBold,
                    headingsBold = headingsBold,
                    itemNamesBold = itemNamesBold,
                    tableDataBold = tableDataBold,
                    totalsBold = totalsBold,
                    rowHeight = rowHeight,
                    titleRepeatPlacement = titleRepeatPlacement,
                    titleTextColor = titleTextColor.toArgb(),
                    headingTextColor = headingTextColor.toArgb(),
                    itemNameTextColor = itemNameTextColor.toArgb(),
                    tableDataTextColor = tableDataTextColor.toArgb(),
                    totalTextColor = totalTextColor.toArgb(),
                    signatureTextColor = signatureTextColor.toArgb()
                )
                try {
                    renderMatrixPdfPages(pdfFile, targetWidth = 1400)
                } finally {
                    pdfFile.delete()
                }
            }
        }
        result.onSuccess { renderedPages = it }
            .onFailure { renderError = it.localizedMessage ?: "تعذر إنشاء معاينة التقرير" }
        isRendering = false
    }

    Column(
        modifier = modifier.fillMaxWidth().heightIn(min = 220.dp, max = 900.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isRendering) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("جارٍ تجهيز معاينة التقرير المطابقة لملف PDF…")
            }
        } else if (renderError != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(renderError.orEmpty(), color = MaterialTheme.colorScheme.error)
            }
        } else if (renderedPages.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا توجد صفحات لعرضها.")
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(renderedPages, key = { index, _ -> index }) { pageIndex, bitmap ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat())
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(5.dp))
                    ) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "معاينة صفحة ${pageIndex + 1}",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.FillBounds
                        )
                        // Keep cell-color editing available while displaying the exact PDF page.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(
                                    pageIndex,
                                    landscape,
                                    statuses,
                                    rowsPerPage,
                                    rows,
                                    totals
                                ) {
                                    detectTapGestures(onLongPress = { offset ->
                                        val x = offset.x / size.width.coerceAtLeast(1).toFloat() * pageWidth
                                        val y = offset.y / size.height.coerceAtLeast(1).toFloat() * pageHeight
                                        val column = (2 until headers.size).firstOrNull {
                                            x >= leftOf(it) && x <= rightOf(it)
                                        }
                                        val identityColumn = (0..1).firstOrNull {
                                            x >= leftOf(it) && x <= rightOf(it)
                                        }
                                        when {
                                            column != null &&
                                                y >= tableTop + groupHeaderHeight &&
                                                y <= dataTop -> {
                                                val status = headers.getOrNull(column)
                                                    ?.substringAfter("— ", "")?.trim().orEmpty()
                                                if (status.isNotBlank()) {
                                                    paletteTarget = MatrixPreviewPaletteTarget(
                                                        kind = "status",
                                                        status = status
                                                    )
                                                }
                                            }
                                            identityColumn != null &&
                                                y in tableTop..(pageHeight - 112f) -> {
                                                paletteTarget = MatrixPreviewPaletteTarget(kind = "identity")
                                            }
                                            column != null &&
                                                y >= dataTop &&
                                                y <= dataTop + rows.size.coerceAtMost(rowsPerPage) * rowHeight -> {
                                                paletteTarget = MatrixPreviewPaletteTarget(
                                                    kind = "column",
                                                    column = column
                                                )
                                            }
                                        }
                                    })
                                }
                        )
                    }
                }
            }
        }
    }

    paletteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { paletteTarget = null },
            title = { Text("اختيار لون الخلية") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MATRIX_PREVIEW_PALETTE.chunked(4).forEach { colors ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            colors.forEach { color ->
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .background(color, RoundedCornerShape(7.dp))
                                        .border(0.7.dp, Color.DarkGray, RoundedCornerShape(7.dp))
                                        .clickable {
                                            when (target.kind) {
                                                "identity" -> onIdentityColor(color)
                                                "status" -> pendingStatusColor = target.status to color
                                                "column" -> onColumnColor(target.column, color)
                                            }
                                            paletteTarget = null
                                        }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { paletteTarget = null }) { Text("إغلاق") }
            }
        )
    }

    val pendingColor = pendingStatusColor
    if (pendingColor != null) {
        val (status, color) = pendingColor
        AlertDialog(
            onDismissRequest = { pendingStatusColor = null },
            title = { Text("تطبيق لون الحالة") },
            text = { Text("اختر طريقة تطبيق اللون للحالة «$status».") },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TextButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onStatusLabelOnly(status, color)
                            pendingStatusColor = null
                        }
                    ) { Text("الحالة فقط بدون أعمدة البيانات") }
                    TextButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onStatusLabelAndData(status, color)
                            pendingStatusColor = null
                        }
                    ) { Text("الحالة مع أعمدة البيانات") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingStatusColor = null }) { Text("إلغاء") }
            }
        )
    }
}

private object MatrixReportFiles {
    fun createPdf(
        context: Context,
        title: String,
        headers: List<String>,
        headerRows: List<List<String>>,
        groups: List<MatrixHeaderGroup>,
        rows: List<List<String>>,
        totals: List<String>,
        ranks: List<String>,
        names: List<String>,
        roles: List<String>,
        identityFillArgb: Int = android.graphics.Color.rgb(221, 232, 244),
        statusHeaderFillArgb: Map<Int, Int> = emptyMap(),
        columnFillArgb: Map<Int, Int> = emptyMap(),
        statusHeaderColorArgb: Map<String, Int> = emptyMap(),
        statusDataColorArgb: Map<String, Int> = emptyMap(),
        landscape: Boolean = true,
        signaturePagePlacement: String = "ALL",
        signatureFontSize: Float = 10f,
        titleFontSize: Float = 14f,
        headingFontSize: Float = 18f,
        itemNameFontSize: Float = 14f,
        tableDataFontSize: Float = 14f,
        totalFontSize: Float = 16f,
        textFontFamily: String = "monospace",
        titleBold: Boolean = true,
        signatureBold: Boolean = true,
        headingsBold: Boolean = false,
        itemNamesBold: Boolean = true,
        tableDataBold: Boolean = false,
        totalsBold: Boolean = true,
        rowHeight: Float = 40f,
        titleRepeatPlacement: String = "ALL",
        titleTextColor: Int = android.graphics.Color.BLACK,
        headingTextColor: Int = android.graphics.Color.BLACK,
        itemNameTextColor: Int = android.graphics.Color.BLACK,
        tableDataTextColor: Int = android.graphics.Color.BLACK,
        totalTextColor: Int = android.graphics.Color.BLACK,
        signatureTextColor: Int = android.graphics.Color.BLACK
    ): File {
        val file = File(context.cacheDir, "matrix_report_" + System.currentTimeMillis() + ".pdf")
        val margin = 22f
        val baseWidths = buildList {
            add(38f)
            add(148f)
            repeat((headers.size - 2).coerceAtLeast(0)) { add(52f) }
        }
        // Keep the selected paper size fixed. If the table is narrower than the page,
        // center it; if it is wider, scale its columns down to fit the printable width.
        val pageWidth = if (landscape) 1190 else 842
        val pageHeight = if (landscape) 842 else 1190
        // Use the full printable width for the table; the scale compresses only when necessary.
        val widthScale = (pageWidth - margin * 2) / baseWidths.sum().coerceAtLeast(1f)
        val widths = baseWidths.map { it * widthScale }
        val tableRight = (pageWidth + widths.sum()) / 2f
        val tableTop = 46f
        val groupHeaderHeight = 38f
        val maxStatusLength = headerRows.getOrNull(1)?.maxOfOrNull { it.length } ?: 0
        val statusHeaderHeight = maxOf(88f, (maxStatusLength * 5.5f + 24f).coerceAtMost(220f))
        val dataTop = tableTop + groupHeaderHeight + statusHeaderHeight
        val signatureTop = pageHeight - 112f
        val effectiveRowHeight = rowHeight.coerceIn(18f, 42f)
        val totalRowHeight = effectiveRowHeight
        val activeSignatures = (0 until 5).mapNotNull { index ->
            val rank = ranks.getOrNull(index).orEmpty().trim()
            val name = names.getOrNull(index).orEmpty().trim()
            val role = roles.getOrNull(index).orEmpty().trim()
            if (rank.isBlank() && name.isBlank() && role.isBlank()) null else Triple(rank, name, role)
        }
        val signatureRowsPerPage = ((signatureTop - 12f - dataTop - totalRowHeight - 16f) / effectiveRowHeight)
            .toInt().coerceAtLeast(1)
        val fullRowsPerPage = ((pageHeight - 42f - dataTop - totalRowHeight - 16f) / effectiveRowHeight)
            .toInt().coerceAtLeast(1)
        val pages = mutableListOf<List<List<String>>>()
        var rowOffset = 0
        var pageCursor = 0
        while (rowOffset < rows.size) {
            val remaining = rows.size - rowOffset
            val reserveSignatureSpace = when (signaturePagePlacement.uppercase()) {
                "FIRST" -> pageCursor == 0 && activeSignatures.isNotEmpty()
                "ALL" -> activeSignatures.isNotEmpty()
                "LAST" -> activeSignatures.isNotEmpty() && remaining <= signatureRowsPerPage
                else -> false
            }
            val capacity = if (reserveSignatureSpace) signatureRowsPerPage else fullRowsPerPage
            val take = if (
                signaturePagePlacement.equals("LAST", ignoreCase = true) &&
                activeSignatures.isNotEmpty() &&
                !reserveSignatureSpace &&
                remaining <= fullRowsPerPage
            ) {
                (remaining - signatureRowsPerPage).coerceAtLeast(1)
            } else {
                minOf(capacity.coerceAtLeast(1), remaining)
            }
            pages.add(rows.subList(rowOffset, rowOffset + take))
            rowOffset += take
            pageCursor++
        }
        if (pages.isEmpty()) pages.add(emptyList())
        val totalFill = identityFillArgb
        val pdf = PdfDocument()

        fun leftOf(column: Int): Float = tableRight - widths.take(column + 1).sum()
        fun rightOf(column: Int): Float = tableRight - widths.take(column).sum()

        fun drawCell(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, fillColor: Int, paint: Paint) {
            paint.style = Paint.Style.FILL
            paint.color = fillColor
            canvas.drawRect(left, top, right, bottom, paint)
            paint.style = Paint.Style.STROKE
            paint.color = android.graphics.Color.BLACK
            paint.strokeWidth = 0.65f
            canvas.drawRect(left, top, right, bottom, paint)
            paint.style = Paint.Style.FILL
        }

        fun drawCentered(canvas: Canvas, text: String, centerX: Float, baseline: Float, paint: Paint, maxChars: Int = 40) {
            canvas.drawText(text.take(maxChars), centerX, baseline, paint)
        }

        fun drawRightAligned(canvas: Canvas, text: String, rightX: Float, baseline: Float, paint: Paint, maxChars: Int = 40) {
            canvas.drawText(text.take(maxChars), rightX, baseline, paint)
        }

        pages.forEachIndexed { pageIndex, pageRows ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            val page = pdf.startPage(info)
            val canvas = page.canvas
            val hasTotals = pageIndex == pages.lastIndex && totals.size >= 2
            val rowHeight = effectiveRowHeight
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                textSize = 9f
                textAlign = Paint.Align.CENTER
            }
            val boldTypeface = Typeface.create(textFontFamily, Typeface.BOLD)
            val normalTypeface = Typeface.create(textFontFamily, Typeface.NORMAL)
            val titlePaint = Paint(paint).apply {
                textSize = titleFontSize.coerceIn(10f, 30f)
                color = titleTextColor
                typeface = if (titleBold) boldTypeface else normalTypeface
            }
            val headerPaint = Paint(paint).apply {
                textSize = headingFontSize.coerceIn(8f, 24f)
                color = headingTextColor
                typeface = if (headingsBold) boldTypeface else normalTypeface
            }
            val verticalPaint = Paint(headerPaint)
            val itemNamePaint = Paint(paint).apply {
                textSize = itemNameFontSize.coerceIn(8f, 24f)
                color = itemNameTextColor
                typeface = if (itemNamesBold) boldTypeface else normalTypeface
            }
            val cellPaint = Paint(paint).apply {
                textSize = tableDataFontSize.coerceIn(8f, 24f)
                color = tableDataTextColor
                typeface = if (tableDataBold) boldTypeface else normalTypeface
            }
            val totalPaint = Paint(paint).apply {
                textSize = totalFontSize.coerceIn(8f, 24f)
                color = totalTextColor
                typeface = if (totalsBold) boldTypeface else normalTypeface
            }
            val signaturePaint = Paint(paint).apply {
                typeface = if (signatureBold) boldTypeface else normalTypeface
                textAlign = Paint.Align.CENTER
                color = signatureTextColor
                textSize = signatureFontSize.coerceIn(10f, 20f)
            }

            if (titleRepeatPlacement.equals("ALL", ignoreCase = true) || pageIndex == 0) {
                drawCentered(canvas, title, pageWidth / 2f, 28f, titlePaint, 90)
            }

            // The two identity columns are merged vertically across both header rows.
            listOf("م", "اسم الصنف").forEachIndexed { column, label ->
                drawCell(canvas, leftOf(column), tableTop, rightOf(column),
                    tableTop + groupHeaderHeight + statusHeaderHeight,
                    totalFill, paint)
                drawCentered(canvas, label, (leftOf(column) + rightOf(column)) / 2f,
                    tableTop + (groupHeaderHeight + statusHeaderHeight) / 2f + 4f, headerPaint, 24)
            }

            // Warehouse names occupy one merged cell per group; states form the second row.
            groups.forEach { group ->
                if (group.startIndex >= headers.size || group.endIndex >= headers.size) return@forEach
                val groupLeft = leftOf(group.endIndex)
                val groupRight = rightOf(group.startIndex)
                drawCell(canvas, groupLeft, tableTop, groupRight, tableTop + groupHeaderHeight,
                    totalFill, paint)
                drawCentered(canvas, group.label, (groupLeft + groupRight) / 2f, tableTop + 24f, headerPaint, 38)

                for (column in group.startIndex..group.endIndex) {
                    val statusText = headerRows.getOrNull(1)?.getOrNull(column).orEmpty()
                    val tint = statusHeaderColorArgb[statusText]
                        ?: statusHeaderFillArgb[column]
                        ?: android.graphics.Color.rgb(248, 250, 252)
                    drawCell(canvas, leftOf(column), tableTop + groupHeaderHeight, rightOf(column),
                        tableTop + groupHeaderHeight + statusHeaderHeight, tint, paint)
                    val cx = (leftOf(column) + rightOf(column)) / 2f
                    val cy = tableTop + groupHeaderHeight + statusHeaderHeight / 2f
                    canvas.save()
                    canvas.rotate(-90f, cx, cy)
                    drawCentered(canvas, statusText, cx, cy + 3f, verticalPaint, 48)
                    canvas.restore()
                }
            }

            // Body rows follow the same right-to-left physical order as the source report.
            pageRows.forEachIndexed { rowIndex, row ->
                val y = dataTop + rowIndex * rowHeight
                row.forEachIndexed { column, value ->
                    val statusText = headerRows.getOrNull(1)?.getOrNull(column).orEmpty()
                    val fill = if (column < 2) totalFill
                        else statusDataColorArgb[statusText]
                            ?: columnFillArgb[column]
                            ?: android.graphics.Color.WHITE
                    drawCell(canvas, leftOf(column), y, rightOf(column), y + rowHeight, fill, paint)
                    val cx = (leftOf(column) + rightOf(column)) / 2f
                    drawCentered(canvas, value, cx, y + rowHeight / 2f + 3.5f,
                        if (column == 1) itemNamePaint else cellPaint, if (column == 1) 36 else 18)
                }
            }

            if (hasTotals) {
                val y = dataTop + pageRows.size * rowHeight
                if (totals.size >= 2) {
                    val totalBottom = y + totalRowHeight
                    val totalBaseline = y + totalRowHeight / 2f + 3.5f
                    val mergedLeft = leftOf(1)
                    val mergedRight = rightOf(0)
                    drawCell(canvas, mergedLeft, y, mergedRight, totalBottom,
                        totalFill, paint)
                    drawCentered(canvas, "الإجمالي", (mergedLeft + mergedRight) / 2f, totalBaseline, totalPaint, 20)
                    for (column in 2 until totals.size) {
                        val tint = totalFill
                        drawCell(canvas, leftOf(column), y, rightOf(column), totalBottom, tint, paint)
                        drawCentered(canvas, totals[column], (leftOf(column) + rightOf(column)) / 2f, totalBaseline, totalPaint, 18)
                    }
                }
            }

            // Draw only configured signatures, divide the printable width equally,
            // and respect the selected page placement.
            val shouldDrawSignatures = when (signaturePagePlacement.uppercase()) {
                "FIRST" -> pageIndex == 0
                "LAST" -> pageIndex == pages.lastIndex
                else -> true
            }
            if (shouldDrawSignatures) {
                val activeSignatures = (0 until 5).mapNotNull { index ->
                    val rank = ranks.getOrNull(index).orEmpty().trim()
                    val name = names.getOrNull(index).orEmpty().trim()
                    val role = roles.getOrNull(index).orEmpty().trim()
                    if (rank.isBlank() && name.isBlank() && role.isBlank()) null
                    else Triple(rank, name, role)
                }
                // Reserve N+1 equal spaces for N signatures. The first and last
                // spaces stay empty, so every signature is centered between equal gaps.
                val signatureInterval = (pageWidth - margin * 2) / activeSignatures.size
                activeSignatures.forEachIndexed { index, (rank, name, role) ->
                    // Odd counts place a signature at the paper midpoint; even counts split equally around it.
                    val centerX = margin + signatureInterval * (index + 0.5f)
                    if (rank.isNotBlank()) drawCentered(canvas, rank, centerX, signatureTop + 12f, signaturePaint, 22)
                    if (name.isNotBlank()) drawCentered(canvas, name, centerX, signatureTop + 31f, signaturePaint, 24)
                    if (role.isNotBlank()) drawCentered(canvas, role, centerX, signatureTop + 50f, signaturePaint, 24)
                }
            }

            // Footer: centered page number only.
            paint.textAlign = Paint.Align.CENTER
            drawCentered(canvas, "صفحة " + (pageIndex + 1) + " من " + pages.size,
                pageWidth / 2f, pageHeight - 13f, cellPaint, 32)
            pdf.finishPage(page)
        }

        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        return file
    }
}
