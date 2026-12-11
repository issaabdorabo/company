package com.example.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    val headers = buildList {
        add("م")
        add("اسم الصنف")
        add("الوحدة")
        chosenWarehouses.forEach { warehouse -> chosenStatuses.forEach { status -> add(warehouse.name + "\n" + status) } }
        chosenStatuses.forEach { add("الإجمالي\n" + it) }
    }
    val tableRows = rows.mapIndexed { index, row ->
        buildList {
            add((index + 1).toString())
            add(row.item.name)
            add(row.item.unit)
            chosenWarehouses.forEach { warehouse ->
                chosenStatuses.forEach { status ->
                    add(formatCount(row.counts[warehouse.id]?.get(status) ?: 0.0))
                }
            }
            chosenStatuses.forEach { status ->
                add(formatCount(chosenWarehouses.sumOf { row.counts[it.id]?.get(status) ?: 0.0 }))
            }
        }
    }
    val totals = headers.indices.map { col ->
        if (col < 3) if (col == 0) "الإجمالي" else "" else
            formatCount(tableRows.sumOf { it.getOrNull(col)?.toDoubleOrNull() ?: 0.0 })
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
                    Text("الفئة: $category — المخازن: ${chosenWarehouses.size} — الحالات: ${chosenStatuses.size}")
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        Column {
                            Row {
                                headers.forEach { Text(it, modifier = Modifier.width(104.dp).padding(4.dp), fontWeight = FontWeight.Bold) }
                            }
                            tableRows.forEach { row ->
                                Row {
                                    row.forEach { Text(it, modifier = Modifier.width(104.dp).padding(4.dp), style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                            Row {
                                totals.forEach { Text(it, modifier = Modifier.width(104.dp).padding(4.dp), fontWeight = FontWeight.ExtraBold) }
                            }
                        }
                    }
                    Text("التوقيعات ستتكرر في أسفل كل صفحة PDF.", style = MaterialTheme.typography.bodySmall)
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
                                MatrixReportFiles.createPdf(context, reportTitle, headers, tableRows, totals, signatureRanks, signatureNames, signatureRoles)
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
                        val file = ExcelWorkbookWriter.create(context, reportTitle, headers, tableRows + listOf(totals), totalRowIndices = setOf(tableRows.size))
                        ReportGenerator.shareFile(context, file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "حفظ تقرير النموذج الأول Excel")
                    }) { Text("Excel") }
                    TextButton(onClick = {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                MatrixReportFiles.createPdf(context, reportTitle, headers, tableRows, totals, signatureRanks, signatureNames, signatureRoles)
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
        rows: List<List<String>>,
        totals: List<String>,
        ranks: List<String>,
        names: List<String>,
        roles: List<String>
    ): File {
        val file = File(context.cacheDir, "matrix_report_${System.currentTimeMillis()}.pdf")
        val pageWidth = maxOf(1190, headers.size * 54 + 44)
        val pageHeight = 842
        val margin = 22f
        val pdf = PdfDocument()
        val columns = headers.size.coerceAtLeast(1)
        val colWidth = (pageWidth - margin * 2) / columns.toFloat()
        val rowsPerPage = 22
        val pages = rows.chunked(rowsPerPage).ifEmpty { listOf(emptyList()) }
        pages.forEachIndexed { pageIndex, pageRows ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            val page = pdf.startPage(info)
            val canvas = page.canvas
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 8f; textAlign = Paint.Align.CENTER }
            val titlePaint = Paint(paint).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textSize = 14f }
            canvas.drawText(title, pageWidth / 2f, 24f, titlePaint)
            val top = 38f
            val rowHeight = 21f
            val drawRow: (List<String>, Float, Boolean) -> Unit = { values, y, bold ->
                paint.typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
                values.forEachIndexed { col, value ->
                    val left = margin + col * colWidth
                    val right = left + colWidth
                    canvas.drawRect(left, y, right, y + rowHeight, paint.apply { style = Paint.Style.STROKE; strokeWidth = 0.6f })
                    paint.style = Paint.Style.FILL
                    canvas.drawText(value.take(22), (left + right) / 2f, y + 14f, paint)
                    paint.style = Paint.Style.STROKE
                }
                paint.style = Paint.Style.FILL
            }
            drawRow(headers, top, true)
            pageRows.forEachIndexed { index, row -> drawRow(row, top + rowHeight * (index + 1), false) }
            if (pageIndex == pages.lastIndex) drawRow(totals, top + rowHeight * (pageRows.size + 1), true)
            val signatureTop = pageHeight - 88f
            val sigWidth = (pageWidth - margin * 2) / 5f
            for (i in 0 until 5) {
                val x = margin + sigWidth * i + sigWidth / 2f
                val label = listOf(ranks[i], names[i], roles[i]).filter { it.isNotBlank() }.joinToString(" / ")
                canvas.drawText(if (label.isBlank()) "الرتبة / الاسم / الصفة" else label.take(36), x, signatureTop + 12f, paint)
                canvas.drawLine(x - sigWidth / 2.5f, signatureTop + 17f, x + sigWidth / 2.5f, signatureTop + 17f, paint)
            }
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("تطوير /عيسى عبدربه", pageWidth - margin, pageHeight - 12f, paint)
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("صفحة ${pageIndex + 1} من ${pages.size}", margin, pageHeight - 12f, paint)
            pdf.finishPage(page)
        }
        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        return file
    }
}
