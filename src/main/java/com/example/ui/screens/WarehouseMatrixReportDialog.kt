package com.example.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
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
import java.util.Date
import java.util.Locale

private data class MatrixRow(val item: Item, val counts: Map<Long, Map<String, Double>>) 
private data class MatrixSignature(val rank: String, val name: String, val role: String)
private data class MatrixHeaderGroup(val label: String, val startIndex: Int, val endIndex: Int)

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
    var reportTitle by remember { mutableStateOf("تقرير جرد المخازن") }
    var category by remember { mutableStateOf(categories.firstOrNull().orEmpty()) }
    var categoryMenu by remember { mutableStateOf(false) }
    val selectedWarehouses = remember { mutableStateListOf<Long>().apply { addAll(warehouses.map { it.id }) } }
    val selectedStatuses = remember { mutableStateListOf<String>().apply { addAll(statuses) } }
    val signatureRanks = remember { mutableStateListOf<String>().apply { repeat(5) { add("") } } }
    val signatureNames = remember { mutableStateListOf<String>().apply { repeat(5) { add("") } } }
    val signatureRoles = remember { mutableStateListOf<String>().apply { repeat(5) { add("") } } }
    var showSignatureFields by remember { mutableStateOf(false) }
    var showWarehouseChoices by remember { mutableStateOf(false) }
    var showStatusChoices by remember { mutableStateOf(false) }
    var showPreview by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

    val chosenWarehouses = warehouses.filter { it.id in selectedWarehouses }
    val chosenStatuses = statuses.filter { it in selectedStatuses }
    val chosenItems = items.filter { it.category.ifBlank { "عام" } == category }
    val stockByPair = stocks.associateBy { it.warehouseId to it.itemId }
    val rows = remember(chosenItems, chosenWarehouses, chosenStatuses, serials, stocks) {
        chosenItems.map { item ->
            val byWarehouse = chosenWarehouses.associate { warehouse ->
                val stock = stockByPair[warehouse.id to item.id]
                val activeSerials = serials.filter {
                    it.warehouseId == warehouse.id && it.itemId == item.id && it.disbursedVoucherId == null
                }
                val counts = chosenStatuses.associateWith { status ->
                    if (item.hasSerialNumbers) {
                        activeSerials.count { it.status == status }.toDouble()
                    } else if (status == "موجود") {
                        stock?.currentStock ?: 0.0
                    } else 0.0
                }
                warehouse.id to counts
            }
            MatrixRow(item, byWarehouse)
        }
    }
    // Logical column order is right-to-left: serial, unit, item, warehouse groups, then grand totals.
    val warehouseColumnGroups = buildList {
        var nextColumn = 3
        chosenWarehouses.forEach { warehouse ->
            if (chosenStatuses.isNotEmpty()) {
                add(MatrixHeaderGroup(warehouse.name, nextColumn, nextColumn + chosenStatuses.lastIndex))
                nextColumn += chosenStatuses.size
            }
        }
    }
    val totalStartColumn = 3 + chosenWarehouses.size * chosenStatuses.size
    val totalGroup = MatrixHeaderGroup("الإجمالي", totalStartColumn, totalStartColumn + chosenStatuses.lastIndex)
    val headers = buildList {
        add("م"); add("الوحدة"); add("اسم الصنف")
        chosenWarehouses.forEach { warehouse -> chosenStatuses.forEach { status -> add(warehouse.name + " — " + status) } }
        chosenStatuses.forEach { add("الإجمالي — " + it) }
    }
    val groupHeaderRow = MutableList(headers.size) { "" }.apply {
        this[0] = "م"; this[1] = "الوحدة"; this[2] = "اسم الصنف"
        warehouseColumnGroups.forEach { this[it.startIndex] = it.label }
        if (chosenStatuses.isNotEmpty()) this[totalGroup.startIndex] = totalGroup.label
    }
    val statusHeaderRow = MutableList(headers.size) { "" }.apply {
        chosenWarehouses.forEachIndexed { warehouseIndex, _ ->
            chosenStatuses.forEachIndexed { statusIndex, status ->
                this[3 + warehouseIndex * chosenStatuses.size + statusIndex] = status
            }
        }
        chosenStatuses.forEachIndexed { statusIndex, status -> this[totalStartColumn + statusIndex] = status }
    }
    val matrixHeaderRows = listOf(groupHeaderRow, statusHeaderRow)
    val matrixHeaderGroups = warehouseColumnGroups + listOf(totalGroup)
    val verticalHeaderColumns = (3 until headers.size).toSet()
    val tableRows = rows.mapIndexed { index, row ->
        buildList {
            add((index + 1).toString())
            add(row.item.unit)
            add(row.item.name)
            chosenWarehouses.forEach { warehouse ->
                chosenStatuses.forEach { status -> add(formatCount(row.counts[warehouse.id]?.get(status) ?: 0.0)) }
            }
            chosenStatuses.forEach { status -> add(formatCount(chosenWarehouses.sumOf { row.counts[it.id]?.get(status) ?: 0.0 })) }
        }
    }
    val totals = headers.indices.map { col ->
        if (col == 0) "الإجمالي" else if (col == 1 || col == 2) "" else
            formatCount(tableRows.sumOf { it.getOrNull(col)?.toDoubleOrNull() ?: 0.0 })
    }
    fun excelColumn(index: Int): String {
        var n = index + 1
        val name = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            name.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return name.reverse().toString()
    }
    val headerMergeRanges = buildList {
        repeat(3) { index -> add(excelColumn(index) + "2:" + excelColumn(index) + "3") }
        matrixHeaderGroups.forEach { group -> add(excelColumn(group.startIndex) + "2:" + excelColumn(group.endIndex) + "2") }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (showPreview) "معاينة النموذج الأول" else "إعداد النموذج الأول") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!showPreview) {
                    OutlinedTextField(reportTitle, { reportTitle = it }, modifier = Modifier.fillMaxWidth(), label = { Text("اسم التقرير") }, singleLine = true)
                    Text("الفئة", fontWeight = FontWeight.Bold)
                    androidx.compose.foundation.layout.Box {
                        OutlinedButton(onClick = { categoryMenu = true }) { Text(category.ifBlank { "اختر الفئة" }) }
                        DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                            categories.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { category = value; categoryMenu = false }) }
                        }
                    }
                    OutlinedButton(onClick = { showWarehouseChoices = !showWarehouseChoices }) { Text("المخازن المختارة: ${selectedWarehouses.size}") }
                    if (showWarehouseChoices) warehouses.forEach { warehouse ->
                        Row(modifier = Modifier.fillMaxWidth().clickable {
                            if (warehouse.id in selectedWarehouses) selectedWarehouses.remove(warehouse.id) else selectedWarehouses.add(warehouse.id)
                        }) {
                            Checkbox(checked = warehouse.id in selectedWarehouses, onCheckedChange = { checked -> if (checked) selectedWarehouses.add(warehouse.id) else selectedWarehouses.remove(warehouse.id) })
                            Text(warehouse.name)
                        }
                    }
                    OutlinedButton(onClick = { showStatusChoices = !showStatusChoices }) { Text("الحالات المختارة: ${selectedStatuses.size}") }
                    if (showStatusChoices) statuses.forEach { status ->
                        Row(modifier = Modifier.fillMaxWidth().clickable {
                            if (status in selectedStatuses) selectedStatuses.remove(status) else selectedStatuses.add(status)
                        }) {
                            Checkbox(checked = status in selectedStatuses, onCheckedChange = { checked -> if (checked) selectedStatuses.add(status) else selectedStatuses.remove(status) })
                            Text(status)
                        }
                    }
                    OutlinedButton(onClick = { showSignatureFields = !showSignatureFields }) { Text("بيانات التوقيعات الخمسة") }
                    if (showSignatureFields) repeat(5) { index ->
                        Text("التوقيع ${index + 1}", fontWeight = FontWeight.Bold)
                        OutlinedTextField(signatureRanks[index], { signatureRanks[index] = it }, modifier = Modifier.fillMaxWidth(), label = { Text("الرتبة") }, singleLine = true)
                        OutlinedTextField(signatureNames[index], { signatureNames[index] = it }, modifier = Modifier.fillMaxWidth(), label = { Text("الاسم") }, singleLine = true)
                        OutlinedTextField(signatureRoles[index], { signatureRoles[index] = it }, modifier = Modifier.fillMaxWidth(), label = { Text("الصفة") }, singleLine = true)
                    }
                    Text("عدد الأصناف في الفئة: ${chosenItems.size} — الأعمدة تتغير حسب عدد المخازن والحالات المختارة.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(reportTitle, fontWeight = FontWeight.Bold)
                    Text("الفئة: " + category + " — المخازن: " + chosenWarehouses.size + " — الحالات: " + chosenStatuses.size)
                    val serialWidth = 38.dp
                    val unitWidth = 58.dp
                    val itemWidth = 128.dp
                    val statusWidth = 54.dp
                    val borderColor = MaterialTheme.colorScheme.outline
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            Row {
                                listOf("م" to serialWidth, "الوحدة" to unitWidth, "اسم الصنف" to itemWidth).forEach { (label, width) ->
                                    androidx.compose.foundation.layout.Box(
                                        modifier = Modifier.width(width).height(112.dp).border(0.8.dp, borderColor),
                                        contentAlignment = Alignment.Center
                                    ) { Text(label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall) }
                                }
                                matrixHeaderGroups.forEach { group ->
                                    Column {
                                        androidx.compose.foundation.layout.Box(
                                            modifier = Modifier.width(statusWidth * (group.endIndex - group.startIndex + 1).toFloat()).height(34.dp).border(0.8.dp, borderColor),
                                            contentAlignment = Alignment.Center
                                        ) { Text(group.label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                        Row {
                                            chosenStatuses.forEach { status ->
                                                androidx.compose.foundation.layout.Box(
                                                    modifier = Modifier.width(statusWidth).height(78.dp).border(0.8.dp, borderColor),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(status, modifier = Modifier.graphicsLayer { rotationZ = 270f }.width(74.dp), fontSize = 10.sp, maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            tableRows.forEach { row ->
                                Row {
                                    row.forEachIndexed { index, value ->
                                        val width = when (index) { 0 -> serialWidth; 1 -> unitWidth; 2 -> itemWidth; else -> statusWidth }
                                        androidx.compose.foundation.layout.Box(
                                            modifier = Modifier.width(width).height(30.dp).border(0.5.dp, borderColor).padding(horizontal = 2.dp),
                                            contentAlignment = Alignment.Center
                                        ) { Text(value, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                                    }
                                }
                            }
                            Row {
                                androidx.compose.foundation.layout.Box(
                                    modifier = Modifier.width(serialWidth + unitWidth).height(32.dp).border(0.8.dp, borderColor),
                                    contentAlignment = Alignment.Center
                                ) { Text("الإجمالي", fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.bodySmall) }
                                androidx.compose.foundation.layout.Box(
                                    modifier = Modifier.width(itemWidth).height(32.dp).border(0.8.dp, borderColor)
                                )
                                totals.drop(3).forEach { value ->
                                    androidx.compose.foundation.layout.Box(
                                        modifier = Modifier.width(statusWidth).height(32.dp).border(0.8.dp, borderColor),
                                        contentAlignment = Alignment.Center
                                    ) { Text(value, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                                }
                            }
                        }
                    }
                    Text("يُعرض ترقيم الصفحات في منتصف الهامش السفلي، والتوقيعات الخمسة في أسفل كل صفحة.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (!showPreview) {
                Button(enabled = reportTitle.isNotBlank() && category.isNotBlank() && chosenWarehouses.isNotEmpty() && chosenStatuses.isNotEmpty(), onClick = { showPreview = true }) { Text("عرض المعاينة") }
            } else {
                Button(enabled = !isSaving, onClick = {
                    isSaving = true
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                MatrixReportFiles.createPdf(context, reportTitle, headers, matrixHeaderRows, matrixHeaderGroups, tableRows, totals, signatureRanks, signatureNames, signatureRoles)
                            }
                        }.onSuccess { file ->
                            ReportGenerator.viewFile(context, file, "application/pdf")
                        }.onFailure { Toast.makeText(context, it.localizedMessage ?: "تعذر إنشاء PDF", Toast.LENGTH_LONG).show() }
                        isSaving = false
                    }
                }) { Text("معاينة PDF") }
            }
        },
        dismissButton = {
            if (showPreview) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showPreview = false }) { Text("رجوع") }
                    TextButton(onClick = {
                        val file = ExcelWorkbookWriter.create(context, reportTitle, headers, tableRows + listOf(totals), totalRowIndices = setOf(tableRows.size), headerRows = matrixHeaderRows, headerMergeRanges = headerMergeRanges, verticalHeaderColumns = verticalHeaderColumns)
                        ReportGenerator.shareFile(context, file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "حفظ تقرير النموذج الأول Excel")
                    }) { Text("Excel") }
                    TextButton(onClick = {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                MatrixReportFiles.createPdf(context, reportTitle, headers, matrixHeaderRows, matrixHeaderGroups, tableRows, totals, signatureRanks, signatureNames, signatureRoles)
                            }
                            ReportGenerator.shareFile(context, file, "application/pdf", "حفظ تقرير النموذج الأول PDF")
                        }
                    }) { Text("حفظ PDF") }
                    TextButton(onClick = {
                        val json = JSONObject().apply {
                            put("title", reportTitle); put("month", SimpleDateFormat("yyyy-MM", Locale.US).format(Date()))
                            put("category", category); put("warehouses", JSONArray(chosenWarehouses.map { it.id }))
                            put("statuses", JSONArray(chosenStatuses))
                            put("rows", JSONArray(tableRows.map { JSONArray(it) }))
                            put("headers", JSONArray(headers))
                            put("headerRows", JSONArray(matrixHeaderRows.map { JSONArray(it) }))
                            put("headerGroups", JSONArray(matrixHeaderGroups.map { JSONObject().put("label", it.label).put("start", it.startIndex).put("end", it.endIndex) }))
                            put("totals", JSONArray(totals))
                            put("signatures", JSONArray((0 until 5).map { JSONObject().put("rank", signatureRanks[it]).put("name", signatureNames[it]).put("role", signatureRoles[it]) }))
                        }.toString()
                        val key = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
                        val directory = File(context.filesDir, "monthly_report_references").apply { mkdirs() }
                        File(directory, "matrix_$key.json").writeText(json, Charsets.UTF_8)
                        Toast.makeText(context, "تم حفظ مرجع الجرد الشهري محلياً: $key", Toast.LENGTH_LONG).show()
                    }) { Text("حفظ مرجع شهري") }
                    TextButton(onClick = {
                        scope.launch {
                            val payload = JSONObject().apply {
                                put("title", reportTitle); put("category", category)
                                put("warehouses", JSONArray(chosenWarehouses.map { it.id }))
                                put("statuses", JSONArray(chosenStatuses))
                                put("signatures", JSONArray((0 until 5).map { JSONObject().put("rank", signatureRanks[it]).put("name", signatureNames[it]).put("role", signatureRoles[it]) }))
                            }.toString()
                            runCatching { viewModel.saveReportTemplate(ownerKey, "inventory_matrix_v1", reportTitle, payload) }
                                .onSuccess { Toast.makeText(context, "تم حفظ تصميم التقرير", Toast.LENGTH_SHORT).show() }
                                .onFailure { Toast.makeText(context, it.localizedMessage ?: "تعذر حفظ التصميم", Toast.LENGTH_LONG).show() }
                        }
                    }) { Text("حفظ التصميم") }
                }
            } else TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

private fun formatCount(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.US, "%.2f", value)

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
        roles: List<String>
    ): File {
        val file = File(context.cacheDir, "matrix_report_" + System.currentTimeMillis() + ".pdf")
        val margin = 22f
        val widths = buildList {
            add(38f)
            add(58f)
            add(148f)
            repeat((headers.size - 3).coerceAtLeast(0)) { add(52f) }
        }
        val pageWidth = maxOf(1190f, widths.sum() + margin * 2).toInt()
        val pageHeight = 842
        val tableTop = 46f
        val groupHeaderHeight = 38f
        val statusHeaderHeight = 88f
        val dataTop = tableTop + groupHeaderHeight + statusHeaderHeight
        val rowHeight = 22f
        val rowsPerPage = 18
        val pages = rows.chunked(rowsPerPage).ifEmpty { listOf(emptyList()) }
        val pdf = PdfDocument()

        fun leftOf(column: Int): Float = pageWidth - margin - widths.take(column + 1).sum()
        fun rightOf(column: Int): Float = pageWidth - margin - widths.take(column).sum()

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

        pages.forEachIndexed { pageIndex, pageRows ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            val page = pdf.startPage(info)
            val canvas = page.canvas
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                textSize = 9f
                textAlign = Paint.Align.CENTER
            }
            val boldPaint = Paint(paint).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
            val titlePaint = Paint(boldPaint).apply { textSize = 17f }
            val headerPaint = Paint(boldPaint).apply { textSize = 10f }
            val verticalPaint = Paint(boldPaint).apply { textSize = 10f }
            val cellPaint = Paint(paint).apply { textSize = 8.5f }
            val totalPaint = Paint(boldPaint).apply { textSize = 9f }

            drawCentered(canvas, title, pageWidth / 2f, 28f, titlePaint, 90)

            // The three identity columns are merged vertically across both header rows.
            listOf("م", "الوحدة", "اسم الصنف").forEachIndexed { column, label ->
                drawCell(canvas, leftOf(column), tableTop, rightOf(column),
                    tableTop + groupHeaderHeight + statusHeaderHeight,
                    android.graphics.Color.WHITE, paint)
                drawCentered(canvas, label, (leftOf(column) + rightOf(column)) / 2f,
                    tableTop + (groupHeaderHeight + statusHeaderHeight) / 2f + 4f, headerPaint, 24)
            }

            // Warehouse names occupy one merged cell per group; states form the second row.
            groups.forEach { group ->
                if (group.startIndex >= headers.size || group.endIndex >= headers.size) return@forEach
                val groupLeft = leftOf(group.endIndex)
                val groupRight = rightOf(group.startIndex)
                drawCell(canvas, groupLeft, tableTop, groupRight, tableTop + groupHeaderHeight,
                    android.graphics.Color.rgb(221, 232, 244), paint)
                drawCentered(canvas, group.label, (groupLeft + groupRight) / 2f, tableTop + 24f, headerPaint, 38)

                for (column in group.startIndex..group.endIndex) {
                    val statusIndex = column - group.startIndex
                    val statusText = headerRows.getOrNull(1)?.getOrNull(column).orEmpty()
                    val tint = when (statusIndex % 3) {
                        0 -> android.graphics.Color.rgb(219, 231, 246)
                        1 -> android.graphics.Color.rgb(255, 243, 204)
                        else -> android.graphics.Color.rgb(250, 224, 213)
                    }
                    drawCell(canvas, leftOf(column), tableTop + groupHeaderHeight, rightOf(column),
                        tableTop + groupHeaderHeight + statusHeaderHeight, tint, paint)
                    val cx = (leftOf(column) + rightOf(column)) / 2f
                    val cy = tableTop + groupHeaderHeight + statusHeaderHeight / 2f
                    canvas.save()
                    canvas.rotate(270f, cx, cy)
                    drawCentered(canvas, statusText, cx, cy + 3f, verticalPaint, 24)
                    canvas.restore()
                }
            }

            // Body rows follow the same right-to-left physical order as the source PDF.
            pageRows.forEachIndexed { rowIndex, row ->
                val y = dataTop + rowIndex * rowHeight
                row.forEachIndexed { column, value ->
                    drawCell(canvas, leftOf(column), y, rightOf(column), y + rowHeight,
                        if (rowIndex % 2 == 0) android.graphics.Color.WHITE else android.graphics.Color.rgb(248, 249, 251),
                        paint)
                    val cx = (leftOf(column) + rightOf(column)) / 2f
                    drawCentered(canvas, value, cx, y + 14.5f, cellPaint, if (column == 2) 36 else 18)
                }
            }

            if (pageIndex == pages.lastIndex) {
                val y = dataTop + pageRows.size * rowHeight
                if (totals.size >= 3) {
                    val mergedLeft = leftOf(1)
                    val mergedRight = rightOf(0)
                    drawCell(canvas, mergedLeft, y, mergedRight, y + rowHeight,
                        android.graphics.Color.rgb(221, 232, 244), paint)
                    drawCentered(canvas, "الإجمالي", (mergedLeft + mergedRight) / 2f, y + 14.5f, totalPaint, 20)
                    drawCell(canvas, leftOf(2), y, rightOf(2), y + rowHeight,
                        android.graphics.Color.rgb(221, 232, 244), paint)
                    for (column in 3 until totals.size) {
                        drawCell(canvas, leftOf(column), y, rightOf(column), y + rowHeight,
                            android.graphics.Color.rgb(221, 232, 244), paint)
                        drawCentered(canvas, totals[column], (leftOf(column) + rightOf(column)) / 2f, y + 14.5f, totalPaint, 18)
                    }
                }
            }

            // Five signature blocks repeat on every page.
            val signatureTop = pageHeight - 112f
            val signatureWidth = (pageWidth - margin * 2) / 5f
            for (i in 0 until 5) {
                val centerX = pageWidth - margin - signatureWidth * i - signatureWidth / 2f
                val rank = ranks.getOrNull(i).orEmpty().ifBlank { "الرتبة/" }
                val name = names.getOrNull(i).orEmpty().ifBlank { "الاسم" }
                val role = roles.getOrNull(i).orEmpty().ifBlank { "الصفة" }
                drawCentered(canvas, rank, centerX, signatureTop + 12f, cellPaint, 22)
                drawCentered(canvas, name, centerX, signatureTop + 31f, cellPaint, 24)
                drawCentered(canvas, role, centerX, signatureTop + 50f, cellPaint, 24)
                paint.strokeWidth = 0.7f
                canvas.drawLine(centerX - signatureWidth * 0.34f, signatureTop + 57f,
                    centerX + signatureWidth * 0.34f, signatureTop + 57f, paint)
            }

            // Footer: page number centered; creator credit on the lower-right margin.
            paint.textAlign = Paint.Align.CENTER
            drawCentered(canvas, "صفحة " + (pageIndex + 1) + " من " + pages.size,
                pageWidth / 2f, pageHeight - 13f, cellPaint, 32)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("تطوير /عيسى عبدربه", pageWidth - margin, pageHeight - 13f, cellPaint)
            pdf.finishPage(page)
        }

        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        return file
    }
}

