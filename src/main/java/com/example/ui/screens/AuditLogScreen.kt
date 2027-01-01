package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.OperationAuditLog
import com.example.data.repository.StockSnapshot
import com.example.ui.viewmodel.InventoryViewModel
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AuditLogScreen(
    viewModel: InventoryViewModel,
    isMainDevice: Boolean = true,
    currentDeviceName: String = "",
    snapshot: StockSnapshot? = null
) {
    // A sub-device may only see audit records for warehouses it can view and
    // categories that are both present in that warehouse and included in its grant.
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val allWarehouses = snapshot?.warehouses.orEmpty()
    val allItems = snapshot?.items.orEmpty()
    val isOwner = isMainDevice || devicePermissions.isMainDevice
    val legacyGlobalWarehouseAccess = devicePermissions.canViewAllWarehouses &&
        devicePermissions.warehousePermissions.isEmpty()
    val grantsByWarehouse = remember(devicePermissions) {
        devicePermissions.warehousePermissions.associateBy { it.warehouseId }
    }
    val itemCategories = remember(allItems) {
        allItems.associate { it.id to it.category.trim().ifBlank { "عام" } }
    }
    fun normalizeAuditCategory(value: String): String =
        value.trim().replace("ـ", "").replace("الذخائر", "ذخائر", ignoreCase = true)
    fun normalizePersonnelUnit(value: String): String =
        value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    fun personnelUnitsFromLog(log: OperationAuditLog): Set<String> {
        val match = Regex("(?:الوحدة الرئيسية|الوحدات الرئيسية)\\s*[:：]\\s*([^•\\n]+)")
            .find(log.details) ?: return emptySet()
        return match.groupValues[1].split(Regex("[،,؛;]"))
            .map(::normalizePersonnelUnit).filter { it.isNotBlank() }.toSet()
    }

    val itemIdsByWarehouse = remember(snapshot?.warehouseItemStocks) {
        snapshot?.warehouseItemStocks.orEmpty()
            .groupBy { it.warehouseId }
            .mapValues { (_, rows) -> rows.map { it.itemId }.toSet() }
    }
    val categoriesByWarehouse = remember(snapshot?.warehouseItemStocks, itemCategories) {
        snapshot?.warehouseItemStocks.orEmpty()
            .groupBy { it.warehouseId }
            .mapValues { (_, rows) ->
                rows.mapNotNull { itemCategories[it.itemId] }
                    .map(::normalizeAuditCategory)
                    .toSet()
            }
    }
    val personnelWarehouseIds = remember(allWarehouses) {
        allWarehouses.filter { it.name.trim().equals("البشرية", ignoreCase = true) }
            .map { it.id }.toSet()
    }
    val ammunitionWarehouseIds = remember(categoriesByWarehouse) {
        categoriesByWarehouse.filterValues { categories ->
            categories.any { it.contains("ذخائر", ignoreCase = true) }
        }.keys
    }
    fun categoryAllowedForWarehouse(warehouseId: Long, category: String): Boolean {
        val grant = grantsByWarehouse[warehouseId] ?: return legacyGlobalWarehouseAccess
        if (!grant.canView) return false
        return !grant.restrictItemCategories || grant.visibleItemCategories.any {
            normalizeAuditCategory(it).equals(normalizeAuditCategory(category), ignoreCase = true)
        }
    }

    fun isPersonnelLog(log: OperationAuditLog): Boolean {
        val type = log.operationType.uppercase(Locale.ROOT)
        return type.contains("PERSONNEL") ||
            log.title.contains("البشرية", true) ||
            log.title.contains("الفرد", true) ||
            log.details.contains("البشرية", true)
    }

    fun isAmmunitionLog(log: OperationAuditLog): Boolean {
        val type = log.operationType.uppercase(Locale.ROOT)
        return type.contains("AMMUNITION") ||
            log.title.contains("ذخائر", ignoreCase = true) ||
            log.details.contains("ذخائر", ignoreCase = true)
    }

    fun addNumericIds(value: Any?, target: MutableSet<Long>) {
        when (value) {
            is Number -> value.toLong().takeIf { it > 0L }?.let(target::add)
            is String -> value.toLongOrNull()?.takeIf { it > 0L }?.let(target::add)
            is JSONArray -> for (index in 0 until value.length()) addNumericIds(value.opt(index), target)
        }
    }

    fun collectLogMetadata(
        value: Any?,
        warehouseIds: MutableSet<Long>,
        itemIds: MutableSet<Long>,
        categories: MutableSet<String>
    ) {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    when (key.lowercase(Locale.ROOT)) {
                        "warehouseid", "warehouseidoverride", "warehouselocalid",
                        "sourcewarehouseid", "destinationwarehouseid" ->
                            addNumericIds(child, warehouseIds)
                        "warehouseids", "warehouselocalids" ->
                            addNumericIds(child, warehouseIds)
                        "itemid", "itemlocalid" ->
                            addNumericIds(child, itemIds)
                        "itemids" ->
                            addNumericIds(child, itemIds)
                        "category", "categoryname", "itemcategory", "itemcategoryname" ->
                            child?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let(categories::add)
                    }
                    collectLogMetadata(child, warehouseIds, itemIds, categories)
                }
            }
            is JSONArray -> for (index in 0 until value.length()) {
                collectLogMetadata(value.opt(index), warehouseIds, itemIds, categories)
            }
        }
    }

    fun resolveLogScope(log: OperationAuditLog): Triple<Set<Long>, Set<Long>, Set<String>> {
        val warehouseIds = linkedSetOf<Long>()
        val itemIds = linkedSetOf<Long>()
        val categories = linkedSetOf<String>()
        runCatching { JSONObject(log.details) }.getOrNull()?.let {
            collectLogMetadata(it, warehouseIds, itemIds, categories)
        }
        val searchableText = log.title + " " + log.details
        allWarehouses.forEach { warehouse ->
            if (warehouse.name.isNotBlank() && searchableText.contains(warehouse.name, ignoreCase = true)) {
                warehouseIds += warehouse.id
            }
        }
        allItems.asSequence()
            .filter { it.name.isNotBlank() && searchableText.contains(it.name, ignoreCase = true) }
            .forEach { item ->
                itemIds += item.id
                categories += item.category.trim().ifBlank { "عام" }
            }
        if (isAmmunitionLog(log)) categories += "ذخائر"
        return Triple(warehouseIds, itemIds, categories)
    }

    fun canViewAuditLog(log: OperationAuditLog): Boolean {
        if (isOwner) return true
        val (warehouseIds, itemIds, categories) = resolveLogScope(log)
        if (warehouseIds.isEmpty()) return false

        return warehouseIds.all { warehouseId ->
            val grant = grantsByWarehouse[warehouseId]
            if (grant?.canView != true && !legacyGlobalWarehouseAccess) {
                false
            } else if (isPersonnelLog(log) && warehouseId in personnelWarehouseIds) {
                if (grant?.restrictPersonnelMainUnits != true) {
                    true
                } else {
                    val units = personnelUnitsFromLog(log)
                    val allowedUnits = grant.visiblePersonnelMainUnits
                        .map(::normalizePersonnelUnit).filter { it.isNotBlank() }.toSet()
                    units.isNotEmpty() && units.all { it in allowedUnits }
                }
            } else if (itemIds.isNotEmpty()) {
                val deletedWarehouseItemLog =
                    log.operationType.equals("DELETED_WAREHOUSE_ITEM_ROW", ignoreCase = true)
                itemIds.all { itemId ->
                    val stillInWarehouse = itemId in itemIdsByWarehouse[warehouseId].orEmpty()
                    val category = itemCategories[itemId] ?: categories.firstOrNull() ?: "عام"
                    (stillInWarehouse || deletedWarehouseItemLog) &&
                        categoryAllowedForWarehouse(warehouseId, category)
                }
            } else if (categories.isNotEmpty()) {
                categories.all { category ->
                    normalizeAuditCategory(category) in categoriesByWarehouse[warehouseId].orEmpty() &&
                        categoryAllowedForWarehouse(warehouseId, category)
                }
            } else {
                // When category restrictions are enabled, an unclassified historical
                // event must be hidden rather than exposing an unknown category.
                grant?.restrictItemCategories != true || legacyGlobalWarehouseAccess
            }
        }
    }

    val canViewPersonnelLogs = isOwner || personnelWarehouseIds.any { warehouseId ->
        grantsByWarehouse[warehouseId]?.canView == true
    }
    val canViewAmmunitionLogs = isOwner || (
        legacyGlobalWarehouseAccess && ammunitionWarehouseIds.isNotEmpty()
        ) || ammunitionWarehouseIds.any { warehouseId ->
            categoryAllowedForWarehouse(warehouseId, "ذخائر")
        }

    val storedLogs by viewModel.operationAuditLogs.collectAsState()
    val logs = remember(storedLogs) {
        storedLogs.filterNot { log ->
            log.operationType.equals("SERIAL_RECONCILIATION", ignoreCase = true) ||
                (log.operationType.equals("EDIT_SERIALS", ignoreCase = true) &&
                    log.title.contains("مراجعة تسوية ترقيم الصنف", ignoreCase = true))
        }
    }
    val permissionFilteredLogs = remember(
        logs, isOwner, devicePermissions, allWarehouses, allItems,
        itemIdsByWarehouse, categoriesByWarehouse
    ) {
        if (isOwner) logs else logs.filter(::canViewAuditLog)
    }
    val linkedDevices by viewModel.linkedSubDevices.collectAsState()
    var search by remember { mutableStateOf("") }
    var selectedSection by remember { mutableStateOf("WAREHOUSES") }
    var typeFilter by remember { mutableStateOf("ALL") }
    var deviceFilter by remember { mutableStateOf<String?>(null) }
    val selectedIds = remember { mutableStateListOf<Long>() }
    var expandedId by remember { mutableStateOf<Long?>(null) }
    var fromDate by remember { mutableStateOf<Long?>(null) }
    var toDate by remember { mutableStateOf<Long?>(null) }
    var showFromPicker by remember { mutableStateOf(false) }
    var showToPicker by remember { mutableStateOf(false) }
    val dateTimeFormat = remember { SimpleDateFormat("yyyy/MM/dd • HH:mm:ss", Locale.getDefault()) }
    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()) }
    val personnelLogs = remember(permissionFilteredLogs) {
        permissionFilteredLogs.filter(::isPersonnelLog)
    }
    val ammunitionLogs = remember(permissionFilteredLogs) {
        permissionFilteredLogs.filter(::isAmmunitionLog)
    }
    val warehouseLogs = remember(permissionFilteredLogs) {
        permissionFilteredLogs.filterNot { isPersonnelLog(it) || isAmmunitionLog(it) }
    }
    LaunchedEffect(canViewPersonnelLogs, canViewAmmunitionLogs) {
        if (selectedSection == "PERSONNEL" && !canViewPersonnelLogs ||
            selectedSection == "AMMUNITION" && !canViewAmmunitionLogs
        ) {
            selectedSection = "WAREHOUSES"
            typeFilter = "ALL"
            selectedIds.clear()
        }
    }
    val sectionLogs = when (selectedSection) {
        "PERSONNEL" -> if (canViewPersonnelLogs) personnelLogs else emptyList()
        "AMMUNITION" -> if (canViewAmmunitionLogs) ammunitionLogs else emptyList()
        else -> warehouseLogs
    }
    val types = remember(sectionLogs) { sectionLogs.map { it.operationType }.filter { it.isNotBlank() }.distinct().sorted() }
    // Use only the stable label saved in the linked-device slot when the account
    // was paired. actorName is the app user's profile name and is never a device label.
    val assignedDeviceNames = remember(linkedDevices) {
        linkedDevices.map { it.deviceName.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }
    fun displayDeviceName(rawName: String): String {
        val clean = rawName.trim()
        return when {
            clean.equals("الجهاز الرئيسي", true) -> "الجهاز الرئيسي"
            clean.isNotBlank() && clean in assignedDeviceNames -> clean
            else -> "جهاز قديم غير منسوب"
        }
    }
    val deviceOptions = remember(assignedDeviceNames) {
        (listOf("الجهاز الرئيسي") + assignedDeviceNames).distinct()
    }

    val filteredLogs = remember(sectionLogs, search, typeFilter, deviceFilter, fromDate, toDate, assignedDeviceNames) {
        sectionLogs.filter { log ->
            val queryMatch = search.isBlank() || listOf(log.title, log.details, log.actorName, log.deviceName, log.operationType).any { it.contains(search.trim(), true) }
            val typeMatch = typeFilter == "ALL" || log.operationType == typeFilter
            val deviceMatch = deviceFilter == null || displayDeviceName(log.deviceName) == deviceFilter
            val fromMatch = fromDate == null || log.timestamp >= (fromDate!! / 86_400_000L) * 86_400_000L
            val toMatch = toDate == null || log.timestamp < ((toDate!! / 86_400_000L) + 1L) * 86_400_000L
            queryMatch && typeMatch && deviceMatch && fromMatch && toMatch
        }.sortedByDescending { it.timestamp }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FilterAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("بحث وتصفية سجل العمليات", fontWeight = FontWeight.Bold)
                    }
                    OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("بحث في تفاصيل العملية") }, leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) })
                    Text("القسم", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = selectedSection == "WAREHOUSES",
                                onClick = { selectedSection = "WAREHOUSES"; typeFilter = "ALL"; selectedIds.clear() },
                                label = { Text("المخازن (${warehouseLogs.size})") }
                            )
                        }
                        if (canViewAmmunitionLogs) {
                            item {
                                FilterChip(
                                    selected = selectedSection == "AMMUNITION",
                                    onClick = { selectedSection = "AMMUNITION"; typeFilter = "ALL"; selectedIds.clear() },
                                    label = { Text("الذخائر (${ammunitionLogs.size})") }
                                )
                            }
                        }
                        if (canViewPersonnelLogs) {
                            item {
                                FilterChip(
                                    selected = selectedSection == "PERSONNEL",
                                    onClick = { selectedSection = "PERSONNEL"; typeFilter = "ALL"; selectedIds.clear() },
                                    label = { Text("البشرية (${personnelLogs.size})") }
                                )
                            }
                        }
                    }
                    Text(
                        when (selectedSection) {
                            "PERSONNEL" -> "تبويبات البشرية"
                            "AMMUNITION" -> "تبويبات الذخائر"
                            else -> "تبويبات المخازن"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { FilterChip(selected = typeFilter == "ALL", onClick = { typeFilter = "ALL" }, label = { Text("الكل") }) }
                        items(types) { type -> FilterChip(selected = typeFilter == type, onClick = { typeFilter = type }, label = { Text(operationTypeLabel(type)) }) }
                    }
                    Text("فلترة حسب الجهاز المرتبط", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(selected = deviceFilter == null, onClick = { deviceFilter = null }, label = { Text("كل الأجهزة") })
                        }
                        items(deviceOptions) { device ->
                            FilterChip(
                                selected = deviceFilter == device,
                                onClick = { deviceFilter = if (deviceFilter == device) null else device },
                                label = { Text(device, maxLines = 1) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { showFromPicker = true }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.CalendarMonth, contentDescription = null); Spacer(Modifier.width(4.dp)); Text(fromDate?.let { "من ${dateFormat.format(Date(it))}" } ?: "من تاريخ") }
                        Button(onClick = { showToPicker = true }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.CalendarMonth, contentDescription = null); Spacer(Modifier.width(4.dp)); Text(toDate?.let { "إلى ${dateFormat.format(Date(it))}" } ?: "إلى تاريخ") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("النتائج: ${filteredLogs.size} من ${sectionLogs.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = { search = ""; typeFilter = "ALL"; deviceFilter = null; fromDate = null; toDate = null }) { Text("مسح الفلاتر") }
                    }
                    if (selectedIds.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("تم تحديد ${selectedIds.size}", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            OutlinedButton(onClick = { selectedIds.clear() }) { Text("إلغاء التحديد") }
                            Button(onClick = { selectedIds.clear(); selectedIds.addAll(filteredLogs.map { it.id }) }) { Text("تحديد الكل") }
                            Button(
                                onClick = { viewModel.deleteOperationLogs(selectedIds.toList()); selectedIds.clear() },
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                )
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null)
                                Text(if (isMainDevice) "حذف" else "حذف من هذا الجهاز")
                            }
                        }
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("اضغط مطولاً على بطاقة لتحديدها", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = { selectedIds.clear(); selectedIds.addAll(filteredLogs.map { it.id }) }, enabled = filteredLogs.isNotEmpty()) { Text("تحديد الكل") }
                        }
                    }
                }
            }
        }
        if (filteredLogs.isEmpty()) item { Card(modifier = Modifier.fillMaxWidth()) { Text("لا توجد عمليات مطابقة لعوامل البحث المحددة.", modifier = Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        else items(filteredLogs, key = { it.id }) { log ->
            val selected = log.id in selectedIds
            val expanded = expandedId == log.id
            Card(
                modifier = Modifier.fillMaxWidth().combinedClickable(
                    onClick = {
                        if (selectedIds.isNotEmpty()) { if (selected) selectedIds.remove(log.id) else selectedIds.add(log.id) }
                        else expandedId = if (expanded) null else log.id
                    },
                    onLongClick = { if (selected) selectedIds.remove(log.id) else selectedIds.add(log.id) }
                ),
                shape = RoundedCornerShape(14.dp),
                border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(34.dp)
                        ) {
                            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.FilterAlt, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(translateAuditText(log.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(dateTimeFormat.format(Date(log.timestamp)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            val operationMetadata = remember(log.id, log.details) {
                                runCatching { JSONObject(log.details) }.getOrNull()
                            }
                            val operationItemNames = remember(log.id, operationMetadata, allItems) {
                                val names = linkedSetOf<String>()
                                operationMetadata?.optString("itemName")
                                    ?.trim()
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let(names::add)
                                val namesArray = operationMetadata?.optJSONArray("itemNames")
                                if (namesArray != null) {
                                    for (index in 0 until namesArray.length()) {
                                        namesArray.optString(index).trim()
                                            .takeIf { it.isNotBlank() }
                                            ?.let(names::add)
                                    }
                                }
                                val itemId = operationMetadata?.optLong("itemId", -1L) ?: -1L
                                allItems.firstOrNull { it.id == itemId }?.name
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let(names::add)
                                names.toList()
                            }
                            if (operationItemNames.isNotEmpty()) {
                                Text(
                                    text = if (operationItemNames.size > 1) {
                                        "الأصناف: ${operationItemNames.joinToString("، ")}"
                                    } else {
                                        "الصنف: ${operationItemNames.first()}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Text(if (selected) "✓" else if (expanded) "−" else "+", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "${operationTypeLabel(log.operationType)} • ${displayDeviceName(log.deviceName)} • ${log.actorName.ifBlank { "مستخدم غير محدد" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    if (expanded) {
                        androidx.compose.material3.HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        Text("تفاصيل العملية", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text(formatAuditDetailsArabic(log.details), style = MaterialTheme.typography.bodyMedium, softWrap = true)
                        Text("معرّف العملية: ${log.id}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (showFromPicker) { val state = rememberDatePickerState(initialSelectedDateMillis = fromDate ?: System.currentTimeMillis()); DatePickerDialog(onDismissRequest = { showFromPicker = false }, confirmButton = { TextButton(onClick = { fromDate = state.selectedDateMillis; showFromPicker = false }) { Text("تحديد") } }, dismissButton = { TextButton(onClick = { showFromPicker = false }) { Text("إلغاء") } }) { DatePicker(state = state) } }
    if (showToPicker) { val state = rememberDatePickerState(initialSelectedDateMillis = toDate ?: System.currentTimeMillis()); DatePickerDialog(onDismissRequest = { showToPicker = false }, confirmButton = { TextButton(onClick = { toDate = state.selectedDateMillis; showToPicker = false }) { Text("تحديد") } }, dismissButton = { TextButton(onClick = { showToPicker = false }) { Text("إلغاء") } }) { DatePicker(state = state) } }
}

private fun translateAuditText(raw: String): String {
    val translations = mapOf(
        "IN_STOCK" to "الموجود بالمخزن",
        "OUT_OF_STOCK" to "المنتهي",
        "LOW_STOCK" to "بحاجة إلى إعادة طلب",
        "EXCLUDED_STOCK" to "المستبعدات",
        "DELETED_WAREHOUSE_ITEM_ROW" to "حذف صنف من المخزن",
        "DELETED_WAREHOUSE_SERIAL_ROWS" to "حذف وحدات من جدول ترقيم المخزون",
        "DELETED_EXCLUDED_SERIAL_ROWS" to "حذف وحدات مستبعدة",
        "ADD_ITEM_TO_WAREHOUSE" to "إضافة صنف إلى المخزن",
        "REMOVE_ITEM_FROM_WAREHOUSE" to "حذف صنف من المخزن",
        "RESTORE_EXCLUDED_ITEMS" to "إعادة وحدات من المستبعدات",
        "DELETE_EXCLUDED_ITEMS" to "حذف وحدات مستبعدة",
        "AMMUNITION" to "الذخائر",
        "PERSONNEL" to "البشرية",
        "WAREHOUSE" to "المخزن",
        "WAREHOUSES" to "المخازن",
        "ACTIVE" to "المخزون الفعلي",
        "DELETED" to "محذوف",
        "READY" to "جاهز",
        "NOT_READY" to "غير جاهز",
        "UNREADY" to "غير جاهز",
        "OUT_OF_SERVICE" to "خارج الخدمة",
        "MAIN_DEVICE" to "الجهاز الرئيسي",
        "SUB_DEVICE" to "الجهاز الفرعي",
        "LOCAL" to "محلي",
        "CLOUD" to "سحابي",
        "COMPARISON" to "مقارنة"
    )
    val localizedRaw = raw
        .replace(Regex("\\bEXCEL\\b", RegexOption.IGNORE_CASE), "ملف جدول بيانات")
        .replace(Regex("\\bPDF\\b", RegexOption.IGNORE_CASE), "ملف مستند")
        .replace(Regex("\\bCSV\\b", RegexOption.IGNORE_CASE), "ملف بيانات")
    return Regex("\\b[A-Z][A-Z0-9_]{2,}\\b").replace(localizedRaw) { match ->
        translations[match.value] ?: ""
    }.replace(Regex("[ \\t]{2,}"), " ").replace(Regex(" +([،؛:])"), "$1").trim()
}

private fun auditDetailKeyLabel(key: String): String? = when (key.lowercase(Locale.ROOT)) {
    "warehousename", "warehouse" -> "المخزن"
    "warehouseid" -> "معرّف المخزن"
    "itemname" -> "الصنف"
    "itemnames" -> "الأصناف"
    "category", "categoryname", "itemcategory" -> "الفئة"
    "deletedquantity" -> "الكمية المحذوفة"
    "remainingquantity" -> "المتبقي بعد الحذف"
    "actorname", "createdby", "username" -> "المستخدم"
    "devicename" -> "الجهاز"
    "suppliername" -> "المورد"
    "beneficiaryname" -> "الجهة المستفيدة"
    "disbursername" -> "القائم بالصرف"
    "receivername", "itemreceivername" -> "المستلم"
    "notes", "note" -> "الملاحظات"
    "operationtype" -> "نوع العملية"
    "vouchernumber" -> "رقم السند"
    "quantity" -> "الكمية"
    "date", "timestamp", "createdat" -> "التاريخ"
    "status" -> "الحالة"
    "subunit" -> "الوحدة الفرعية"
    "serialnumber" -> "الرقم المميز"
    "message", "details" -> "التفاصيل"
    "targetsection" -> "القسم"
    "statusdate" -> "تاريخ الحالة"
    "reason" -> "السبب"
    "unit" -> "الوحدة"
    "itemunit" -> "وحدة الصنف"
    else -> null
}

private fun formatAuditDetailsArabic(rawDetails: String): String {
    val details = rawDetails.trim()
    if (details.isBlank()) return "لم يتم حفظ تفاصيل إضافية لهذه العملية."
    val json = runCatching { JSONObject(details) }.getOrNull()
        ?: return translateAuditText(details).ifBlank { "تفاصيل العملية محفوظة." }

    val lines = mutableListOf<String>()
    val keys = json.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (key in setOf("kind", "archiveType", "rows", "rowKeys", "itemId", "id")) continue
        val label = auditDetailKeyLabel(key) ?: continue
        val value = json.opt(key)
        val displayValue = when (value) {
            is JSONArray -> (0 until value.length()).mapNotNull { index ->
                value.optString(index).takeIf { it.isNotBlank() }
            }.joinToString("، ")
            is JSONObject -> ""
            JSONObject.NULL, null -> ""
            else -> translateAuditText(value.toString())
        }
        if (displayValue.isNotBlank()) lines += "$label: $displayValue"
    }
    if (lines.isNotEmpty()) return lines.joinToString("\n")
    val message = json.optString("message").ifBlank { json.optString("details") }
    return translateAuditText(message).ifBlank { "تفاصيل العملية محفوظة." }
}

private fun operationTypeLabel(type: String): String {
    val normalized = type.trim().uppercase(Locale.ROOT)
    return when (normalized) {
        "ALL" -> "الكل"
        "INWARD", "SUPPLY", "SUPPLY_VOUCHER", "ADD_SUPPLY_VOUCHER" -> "توريد"
        "DISBURSEMENT", "ISSUE", "ISSUE_VOUCHER", "ADD_ISSUE_VOUCHER" -> "صرف"
        "DISBURSE_OR_TRANSFER" -> "صرف / تحويل"
        "TRANSFER", "WAREHOUSE_TRANSFER" -> "تحويل مخزني"
        "ADJUST_STOCK", "EDIT_INVENTORY" -> "تعديل المخزون"
        "EXCEL_IMPORT" -> "استيراد ملف جدول بيانات"
        "ADD_ITEM_TO_WAREHOUSE" -> "إضافة صنف إلى مخزن"
        "REMOVE_ITEM_FROM_WAREHOUSE" -> "حذف صنف من مخزن"
        "EXCLUDE_SERIAL_UNITS", "EXCLUDE_SERIALS" -> "نقل وحدات إلى المستبعدات"
        "RESTORE_EXCLUDED_ITEMS" -> "إعادة وحدات من المستبعدات"
        "DELETE_EXCLUDED_ITEMS", "DELETED_EXCLUDED_SERIAL_ROWS" -> "حذف وحدات مستبعدة نهائياً"
        "RESTORE_DELETED_ROWS" -> "استعادة صفوف المخزون المحذوفة"
        "DELETE_DELETED_ROWS" -> "حذف سجلات المخزون المحذوفة نهائياً"
        "RESTORE_DELETED_EXCLUDED_ROWS" -> "استعادة صفوف المستبعدات المحذوفة"
        "DELETE_DELETED_EXCLUDED_ROWS" -> "حذف سجلات المستبعدات المحذوفة نهائياً"
        "DELETED_WAREHOUSE_ITEM_ROW" -> "حذف صف صنف من جدول المخزن"
        "DELETED_WAREHOUSE_SERIAL_ROWS" -> "حذف وحدات من جدول ترقيم المخزون"
        "DELETE_OPERATION_LOGS" -> "حذف سجلات العمليات"
        "DELETE_WAREHOUSE" -> "حذف مخزن"
        "DELETE_DEVICE" -> "حذف جهاز مرتبط"
        "KICK_DEVICE" -> "إيقاف جهاز مرتبط"
        "UNLINK" -> "فك ارتباط جهاز"
        "EDIT_OR_DELETE" -> "تعديل / حذف بيانات عامة"
        "EDIT_SERIALS" -> "تعديل بيانات الوحدات"
        "DELETE_ITEM" -> "حذف صنف من دليل الأصناف"
        "ADD_ITEM" -> "إضافة صنف إلى الدليل"
        "EDIT_ITEM" -> "تعديل بيانات صنف في الدليل"
        "EDIT_ISSUE_VOUCHER" -> "تعديل أمر صرف"
        "DELETE_ISSUE_VOUCHER" -> "حذف أمر صرف"
        "EDIT_SUPPLY_VOUCHER" -> "تعديل أمر توريد"
        "DELETE_SUPPLY_VOUCHER" -> "حذف أمر توريد"
        "ADD_OR_MANAGE_CATALOG", "MANAGE_CATALOG" -> "إدارة دليل الأصناف"
        "ADD_CATEGORY" -> "إضافة فئة"
        "EDIT_CATEGORY" -> "تعديل فئة"
        "DELETE_CATEGORY" -> "حذف فئة"
        "ADD_UNIT" -> "إضافة وحدة قياس"
        "EDIT_UNIT" -> "تعديل وحدة قياس"
        "DELETE_UNIT" -> "حذف وحدة قياس"
        "MANAGE_UNITS_AND_CATEGORIES" -> "إدارة الفئات ووحدات القياس"
        "ADD_PERSONNEL" -> "إضافة أفراد إلى البشرية"
        "EDIT_PERSONNEL" -> "تعديل بيانات الفرد"
        "EDIT_PERSONNEL_WITH_ARMING" -> "تعديل بيانات الفرد والتسليح"
        "EDIT_PERSONNEL_ARMING_ONLY" -> "تعديل بيانات تسليح الفرد"
        "DELETE_PERSONNEL" -> "حذف أفراد من البشرية"
        "CORRECT_PERSONNEL_EXCEL" -> "تصحيح بيانات البشرية من ملف جدول بيانات"
        "CORRECT_PERSONNEL_ARMING_EXCEL" -> "تصحيح بيانات التسليح من ملف جدول بيانات"
        "CORRECT_PERSONNEL_EXCEL_WITH_ARMING" -> "تصحيح بيانات البشرية والتسليح من ملف جدول بيانات"
        "SAVE_PERSONNEL_REPORT" -> "حفظ تقرير البشرية"
        "SAVE_PERSONNEL_ARMING_REPORT" -> "حفظ تقرير التسليح"
        "VIEW_REPORTS" -> "عرض التقارير"
        "BACKUP_RESTORE" -> "نسخ احتياطي واستعادة"
        "PAIR", "PAIR_DEVICE" -> "ربط جهاز"
        "GENERAL", "AUDIT_LOG" -> "عملية عامة"
        else -> "عملية أخرى"
    }
}
