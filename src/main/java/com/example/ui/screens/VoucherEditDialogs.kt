package com.example.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.dao.VoucherWithItems
import com.example.data.model.Beneficiary
import com.example.data.model.Item
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.AmmunitionSubUnitCount
import com.example.data.model.Supplier
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseParty
import com.example.ui.components.SimpleConfirmDialog
import com.example.ui.theme.DangerRed
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningOrange
import com.example.util.ReportGenerator
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoucherFormDialog(
    voucherType: VoucherType,
    initialVoucherWithItems: VoucherWithItems?,
    fixedSourceWarehouseId: Long? = null,
    fixedVoucherNumber: String? = null,
    warehouses: List<Warehouse>,
    items: List<Item>,
    beneficiaries: List<Beneficiary>,
    suppliers: List<Supplier> = emptyList(),
    parties: List<WarehouseParty> = emptyList(),
    stockMap: Map<Pair<Long, Long>, Double> = emptyMap(),
    allowedCategoriesByWarehouse: Map<Long, Set<String>> = emptyMap(),
    serialRecords: List<ItemUnitSerialRecord> = emptyList(),
    ammunitionSubUnitCountsByWarehouse: Map<Long, List<AmmunitionSubUnitCount>> = emptyMap(),
    configuredSubUnits: List<String> = emptyList(),
    preselectedLineItems: List<VoucherItem>? = null,
    onAddNewBeneficiary: ((Beneficiary, (Long) -> Unit) -> Unit)? = null,
    onAddNewSupplier: ((Supplier, (Long) -> Unit) -> Unit)? = null,
    onAddNewParty: ((WarehouseParty, (Long) -> Unit) -> Unit)? = null,
    onUpdateSupplier: ((oldName: String, newName: String) -> Unit)? = null,
    onDeleteSupplier: ((Supplier, (Boolean) -> Unit) -> Unit)? = null,
    checkSupplierHasTransactions: (suspend (String) -> Boolean)? = null,
    onUpdateParty: ((oldName: String, newName: String) -> Unit)? = null,
    onDeleteParty: ((WarehouseParty, (Boolean) -> Unit) -> Unit)? = null,
    checkPartyHasTransactions: (suspend (String) -> Boolean)? = null,
    onDismiss: () -> Unit,
    onSave: (Voucher, List<VoucherItem>) -> Unit
) {
    val context = LocalContext.current
    val initialV = initialVoucherWithItems?.voucher
    val voucherWarehouses = remember(warehouses) {
        warehouses.filterNot { it.name.trim().equals("البشرية", ignoreCase = true) }
    }
    val initialSourceWarehouseId = initialV?.sourceWarehouseId?.takeIf { id -> voucherWarehouses.any { it.id == id } }
    val initialDestinationWarehouseId = initialV?.destinationWarehouseId?.takeIf { id -> voucherWarehouses.any { it.id == id } }

    // Voucher Number is non-editable and auto-sequential
    val voucherNumber = remember {
        fixedVoucherNumber ?: initialV?.voucherNumber ?: when (voucherType) {
            VoucherType.INWARD -> "IN-${System.currentTimeMillis() % 100000}"
            VoucherType.TRANSFER -> "TR-${System.currentTimeMillis() % 100000}"
            VoucherType.DISBURSEMENT -> "OUT-${System.currentTimeMillis() % 100000}"
        }
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var selectedDate by remember {
        mutableLongStateOf(initialV?.date ?: System.currentTimeMillis())
    }

    var sourceWarehouseId by remember {
        mutableStateOf(fixedSourceWarehouseId ?: initialSourceWarehouseId ?: voucherWarehouses.firstOrNull()?.id)
    }

    var destWarehouseId by remember {
        mutableStateOf(
            initialDestinationWarehouseId
                ?: voucherWarehouses.firstOrNull { it.id != sourceWarehouseId }?.id
                ?: voucherWarehouses.firstOrNull()?.id
        )
    }

    LaunchedEffect(sourceWarehouseId, voucherType, voucherWarehouses) {
        if (voucherType == VoucherType.TRANSFER &&
            (destWarehouseId == null || destWarehouseId == sourceWarehouseId)
        ) {
            destWarehouseId = voucherWarehouses.firstOrNull { it.id != sourceWarehouseId }?.id
        }
    }

    var selectedSupplierName by remember { mutableStateOf(initialV?.supplierName ?: suppliers.firstOrNull()?.name ?: "") }
    var selectedReceiverName by remember { mutableStateOf(initialV?.receiverName ?: parties.firstOrNull()?.name ?: "") }
    var selectedDisburserName by remember { mutableStateOf(initialV?.disburserName ?: parties.firstOrNull()?.name ?: "") }

    var selectedBeneficiaryId by remember {
        mutableStateOf(initialV?.beneficiaryId ?: beneficiaries.firstOrNull()?.id)
    }

    // Inward orders can select from the full catalogue. Disbursement and
    // warehouse-transfer orders are limited to items physically in the source.
    val eligibleItems = remember(items, stockMap, sourceWarehouseId, voucherType, initialV, initialVoucherWithItems, preselectedLineItems, allowedCategoriesByWarehouse) {
        val categoryWhitelist = sourceWarehouseId?.let { allowedCategoriesByWarehouse[it] }
        val categoryAllowedItems = items.filter { item ->
            val category = item.category.ifBlank { "عام" }
            (categoryWhitelist == null || category in categoryWhitelist) &&
                // New disbursement orders from Operations are restricted to ammunition.
                (voucherType != VoucherType.DISBURSEMENT || initialV != null ||
                    category.equals("ذخائر", ignoreCase = true))
        }
        if (sourceWarehouseId == null && allowedCategoriesByWarehouse.isNotEmpty()) {
            emptyList()
        } else if (voucherType == VoucherType.INWARD) {
            categoryAllowedItems
        } else if (sourceWarehouseId == null) {
            emptyList()
        } else {
            val existingIds = if (initialV?.sourceWarehouseId == sourceWarehouseId) {
                initialVoucherWithItems?.items?.map { it.itemId }.orEmpty().toSet()
            } else emptySet()
            val preselectedIds = preselectedLineItems?.map { it.itemId }?.toSet().orEmpty()
            categoryAllowedItems.filter { item ->
                (stockMap[Pair(sourceWarehouseId!!, item.id)] ?: 0.0) > 0.0001 ||
                    item.id in existingIds || item.id in preselectedIds
            }
        }
    }
    val voucherCategories = remember(eligibleItems) {
        eligibleItems.map { it.category.ifBlank { "عام" } }.distinct().sorted()
    }
    var selectedVoucherCategory by remember(items, voucherType, initialV?.id, eligibleItems) {
        mutableStateOf(
            when {
                voucherType == VoucherType.DISBURSEMENT && initialV == null -> "ذخائر"
                voucherType == VoucherType.INWARD -> eligibleItems.firstOrNull()?.category?.ifBlank { "عام" } ?: "الكل"
                else -> "الكل"
            }
        )
    }
    LaunchedEffect(voucherCategories, selectedVoucherCategory, voucherType) {
        if (selectedVoucherCategory != "الكل" && selectedVoucherCategory !in voucherCategories) {
            selectedVoucherCategory = if (voucherType == VoucherType.INWARD) voucherCategories.firstOrNull() ?: "الكل" else "الكل"
        }
    }
    val categoryEligibleItems = remember(eligibleItems, selectedVoucherCategory, voucherType, initialV?.id) {
        if (voucherType == VoucherType.DISBURSEMENT && initialV == null) {
            eligibleItems.filter { it.category.trim().equals("ذخائر", ignoreCase = true) }
        } else if (selectedVoucherCategory == "الكل") eligibleItems
        else eligibleItems.filter { it.category.ifBlank { "عام" } == selectedVoucherCategory }
    }

    var notes by remember { mutableStateOf(initialV?.notes ?: "") }
    var attachmentUri by remember { mutableStateOf(initialV?.attachmentUri) }
    var attachmentType by remember { mutableStateOf(initialV?.attachmentType) }

    // Voucher Line Items state
    val lineItems = remember(
        preselectedLineItems,
        initialV?.id,
        initialVoucherWithItems?.voucher?.id,
        initialVoucherWithItems?.items,
        voucherType
    ) {
        mutableStateListOf<VoucherItem>().apply {
            if (preselectedLineItems != null && preselectedLineItems.isNotEmpty()) {
                addAll(preselectedLineItems)
            } else if (initialVoucherWithItems != null && initialVoucherWithItems.items.isNotEmpty()) {
                addAll(initialVoucherWithItems.items)
            } else if (eligibleItems.isNotEmpty()) {
                val firstItem = eligibleItems.first()
                add(
                    VoucherItem(
                        voucherId = 0L,
                        itemId = firstItem.id,
                        itemName = firstItem.name,
                        itemUnit = firstItem.unit,
                        packageUnit = firstItem.packageUnit,
                        packageQuantity = 0.0,
                        mediumUnit = if (firstItem.hasMediumUnit) firstItem.mediumUnit else "",
                        mediumQuantity = 0.0,
                        singleQuantity = 1.0,
                        unitsPerPackage = firstItem.totalSmallPerLargeEffective(),
                        mediumUnitsPerLarge = if (firstItem.hasMediumUnit) firstItem.mediumUnitsPerLarge else 0.0,
                        smallUnitsPerMedium = if (firstItem.hasMediumUnit) firstItem.smallPerMediumEffective() else 1.0,
                        quantity = 1.0,
                        unitPrice = firstItem.purchasePrice
                    )
                )
            }
        }
    }

    // Changing category also changes any line's selected item when it is no longer in that category.
    LaunchedEffect(selectedVoucherCategory, categoryEligibleItems.map { it.id }.toSet()) {
        if (selectedVoucherCategory == "الكل" || categoryEligibleItems.isEmpty()) return@LaunchedEffect
        val allowedIds = categoryEligibleItems.map { it.id }.toSet()
        val replacement = categoryEligibleItems.first()
        lineItems.indices.forEach { lineIndex ->
            val current = lineItems[lineIndex]
            if (current.itemId !in allowedIds) {
                lineItems[lineIndex] = current.copy(
                    itemId = replacement.id,
                    itemName = replacement.name,
                    itemUnit = replacement.unit,
                    packageUnit = replacement.packageUnit,
                    packageQuantity = 0.0,
                    mediumUnit = if (replacement.hasMediumUnit) replacement.mediumUnit else "",
                    mediumQuantity = 0.0,
                    singleQuantity = 1.0,
                    unitsPerPackage = replacement.totalSmallPerLargeEffective(),
                    mediumUnitsPerLarge = if (replacement.hasMediumUnit) replacement.mediumUnitsPerLarge else 0.0,
                    smallUnitsPerMedium = if (replacement.hasMediumUnit) replacement.smallPerMediumEffective() else 1.0,
                    quantity = 1.0,
                    unitPrice = replacement.purchasePrice,
                    serialNumber = "",
                    itemStatus = "",
                    serialSubUnit = "",
                    serialStatusDate = "",
                    serialFuelTypeOverride = "",
                    serialFuelTankCapacityOverride = null,
                    notes = "",
                    sourceSerialRecordId = null,
                    sourceUnitIndex = null
                )
            }
        }
    }

    LaunchedEffect(voucherType, sourceWarehouseId, eligibleItems.map { it.id }.toSet()) {
        if (voucherType != VoucherType.INWARD && sourceWarehouseId != null) {
            val allowedItemIds = eligibleItems.map { it.id }.toSet()
            lineItems.removeAll { it.itemId !in allowedItemIds }
            if (lineItems.isEmpty() && eligibleItems.isNotEmpty()) {
                val firstItem = eligibleItems.first()
                lineItems.add(
                    VoucherItem(
                        voucherId = 0L,
                        itemId = firstItem.id,
                        itemName = firstItem.name,
                        itemUnit = firstItem.unit,
                        packageUnit = firstItem.packageUnit,
                        packageQuantity = 0.0,
                        mediumUnit = if (firstItem.hasMediumUnit) firstItem.mediumUnit else "",
                        mediumQuantity = 0.0,
                        singleQuantity = 1.0,
                        unitsPerPackage = firstItem.totalSmallPerLargeEffective(),
                        mediumUnitsPerLarge = if (firstItem.hasMediumUnit) firstItem.mediumUnitsPerLarge else 0.0,
                        smallUnitsPerMedium = if (firstItem.hasMediumUnit) firstItem.smallPerMediumEffective() else 1.0,
                        quantity = 1.0,
                        unitPrice = firstItem.purchasePrice
                    )
                )
            }
        }
    }

    var errorMessage by remember { mutableStateOf("") }
    var showDeleteAttachmentDialog by remember { mutableStateOf(false) }
    var showAddBeneficiaryDialog by remember { mutableStateOf(false) }
    var showAddSupplierDialog by remember { mutableStateOf(false) }
    var showAddPartyDialog by remember { mutableStateOf(false) }

    // Media pickers
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            val copied = copyUriToInternalStorage(context, it, "img_${System.currentTimeMillis()}.jpg")
            attachmentUri = copied
            attachmentType = "IMAGE"
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            val copied = copyUriToInternalStorage(context, it, "doc_${System.currentTimeMillis()}.pdf")
            attachmentUri = copied
            attachmentType = "PDF"
        }
    }

    val dialogTitle = when (voucherType) {
        VoucherType.INWARD -> if (initialV == null) "إضافة أمر توريد وارد جديد" else "تعديل أمر التوريد"
        VoucherType.TRANSFER -> if (initialV == null) "إضافة أمر تحويل بين المخازن" else "تعديل أمر التحويل"
        VoucherType.DISBURSEMENT -> if (initialV == null) "إضافة أمر صرف لجهة مستفيدة" else "تعديل أمر الصرف"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = dialogTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Non-editable Auto-Sequential Voucher Number & Date
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = voucherNumber,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("رقم السند (تلقائي لا يتكرر) *") },
                        modifier = Modifier.weight(1.3f)
                    )

                    val dateStr = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(Date(selectedDate))
                    OutlinedTextField(
                        value = dateStr,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("التاريخ (اضغط للاختيار) *") },
                        trailingIcon = {
                            IconButton(onClick = { showDatePicker = true }) {
                                Icon(Icons.Default.CalendarMonth, contentDescription = "اختيار التاريخ", tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .clickable { showDatePicker = true }
                    )
                }

                // Type-Specific Dropdowns
                when (voucherType) {
                    VoucherType.INWARD -> {
                        WarehouseDropdown(
                            label = "اسم المخزن المورد إليه *",
                            warehouses = voucherWarehouses,
                            selectedId = destWarehouseId,
                            onSelect = { destWarehouseId = it }
                        )

                        // Supplier Searchable Dropdown with + Add New Supplier, Edit, and Safe Delete
                        SearchableDropdownWithAdd(
                            label = "اسم المورد *",
                            items = suppliers.map { it.name }.sorted(),
                            selected = selectedSupplierName,
                            onSelect = { selectedSupplierName = it },
                            onAddNew = { showAddSupplierDialog = true },
                            onEdit = { oldName, newName ->
                                onUpdateSupplier?.invoke(oldName, newName)
                            },
                            onDelete = { name ->
                                val supp = suppliers.find { it.name == name }
                                if (supp != null) {
                                    onDeleteSupplier?.invoke(supp) {}
                                }
                            },
                            checkHasTransactions = { name ->
                                checkSupplierHasTransactions?.invoke(name) ?: false
                            }
                        )

                        // Warehouse Receiver Dropdown with Edit and Safe Delete
                        SearchableDropdownWithAdd(
                            label = "اسم المستلم في المخزن *",
                            items = parties.map { it.name }.sorted(),
                            selected = selectedReceiverName,
                            onSelect = { selectedReceiverName = it },
                            onAddNew = { showAddPartyDialog = true },
                            onEdit = { oldName, newName ->
                                onUpdateParty?.invoke(oldName, newName)
                            },
                            onDelete = { name ->
                                val pty = parties.find { it.name == name }
                                if (pty != null) {
                                    onDeleteParty?.invoke(pty) {}
                                }
                            },
                            checkHasTransactions = { name ->
                                checkPartyHasTransactions?.invoke(name) ?: false
                            }
                        )
                    }

                    VoucherType.TRANSFER -> {
                        WarehouseDropdown(
                            label = "مخزن الصرف (المصدر) *",
                            warehouses = voucherWarehouses,
                            selectedId = sourceWarehouseId,
                            enabled = fixedSourceWarehouseId == null,
                            onSelect = { sourceWarehouseId = it }
                        )

                        WarehouseDropdown(
                            label = "مخزن الاستلام (الوجهة) *",
                            warehouses = voucherWarehouses,
                            selectedId = destWarehouseId,
                            onSelect = { destWarehouseId = it }
                        )

                        SearchableDropdownWithAdd(
                            label = "اسم القائم بالصرف والتحويل *",
                            items = parties.map { it.name }.sorted(),
                            selected = selectedDisburserName,
                            onSelect = { selectedDisburserName = it },
                            onAddNew = { showAddPartyDialog = true },
                            onEdit = { oldName, newName ->
                                onUpdateParty?.invoke(oldName, newName)
                            },
                            onDelete = { name ->
                                val pty = parties.find { it.name == name }
                                if (pty != null) {
                                    onDeleteParty?.invoke(pty) {}
                                }
                            },
                            checkHasTransactions = { name ->
                                checkPartyHasTransactions?.invoke(name) ?: false
                            }
                        )

                        SearchableDropdownWithAdd(
                            label = "اسم المستلم في مخزن الوجهة *",
                            items = parties.map { it.name }.sorted(),
                            selected = selectedReceiverName,
                            onSelect = { selectedReceiverName = it },
                            onAddNew = { showAddPartyDialog = true },
                            onEdit = { oldName, newName ->
                                onUpdateParty?.invoke(oldName, newName)
                            },
                            onDelete = { name ->
                                val pty = parties.find { it.name == name }
                                if (pty != null) {
                                    onDeleteParty?.invoke(pty) {}
                                }
                            },
                            checkHasTransactions = { name ->
                                checkPartyHasTransactions?.invoke(name) ?: false
                            }
                        )
                    }

                    VoucherType.DISBURSEMENT -> {
                        WarehouseDropdown(
                            label = "مخزن الصرف *",
                            warehouses = voucherWarehouses,
                            selectedId = sourceWarehouseId,
                            enabled = fixedSourceWarehouseId == null,
                            onSelect = { sourceWarehouseId = it }
                        )

                        // Beneficiary entity dropdown (الجهة المستفيدة)
                        BeneficiaryEntityDropdown(
                            beneficiaries = beneficiaries,
                            selectedId = selectedBeneficiaryId,
                            onSelect = { selectedBeneficiaryId = it },
                            onAddNew = { showAddBeneficiaryDialog = true }
                        )

                        SearchableDropdownWithAdd(
                            label = "اسم القائم بالصرف *",
                            items = parties.map { it.name }.sorted(),
                            selected = selectedDisburserName,
                            onSelect = { selectedDisburserName = it },
                            onAddNew = { showAddPartyDialog = true },
                            onEdit = { oldName, newName ->
                                onUpdateParty?.invoke(oldName, newName)
                            },
                            onDelete = { name ->
                                val pty = parties.find { it.name == name }
                                if (pty != null) {
                                    onDeleteParty?.invoke(pty) {}
                                }
                            },
                            checkHasTransactions = { name ->
                                checkPartyHasTransactions?.invoke(name) ?: false
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // New disbursement orders are always restricted to the ammunition category.
                Text(
                    if (voucherType == VoucherType.DISBURSEMENT && initialV == null)
                        "أمر الصرف مخصص لفئة الذخائر فقط"
                    else "اختيار الفئة لتصفية الأصناف",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (voucherType == VoucherType.DISBURSEMENT && initialV == null) {
                        item {
                            FilterChip(
                                selected = true,
                                onClick = {},
                                label = { Text("ذخائر", fontSize = 11.sp, maxLines = 1) }
                            )
                        }
                    } else {
                        if (voucherType != VoucherType.INWARD) {
                            item {
                                FilterChip(
                                    selected = selectedVoucherCategory == "الكل",
                                    onClick = { selectedVoucherCategory = "الكل" },
                                    label = { Text("كل الفئات", fontSize = 11.sp, maxLines = 1) }
                                )
                            }
                        }
                        items(voucherCategories) { category ->
                            FilterChip(
                                selected = selectedVoucherCategory == category,
                                onClick = { selectedVoucherCategory = category },
                                label = { Text(category, fontSize = 11.sp, maxLines = 1) }
                            )
                        }
                    }
                }

                // Line Items Section
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "أصناف السند (${lineItems.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedButton(
                        onClick = {
                            val candidate = categoryEligibleItems.firstOrNull { i -> lineItems.none { it.itemId == i.id } }
                                ?: categoryEligibleItems.firstOrNull()
                            if (candidate != null) {
                                lineItems.add(
                                    VoucherItem(
                                        voucherId = 0L,
                                        itemId = candidate.id,
                                        itemName = candidate.name,
                                        itemUnit = candidate.unit,
                                        packageUnit = candidate.packageUnit,
                                        packageQuantity = 0.0,
                                        mediumUnit = if (candidate.hasMediumUnit) candidate.mediumUnit else "",
                                        mediumQuantity = 0.0,
                                        singleQuantity = 1.0,
                                        unitsPerPackage = candidate.totalSmallPerLargeEffective(),
                                        mediumUnitsPerLarge = if (candidate.hasMediumUnit) candidate.mediumUnitsPerLarge else 0.0,
                                        smallUnitsPerMedium = if (candidate.hasMediumUnit) candidate.smallPerMediumEffective() else 1.0,
                                        quantity = 1.0,
                                        unitPrice = candidate.purchasePrice
                                    )
                                )
                            }
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("إضافة صنف آخر", fontSize = 12.sp)
                    }
                }

                // Line items list with dual unit input & clean integers
                lineItems.forEachIndexed { index, lineItem ->
                    val originalQty = initialVoucherWithItems?.items
                        ?.filter { it.itemId == lineItem.itemId }
                        ?.sumOf { it.quantity } ?: 0.0
                    val availableStock = if (voucherType != VoucherType.INWARD && sourceWarehouseId != null) {
                        (stockMap[Pair(sourceWarehouseId!!, lineItem.itemId)] ?: 0.0) + originalQty
                    } else null
                    val isAmmunitionLine = categoryEligibleItems
                        .firstOrNull { it.id == lineItem.itemId }
                        ?.category?.trim()?.equals("ذخائر", ignoreCase = true) == true
                    val totalRequestedForItem = lineItems
                        .filter {
                            it.itemId == lineItem.itemId &&
                                (!isAmmunitionLine || it.serialSubUnit == lineItem.serialSubUnit)
                        }
                        .sumOf { it.quantity }
                    val currentAmmunitionSummary = sourceWarehouseId
                        ?.let { ammunitionSubUnitCountsByWarehouse[it] }
                    val originalAmmunitionQuantitiesBySubUnit = initialVoucherWithItems?.items
                        ?.filter { it.itemId == lineItem.itemId }
                        ?.groupBy { it.serialSubUnit.trim().ifBlank { "بدون وحدة" } }
                        ?.mapValues { (_, lines) -> lines.sumOf { it.quantity } }
                        .orEmpty()

                    DualUnitLineItemEditor(
                        index = index,
                        item = lineItem,
                        allItems = categoryEligibleItems,
                        voucherType = voucherType,
                        sourceWarehouseId = sourceWarehouseId,
                        destinationWarehouseId = destWarehouseId,
                        currentVoucherId = initialV?.id,
                        serialRecords = serialRecords,
                        configuredSubUnits = configuredSubUnits,
                        ammunitionSubUnitSummary = currentAmmunitionSummary,
                        originalAmmunitionQuantitiesBySubUnit = originalAmmunitionQuantitiesBySubUnit,
                        selectedItemLabel = lineItem.itemName,
                        availableStock = availableStock,
                        totalRequestedForItem = totalRequestedForItem,
                        onUpdate = { updated -> lineItems[index] = updated },
                        onRemove = {
                            if (lineItems.size > 1) {
                                lineItems.removeAt(index)
                            }
                        },
                        canRemove = lineItems.size > 1
                    )
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("ملاحظات إضافية (اختياري)") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2
                )

                // Attachment Section
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "المرفقات (صورة أو مستند PDF)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        if (attachmentUri.isNullOrBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { imagePickerLauncher.launch("image/*") },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("إرفاق صورة", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { pdfPickerLauncher.launch("application/pdf") },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("إرفاق PDF", fontSize = 12.sp)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (attachmentType == "IMAGE") Icons.Default.Image else Icons.Default.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (attachmentType == "IMAGE") "تم حفظ مرفق الصورة" else "تم حفظ مرفق PDF",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Row {
                                    IconButton(
                                        onClick = {
                                            attachmentUri?.let { path ->
                                                val file = File(path)
                                                if (file.exists()) {
                                                    val mime = if (attachmentType == "IMAGE") "image/*" else "application/pdf"
                                                    ReportGenerator.viewFile(context, file, mime)
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Default.Visibility, contentDescription = "معاينة", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { showDeleteAttachmentDialog = true }) {
                                        Icon(Icons.Default.Delete, contentDescription = "حذف المرفق", tint = DangerRed)
                                    }
                                }
                            }
                        }
                    }
                }

                if (errorMessage.isNotBlank()) {
                    Text(text = errorMessage, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    // New disbursement orders may contain only ammunition items.
                    if (voucherType == VoucherType.DISBURSEMENT && initialV == null) {
                        val hasNonAmmoItem = lineItems.any { line ->
                            items.firstOrNull { it.id == line.itemId }?.category
                                ?.trim()?.equals("ذخائر", ignoreCase = true) != true
                        }
                        if (hasNonAmmoItem || lineItems.isEmpty()) {
                            errorMessage = "أمر الصرف مخصص لأصناف فئة الذخائر فقط؛ اختر صنفاً من هذه الفئة."
                            return@Button
                        }
                    }
                    // Validation: All fields mandatory except notes
                    if (voucherType == VoucherType.INWARD) {
                        if (destWarehouseId == null || selectedSupplierName.isBlank() || selectedReceiverName.isBlank()) {
                            errorMessage = "جميع الحقول إلزامية عدا الملاحظات (المخزن، المورد، والمستلم)"
                            return@Button
                        }
                        // Check if inward voucher edit reduces quantity below remaining stock in warehouse
                        if (initialV != null && destWarehouseId != null) {
                            for ((itemId, groupedLines) in lineItems.groupBy { it.itemId }) {
                                val oldQty = initialVoucherWithItems?.items
                                    ?.filter { it.itemId == itemId }
                                    ?.sumOf { it.quantity } ?: 0.0
                                val newQty = groupedLines.sumOf { it.quantity }
                                val currentStock = stockMap[Pair(destWarehouseId!!, itemId)] ?: 0.0
                                if (currentStock + (newQty - oldQty) < 0) {
                                    errorMessage = "لا يمكن تقليل كمية الصنف (${groupedLines.first().itemName}) لأن الرصيد المتبقي في المخزن سيصبح بالسالب بسبب عمليات صرف تمت سابقاً!"
                                    return@Button
                                }
                            }
                        }
                        val ammunitionItemIds = items.filter {
                            it.category.trim().equals("ذخائر", ignoreCase = true)
                        }.mapTo(mutableSetOf()) { it.id }
                        val ammunitionLines = lineItems.filter { it.itemId in ammunitionItemIds }
                        val tableSubUnits = serialRecords.filter { record ->
                            record.warehouseId == destWarehouseId &&
                                record.itemId in ammunitionItemIds &&
                                !record.isExcluded &&
                                record.disbursedVoucherId == null
                        }.map { it.subUnit.trim() }
                        val allowedSubUnits = (configuredSubUnits.map { it.trim() } + tableSubUnits)
                            .filter { it.isNotBlank() }
                            .distinct()
                        val missingAmmunitionSubUnit = ammunitionLines.firstOrNull { line ->
                            line.serialSubUnit.isBlank() ||
                                allowedSubUnits.none { it.equals(line.serialSubUnit.trim(), ignoreCase = true) }
                        }
                        if (missingAmmunitionSubUnit != null) {
                            errorMessage = "اختر الوحدة الفرعية من قائمة الوحدات الموجودة في جدول الذخائر للصنف (${missingAmmunitionSubUnit.itemName})"
                            return@Button
                        }
                        val fractionalAmmunition = ammunitionLines.firstOrNull { line ->
                            kotlin.math.abs(line.quantity - kotlin.math.round(line.quantity)) > 0.0001
                        }
                        if (fractionalAmmunition != null) {
                            errorMessage = "كمية الذخائر للصنف (${fractionalAmmunition.itemName}) يجب أن تكون عدداً صحيحاً من الوحدات"
                            return@Button
                        }
                    } else if (voucherType == VoucherType.TRANSFER) {
                        if (sourceWarehouseId == null || destWarehouseId == null || selectedDisburserName.isBlank() || selectedReceiverName.isBlank()) {
                            errorMessage = "جميع الحقول إلزامية عدا الملاحظات"
                            return@Button
                        }
                        if (sourceWarehouseId == destWarehouseId) {
                            errorMessage = "لا يمكن أن يكون مخزن الصرف ومخزن الاستلام متطابقين"
                            return@Button
                        }
                    } else if (voucherType == VoucherType.DISBURSEMENT) {
                        if (sourceWarehouseId == null || selectedBeneficiaryId == null || selectedDisburserName.isBlank()) {
                            errorMessage = "جميع الحقول إلزامية عدا الملاحظات (مخزن الصرف، الجهة المستفيدة، القائم بالصرف)"
                            return@Button
                        }
                    }

                    if (voucherType == VoucherType.DISBURSEMENT && sourceWarehouseId != null) {
                        val ammunitionLines = lineItems.filter { line ->
                            items.firstOrNull { it.id == line.itemId }?.category
                                ?.trim()?.equals("ذخائر", ignoreCase = true) == true
                        }
                        val missingSubUnit = ammunitionLines.firstOrNull { it.serialSubUnit.isBlank() }
                        if (missingSubUnit != null) {
                            errorMessage = "اختر الوحدة الفرعية التي سيتم الصرف منها للصنف (${missingSubUnit.itemName})"
                            return@Button
                        }
                        val fractionalQuantity = ammunitionLines.firstOrNull { line ->
                            kotlin.math.abs(line.quantity - kotlin.math.round(line.quantity)) > 0.0001
                        }
                        if (fractionalQuantity != null) {
                            errorMessage = "كمية الذخائر يجب أن تكون عدداً صحيحاً من الوحدات"
                            return@Button
                        }
                        val requestedBySubUnit = ammunitionLines.groupBy { it.itemId to it.serialSubUnit.trim() }
                        for ((key, groupedLines) in requestedBySubUnit) {
                            val storedSubUnit = if (key.second.equals("بدون وحدة", ignoreCase = true)) "" else key.second
                            val normalizedSubUnit = key.second.trim().ifBlank { "بدون وحدة" }
                            val availableInSubUnit = sourceWarehouseId
                                ?.let { ammunitionSubUnitCountsByWarehouse[it] }
                                ?.let { summaryRows ->
                                    summaryRows.asSequence()
                                        .filter { summary ->
                                            summary.itemId == key.first &&
                                                !summary.isExcluded &&
                                                summary.subUnit.trim().ifBlank { "بدون وحدة" } == normalizedSubUnit
                                        }
                                        .sumOf { it.totalCount.coerceAtLeast(0) }
                                        .toDouble()
                                        .plus(
                                            initialVoucherWithItems?.items.orEmpty()
                                                .filter { original ->
                                                    original.itemId == key.first &&
                                                        original.serialSubUnit.trim().ifBlank { "بدون وحدة" } == normalizedSubUnit
                                                }
                                                .sumOf { it.quantity }
                                        )
                                }
                                ?: serialRecords.count { record ->
                                    record.warehouseId == sourceWarehouseId &&
                                        record.itemId == key.first &&
                                        !record.isExcluded &&
                                        (record.disbursedVoucherId == null || record.disbursedVoucherId == initialV?.id) &&
                                        record.subUnit.trim().ifBlank { "بدون وحدة" } == normalizedSubUnit
                                }.toDouble()
                            val requestedInSubUnit = groupedLines.sumOf { it.quantity }
                            if (requestedInSubUnit > availableInSubUnit + 0.0001) {
                                errorMessage = "الرصيد غير كافٍ في الفرعية (${key.second}) للصنف (${groupedLines.first().itemName}). المتاح: ${availableInSubUnit.toInt()}"
                                return@Button
                            }
                        }
                    }

                    // Validate stock availability for non-inward (aggregated per item)
                    if (voucherType != VoucherType.INWARD && sourceWarehouseId != null) {
                        val requestedByItem = lineItems.groupBy { it.itemId }
                        for ((itemIdKey, groupedLines) in requestedByItem) {
                            val totalRequested = groupedLines.sumOf { it.quantity }
                            val originalQty = initialVoucherWithItems?.items
                                ?.filter { it.itemId == itemIdKey }
                                ?.sumOf { it.quantity } ?: 0.0
                            val available = (stockMap[Pair(sourceWarehouseId!!, itemIdKey)] ?: 0.0) + originalQty
                            if (totalRequested > available) {
                                val name = groupedLines.first().itemName
                                errorMessage = "الكمية المطلوبة للصنف ($name) غير متوفرة! المطلوب: ${totalRequested.toInt()} | المتوفر: ${available.toInt()}"
                                return@Button
                            }
                        }
                    }

                    if (lineItems.isEmpty() || lineItems.any { it.quantity <= 0 }) {
                        errorMessage = "يرجى إدخال كمية صحيحة أكبر من صفر لجميع الأصناف"
                        return@Button
                    }

                    if (voucherType != VoucherType.INWARD) {
                        val serialItems = lineItems.filter { line ->
                            items.firstOrNull { it.id == line.itemId }?.hasSerialNumbers == true
                        }
                        val missingSerial = serialItems.firstOrNull { (it.sourceSerialRecordId ?: 0L) <= 0L }
                        if (missingSerial != null) {
                            errorMessage = "اختر الوحدة التسلسلية للصنف (${missingSerial.itemName}) قبل حفظ السند"
                            return@Button
                        }
                        val duplicateRecord = serialItems.filter { (it.sourceSerialRecordId ?: 0L) > 0L }
                            .groupBy { it.sourceSerialRecordId }
                            .entries.firstOrNull { it.value.size > 1 }
                        if (duplicateRecord != null) {
                            errorMessage = "تم اختيار الوحدة التسلسلية نفسها أكثر من مرة للصنف (${duplicateRecord.value.first().itemName})"
                            return@Button
                        }
                        val duplicateSerial = serialItems.filter { it.serialNumber.isNotBlank() }
                            .groupBy { it.itemId to it.serialNumber.trim().lowercase(Locale.ROOT) }
                            .entries.firstOrNull { it.value.size > 1 }
                        if (duplicateSerial != null) {
                            errorMessage = "الرقم المميز (${duplicateSerial.value.first().serialNumber}) مكرر للصنف (${duplicateSerial.value.first().itemName}) في نفس السند"
                            return@Button
                        }
                    }

                    val beneficiaryName = beneficiaries.find { it.id == selectedBeneficiaryId }?.name ?: ""

                    val v = (initialV ?: Voucher(
                        voucherNumber = voucherNumber,
                        voucherType = voucherType
                    )).copy(
                        voucherNumber = voucherNumber,
                        voucherType = voucherType,
                        date = selectedDate,
                        sourceWarehouseId = sourceWarehouseId,
                        destinationWarehouseId = destWarehouseId,
                        supplierName = selectedSupplierName.trim(),
                        receiverName = selectedReceiverName.trim(),
                        beneficiaryId = selectedBeneficiaryId,
                        beneficiaryName = beneficiaryName,
                        disburserName = selectedDisburserName.trim(),
                        notes = notes.trim(),
                        attachmentUri = attachmentUri,
                        attachmentType = attachmentType
                    )

                    // Auto-persist new supplier if not already present
                    if (voucherType == VoucherType.INWARD && selectedSupplierName.isNotBlank()) {
                        if (suppliers.none { it.name.trim().equals(selectedSupplierName.trim(), ignoreCase = true) }) {
                            onAddNewSupplier?.invoke(Supplier(name = selectedSupplierName.trim()), {})
                        }
                    }

                    // Auto-persist new receiver if not already present
                    if (selectedReceiverName.isNotBlank()) {
                        if (parties.none { it.name.trim().equals(selectedReceiverName.trim(), ignoreCase = true) }) {
                            onAddNewParty?.invoke(WarehouseParty(name = selectedReceiverName.trim()), {})
                        }
                    }

                    // Auto-persist new disburser if not already present
                    if (selectedDisburserName.isNotBlank()) {
                        if (parties.none { it.name.trim().equals(selectedDisburserName.trim(), ignoreCase = true) }) {
                            onAddNewParty?.invoke(WarehouseParty(name = selectedDisburserName.trim()), {})
                        }
                    }

                    onSave(v, lineItems.toList())
                },
                modifier = Modifier.testTag("save_voucher_btn")
            ) {
                Text("حفظ السند")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        },
        shape = RoundedCornerShape(16.dp)
    )

    // Date Picker Dialog
    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = selectedDate)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let {
                            selectedDate = it
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("تأكيد")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("إلغاء")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    // Delete Attachment Confirmation Dialog
    if (showDeleteAttachmentDialog) {
        SimpleConfirmDialog(
            title = "تأكيد حذف المرفق",
            message = "هل أنت متأكد من حذف الملف المرفق مع هذا السند؟",
            confirmButtonText = "نعم، احذف المرفق",
            isDestructive = true,
            onConfirm = {
                attachmentUri = null
                attachmentType = null
                showDeleteAttachmentDialog = false
            },
            onDismiss = { showDeleteAttachmentDialog = false }
        )
    }

    // Inline Add Beneficiary Dialog
    if (showAddBeneficiaryDialog) {
        AddBeneficiaryQuickDialog(
            onDismiss = { showAddBeneficiaryDialog = false },
            onSave = { ben ->
                onAddNewBeneficiary?.invoke(ben) { newId ->
                    selectedBeneficiaryId = newId
                    showAddBeneficiaryDialog = false
                }
            }
        )
    }

    // Inline Add Supplier Dialog
    if (showAddSupplierDialog) {
        AddSupplierQuickDialog(
            onDismiss = { showAddSupplierDialog = false },
            onSave = { supp ->
                onAddNewSupplier?.invoke(supp) {
                    selectedSupplierName = supp.name
                    showAddSupplierDialog = false
                }
            }
        )
    }

    // Inline Add Party (Receiver/Disburser) Dialog
    if (showAddPartyDialog) {
        AddPartyQuickDialog(
            onDismiss = { showAddPartyDialog = false },
            onSave = { pty ->
                onAddNewParty?.invoke(pty) {
                    if (voucherType == VoucherType.INWARD) selectedReceiverName = pty.name
                    else selectedDisburserName = pty.name
                    showAddPartyDialog = false
                }
            }
        )
    }
}

/**
 * Dual Unit Line Item Editor: allows entering in (صندوق) and (حبة) simultaneously,
 * automatically showing the total count in (حبة) without decimals,
 * with stock shortage warning if availableStock is exceeded!
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DualUnitLineItemEditor(
    index: Int,
    item: VoucherItem,
    allItems: List<Item>,
    voucherType: VoucherType,
    sourceWarehouseId: Long?,
    destinationWarehouseId: Long?,
    currentVoucherId: Long?,
    serialRecords: List<ItemUnitSerialRecord>,
    configuredSubUnits: List<String>,
    ammunitionSubUnitSummary: List<AmmunitionSubUnitCount>? = null,
    originalAmmunitionQuantitiesBySubUnit: Map<String, Double> = emptyMap(),
    selectedItemLabel: String,
    availableStock: Double?,
    totalRequestedForItem: Double = item.quantity,
    onUpdate: (VoucherItem) -> Unit,
    onRemove: () -> Unit,
    canRemove: Boolean
) {
    val selectedItemCatalog = allItems.find { it.id == item.itemId }
    val isAmmunitionDisbursementLine = voucherType == VoucherType.DISBURSEMENT &&
        selectedItemCatalog?.category?.trim()?.equals("ذخائر", ignoreCase = true) == true
    val isAmmunitionInwardLine = voucherType == VoucherType.INWARD &&
        selectedItemCatalog?.category?.trim()?.equals("ذخائر", ignoreCase = true) == true
    val ammunitionCatalogIds = remember(allItems) {
        allItems.filter { it.category.trim().equals("ذخائر", ignoreCase = true) }
            .map { it.id }.toSet()
    }
    val inwardAmmunitionSubUnits = remember(configuredSubUnits, serialRecords, destinationWarehouseId, ammunitionCatalogIds, item.itemId, item.serialSubUnit) {
        val tableSubUnits = serialRecords.filter { record ->
            record.warehouseId == destinationWarehouseId &&
                record.itemId in ammunitionCatalogIds &&
                !record.isExcluded &&
                record.disbursedVoucherId == null
        }.map { it.subUnit.trim() }
        (configuredSubUnits.map { it.trim() } + tableSubUnits + item.serialSubUnit.trim())
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
    var inwardAmmunitionSubUnitExpanded by remember(item.itemId) { mutableStateOf(false) }
    val isSerialVoucherLine = voucherType != VoucherType.INWARD && selectedItemCatalog?.hasSerialNumbers == true
    val ammunitionSubUnitRecords = remember(
        serialRecords, item.itemId, sourceWarehouseId, currentVoucherId, isAmmunitionDisbursementLine
    ) {
        if (!isAmmunitionDisbursementLine || sourceWarehouseId == null) emptyList()
        else serialRecords.filter { record ->
            record.warehouseId == sourceWarehouseId &&
                record.itemId == item.itemId &&
                !record.isExcluded &&
                (record.disbursedVoucherId == null || record.disbursedVoucherId == currentVoucherId)
        }
    }
    val serialAmmunitionSubUnitCounts = remember(ammunitionSubUnitRecords) {
        ammunitionSubUnitRecords.groupingBy {
            it.subUnit.trim().ifBlank { "بدون وحدة" }
        }.eachCount()
    }
    val summaryAmmunitionSubUnitCounts = remember(ammunitionSubUnitSummary, item.itemId) {
        ammunitionSubUnitSummary.orEmpty()
            .asSequence()
            .filter { it.itemId == item.itemId && !it.isExcluded }
            .groupBy { it.subUnit.trim().ifBlank { "بدون وحدة" } }
            .mapValues { (_, rows) -> rows.sumOf { it.totalCount.coerceAtLeast(0) } }
    }
    val ammunitionSubUnitCounts = if (ammunitionSubUnitSummary != null) {
        summaryAmmunitionSubUnitCounts
    } else {
        serialAmmunitionSubUnitCounts
    }
    val availableAmmunitionSubUnits = remember(
        configuredSubUnits, ammunitionSubUnitCounts, originalAmmunitionQuantitiesBySubUnit
    ) {
        (configuredSubUnits.map { it.trim() } + ammunitionSubUnitCounts.keys +
            originalAmmunitionQuantitiesBySubUnit.keys)
            .filter { subUnit ->
                subUnit.isNotBlank() &&
                    ((ammunitionSubUnitCounts[subUnit] ?: 0).toDouble() +
                        (originalAmmunitionQuantitiesBySubUnit[subUnit] ?: 0.0)) > 0.0
            }
            .distinct()
            .sorted()
    }
    val serialChoices = remember(
        serialRecords, item.itemId, sourceWarehouseId, currentVoucherId,
        item.sourceSerialRecordId, item.serialSubUnit, isAmmunitionDisbursementLine
    ) {
        serialRecords.filter { record ->
            record.itemId == item.itemId && (
                record.id == item.sourceSerialRecordId ||
                    (record.warehouseId == sourceWarehouseId &&
                        (record.disbursedVoucherId == null || record.disbursedVoucherId == currentVoucherId))
                ) && (
                    !isAmmunitionDisbursementLine || item.serialSubUnit.isBlank() ||
                        record.subUnit.trim().ifBlank { "بدون وحدة" }
                            .equals(item.serialSubUnit.trim(), ignoreCase = true)
                    )
        }.distinctBy { it.id }.sortedBy { it.unitIndex }
    }
    // Visible unitIndex is only a label. It must never be used to re-identify
    // a physical unit in an edit/transfer form because it can change after moves.
    val selectedSerialRecord = item.sourceSerialRecordId?.let { selectedId ->
        serialChoices.firstOrNull { it.id == selectedId }
    }
    val effectiveAvailableStock = if (isAmmunitionDisbursementLine) {
        item.serialSubUnit.takeIf { it.isNotBlank() }?.let { selectedSubUnit ->
            (ammunitionSubUnitCounts[selectedSubUnit] ?: 0).toDouble() +
                (originalAmmunitionQuantitiesBySubUnit[selectedSubUnit] ?: 0.0)
        } ?: 0.0
    } else availableStock
    var serialMenuExpanded by remember(item.itemId) { mutableStateOf(false) }
    val packageUnit = selectedItemCatalog?.packageUnit ?: item.packageUnit.ifBlank { "صندوق" }
    val singleUnit = selectedItemCatalog?.unit ?: item.itemUnit.ifBlank { "حبة" }
    val hasMedium = (selectedItemCatalog?.hasMediumUnit == true && selectedItemCatalog.mediumUnit.isNotBlank()) ||
        (selectedItemCatalog == null && item.mediumUnit.isNotBlank() && item.smallUnitsPerMedium > 1.0)
    val mediumUnit = if (hasMedium) {
        selectedItemCatalog?.mediumUnit?.takeIf { it.isNotBlank() } ?: item.mediumUnit
    } else ""
    val mediumPerLarge = if (hasMedium) {
        selectedItemCatalog?.mediumUnitsPerLarge?.takeIf { it > 0.0 } ?: item.mediumUnitsPerLarge.coerceAtLeast(1.0)
    } else 0.0
    val smallPerMedium = if (hasMedium) {
        selectedItemCatalog?.smallPerMediumEffective() ?: item.smallUnitsPerMedium.coerceAtLeast(1.0)
    } else 1.0
    val totalSmallPerLarge = selectedItemCatalog?.totalSmallPerLargeEffective() ?: item.unitsPerPackage.coerceAtLeast(1.0)

    val isPackageApplicable = packageUnit != singleUnit && totalSmallPerLarge > 1.0

    var unitEntryMode by remember(item.itemId) {
        mutableStateOf(
            when {
                listOf(item.packageQuantity > 0.0, item.mediumQuantity > 0.0, item.singleQuantity > 0.0).count { it } > 1 -> "COMBINED"
                item.packageQuantity > 0.0 && isPackageApplicable -> "LARGE"
                hasMedium && item.mediumQuantity > 0.0 -> "MEDIUM"
                else -> "SMALL"
            }
        )
    }

    var boxQtyText by remember(item.itemId, item.packageQuantity) {
        mutableStateOf(if (item.packageQuantity == 0.0) "" else item.packageQuantity.toInt().toString())
    }
    var medQtyText by remember(item.itemId, item.mediumQuantity) {
        mutableStateOf(if (item.mediumQuantity == 0.0) "" else item.mediumQuantity.toInt().toString())
    }
    var singleQtyText by remember(item.itemId, item.singleQuantity) {
        mutableStateOf(if (item.singleQuantity == 0.0) "" else item.singleQuantity.toInt().toString())
    }

    fun emitUpdatedQuantities(boxes: Double, meds: Double, pieces: Double) {
        val total = (boxes * totalSmallPerLarge) + (if (hasMedium) meds * smallPerMedium else 0.0) + pieces
        onUpdate(
            item.copy(
                packageUnit = packageUnit,
                itemUnit = singleUnit,
                mediumUnit = mediumUnit,
                packageQuantity = boxes,
                mediumQuantity = if (hasMedium) meds else 0.0,
                singleQuantity = pieces,
                unitsPerPackage = totalSmallPerLarge,
                mediumUnitsPerLarge = mediumPerLarge,
                smallUnitsPerMedium = smallPerMedium,
                quantity = total
            )
        )
    }

    val totalPieces = item.quantity
    val isExceedingStock = effectiveAvailableStock != null && totalRequestedForItem > effectiveAvailableStock

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isExceedingStock) DangerRed.copy(alpha = 0.08f)
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        ),
        border = if (isExceedingStock) CardDefaults.outlinedCardBorder().copy(
            brush = androidx.compose.ui.graphics.SolidColor(DangerRed)
        ) else null
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("الصنف #${index + 1}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                if (canRemove) {
                    IconButton(onClick = onRemove, modifier = Modifier.size(22.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "حذف", tint = DangerRed, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Item dropdown showing units entered for each item
            ItemDropdown(
                items = allItems,
                selectedId = item.itemId,
                selectedLabel = selectedItemLabel,
                onSelect = { selectedItem ->
                    val selHasMed = selectedItem.hasMediumUnit && selectedItem.mediumUnit.isNotBlank()
                    val selTotalPerLarge = selectedItem.totalSmallPerLargeEffective()
                    val selSmallPerMed = selectedItem.smallPerMediumEffective()
                    val selBoxes = item.packageQuantity
                    val selMeds = if (selHasMed) item.mediumQuantity else 0.0
                    val selPieces = item.singleQuantity
                    val newTotal = (selBoxes * selTotalPerLarge) + (selMeds * selSmallPerMed) + selPieces
                    onUpdate(
                        item.copy(
                            itemId = selectedItem.id,
                            itemName = selectedItem.name,
                            itemUnit = selectedItem.unit,
                            packageUnit = selectedItem.packageUnit,
                            mediumUnit = if (selHasMed) selectedItem.mediumUnit else "",
                            packageQuantity = 0.0,
                            mediumQuantity = 0.0,
                            singleQuantity = 1.0,
                            unitsPerPackage = selTotalPerLarge,
                            mediumUnitsPerLarge = if (selHasMed) selectedItem.mediumUnitsPerLarge else 0.0,
                            smallUnitsPerMedium = if (selHasMed) selSmallPerMed else 1.0,
                            quantity = 1.0,
                            unitPrice = selectedItem.purchasePrice,
                            serialNumber = "",
                            itemStatus = "",
                            serialSubUnit = "",
                            serialStatusDate = "",
                            serialFuelTypeOverride = "",
                            serialFuelTankCapacityOverride = null,
                            notes = "",
                            sourceSerialRecordId = null,
                            sourceUnitIndex = null
                        )
                    )
                }
            )

            if (isAmmunitionInwardLine) {
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        "الوحدات الفرعية *",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (inwardAmmunitionSubUnits.isEmpty()) {
                        Text(
                            "لا توجد وحدات فرعية معرفة في جدول الذخائر. أضف الوحدات الفرعية أولاً ثم أعد فتح سند التوريد.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        ExposedDropdownMenuBox(
                            expanded = inwardAmmunitionSubUnitExpanded,
                            onExpandedChange = { inwardAmmunitionSubUnitExpanded = !inwardAmmunitionSubUnitExpanded }
                        ) {
                            OutlinedTextField(
                                value = item.serialSubUnit,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("اختر الوحدة الفرعية *") },
                                placeholder = { Text("الوحدات الفرعية الموجودة في جدول الذخائر") },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = inwardAmmunitionSubUnitExpanded)
                                },
                                modifier = Modifier.fillMaxWidth().menuAnchor(),
                                singleLine = true
                            )
                            ExposedDropdownMenu(
                                expanded = inwardAmmunitionSubUnitExpanded,
                                onDismissRequest = { inwardAmmunitionSubUnitExpanded = false }
                            ) {
                                inwardAmmunitionSubUnits.forEach { subUnitName ->
                                    DropdownMenuItem(
                                        text = { Text(subUnitName) },
                                        onClick = {
                                            inwardAmmunitionSubUnitExpanded = false
                                            onUpdate(item.copy(serialSubUnit = subUnitName))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isSerialVoucherLine) {
                Spacer(modifier = Modifier.height(6.dp))
                ExposedDropdownMenuBox(
                    expanded = serialMenuExpanded,
                    onExpandedChange = { serialMenuExpanded = !serialMenuExpanded }
                ) {
                    OutlinedTextField(
                        value = selectedSerialRecord?.let { record ->
                            "الوحدة #${record.unitIndex} • ${record.serialNumber.ifBlank { "بدون رقم مميز" }}"
                        }.orEmpty(),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("اختر الرقم المميز / الوحدة *") },
                        placeholder = { Text("اختر الوحدة من المخزن المصدر") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = serialMenuExpanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                        singleLine = true,
                        supportingText = {
                            Text("يمكن اختيار وحدة دون رقم مميز؛ يجب اختيار سجل وحدة مختلف لكل سطر")
                        }
                    )
                    ExposedDropdownMenu(
                        expanded = serialMenuExpanded,
                        onDismissRequest = { serialMenuExpanded = false }
                    ) {
                        serialChoices.forEach { record ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            "وحدة #${record.unitIndex} • ${record.serialNumber.ifBlank { "بدون رقم مميز" }}",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            "الحالة: ${record.status} • الوحدة الفرعية: ${record.subUnit.ifBlank { "بدون وحدة فرعية" }}",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                },
                                onClick = {
                                    serialMenuExpanded = false
                                    onUpdate(
                                        item.copy(
                                            packageQuantity = 0.0,
                                            mediumQuantity = 0.0,
                                            singleQuantity = 1.0,
                                            quantity = 1.0,
                                            serialNumber = record.serialNumber,
                                            itemStatus = record.status,
                                            serialSubUnit = if (isAmmunitionDisbursementLine && record.subUnit.isBlank()) "بدون وحدة" else record.subUnit,
                                            serialStatusDate = record.statusDate,
                                            serialFuelTypeOverride = record.fuelTypeOverride,
                                            serialFuelTankCapacityOverride = record.fuelTankCapacityOverride,
                                            notes = record.notes,
                                            sourceSerialRecordId = record.id,
                                            sourceUnitIndex = record.unitIndex
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
                if (item.sourceSerialRecordId != null && selectedSerialRecord == null) {
                    Text(
                        "تعذر العثور على الوحدة المحددة بمعرّفها الثابت. أعد اختيار الوحدة من القائمة قبل الحفظ.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else if (item.sourceSerialRecordId == null && item.sourceUnitIndex != null) {
                    Text(
                        "هذا السطر قديم ولا يحمل معرّف الوحدة الثابت. اختر الوحدة المطلوبة مجدداً من القائمة؛ لن يتم الاعتماد على رقمها الظاهر.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else if (serialChoices.isEmpty()) {
                    Text(
                        "لا توجد وحدات تسلسلية متاحة لهذا الصنف في مخزن المصدر",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    "سيتم صرف أو تحويل الوحدة المختارة فقط (1 $singleUnit)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (isAmmunitionDisbursementLine) {
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        "الفرعية التي سيتم الصرف منها *",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (availableAmmunitionSubUnits.isEmpty()) {
                        Text(
                            "لا توجد وحدات فرعية لها رصيد متاح لهذا الصنف في مخزن المصدر.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(availableAmmunitionSubUnits) { subUnitName ->
                                FilterChip(
                                    selected = item.serialSubUnit.equals(subUnitName, ignoreCase = true),
                                    onClick = {
                                        val keepSerial = selectedSerialRecord?.let {
                                            it.subUnit.trim().ifBlank { "بدون وحدة" }
                                                .equals(subUnitName, ignoreCase = true)
                                        } == true
                                        onUpdate(
                                            item.copy(
                                                serialSubUnit = subUnitName,
                                                sourceSerialRecordId = if (keepSerial) item.sourceSerialRecordId else null,
                                                sourceUnitIndex = if (keepSerial) item.sourceUnitIndex else null,
                                                serialNumber = if (keepSerial) item.serialNumber else "",
                                                itemStatus = if (keepSerial) item.itemStatus else "",
                                                serialStatusDate = if (keepSerial) item.serialStatusDate else "",
                                                serialFuelTypeOverride = if (keepSerial) item.serialFuelTypeOverride else "",
                                                serialFuelTankCapacityOverride = if (keepSerial) item.serialFuelTankCapacityOverride else null
                                            )
                                        )
                                    },
                                    label = {
                                        Text(
                                            "$subUnitName (${((ammunitionSubUnitCounts[subUnitName] ?: 0).toDouble() + (originalAmmunitionQuantitiesBySubUnit[subUnitName] ?: 0.0)).toInt()})",
                                            fontSize = 11.sp
                                        )
                                    }
                                )
                            }
                        }
                    }
                    if (item.serialSubUnit.isNotBlank()) {
                        Text(
                            "المتاح في الفرعية (${item.serialSubUnit}): ${effectiveAvailableStock?.toInt() ?: 0} $singleUnit",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Show all configured units for this item & sub-unit counts
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voucher_item_units_info_$index")
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "وحدات الصنف المتاحة وسعة كل وحدة:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (hasMedium) {
                        Text(
                            text = "• $packageUnit = ${formatUnitCount(mediumPerLarge)} $mediumUnit (إجمالي ${formatUnitCount(totalSmallPerLarge)} $singleUnit) • $mediumUnit = ${formatUnitCount(smallPerMedium)} $singleUnit",
                            style = MaterialTheme.typography.labelSmall
                        )
                    } else if (isPackageApplicable) {
                        Text(
                            text = "• $packageUnit = ${formatUnitCount(totalSmallPerLarge)} $singleUnit • الصغرى: $singleUnit",
                            style = MaterialTheme.typography.labelSmall
                        )
                    } else {
                        Text(
                            text = "• الوحدة المعتمدة: $singleUnit",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            // Normal items use package/medium quantities. Serial items always represent one chosen unit.
            if (!isSerialVoucherLine) {
            // Unit selection chips (User picks which unit(s) to enter)
            if (isPackageApplicable || hasMedium) {
                Spacer(modifier = Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isPackageApplicable) {
                        item {
                            FilterChip(
                                selected = unitEntryMode == "LARGE",
                                onClick = {
                                    unitEntryMode = "LARGE"
                                    val b = (boxQtyText.toDoubleOrNull() ?: 0.0).let { if (it <= 0.0) 1.0 else it }
                                    boxQtyText = b.toInt().toString()
                                    medQtyText = ""
                                    singleQtyText = ""
                                    emitUpdatedQuantities(b, 0.0, 0.0)
                                },
                                label = { Text("بالـ $packageUnit", fontSize = 11.sp) }
                            )
                        }
                    }
                    if (hasMedium && smallPerMedium > 1.0) {
                        item {
                            FilterChip(
                                selected = unitEntryMode == "MEDIUM",
                                onClick = {
                                    unitEntryMode = "MEDIUM"
                                    val m = (medQtyText.toDoubleOrNull() ?: 0.0).let { if (it <= 0.0) 1.0 else it }
                                    boxQtyText = ""
                                    medQtyText = m.toInt().toString()
                                    singleQtyText = ""
                                    emitUpdatedQuantities(0.0, m, 0.0)
                                },
                                label = { Text("بالـ $mediumUnit", fontSize = 11.sp) }
                            )
                        }
                    }
                    item {
                        FilterChip(
                            selected = unitEntryMode == "SMALL",
                            onClick = {
                                unitEntryMode = "SMALL"
                                val s = (singleQtyText.toDoubleOrNull() ?: 0.0).let { if (it <= 0.0) 1.0 else it }
                                boxQtyText = ""
                                medQtyText = ""
                                singleQtyText = s.toInt().toString()
                                emitUpdatedQuantities(0.0, 0.0, s)
                            },
                            label = { Text("بالـ $singleUnit", fontSize = 11.sp) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = unitEntryMode == "COMBINED",
                            onClick = { unitEntryMode = "COMBINED" },
                            label = { Text("إدخال مركب", fontSize = 11.sp) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            when (unitEntryMode) {
                "LARGE" -> {
                    OutlinedTextField(
                        value = boxQtyText,
                        onValueChange = {
                            val clean = it.filter { ch -> ch.isDigit() }
                            boxQtyText = clean
                            val boxes = clean.toDoubleOrNull() ?: 0.0
                            emitUpdatedQuantities(boxes, 0.0, 0.0)
                        },
                        label = { Text("الكمية بالـ ($packageUnit) *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                "MEDIUM" -> {
                    OutlinedTextField(
                        value = medQtyText,
                        onValueChange = {
                            val clean = it.filter { ch -> ch.isDigit() }
                            medQtyText = clean
                            val meds = clean.toDoubleOrNull() ?: 0.0
                            emitUpdatedQuantities(0.0, meds, 0.0)
                        },
                        label = { Text("الكمية بالـ ($mediumUnit) *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                "COMBINED" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isPackageApplicable) {
                            OutlinedTextField(
                                value = boxQtyText,
                                onValueChange = {
                                    val clean = it.filter { ch -> ch.isDigit() }
                                    boxQtyText = clean
                                    emitUpdatedQuantities(
                                        clean.toDoubleOrNull() ?: 0.0,
                                        medQtyText.toDoubleOrNull() ?: 0.0,
                                        singleQtyText.toDoubleOrNull() ?: 0.0
                                    )
                                },
                                label = { Text(packageUnit, fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                        }
                        if (hasMedium) {
                            OutlinedTextField(
                                value = medQtyText,
                                onValueChange = {
                                    val clean = it.filter { ch -> ch.isDigit() }
                                    medQtyText = clean
                                    emitUpdatedQuantities(
                                        boxQtyText.toDoubleOrNull() ?: 0.0,
                                        clean.toDoubleOrNull() ?: 0.0,
                                        singleQtyText.toDoubleOrNull() ?: 0.0
                                    )
                                },
                                label = { Text(mediumUnit, fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                        }
                        OutlinedTextField(
                            value = singleQtyText,
                            onValueChange = {
                                val clean = it.filter { ch -> ch.isDigit() }
                                singleQtyText = clean
                                emitUpdatedQuantities(
                                    boxQtyText.toDoubleOrNull() ?: 0.0,
                                    medQtyText.toDoubleOrNull() ?: 0.0,
                                    clean.toDoubleOrNull() ?: 0.0
                                )
                            },
                            label = { Text(singleUnit, fontSize = 11.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                }
                else -> {
                    OutlinedTextField(
                        value = singleQtyText,
                        onValueChange = {
                            val clean = it.filter { ch -> ch.isDigit() }
                            singleQtyText = clean
                            val pieces = clean.toDoubleOrNull() ?: 0.0
                            emitUpdatedQuantities(0.0, 0.0, pieces)
                        },
                        label = {
                            Text(
                                if (isAmmunitionDisbursementLine) "الكمية المطلوب صرفها ($singleUnit) *"
                                else "الكمية بالـ ($singleUnit) *"
                            )
                        },
                        supportingText = {
                            if (isAmmunitionDisbursementLine) {
                                Text("سيتم خصم هذه الكمية من الفرعية المحددة بعد حفظ أمر الصرف.")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Total in Single Units Badge & Stock Availability
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "الإجمالي: ${totalPieces.toInt()} $singleUnit",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                if (effectiveAvailableStock != null) {
                    Text(
                        text = if (isAmmunitionDisbursementLine)
                            "المتوفر في الفرعية: ${effectiveAvailableStock.toInt()} $singleUnit"
                        else "المتوفر في المخزن: ${effectiveAvailableStock.toInt()} $singleUnit",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isExceedingStock) DangerRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isExceedingStock) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }

            }

            // Serial Number, Status, and Unit Notes badges if item has them
            if (item.serialNumber.isNotBlank() || item.itemStatus.isNotBlank() || item.notes.isNotBlank() || item.sourceUnitIndex != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val snText = item.serialNumber.ifBlank {
                            item.sourceUnitIndex?.let { "وحدة #$it" } ?: ""
                        }
                        if (snText.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = if (item.serialNumber.isNotBlank()) "الرقم المميز: $snText" else snText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (item.itemStatus.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = "الحالة: ${item.itemStatus}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    if (item.notes.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "ملاحظة الوحدة: ${item.notes}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Dedicated Receiver for this item
            OutlinedTextField(
                value = item.itemReceiverName.trim().takeUnless { it.equals("null", ignoreCase = true) }.orEmpty(),
                onValueChange = { onUpdate(item.copy(itemReceiverName = it)) },
                label = { Text("اسم المستلم لهذا الصنف (اختياري)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Item-Level Attachment (Image or PDF)
            val context = LocalContext.current
            var showDeleteAttachmentConfirm by remember { mutableStateOf(false) }

            val itemImagePicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri: Uri? ->
                uri?.let {
                    val copied = copyUriToInternalStorage(context, it, "item_${System.currentTimeMillis()}.jpg")
                    onUpdate(item.copy(attachmentUri = copied, attachmentType = "IMAGE"))
                }
            }

            val itemPdfPicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri: Uri? ->
                uri?.let {
                    val copied = copyUriToInternalStorage(context, it, "item_${System.currentTimeMillis()}.pdf")
                    onUpdate(item.copy(attachmentUri = copied, attachmentType = "PDF"))
                }
            }

            if (item.attachmentUri.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { itemImagePicker.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("إرفاق صورة للصنف", fontSize = 10.sp)
                    }
                    OutlinedButton(
                        onClick = { itemPdfPicker.launch("application/pdf") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("إرفاق PDF للصنف", fontSize = 10.sp)
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (item.attachmentType == "IMAGE") Icons.Default.Image else Icons.Default.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "مرفق الصنف (${if (item.attachmentType == "IMAGE") "صورة" else "PDF"})",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row {
                        IconButton(
                            onClick = {
                                val file = File(item.attachmentUri!!)
                                if (file.exists()) {
                                    val mime = if (item.attachmentType == "IMAGE") "image/*" else "application/pdf"
                                    ReportGenerator.viewFile(context, file, mime)
                                }
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.Visibility, contentDescription = "معاينة", modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = { showDeleteAttachmentConfirm = true },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "حذف", tint = DangerRed, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            if (showDeleteAttachmentConfirm) {
                SimpleConfirmDialog(
                    title = "تأكيد حذف المرفق",
                    message = "هل أنت متأكد من حذف مرفق هذا الصنف؟",
                    onConfirm = {
                        onUpdate(item.copy(attachmentUri = null, attachmentType = null))
                        showDeleteAttachmentConfirm = false
                    },
                    onDismiss = { showDeleteAttachmentConfirm = false }
                )
            }

            if (isExceedingStock) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = DangerRed, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "تنبيه: الكمية المدخلة تتجاوز الرصيد المتوفر في هذا المخزن!",
                        color = DangerRed,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchableDropdownWithAdd(
    label: String,
    items: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    onAddNew: () -> Unit,
    onEdit: ((oldName: String, newName: String) -> Unit)? = null,
    onDelete: ((name: String) -> Unit)? = null,
    checkHasTransactions: (suspend (String) -> Boolean)? = null
) {
    val coroutineScope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var searchInput by remember { mutableStateOf(selected) }

    var itemToEdit by remember { mutableStateOf<String?>(null) }
    var editNewName by remember { mutableStateOf("") }
    var itemToDelete by remember { mutableStateOf<String?>(null) }
    var deleteBlockedMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selected) {
        searchInput = selected
    }

    val filtered = remember(items, searchInput) {
        if (searchInput.isBlank()) items
        else items.filter { it.contains(searchInput, ignoreCase = true) }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = searchInput,
                    onValueChange = {
                        searchInput = it
                        onSelect(it)
                        expanded = true
                    },
                    label = { Text(label) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                    singleLine = true
                )
                if (filtered.isNotEmpty()) {
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        filtered.forEach { item ->
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(item, modifier = Modifier.weight(1f), maxLines = 1)
                                        if (onEdit != null) {
                                            IconButton(
                                                onClick = {
                                                    itemToEdit = item
                                                    editNewName = item
                                                    expanded = false
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Edit,
                                                    contentDescription = "تعديل",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        if (onDelete != null) {
                                            IconButton(
                                                onClick = {
                                                    expanded = false
                                                    coroutineScope.launch {
                                                        val hasTx = checkHasTransactions?.invoke(item) ?: false
                                                        if (hasTx) {
                                                            deleteBlockedMessage = "لا يمكن حذف ($item) لوجود حركات وعمليات سابقة مرتبطة به!"
                                                        } else {
                                                            itemToDelete = item
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = "حذف",
                                                    tint = DangerRed,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    searchInput = item
                                    onSelect(item)
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        // Quick edit/delete for currently selected item if it exists in the list
        if (selected.isNotBlank() && items.contains(selected)) {
            if (onEdit != null) {
                IconButton(
                    onClick = {
                        itemToEdit = selected
                        editNewName = selected
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "تعديل الاسم",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (onDelete != null) {
                IconButton(
                    onClick = {
                        coroutineScope.launch {
                            val hasTx = checkHasTransactions?.invoke(selected) ?: false
                            if (hasTx) {
                                deleteBlockedMessage = "لا يمكن حذف ($selected) لوجود حركات وعمليات سابقة مرتبطة به!"
                            } else {
                                itemToDelete = selected
                            }
                        }
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "حذف",
                        tint = DangerRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        IconButton(
            onClick = onAddNew,
            modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape).size(40.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "إضافة جديد", tint = MaterialTheme.colorScheme.primary)
        }
    }

    // Edit Name Dialog
    if (itemToEdit != null) {
        AlertDialog(
            onDismissRequest = { itemToEdit = null },
            title = { Text("تعديل الاسم", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = editNewName,
                    onValueChange = { editNewName = it },
                    label = { Text("الاسم الجديد *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = editNewName.trim()
                        if (trimmed.isNotBlank()) {
                            onEdit?.invoke(itemToEdit!!, trimmed)
                            if (selected == itemToEdit) {
                                onSelect(trimmed)
                                searchInput = trimmed
                            }
                        }
                        itemToEdit = null
                    }
                ) {
                    Text("حفظ التعديل")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { itemToEdit = null }) {
                    Text("إلغاء")
                }
            }
        )
    }

    // Delete Confirmation Dialog
    if (itemToDelete != null) {
        SimpleConfirmDialog(
            title = "تأكيد الحذف",
            message = "هل أنت متأكد من حذف (${itemToDelete}) نهائياً؟ لن يمكن التراجع عن هذا الإجراء.",
            onConfirm = {
                val target = itemToDelete!!
                onDelete?.invoke(target)
                if (selected == target) {
                    onSelect("")
                    searchInput = ""
                }
                itemToDelete = null
            },
            onDismiss = { itemToDelete = null }
        )
    }

    // Blocked from Deletion Warning Dialog
    if (deleteBlockedMessage != null) {
        AlertDialog(
            onDismissRequest = { deleteBlockedMessage = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = WarningOrange)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("تعذر الحذف", fontWeight = FontWeight.Bold)
                }
            },
            text = { Text(deleteBlockedMessage!!) },
            confirmButton = {
                Button(onClick = { deleteBlockedMessage = null }) {
                    Text("فهمت ذلك")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BeneficiaryEntityDropdown(
    beneficiaries: List<Beneficiary>,
    selectedId: Long?,
    onSelect: (Long) -> Unit,
    onAddNew: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val current = beneficiaries.find { it.id == selectedId }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = current?.name ?: "اختر الجهة المستفيدة *",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("الجهة المستفيدة *") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    beneficiaries.forEach { ben ->
                        DropdownMenuItem(
                            text = { Text(ben.name) },
                            onClick = {
                                onSelect(ben.id)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        IconButton(
            onClick = onAddNew,
            modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape).size(42.dp)
        ) {
            Icon(Icons.Default.PersonAdd, contentDescription = "إضافة جهة مستفيدة", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WarehouseDropdown(
    label: String,
    warehouses: List<Warehouse>,
    selectedId: Long?,
    enabled: Boolean = true,
    onSelect: (Long) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedWarehouse = warehouses.find { it.id == selectedId }

    ExposedDropdownMenuBox(
        expanded = if (enabled) expanded else false,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = selectedWarehouse?.name ?: "اختر المخزن",
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { if (enabled) ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth()
        )
        if (enabled) {
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                warehouses.forEach { w ->
                    DropdownMenuItem(
                        text = { Text(w.name) },
                        onClick = {
                            onSelect(w.id)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemDropdown(
    items: List<Item>,
    selectedId: Long,
    selectedLabel: String,
    onSelect: (Item) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val current = items.find { it.id == selectedId }

    fun itemUnitsLabel(itm: Item): String {
        return when {
            itm.hasMediumUnit && itm.mediumUnit.isNotBlank() ->
                "${itm.name} (${itm.packageUnit} / ${itm.mediumUnit} / ${itm.unit})"
            itm.packageUnit != itm.unit && itm.unitsPerPackage > 1.0 ->
                "${itm.name} (${itm.packageUnit} / ${itm.unit})"
            else -> "${itm.name} (${itm.unit})"
        }
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = current?.let(::itemUnitsLabel) ?: selectedLabel.ifBlank { "اختر الصنف" },
            onValueChange = {},
            readOnly = true,
            label = { Text("الصنف *") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            items.forEach { itm ->
                DropdownMenuItem(
                    text = { Text(itemUnitsLabel(itm)) },
                    onClick = {
                        onSelect(itm)
                        expanded = false
                    }
                )
            }
        }
    }
}

private fun formatUnitCount(value: Double): String {
    return if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()
}

@Composable
private fun AddBeneficiaryQuickDialog(
    onDismiss: () -> Unit,
    onSave: (Beneficiary) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var department by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إضافة جهة مستفيدة جديدة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = "" },
                    label = { Text("اسم الجهة المستفيدة *") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = department,
                    onValueChange = { department = it },
                    label = { Text("القسم أو الفرع") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقم الهاتف") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                if (error.isNotBlank()) {
                    Text(error, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isBlank()) {
                        error = "يرجى كتابة اسم الجهة المستفيدة"
                        return@Button
                    }
                    onSave(
                        Beneficiary(
                            name = name.trim(),
                            department = department.trim(),
                            phone = phone.trim()
                        )
                    )
                }
            ) { Text("إضافة") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

@Composable
private fun AddSupplierQuickDialog(
    onDismiss: () -> Unit,
    onSave: (Supplier) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إضافة مورد جديد", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = "" },
                    label = { Text("اسم المورد / الشركة *") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقم الهاتف") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("العنوان") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                if (error.isNotBlank()) {
                    Text(error, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isBlank()) {
                        error = "يرجى كتابة اسم المورد"
                        return@Button
                    }
                    onSave(Supplier(name = name.trim(), phone = phone.trim(), address = address.trim()))
                }
            ) { Text("إضافة") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

@Composable
private fun AddPartyQuickDialog(
    onDismiss: () -> Unit,
    onSave: (WarehouseParty) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إضافة اسم مستلم / قائم بالصرف", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = "" },
                    label = { Text("الاسم *") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقم الهاتف") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                if (error.isNotBlank()) {
                    Text(error, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isBlank()) {
                        error = "يرجى كتابة الاسم"
                        return@Button
                    }
                    onSave(WarehouseParty(name = name.trim(), phone = phone.trim()))
                }
            ) { Text("إضافة") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

private fun copyUriToInternalStorage(context: Context, uri: Uri, fileName: String): String {
    val attachmentsDir = File(context.filesDir, "attachments")
    if (!attachmentsDir.exists()) attachmentsDir.mkdirs()
    val destFile = File(attachmentsDir, fileName)
    context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(destFile).use { output ->
            input.copyTo(output)
        }
    }
    return destFile.absolutePath
}
