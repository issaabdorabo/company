package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.data.cloud.CreatedDeviceCredentials
import com.example.data.cloud.DevicePermissions
import com.example.data.sync.CloudJoinRequest
import com.example.data.cloud.LinkedSubDevice
import com.example.data.cloud.ManagedSubDeviceMember
import com.example.data.cloud.WarehousePermission
import com.example.data.cloud.withVisibilityForGrantedActions
import com.example.data.model.Warehouse
import com.example.data.model.PERSONNEL_WAREHOUSE_NAME
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningOrange
import com.example.ui.viewmodel.InventoryViewModel
import com.example.util.ArabicErrorFormatter
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MultiDeviceControlSection(
    viewModel: InventoryViewModel
) {
    val context = LocalContext.current

    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val workspaceCode by viewModel.workspaceCode.collectAsState()
    val mainHostUrl by viewModel.mainHostUrl.collectAsState()
    val deviceName by viewModel.deviceName.collectAsState()
    val isSubConnected by viewModel.isSubConnected.collectAsState()
    val linkedSubDevices by viewModel.linkedSubDevices.collectAsState()
    val managedWorkspaceMembers by viewModel.managedWorkspaceMembers.collectAsState()
    val availableWarehouses by viewModel.warehouses.collectAsState()
    val manageableWarehouseIds = remember(devicePermissions) {
        devicePermissions.warehousePermissions
            .filter { it.canView && it.canManageSubDevicePermissions }
            .map { it.warehouseId }.toSet()
    }
    val manageableWarehouses = remember(availableWarehouses, manageableWarehouseIds) {
        availableWarehouses.filter { it.id in manageableWarehouseIds }
    }
    val availableItems by viewModel.items.collectAsState()
    val availablePersonnelRecords by viewModel.personnelRecords.collectAsState()
    val availablePersonnelLookupOptions by viewModel.personnelLookupOptions.collectAsState()
    val permissionCategories = remember(availableItems) {
        availableItems.map { it.category.trim() }
            .filter { it.isNotBlank() && !it.equals("عام", ignoreCase = true) }
            .distinct()
            .sorted()
    }
    val delegatedCategoryGrantLimits = remember(devicePermissions) {
        devicePermissions.warehousePermissions
            .filter { it.canView && it.canManageSubDevicePermissions && it.restrictItemCategories }
            .associate { grant -> grant.warehouseId to grant.visibleItemCategories }
    }
    val permissionMainUnits = remember(availablePersonnelRecords, availablePersonnelLookupOptions) {
        (availablePersonnelLookupOptions.filter { it.optionType == "MAIN_UNIT" }.map { it.name } +
            availablePersonnelRecords.map { it.mainUnit })
            .filter { it.isNotBlank() }.distinct().sorted()
    }
    val delegatedWarehouseGrantLimits = remember(devicePermissions) {
        devicePermissions.warehousePermissions
            .filter { it.canView && it.canManageSubDevicePermissions }
            .associateBy { it.warehouseId }
    }
    val delegatedPersonnelUnitGrantLimits = remember(devicePermissions, permissionMainUnits) {
        delegatedWarehouseGrantLimits.mapValues { (_, grant) ->
            if (grant.restrictPersonnelMainUnits) grant.visiblePersonnelMainUnits else permissionMainUnits
        }
    }
    val delegatedRestrictedPersonnelUnitWarehouseIds = remember(devicePermissions) {
        devicePermissions.warehousePermissions
            .filter { it.canView && it.canManageSubDevicePermissions && it.restrictPersonnelMainUnits }
            .map { it.warehouseId }.toSet()
    }
    val isPairingInProgress by viewModel.isPairingInProgress.collectAsState()
    val pairingError by viewModel.pairingError.collectAsState()
    val isSyncingNow by viewModel.isSyncingNow.collectAsState()
    val lastSyncAt by viewModel.lastSyncAt.collectAsState()
    val lastSyncError by viewModel.lastSyncError.collectAsState()
    val displayLastSyncError = remember(lastSyncError) {
        lastSyncError?.takeIf { it.isNotBlank() }?.let(ArabicErrorFormatter::translate)
    }
    val displayPairingError = remember(pairingError) {
        pairingError?.takeIf { it.isNotBlank() }?.let(ArabicErrorFormatter::translate)
    }
    val isCloudConnected by viewModel.isCloudConnected.collectAsState()
    val pairingLockedUntil by viewModel.pairingLockedUntil.collectAsState()
    val pendingAccountJoinRequests by viewModel.pendingAccountJoinRequests.collectAsState()
    val accountJoinStatus by viewModel.accountJoinStatus.collectAsState()
    val isApprovingAccountJoinRequest by viewModel.isApprovingAccountJoinRequest.collectAsState()

    var showCreateSubDialog by remember { mutableStateOf(false) }
    var hostInput by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    var requestToApprove by remember { mutableStateOf<CloudJoinRequest?>(null) }
    var requestToReject by remember { mutableStateOf<CloudJoinRequest?>(null) }
    var deviceToKick by remember { mutableStateOf<LinkedSubDevice?>(null) }
    var deviceToDelete by remember { mutableStateOf<LinkedSubDevice?>(null) }


    // Refresh the visible last-seen labels while the device list is open.
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(5_000L)
        }
    }
    LaunchedEffect(isMainDevice, isSubConnected, devicePermissions) {
        if (isMainDevice) {
            viewModel.refreshMainServerInfo()
            viewModel.refreshManagedWorkspaceMembers()
            // Keep the owner's view of delegated permission changes current while
            // this screen remains open on another device.
            while (true) {
                delay(15_000L)
                viewModel.refreshManagedWorkspaceMembers()
            }
        } else if (isSubConnected) {
            // When opening this screen, apply pending hard-deletion events before
            // rendering warehouse permissions cached on the sub-device.
            viewModel.syncOnNavigation()
            if (devicePermissions.warehousePermissions.any { it.canView && it.canManageSubDevicePermissions }) {
                viewModel.refreshManagedWorkspaceMembers()
                while (true) {
                    delay(30_000L)
                    viewModel.refreshManagedWorkspaceMembers()
                }
            }
        }
    }

    LaunchedEffect(pairingLockedUntil) {
        while (pairingLockedUntil > System.currentTimeMillis()) {
            nowMillis = System.currentTimeMillis()
            delay(1000L)
        }
        nowMillis = System.currentTimeMillis()
    }
    val remainingLockSeconds = ((pairingLockedUntil - nowMillis) / 1000L).coerceAtLeast(0L)

    LaunchedEffect(pendingAccountJoinRequests, requestToApprove, isApprovingAccountJoinRequest) {
        val selectedRequest = requestToApprove
        if (
            selectedRequest != null &&
            !isApprovingAccountJoinRequest &&
            pendingAccountJoinRequests.none { it.requestId == selectedRequest.requestId }
        ) {
            requestToApprove = null
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("multi_device_control_card"),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Devices,
                            contentDescription = "إدارة تعدد الأجهزة",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ربط الأجهزة والمزامنة المباشرة (رئيسي ↔ فرعي)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "طلبات الانضمام والموافقة السحابية باستخدام البريد الإلكتروني، دون الحاجة إلى شبكة محلية",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Role Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isMainDevice) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = if (isMainDevice) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = !isSubConnected) {
                            if (!isMainDevice && !isSubConnected) viewModel.switchToMainDeviceMode()
                        }
                        .testTag("mode_main_device_btn")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (isSubConnected) "🔒 الجهاز الرئيسي (مقفل أثناء الارتباط)" else "👑 جهاز رئيسي",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = if (isMainDevice) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "كامل الصلاحيات والإدارة",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (!isMainDevice) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = if (!isMainDevice) BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = !isMainDevice || linkedSubDevices.isEmpty()) {
                            if (isMainDevice && linkedSubDevices.isEmpty()) viewModel.switchToSubDeviceDraftMode()
                        }
                        .testTag("mode_sub_device_btn")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "🔗 جهاز فرعي",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = if (!isMainDevice) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "يتبع الجهاز الرئيسي بصلاحيات",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (isMainDevice) {
                // MAIN DEVICE CONTROLS
                val displayCode = workspaceCode
                val primaryAddr = "الخدمة السحابية"

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = when {
                        isCloudConnected && lastSyncError.isNullOrBlank() -> SuccessGreen.copy(alpha = 0.08f)
                        !lastSyncError.isNullOrBlank() -> WarningOrange.copy(alpha = 0.1f)
                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Sync,
                                    contentDescription = null,
                                    tint = when {
                                        isCloudConnected && lastSyncError.isNullOrBlank() -> SuccessGreen
                                        !lastSyncError.isNullOrBlank() -> WarningOrange
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = when {
                                        isCloudConnected && lastSyncError.isNullOrBlank() -> "تم التحقق من اتصال الخدمة السحابية"
                                        !lastSyncError.isNullOrBlank() -> "تعذر الاتصال بالخدمة السحابية"
                                        else -> "لم يتم التحقق من اتصال الخدمة السحابية بعد"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        isCloudConnected && lastSyncError.isNullOrBlank() -> SuccessGreen
                                        !lastSyncError.isNullOrBlank() -> WarningOrange
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            IconButton(
                                onClick = { viewModel.refreshMainServerInfo() },
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("refresh_lan_server_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "تحديث حالة السحابة",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("طريقة الربط", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("حساب Google مع موافقة المستخدم الرئيسي عبر الخدمة السحابية", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.refreshMainServerInfo() },
                            modifier = Modifier.fillMaxWidth().testTag("regen_workspace_code_btn"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("فحص اتصال الخدمة السحابية", fontSize = 11.sp)
                        }
                        if (!lastSyncError.isNullOrBlank()) {
                            Text(
                                text = displayLastSyncError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else if (!isCloudConnected) {
                            Text(
                                text = "تأكد من تسجيل الدخول بحساب المالك، ثم حدّث القائمة لعرض طلبات الانضمام.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { viewModel.refreshMainServerInfo() },
                    modifier = Modifier.fillMaxWidth().testTag("refresh_join_requests_btn"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تحديث طلبات الانضمام")
                }

                HorizontalDivider()
                Text(
                    text = "طلبات الانضمام الجديدة (${pendingAccountJoinRequests.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                if (pendingAccountJoinRequests.isEmpty()) {
                    Text(
                        "لا توجد طلبات معلقة. سيظهر هنا البريد الإلكتروني لكل مستخدم يطلب الانضمام إلى مساحة عملك.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    pendingAccountJoinRequests.forEach { request ->
                        val previousSlot = linkedSubDevices.firstOrNull { it.id == request.uid }
                        val previousSlotHasPermissionProfile = previousSlot != null && (
                            previousSlot.canViewAllWarehouses ||
                                previousSlot.warehousePermissions.any { it.canView }
                            )
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    previousSlot?.deviceName?.takeIf { it.isNotBlank() }
                                        ?: request.deviceName.ifBlank { request.displayName.ifBlank { "جهاز فرعي" } },
                                    fontWeight = FontWeight.Bold
                                )
                                Text(request.email, style = MaterialTheme.typography.bodySmall)
                                if (previousSlot != null && previousSlotHasPermissionProfile) {
                                    Text(
                                        "حساب سبق اعتماده. ستُستعاد صلاحياته واسمه وسجلاته السابقة بعد موافقتك.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SuccessGreen
                                    )
                                } else if (previousSlot != null) {
                                    Text(
                                        "العضوية موجودة لكن صلاحيات المخازن لم تكتمل. حدد صلاحيات هذا المستخدم لإتمام الربط.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = WarningOrange
                                    )
                                }
                                Button(
                                    enabled = !isApprovingAccountJoinRequest,
                                    onClick = {
                                        if (previousSlot != null && previousSlotHasPermissionProfile) {
                                            viewModel.approveAccountJoinRequest(
                                                request.copy(deviceName = previousSlot.deviceName),
                                                previousSlot.canAddItems,
                                                previousSlot.canInward,
                                                previousSlot.canDisburse,
                                                previousSlot.canEditDelete,
                                                previousSlot.canBackup,
                                                previousSlot.canViewAllWarehouses,
                                                previousSlot.warehousePermissions,
                                                previousSlot.canDeleteItem,
                                                previousSlot.canEditIssueVoucher,
                                                previousSlot.canDeleteIssueVoucher,
                                                previousSlot.canEditSupplyVoucher,
                                                previousSlot.canDeleteSupplyVoucher,
                                                previousSlot.canEditCatalogItems,
                                                previousSlot.canManageUnitsAndCategories
                                            )
                                        } else {
                                            requestToApprove = request
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        when {
                                            isApprovingAccountJoinRequest -> "جارٍ اعتماد الحساب وحفظ الصلاحيات..."
                                            previousSlot != null && !previousSlotHasPermissionProfile -> "استكمال صلاحيات الجهاز والموافقة"
                                            previousSlot != null -> "إعادة اعتماد واستعادة الجهاز السابق"
                                            else -> "تحديد الصلاحيات والموافقة"
                                        }
                                    )
                                }
                                OutlinedButton(
                                    enabled = !isApprovingAccountJoinRequest,
                                    onClick = { requestToReject = request },
                                    modifier = Modifier.fillMaxWidth().testTag("reject_join_request_btn_${request.requestId}")
                                ) {
                                    Text(
                                        if (previousSlot != null && !previousSlot.isKicked) {
                                            "رفض الطلب / إلغاء الاعتماد غير المكتمل"
                                        } else {
                                            "رفض طلب الانضمام"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Linked Sub-Devices List
                HorizontalDivider()
                Text(
                    text = "الأجهزة الفرعية المسجلة (${linkedSubDevices.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )

                if (linkedSubDevices.isEmpty()) {
                    Text(
                        text = "لا توجد حسابات فرعية معتمدة حتى الآن.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    linkedSubDevices.forEach { slot ->
                        SubDeviceManagementCard(
                            slot = slot,
                            warehouses = availableWarehouses,
                            itemCategories = permissionCategories,
                            manageableMembers = managedWorkspaceMembers.filterNot { it.userId == slot.id },
                            personnelMainUnits = permissionMainUnits,
                            currentTimeMillis = nowMillis,
                            onUpdatePermissions = { add, inward, disburse, editLegacy, backup, allWarehouses, grants, editInventory, deleteItem, editIssue, deleteIssue, editSupply, deleteSupply, editCatalog, manageUnitsAndCategories, requireInternet, importItemUnits ->
                                viewModel.updateSubDevicePermissions(
                                    slot.id, add, inward, disburse, editLegacy, backup, allWarehouses, grants,
                                    editInventory, deleteItem, editIssue, deleteIssue, editSupply, deleteSupply, editCatalog,
                                    canManageUnitsAndCategories = manageUnitsAndCategories,
                                    requireInternetForModifications = requireInternet,
                                    canImportItemUnits = importItemUnits
                                )
                            },
                            onKick = { deviceToKick = slot },
                            onReactivate = { viewModel.reactivateSubDevice(slot.id) },
                            onDelete = { deviceToDelete = slot },
                            permissionEditingEnabled = isCloudConnected
                        )
                    }
                }
            } else {
                // SUB-DEVICE MODE
                if (!isSubConnected) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = InfoBlue.copy(alpha = 0.08f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "سجّل الدخول بحساب Google على هذا الجهاز، ثم أدخل البريد الإلكتروني للمستخدم الرئيسي. سيصله طلبك للموافقة عليه؛ لا حاجة إلى باركود أو كلمة مرور.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = { hostInput = it },
                        label = { Text("البريد الإلكتروني للمستخدم الرئيسي") },
                        modifier = Modifier.fillMaxWidth().testTag("main_account_email_input"),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = codeInput,
                        onValueChange = { codeInput = it },
                        label = { Text("اسم الجهاز الفرعي") },
                        modifier = Modifier.fillMaxWidth().testTag("sub_device_name_input"),
                        singleLine = true
                    )

                    if (accountJoinStatus == "PENDING") {
                        Surface(
                            color = SuccessGreen.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "تم إرسال طلبك. انتظر موافقة المستخدم الرئيسي، ثم اضغط تحديث حالة الطلب.",
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.checkAccountJoinApproval() },
                            enabled = !isPairingInProgress,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("التحقق من موافقة المالك") }
                    } else {
                        Button(
                            onClick = { viewModel.submitAccountJoinRequest(hostInput, codeInput) },
                            enabled = !isPairingInProgress && hostInput.contains("@"),
                            modifier = Modifier.fillMaxWidth().testTag("submit_account_join_request_btn"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isPairingInProgress) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("جارٍ إرسال الطلب...")
                            } else {
                                Icon(Icons.Default.Link, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("إرسال طلب للمالك")
                            }
                        }
                    }

                    if (!pairingError.isNullOrBlank()) {
                        Surface(
                            color = DangerRed.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                displayPairingError.orEmpty(),
                                color = DangerRed,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.switchToMainDeviceMode() },
                        modifier = Modifier.fillMaxWidth().testTag("cancel_sub_mode_btn")
                    ) { Text("إلغاء / رئيسي") }
                }else {
                    // CONNECTED SUB-DEVICE STATUS
                    val delegatedManager = devicePermissions.warehousePermissions.any {
                        it.canView && it.canManageSubDevicePermissions
                    }
                    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                    val lastSyncLabel = if (lastSyncAt > 0L) timeFmt.format(Date(lastSyncAt)) else "الآن"

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SuccessGreen.copy(alpha = 0.09f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = SuccessGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "مرتبط كجهاز فرعي (${deviceName.ifBlank { "جهاز فرعي" }})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen
                                )
                            }
                            Text(
                                text = "طريقة الربط: طلب بالبريد الإلكتروني وموافقة المالك عبر الخدمة السحابية",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "آخر مزامنة: $lastSyncLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            if (!lastSyncError.isNullOrBlank()) {
                                Text(
                                    text = displayLastSyncError.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WarningOrange
                                )
                                OutlinedButton(
                                    onClick = { viewModel.syncNow() },
                                    enabled = !isSyncingNow,
                                    modifier = Modifier.fillMaxWidth().testTag("retry_cloud_sync_btn"),
                                    shape = RoundedCornerShape(9.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isSyncingNow) "جارٍ إعادة المحاولة..." else "إعادة محاولة الاتصال والمزامنة")
                                }
                            }
                        }
                    }

                    // Granted permissions summary
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "صلاحيات المخازن الممنوحة لهذا الجهاز:",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            // A permission badge is meaningful only while the warehouse
                            // itself still exists locally. Never render an orphan ID as a warehouse.
                            val knownWarehouseNames = availableWarehouses
                                .filter { it.name.isNotBlank() }
                                .associate { it.id to it.name }
                            val shownGrants = if (devicePermissions.warehousePermissions.isEmpty() && devicePermissions.canViewAllWarehouses) {
                                availableWarehouses.filter { it.name.isNotBlank() }.map { warehouse ->
                                    WarehousePermission(
                                        warehouseId = warehouse.id,
                                        canView = true,
                                        canInward = devicePermissions.canInward,
                                        canDisburse = devicePermissions.canDisburse,
                                        canTransfer = false,
            canExcludeSerialUnits = false,
                                        canAdjust = devicePermissions.canEditInventory,
                                        canReports = true,
                                        canEdit = devicePermissions.canEditDelete,
                                        canEditInventory = devicePermissions.canEditInventory,
                                        canDeleteItem = devicePermissions.canDeleteItem,
                                        canAddItem = devicePermissions.canAddItems,
                                        canDeleteWarehouse = false
                                    )
                                }
                            } else devicePermissions.warehousePermissions.filter { grant ->
                                grant.canView && knownWarehouseNames.containsKey(grant.warehouseId)
                            }

                            if (shownGrants.isEmpty()) {
                                Text(
                                    "لم تُمنح لهذا الجهاز صلاحية الاطلاع على أي مخزن.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                shownGrants.forEach { grant ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                knownWarehouseNames[grant.warehouseId].orEmpty(),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                PermissionBadge("عرض المخزن", grant.canView)
                                                PermissionBadge("تقارير", grant.canReports)
                                                PermissionBadge("توريد", grant.canInward)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                PermissionBadge("صرف", grant.canDisburse)
                                                PermissionBadge("النقل إلى المستبعدات", grant.canExcludeSerialUnits)
                                                PermissionBadge("تعديل البيانات", grant.canEditInventory)
                                                PermissionBadge("إرجاع المستبعدات", grant.canRestoreExcludedItems)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                PermissionBadge("حذف المستبعدات", grant.canDeleteExcludedItems)
                                                PermissionBadge("استرجاع المحذوفات", grant.canRestoreDeletedItems)
                                                PermissionBadge("حذف المحذوفات", grant.canDeleteDeletedItems)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                PermissionBadge("إضافة صنف للمخزن", grant.canAddItem)
                                                PermissionBadge("حذف صنف من المخزن", grant.canDeleteItem)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                PermissionBadge("حذف من المخزن", grant.canDeleteItem)
                                                PermissionBadge("حذف المخزن", grant.canDeleteWarehouse)
                                                PermissionBadge("تعديل الصرف", grant.canEditIssueVoucher)
                                                PermissionBadge("حذف الصرف", grant.canDeleteIssueVoucher)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                PermissionBadge("تعديل التوريد", grant.canEditSupplyVoucher)
                                                PermissionBadge("حذف التوريد", grant.canDeleteSupplyVoucher)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (delegatedManager) {
                        HorizontalDivider()
                        Text("إدارة صلاحيات المستخدمين الفرعيين", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "يمكنك إدارة صلاحيات المستخدمين ضمن المخازن التي فوّضك المالك بإدارتها فقط. لا يمكنك توسيع صلاحياتك أو منح صلاحيات نقل الملكية والتفويض.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = { viewModel.refreshManagedWorkspaceMembers() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isSyncingNow
                        ) { Text("تحديث قائمة المستخدمين") }
                        if (managedWorkspaceMembers.isEmpty()) {
                            Text("لا يوجد مستخدمون فرعيون لإدارة صلاحياتهم حالياً.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            managedWorkspaceMembers.forEach { member ->
                                val delegatedSlot = remember(member) {
                                    LinkedSubDevice(
                                        id = member.userId,
                                        deviceName = member.displayName.ifBlank { member.email.ifBlank { "مستخدم فرعي" } },
                                        passwordSalt = "",
                                        passwordHash = "",
                                        sessionToken = "",
                                        isClaimed = true,
                                        canAddItems = member.canAddItems,
                                        canImportItemUnits = member.canImportItemUnits,
                                        canEditDelete = member.canEditDelete,
                                        canDeleteItem = member.canDeleteItem,
                                        canEditCatalogItems = member.canEditCatalogItems,
                                        canManageUnitsAndCategories = member.canManageUnitsAndCategories,
                                        canBackup = member.canBackup,
                                        requireInternetForModifications = member.requireInternetForModifications,
                                        warehousePermissions = member.warehousePermissions
                                    )
                                }
                                SubDeviceManagementCard(
                                    slot = delegatedSlot,
                                    warehouses = manageableWarehouses,
                                    itemCategories = permissionCategories,
                                    personnelMainUnits = permissionMainUnits,
                                    currentTimeMillis = nowMillis,
                                    onUpdatePermissions = { add, _, _, editGeneral, backup, _, grants, _, deleteItem, _, _, _, _, editCatalog, manageUnits, requireInternet, importItemUnits ->
                                        viewModel.saveManagedWorkspaceMemberPermissions(
                                            memberUserId = member.userId,
                                            warehousePermissions = grants,
                                            canAddItems = add,
                                            canEditDelete = editGeneral,
                                            canDeleteItem = deleteItem,
                                            canEditCatalogItems = editCatalog,
                                            canManageUnitsAndCategories = manageUnits,
                                            canImportItemUnits = importItemUnits,
                                            canBackup = backup,
                                            requireInternetForModifications = requireInternet
                                        )
                                    },
                                    onKick = { },
                                    onReactivate = { },
                                    onDelete = { },
                                    showDeviceActions = false,
                                    allowOwnerOnlyPermissions = false,
                                    allowAllWarehouseSelection = false,
                                     permissionEditingEnabled = isCloudConnected,
                                     categoryGrantLimits = delegatedCategoryGrantLimits,
                                     globalGrantLimits = devicePermissions.takeUnless { isMainDevice },
                                     warehouseGrantLimits = if (isMainDevice) null else delegatedWarehouseGrantLimits,
                                     personnelUnitGrantLimits = if (isMainDevice) null else delegatedPersonnelUnitGrantLimits,
                                     restrictedPersonnelUnitWarehouseIds = if (isMainDevice) emptySet() else delegatedRestrictedPersonnelUnitWarehouseIds
                                )
                                Text(member.email, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.syncNow() },
                            enabled = !isSyncingNow,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sync_now_btn"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isSyncingNow) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                            } else {
                                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("مزامنة الآن")
                        }

                    }
                }
            }
        }
    }

    requestToApprove?.let { request ->
        CreateSubDeviceDialog(
            warehouses = availableWarehouses,
            itemCategories = permissionCategories,
            personnelMainUnits = permissionMainUnits,
            existingDeviceNames = linkedSubDevices.map { it.deviceName },
            initialName = linkedSubDevices.firstOrNull { it.id == request.uid }?.deviceName
                ?.takeIf { it.isNotBlank() } ?: request.deviceName.ifBlank { request.displayName },
            isSaving = isApprovingAccountJoinRequest,
            permissionEditingEnabled = isCloudConnected,
            onDismiss = { if (!isApprovingAccountJoinRequest) requestToApprove = null },
            onCreate = { name, canAdd, canInward, canDisburse, legacyEdit, canBackup, allWarehouses, grants, deleteItem, editIssue, deleteIssue, editSupply, deleteSupply, editCatalog, manageUnitsAndCategories, importItemUnits ->
                val approvedRequest = request.copy(deviceName = name)
                viewModel.approveAccountJoinRequest(
                    approvedRequest, canAdd, canInward, canDisburse, legacyEdit, canBackup,
                    allWarehouses, grants, deleteItem, editIssue, deleteIssue, editSupply, deleteSupply, editCatalog,
                    canManageUnitsAndCategories = manageUnitsAndCategories,
                    canImportItemUnits = importItemUnits
                )
            }
        )
    }

    // Dialog: Create new Sub-Device Slot
    if (showCreateSubDialog) {
        CreateSubDeviceDialog(
            warehouses = availableWarehouses,
            itemCategories = permissionCategories,
            personnelMainUnits = permissionMainUnits,
            existingDeviceNames = linkedSubDevices.map { it.deviceName },
            permissionEditingEnabled = isCloudConnected,
            onDismiss = { showCreateSubDialog = false },
            onCreate = { name, canAdd, canInward, canDisburse, legacyEdit, canBackup, allWarehouses, grants, deleteItem, editIssue, deleteIssue, editSupply, deleteSupply, editCatalog, manageUnitsAndCategories, importItemUnits ->
                viewModel.createSubDeviceSlot(
                    name, canAdd, canInward, canDisburse, legacyEdit, canBackup, allWarehouses, grants,
                    false, deleteItem, editIssue, deleteIssue, editSupply, deleteSupply, editCatalog,
                    canManageUnitsAndCategories = manageUnitsAndCategories,
                    canImportItemUnits = importItemUnits
                )
                showCreateSubDialog = false
            }
        )
    }

    // Confirm revocation of a previously approved account.
    deviceToKick?.let { target ->
        SimpleConfirmDialog(
            title = "إلغاء الموافقة على الجهاز الفرعي",
            message = "سيتم إلغاء اعتماد هذا الحساب في الخدمة السحابية وإيقاف جميع أجهزته المرتبطة. لن يستطيع الوصول إلى مخازنك أو مزامنة بيانات جديدة. تبقى سجلاته وصلاحياته السابقة محفوظة لدى الجهاز الرئيسي، ولا يعود إلا بطلب انضمام جديد وموافقتك.",
            confirmButtonText = "إلغاء الموافقة",
            isDestructive = true,
            onConfirm = {
                viewModel.kickSubDevice(target.id)
                deviceToKick = null
            },
            onDismiss = { deviceToKick = null }
        )
    }

    deviceToDelete?.let { target ->
        SimpleConfirmDialog(
            title = "حذف الجهاز المرتبط",
            message = "سيتم إيقاف عضوية الجهاز في الخدمة السحابية أولاً ثم إزالة بطاقته من هذه القائمة. سيبقى سجل الإلغاء محفوظاً لدى الخادم لمنع إعادة الوصول دون موافقة جديدة.",
            confirmButtonText = "حذف الجهاز",
            isDestructive = true,
            onConfirm = {
                viewModel.deleteSubDeviceSlot(target.id)
                deviceToDelete = null
            },
            onDismiss = { deviceToDelete = null }
        )
    }

    requestToReject?.let { request ->
        SimpleConfirmDialog(
            title = "رفض طلب الانضمام",
            message = "سيتم رفض طلب ${request.email} ولن يتمكن هذا الحساب من دخول مساحة العمل بهذا الطلب. يمكنه إرسال طلب جديد لاحقاً.",
            confirmButtonText = "رفض الطلب",
            isDestructive = true,
            onConfirm = {
                viewModel.rejectAccountJoinRequest(request)
                requestToReject = null
            },
            onDismiss = { requestToReject = null }
        )
    }

}

@Composable
private fun PermissionBadge(label: String, granted: Boolean) {
    val bg = if (granted) SuccessGreen.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (granted) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bg
    ) {
        Text(
            text = if (granted) "✓ $label" else "✕ $label",
            fontSize = 11.sp,
            fontWeight = if (granted) FontWeight.Bold else FontWeight.Normal,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

private fun formatDeviceLastSeen(lastSeenAt: Long, now: Long): String {
    if (lastSeenAt <= 0L) return "لم يسجل اتصالاً بعد"
    val elapsed = (now - lastSeenAt).coerceAtLeast(0L)
    val relative = when {
        elapsed < 10_000L -> "الآن"
        elapsed < 60_000L -> "منذ ${elapsed / 1_000L} ثانية"
        elapsed < 60 * 60_000L -> "منذ ${elapsed / 60_000L} دقيقة"
        elapsed < 24 * 60 * 60_000L -> "منذ ${elapsed / 3_600_000L} ساعة"
        else -> "منذ ${elapsed / 86_400_000L} يوم"
    }
    val absolute = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault()).format(Date(lastSeenAt))
    return "$absolute • $relative"
}

@Composable
private fun SubDeviceManagementCard(
    slot: LinkedSubDevice,
    warehouses: List<Warehouse>,
    itemCategories: List<String>,
    manageableMembers: List<ManagedSubDeviceMember> = emptyList(),
    personnelMainUnits: List<String>,
    currentTimeMillis: Long,
    onUpdatePermissions: (Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, List<WarehousePermission>, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onKick: () -> Unit,
    onReactivate: () -> Unit,
    onDelete: () -> Unit,
    showDeviceActions: Boolean = true,
    allowOwnerOnlyPermissions: Boolean = true,
    allowAllWarehouseSelection: Boolean = true,
    permissionEditingEnabled: Boolean = true,
    categoryGrantLimits: Map<Long, List<String>>? = null,
    globalGrantLimits: DevicePermissions? = null,
    warehouseGrantLimits: Map<Long, WarehousePermission>? = null,
    personnelUnitGrantLimits: Map<Long, List<String>>? = null,
    restrictedPersonnelUnitWarehouseIds: Set<Long> = emptySet()
) {
    var canAddItems by remember(slot.id, slot.canAddItems) { mutableStateOf(slot.canAddItems) }
    var canImportItemUnits by remember(slot.id, slot.canImportItemUnits) { mutableStateOf(slot.canImportItemUnits) }
    var canBackup by remember(slot.id, slot.canBackup) { mutableStateOf(slot.canBackup) }
    var requireInternetForModifications by remember(slot.id, slot.requireInternetForModifications) {
        mutableStateOf(slot.requireInternetForModifications)
    }
    var canViewAll by remember(slot.id, slot.canViewAllWarehouses) { mutableStateOf(slot.canViewAllWarehouses) }
    var manageableSubUserIds by remember(slot.id, slot.warehousePermissions) {
        mutableStateOf(slot.warehousePermissions.flatMap { it.manageableSubUserIds }.distinct())
    }
    var grants by remember(
        slot.id,
        slot.warehousePermissions,
        warehouses,
        categoryGrantLimits,
        personnelUnitGrantLimits,
        restrictedPersonnelUnitWarehouseIds
    ) {
        mutableStateOf(
            slot.warehousePermissions.filter { grant ->
                warehouses.any { it.id == grant.warehouseId && it.name.isNotBlank() }
            }.map { storedGrant ->
                val grant = storedGrant.withVisibilityForGrantedActions()
                val isPersonnelWarehouse = warehouses.firstOrNull { it.id == grant.warehouseId }
                    ?.name?.trim()?.equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true) == true
                val safeGrant = grant.copy(
                    canTransfer = false,
                    canRestoreExcludedItems = grant.canRestoreExcludedItems && !isPersonnelWarehouse,
                    canDeleteExcludedItems = grant.canDeleteExcludedItems && !isPersonnelWarehouse,
                    canRestoreDeletedItems = grant.canRestoreDeletedItems && !isPersonnelWarehouse,
                    canDeleteDeletedItems = grant.canDeleteDeletedItems && !isPersonnelWarehouse,
                    canRestoreDeletedExcludedItems = grant.canRestoreDeletedExcludedItems && !isPersonnelWarehouse,
                    canDeleteDeletedExcludedItems = grant.canDeleteDeletedExcludedItems && !isPersonnelWarehouse
                )
                val managerAllowedCategories = categoryGrantLimits?.get(grant.warehouseId)
                val categorySafeGrant = if (managerAllowedCategories == null ||
                    !safeGrant.restrictItemCategories
                ) {
                    safeGrant
                } else {
                    val allowed = managerAllowedCategories.map { permissionCategoryKey(it) }.toSet()
                    safeGrant.copy(
                        visibleItemCategories = safeGrant.visibleItemCategories
                            .filter { permissionCategoryKey(it) in allowed }
                    )
                }
                val allowedPersonnelUnits = personnelUnitGrantLimits?.get(grant.warehouseId)
                if (allowedPersonnelUnits == null || !categorySafeGrant.restrictPersonnelMainUnits) {
                    categorySafeGrant
                } else {
                    val allowed = allowedPersonnelUnits.map { permissionCategoryKey(it) }.toSet()
                    categorySafeGrant.copy(
                        visiblePersonnelMainUnits = categorySafeGrant.visiblePersonnelMainUnits
                            .filter { permissionCategoryKey(it) in allowed }
                    )
                }
            }
        )
    }
    var editCatalogItems by remember(slot.id, slot.canEditCatalogItems) { mutableStateOf(slot.canEditCatalogItems) }
    var deleteItem by remember(slot.id, slot.canDeleteItem) { mutableStateOf(slot.canDeleteItem) }
    var editGeneral by remember(slot.id, slot.canEditDelete) { mutableStateOf(slot.canEditDelete) }
    var manageUnitsAndCategories by remember(slot.id, slot.canManageUnitsAndCategories) { mutableStateOf(slot.canManageUnitsAndCategories) }
    var expanded by remember(slot.id) { mutableStateOf(false) }

    // Publish the exact immutable snapshot produced by the switch that changed.
    // This avoids reading an older Compose state snapshot when two switches are
    // changed quickly, and prevents one permission update from replacing another.
    fun publish(
        nextGrants: List<WarehousePermission> = grants,
        nextCanAddItems: Boolean = canAddItems,
        nextCanImportItemUnits: Boolean = canImportItemUnits,
        nextCanBackup: Boolean = canBackup,
        nextCanViewAll: Boolean = canViewAll,
        nextDeleteItem: Boolean = deleteItem,
        nextEditCatalogItems: Boolean = editCatalogItems,
        nextEditGeneral: Boolean = editGeneral,
        nextManageUnitsAndCategories: Boolean = manageUnitsAndCategories,
        nextRequireInternetForModifications: Boolean = requireInternetForModifications,
        nextManageableSubUserIds: List<String> = manageableSubUserIds
    ) {
        onUpdatePermissions(
            nextCanAddItems, false, false, nextEditGeneral, nextCanBackup, nextCanViewAll,
            nextGrants.map { grant ->
                grant.copy(
                    canEdit = nextEditGeneral,
                    manageableSubUserIds = if (grant.canManageSubDevicePermissions) nextManageableSubUserIds else emptyList(),
                    requireInternetForModifications = nextRequireInternetForModifications
                )
            }, false, nextDeleteItem, false, false, false, false,
            nextEditCatalogItems, nextManageUnitsAndCategories, nextRequireInternetForModifications,
            nextCanImportItemUnits
        )
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(1.dp, if (slot.isKicked) DangerRed.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("sub_device_card_${slot.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f).clickable { expanded = !expanded }) {
                    Text(slot.deviceName + if (expanded) "  ▴" else "  ▾", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    val isOnline = slot.isClaimed && !slot.isKicked &&
                        slot.lastSeenAt > 0L &&
                        currentTimeMillis - slot.lastSeenAt < 40_000L
                    val statusText = when {
                        slot.isKicked -> "🚫 مطرود وموقوف"
                        isOnline -> "🟢 متصل الآن"
                        slot.isClaimed -> "🟠 غير متصل حالياً"
                        slot.wasUnlinked -> "⚪ تم فك الارتباط بواسطة المستخدم الفرعي"
                        else -> "🟡 بانتظار ربط الجهاز الفرعي"
                    }
                    Text(statusText, style = MaterialTheme.typography.labelSmall, color = when {
                        slot.isKicked -> DangerRed
                        isOnline -> SuccessGreen
                        else -> WarningOrange
                    })
                    if (slot.isClaimed && !slot.isKicked) {
                        Text(
                            "آخر ظهور: ${formatDeviceLastSeen(slot.lastSeenAt, currentTimeMillis)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (showDeviceActions) Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!slot.isKicked) {
                        OutlinedButton(onClick = onKick, colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed), modifier = Modifier.testTag("cancel_device_approval_btn_${slot.id}"), shape = RoundedCornerShape(8.dp)) {
                            Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)); Text("إلغاء الموافقة", fontSize = 11.sp)
                        }
                    } else {
                        OutlinedButton(onClick = onReactivate, modifier = Modifier.testTag("reactivate_device_btn_${slot.id}"), shape = RoundedCornerShape(8.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)); Text("إعادة الربط", fontSize = 11.sp)
                        }
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(36.dp).testTag("delete_linked_device_btn_${slot.id}")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "حذف الجهاز ${slot.deviceName}", tint = DangerRed)
                    }
                }
            }
            if (expanded && !slot.isKicked) {
                if (!permissionEditingEnabled) {
                    Text(
                        "يلزم الاتصال بالإنترنت لتعديل الصلاحيات. تم تعطيل مفاتيح التحكم مؤقتاً.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                PermissionSwitchRow(
                    "اشتراط اتصال الإنترنت عند تنفيذ التعديلات",
                    requireInternetForModifications,
                    enabled = permissionEditingEnabled &&
                        !(globalGrantLimits?.requireInternetForModifications == true && requireInternetForModifications)
                ) { enabled ->
                    requireInternetForModifications = enabled
                    publish(nextRequireInternetForModifications = enabled)
                }
                PermissionSwitchRow("إضافة صنف جديد إلى دليل الأصناف", canAddItems, enabled = permissionEditingEnabled && (globalGrantLimits?.canAddItems ?: true)) { enabled -> canAddItems = enabled; publish(nextCanAddItems = enabled) }
                PermissionSwitchRow("استيراد وحدات الأصناف من Excel", canImportItemUnits, enabled = permissionEditingEnabled && (globalGrantLimits?.canImportItemUnits ?: true)) { enabled -> canImportItemUnits = enabled; publish(nextCanImportItemUnits = enabled) }
                PermissionSwitchRow("تعديل بيانات الأصناف داخل الدليل", editCatalogItems, enabled = permissionEditingEnabled && (globalGrantLimits?.canEditCatalogItems ?: true)) { enabled -> editCatalogItems = enabled; publish(nextEditCatalogItems = enabled) }
                PermissionSwitchRow("إدارة وحدات القياس والتصنيفات (إضافة وتعديل وحذف)", manageUnitsAndCategories, enabled = permissionEditingEnabled && (globalGrantLimits?.canManageUnitsAndCategories ?: true)) { enabled -> manageUnitsAndCategories = enabled; publish(nextManageUnitsAndCategories = enabled) }
                PermissionSwitchRow("تعديل وحذف البيانات العامة الأخرى (الموردون والجهات)", editGeneral, enabled = permissionEditingEnabled && (globalGrantLimits?.canEditDelete ?: true)) { enabled -> editGeneral = enabled; publish(nextEditGeneral = enabled) }
                Text("صلاحيات المخزون والأصناف داخل المخازن", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                PermissionSwitchRow("حذف صنف من شاشة الأصناف (الدليل)", deleteItem, enabled = permissionEditingEnabled && (globalGrantLimits?.canDeleteItem ?: true)) { enabled -> deleteItem = enabled; publish(nextDeleteItem = enabled) }
                PermissionSwitchRow("السماح بالنسخ الاحتياطي والتصدير المحلي والسحابي وJSON", canBackup, enabled = permissionEditingEnabled && (globalGrantLimits?.canBackup ?: true)) { enabled -> canBackup = enabled; publish(nextCanBackup = enabled) }
                if (allowOwnerOnlyPermissions) {
                    val canManageSubPermissions = grants.any { it.canManageSubDevicePermissions }
                    PermissionSwitchRow(
                        "السماح بإدارة صلاحيات هذا الحساب وصلاحيات المستخدمين الفرعيين",
                        canManageSubPermissions,
                        enabled = permissionEditingEnabled
                    ) { enabled ->
                        val nextIds = if (enabled) manageableSubUserIds else emptyList()
                        manageableSubUserIds = nextIds
                        grants = grants.map { grant ->
                            grant.copy(
                                canManageSubDevicePermissions = enabled && grant.canView,
                                manageableSubUserIds = if (enabled && grant.canView) nextIds else emptyList(),
                                manageableItemCategories = emptyList()
                            )
                        }
                        publish(nextGrants = grants, nextManageableSubUserIds = nextIds)
                    }
                    if (grants.any { it.canManageSubDevicePermissions }) {
                        Text(
                            "المستخدمون الفرعيون الذين يُسمح لهذا المفوّض بإدارة صلاحياتهم",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (manageableMembers.isEmpty()) {
                            Text(
                                "لا يوجد مستخدمون فرعيون آخرون مرتبطون بالحساب الرئيسي حالياً.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(manageableMembers.filterNot { it.userId == slot.id }) { member ->
                                    val memberLabel = member.displayName.ifBlank { member.email.ifBlank { "مستخدم فرعي" } }
                                    FilterChip(
                                        enabled = permissionEditingEnabled,
                                        selected = member.userId in manageableSubUserIds,
                                        onClick = {
                                            val nextIds = if (member.userId in manageableSubUserIds) {
                                                manageableSubUserIds - member.userId
                                            } else {
                                                manageableSubUserIds + member.userId
                                            }
                                            manageableSubUserIds = nextIds
                                            grants = grants.map { grant ->
                                                if (grant.canManageSubDevicePermissions) grant.copy(manageableSubUserIds = nextIds) else grant
                                            }
                                            publish(nextGrants = grants, nextManageableSubUserIds = nextIds)
                                        },
                                        label = { Text(memberLabel, fontSize = 11.sp, maxLines = 1) }
                                    )
                                }
                            }
                        }
                    }
                }
                if (allowOwnerOnlyPermissions) {
                    val canTransferMainOwnership = grants.any { it.canTransferMainOwnership }
                    PermissionSwitchRow("السماح بنقل ملكية الحساب الرئيسي", canTransferMainOwnership, enabled = permissionEditingEnabled) { enabled ->
                        grants = grants.map { grant -> grant.copy(canTransferMainOwnership = enabled && grant.canView) }
                        publish(nextGrants = grants)
                    }
                }
                WarehousePermissionsEditor(
                    warehouses = warehouses,
                    itemCategories = itemCategories,
                    personnelMainUnits = personnelMainUnits,
                    allWarehouses = canViewAll,
                    grants = grants,
                    onAllWarehousesChange = { enabled -> canViewAll = enabled; publish(nextCanViewAll = enabled) },
                    onGrantsChange = { updatedGrants -> grants = updatedGrants; publish(nextGrants = updatedGrants) },
                    allowAllWarehouseSelection = allowAllWarehouseSelection,
                    allowPermissionChanges = permissionEditingEnabled,
                    categoryGrantLimits = categoryGrantLimits,
                    warehouseGrantLimits = warehouseGrantLimits,
                    personnelUnitGrantLimits = personnelUnitGrantLimits,
                    restrictedPersonnelUnitWarehouseIds = restrictedPersonnelUnitWarehouseIds
                )
            }
        }
    }
}

@Composable
private fun WarehousePermissionsEditor(
    warehouses: List<Warehouse>,
    itemCategories: List<String>,
    personnelMainUnits: List<String>,
    allWarehouses: Boolean,
    grants: List<WarehousePermission>,
    onAllWarehousesChange: (Boolean) -> Unit,
    onGrantsChange: (List<WarehousePermission>) -> Unit,
    allowAllWarehouseSelection: Boolean = true,
    allowWarehouseViewToggle: Boolean = true,
    allowPermissionChanges: Boolean = true,
    categoryGrantLimits: Map<Long, List<String>>? = null,
    warehouseGrantLimits: Map<Long, WarehousePermission>? = null,
    personnelUnitGrantLimits: Map<Long, List<String>>? = null,
    restrictedPersonnelUnitWarehouseIds: Set<Long> = emptySet()
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Text("صلاحيات المخازن", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
        if (allowAllWarehouseSelection) {
            PermissionSwitchRow("إظهار جميع المخازن", allWarehouses, enabled = allowPermissionChanges, onCheckedChange = onAllWarehousesChange)
        }
        if (warehouses.isEmpty()) {
            Text("لا توجد مخازن مسجلة حالياً.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        warehouses.forEach { warehouse ->
            val isPersonnelWarehouse = warehouse.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)
            val storedCurrent = grants.firstOrNull { it.warehouseId == warehouse.id }
                ?: WarehousePermission(warehouseId = warehouse.id, canView = allWarehouses)
            val current = storedCurrent
            val managerCategoryScope = categoryGrantLimits?.get(warehouse.id)
            val categoryOptions = managerCategoryScope ?: itemCategories
            val personnelUnitOptions = personnelUnitGrantLimits?.get(warehouse.id) ?: personnelMainUnits
            val managerGrant = warehouseGrantLimits?.get(warehouse.id)
            val managerRestrictsPersonnelUnits = warehouse.id in restrictedPersonnelUnitWarehouseIds
            fun canChange(managerHasPermission: Boolean): Boolean =
                allowPermissionChanges && (managerGrant == null || managerHasPermission)
            var warehouseExpanded by remember(warehouse.id) { mutableStateOf(false) }
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f), RoundedCornerShape(8.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth().clickable { warehouseExpanded = !warehouseExpanded }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(warehouse.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                    Text(if (warehouseExpanded) "▴" else "▾", color = MaterialTheme.colorScheme.primary)
                }
                if (warehouseExpanded) {
                    if (allowWarehouseViewToggle && !allWarehouses) {
                        PermissionSwitchRow("إظهار هذا المخزن", current.canView, enabled = canChange(managerGrant?.canView ?: true)) { enabled ->
                            val latest = grants.firstOrNull { it.warehouseId == warehouse.id } ?: current
                            val updated = latest.copy(canView = enabled)
                            onGrantsChange(grants.filterNot { it.warehouseId == warehouse.id } + updated)
                        }
                    }
                    val visible = allWarehouses || current.canView
                    fun update(transform: (WarehousePermission) -> WarehousePermission) {
                        // Always transform the latest row for this warehouse, not a
                        // stale value captured by a previous composition.
                        val latest = grants.firstOrNull { it.warehouseId == warehouse.id } ?: current
                        val transformed = transform(latest)
                        val updated = transformed.copy(
                            canView = allWarehouses || latest.canView,
                            canRestoreExcludedItems = if (isPersonnelWarehouse) false else transformed.canRestoreExcludedItems,
                            canDeleteExcludedItems = if (isPersonnelWarehouse) false else transformed.canDeleteExcludedItems,
                            canRestoreDeletedItems = if (isPersonnelWarehouse) false else transformed.canRestoreDeletedItems,
                            canDeleteDeletedItems = if (isPersonnelWarehouse) false else transformed.canDeleteDeletedItems,
                            canRestoreDeletedExcludedItems = if (isPersonnelWarehouse) false else transformed.canRestoreDeletedExcludedItems,
                            canDeleteDeletedExcludedItems = if (isPersonnelWarehouse) false else transformed.canDeleteDeletedExcludedItems
                        )
                        onGrantsChange(grants.filterNot { it.warehouseId == warehouse.id } + updated)
                    }
                    if (!isPersonnelWarehouse) {
                        PermissionSwitchRow("إظهار النماذج الخاصة في شاشة التقارير وتصاميمها المحفوظة", current.canViewPrivateReportTemplates, enabled = canChange(managerGrant?.canViewPrivateReportTemplates ?: true)) { enabled ->
                            update { it.copy(canViewPrivateReportTemplates = enabled) }
                        }
                    }
                    if (visible) {
                        Text("الصلاحيات الأساسية", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("حذف هذا المخزن", current.canDeleteWarehouse, enabled = canChange(managerGrant?.canDeleteWarehouse ?: true)) { enabled ->
                            update { it.copy(canDeleteWarehouse = enabled) }
                        }
                        if (!isPersonnelWarehouse) {
                            PermissionSwitchRow("التوريد", current.canInward, enabled = canChange(managerGrant?.canInward ?: true)) { enabled -> update { it.copy(canInward = enabled) } }
                            PermissionSwitchRow("الصرف", current.canDisburse, enabled = canChange(managerGrant?.canDisburse ?: true)) { enabled -> update { it.copy(canDisburse = enabled) } }
                        }
                        HorizontalDivider()
                        if (!isPersonnelWarehouse) {
                        Text("صلاحيات شاشة العمليات", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("تعديل أوامر الصرف", current.canEditIssueVoucher, enabled = canChange(managerGrant?.canEditIssueVoucher ?: true)) { enabled ->
                            update { it.copy(canEditIssueVoucher = enabled) }
                        }
                        PermissionSwitchRow("حذف أوامر الصرف", current.canDeleteIssueVoucher, enabled = canChange(managerGrant?.canDeleteIssueVoucher ?: true)) { enabled ->
                            update { it.copy(canDeleteIssueVoucher = enabled) }
                        }
                        PermissionSwitchRow("تعديل أوامر التوريد", current.canEditSupplyVoucher, enabled = canChange(managerGrant?.canEditSupplyVoucher ?: true)) { enabled ->
                            update { it.copy(canEditSupplyVoucher = enabled) }
                        }
                        PermissionSwitchRow("حذف أوامر التوريد", current.canDeleteSupplyVoucher, enabled = canChange(managerGrant?.canDeleteSupplyVoucher ?: true)) { enabled ->
                            update { it.copy(canDeleteSupplyVoucher = enabled) }
                        }
                        Text("صلاحيات شاشة المخزن – المخزون المستبعد", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("إظهار أيقونة إعادة إلى المخزون الفعلي", current.canRestoreExcludedItems, enabled = canChange(managerGrant?.canRestoreExcludedItems ?: true)) { enabled ->
                            update { it.copy(canRestoreExcludedItems = enabled) }
                        }
                        PermissionSwitchRow("إظهار أيقونة الحذف", current.canDeleteExcludedItems, enabled = canChange(managerGrant?.canDeleteExcludedItems ?: true)) { enabled ->
                            update { it.copy(canDeleteExcludedItems = enabled) }
                        }
                        Text("صلاحيات تبويب المحذوفات", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("إعادة الصفوف المحذوفة إلى المخزون", current.canRestoreDeletedItems, enabled = canChange(managerGrant?.canRestoreDeletedItems ?: true)) { enabled ->
                            update { it.copy(canRestoreDeletedItems = enabled) }
                        }
                        PermissionSwitchRow("حذف سجلات المحذوفات نهائياً", current.canDeleteDeletedItems, enabled = canChange(managerGrant?.canDeleteDeletedItems ?: true)) { enabled ->
                            update { it.copy(canDeleteDeletedItems = enabled) }
                        }
                        }
                    }
                    if (isPersonnelWarehouse) {
                        Text("صلاحيات مخزن البشرية", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("إضافة وتعديل وحذف الأفراد", current.canAddPersonnel, enabled = canChange(managerGrant?.canAddPersonnel ?: true)) { enabled -> update { it.copy(canAddPersonnel = enabled) } }
                        PermissionSwitchRow("تعديل حالة التسليح ورقم السلاح وملاحظة السلاح", current.canEditPersonnelArming, enabled = canChange(managerGrant?.canEditPersonnelArming ?: true)) { enabled -> update { it.copy(canEditPersonnelArming = enabled) } }
                        PermissionSwitchRow("تصحيح بيانات الأفراد من Excel", current.canCorrectPersonnelExcel, enabled = canChange(managerGrant?.canCorrectPersonnelExcel ?: true)) { enabled -> update { it.copy(canCorrectPersonnelExcel = enabled) } }
                        PermissionSwitchRow("تصحيح حالة التسليح ورقم السلاح وملاحظة السلاح من Excel", current.canCorrectPersonnelArmingExcel, enabled = canChange(managerGrant?.canCorrectPersonnelArmingExcel ?: true)) { enabled -> update { it.copy(canCorrectPersonnelArmingExcel = enabled) } }
                        PermissionSwitchRow("حفظ تقرير البشرية بجميع الأعمدة", current.canSavePersonnelReports, enabled = canChange(managerGrant?.canSavePersonnelReports ?: true)) { enabled -> update { it.copy(canSavePersonnelReports = enabled) } }
                        PermissionSwitchRow("حفظ تقرير التسليح المحدود", current.canSavePersonnelArmingReports, enabled = canChange(managerGrant?.canSavePersonnelArmingReports ?: true)) { enabled -> update { it.copy(canSavePersonnelArmingReports = enabled) } }
                        PermissionSwitchRow("إظهار زر «نموذج تفصيلي» في تقارير البشرية", current.canViewPersonnelDetailedModel, enabled = canChange(managerGrant?.canViewPersonnelDetailedModel ?: true)) { enabled -> update { it.copy(canViewPersonnelDetailedModel = enabled) } }
                        PermissionSwitchRow("إظهار حالة الفرد في بطاقة الفرد", current.showPersonnelStatusInCards, enabled = canChange(managerGrant?.showPersonnelStatusInCards ?: true)) { enabled -> update { it.copy(showPersonnelStatusInCards = enabled) } }
                        PermissionSwitchRow("إظهار الملاحظة في بطاقة الفرد", current.showPersonnelNotesInCards, enabled = canChange(managerGrant?.showPersonnelNotesInCards ?: true)) { enabled -> update { it.copy(showPersonnelNotesInCards = enabled) } }
                        PermissionSwitchRow("إظهار حالة الفرد في تقارير البشرية", current.showPersonnelStatusInReports, enabled = canChange(managerGrant?.showPersonnelStatusInReports ?: true)) { enabled -> update { it.copy(showPersonnelStatusInReports = enabled) } }
                        PermissionSwitchRow("إظهار الملاحظة في تقارير البشرية", current.showPersonnelNotesInReports, enabled = canChange(managerGrant?.showPersonnelNotesInReports ?: true)) { enabled -> update { it.copy(showPersonnelNotesInReports = enabled) } }
                        HorizontalDivider()
                        Text("إظهار وإخفاء حقول التسليح", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("إظهار حالة السلاح في بطاقات البشرية", current.showPersonnelArmedStatusInCards, enabled = canChange(managerGrant?.showPersonnelArmedStatusInCards ?: true)) { enabled -> update { it.copy(showPersonnelArmedStatusInCards = enabled) } }
                        PermissionSwitchRow("إظهار رقم السلاح في بطاقات البشرية", current.showPersonnelWeaponNumberInCards, enabled = canChange(managerGrant?.showPersonnelWeaponNumberInCards ?: true)) { enabled -> update { it.copy(showPersonnelWeaponNumberInCards = enabled) } }
                        PermissionSwitchRow("إظهار ملاحظة السلاح في بطاقات البشرية", current.showPersonnelWeaponNoteInCards, enabled = canChange(managerGrant?.showPersonnelWeaponNoteInCards ?: true)) { enabled -> update { it.copy(showPersonnelWeaponNoteInCards = enabled) } }
                        PermissionSwitchRow("إظهار حالة السلاح في تقارير البشرية", current.showPersonnelArmedStatusInReports, enabled = canChange(managerGrant?.showPersonnelArmedStatusInReports ?: true)) { enabled -> update { it.copy(showPersonnelArmedStatusInReports = enabled) } }
                        PermissionSwitchRow("إظهار رقم السلاح في تقارير البشرية", current.showPersonnelWeaponNumberInReports, enabled = canChange(managerGrant?.showPersonnelWeaponNumberInReports ?: true)) { enabled -> update { it.copy(showPersonnelWeaponNumberInReports = enabled) } }
                        PermissionSwitchRow("إظهار ملاحظة السلاح في تقارير البشرية", current.showPersonnelWeaponNoteInReports, enabled = canChange(managerGrant?.showPersonnelWeaponNoteInReports ?: true)) { enabled -> update { it.copy(showPersonnelWeaponNoteInReports = enabled) } }
                        PermissionSwitchRow("إظهار مؤشر نسبة الجاهزية البشرية في الشاشة الرئيسية", current.showPersonnelOutsideRateOnDashboard, enabled = canChange(managerGrant?.showPersonnelOutsideRateOnDashboard ?: true)) { enabled -> update { it.copy(showPersonnelOutsideRateOnDashboard = enabled) } }
                        PermissionSwitchRow("إظهار زر عرض المنزل / الفعلي", current.showPersonnelHomeOnlyToggle, enabled = canChange(managerGrant?.showPersonnelHomeOnlyToggle ?: true)) { enabled -> update { it.copy(showPersonnelHomeOnlyToggle = enabled) } }
                    PermissionSwitchRow(
                        "تقييد العرض على وحدات رئيسية محددة",
                        current.restrictPersonnelMainUnits,
                        enabled = allowPermissionChanges && (!managerRestrictsPersonnelUnits || !current.restrictPersonnelMainUnits)
                    ) { enabled ->
                        update { it.copy(restrictPersonnelMainUnits = enabled) }
                    }
                        if (current.restrictPersonnelMainUnits) {
                            Text("الوحدات الرئيسية المسموح بعرضها", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(personnelUnitOptions) { unit ->
                                    FilterChip(
                                        enabled = allowPermissionChanges && (managerGrant == null ||
                                            unit in personnelUnitOptions),
                                        selected = unit in current.visiblePersonnelMainUnits,
                                        onClick = {
                                            update {
                                                val next = if (unit in it.visiblePersonnelMainUnits) {
                                                    it.visiblePersonnelMainUnits - unit
                                                } else {
                                                    it.visiblePersonnelMainUnits + unit
                                                }
                                                it.copy(visiblePersonnelMainUnits = next)
                                            }
                                        },
                                        label = { Text(unit, fontSize = 11.sp, maxLines = 1) }
                                    )
                                }
                            }
                            if (current.visiblePersonnelMainUnits.isEmpty()) {
                                Text("لم تُحدد وحدات؛ لن تظهر سجلات أي وحدة رئيسية لهذا المستخدم.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    } else {
                        Text("صلاحيات شاشة المخزن – المخزون الفعلي", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("إظهار أيقونة النقل إلى المستبعدات", current.canExcludeSerialUnits, enabled = canChange(managerGrant?.canExcludeSerialUnits ?: true)) { enabled -> update { it.copy(canExcludeSerialUnits = enabled) } }
                        PermissionSwitchRow("تعديل بيانات الأصناف", current.canEditInventory, enabled = canChange(managerGrant?.canEditInventory ?: true)) { enabled -> update { it.copy(canEditInventory = enabled) } }
                        PermissionSwitchRow("إضافة صنف إلى الجدول", current.canAddItem, enabled = canChange(managerGrant?.canAddItem ?: true)) { enabled -> update { it.copy(canAddItem = enabled) } }
                        PermissionSwitchRow("إظهار أيقونة حذف الصنف", current.canDeleteItem, enabled = canChange(managerGrant?.canDeleteItem ?: true)) { enabled -> update { it.copy(canDeleteItem = enabled) } }
                        Text("صلاحيات تقارير المخزن", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow("تقارير هذا المخزن", current.canReports, enabled = canChange(managerGrant?.canReports ?: true)) { enabled -> update { it.copy(canReports = enabled) } }
                        Text("صلاحيات تبويبات الأصناف والعمليات", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        PermissionSwitchRow(
                            if (managerCategoryScope == null) {
                                "تقييد تبويبات الأصناف والعمليات على فئات محددة"
                            } else {
                                "تقييد تبويبات الأصناف والعمليات على الفئات التي سمح بها المالك"
                            },
                            current.restrictItemCategories,
                            enabled = allowPermissionChanges &&
                                (managerCategoryScope == null || !current.restrictItemCategories)
                        ) { enabled ->
                            update { it.copy(restrictItemCategories = enabled) }
                        }
                        if (current.restrictItemCategories) {
                            Text(
                                if (managerCategoryScope == null) "الفئات المسموح بعرض أصنافها وحركاتها"
                                else "الفئات المسموح لهذا المستخدم بعرض أصنافها وحركاتها",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(categoryOptions) { category ->
                                    FilterChip(
                                        enabled = allowPermissionChanges,
                                        selected = current.visibleItemCategories.any {
                                            permissionCategoryKey(it) == permissionCategoryKey(category)
                                        },
                                        onClick = {
                                            update {
                                                val next = if (it.visibleItemCategories.any { value ->
                                                    permissionCategoryKey(value) == permissionCategoryKey(category)
                                                }) {
                                                    it.visibleItemCategories.filterNot { value ->
                                                        permissionCategoryKey(value) == permissionCategoryKey(category)
                                                    }
                                                } else {
                                                    it.visibleItemCategories + category
                                                }
                                                it.copy(restrictItemCategories = true, visibleItemCategories = next)
                                            }
                                        },
                                        label = { Text(category, fontSize = 11.sp, maxLines = 1) }
                                    )
                                }
                            }
                            if (current.visibleItemCategories.isEmpty()) {
                                Text("لم تُحدد فئات؛ لن تظهر أصناف أو حركات لهذا المخزن.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun permissionCategoryKey(value: String): String =
    value.trim().replace("ـ", "").lowercase(Locale.ROOT)

@Composable
private fun PermissionSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall)
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun CreateSubDeviceDialog(
    warehouses: List<Warehouse>,
    itemCategories: List<String>,
    personnelMainUnits: List<String>,
    existingDeviceNames: List<String>,
    initialName: String = "",
    isSaving: Boolean = false,
    permissionEditingEnabled: Boolean = true,
    onDismiss: () -> Unit,
    onCreate: (String, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, List<WarehousePermission>, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var canAdd by remember { mutableStateOf(false) }
    var canImportItemUnits by remember { mutableStateOf(false) }
    var canInward by remember { mutableStateOf(false) }
    var canDisburse by remember { mutableStateOf(false) }
    var canEditCatalogItems by remember { mutableStateOf(false) }
    var canDeleteItem by remember { mutableStateOf(false) }
    var canEditIssue by remember { mutableStateOf(false) }
    var canDeleteIssue by remember { mutableStateOf(false) }
    var canEditSupply by remember { mutableStateOf(false) }
    var canDeleteSupply by remember { mutableStateOf(false) }
    var canEditGeneral by remember { mutableStateOf(false) }
    var canManageUnitsAndCategories by remember { mutableStateOf(false) }
    var canBackup by remember { mutableStateOf(false) }
    var allWarehouses by remember { mutableStateOf(false) }
    var grants by remember { mutableStateOf(emptyList<WarehousePermission>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إضافة جهاز فرعي جديد", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val duplicateName = name.trim().isNotBlank() && existingDeviceNames.any { it.trim().equals(name.trim(), ignoreCase = true) }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("اسم الجهاز / الموظف") }, modifier = Modifier.fillMaxWidth().testTag("new_sub_device_name_input"), singleLine = true, isError = duplicateName)
                if (duplicateName) Text("هذا الاسم مستخدم لجهاز مسجل مسبقاً. اختر اسماً مختلفاً.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                Text("الصلاحيات العامة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                PermissionSwitchRow("إضافة صنف جديد إلى دليل الأصناف", canAdd, enabled = permissionEditingEnabled) { canAdd = it }
                PermissionSwitchRow("استيراد وحدات الأصناف من Excel", canImportItemUnits, enabled = permissionEditingEnabled) { canImportItemUnits = it }
                PermissionSwitchRow("تعديل بيانات الأصناف داخل الدليل", canEditCatalogItems, enabled = permissionEditingEnabled) { canEditCatalogItems = it }
                PermissionSwitchRow("إدارة وحدات القياس والتصنيفات (إضافة وتعديل وحذف)", canManageUnitsAndCategories, enabled = permissionEditingEnabled) { canManageUnitsAndCategories = it }
                PermissionSwitchRow("تعديل وحذف البيانات العامة الأخرى (الموردون والجهات)", canEditGeneral, enabled = permissionEditingEnabled) { canEditGeneral = it }
                Text("صلاحيات المخزون والأصناف داخل المخازن", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                PermissionSwitchRow("حذف صنف من شاشة الأصناف (الدليل)", canDeleteItem, enabled = permissionEditingEnabled) { canDeleteItem = it }
                PermissionSwitchRow("النسخ الاحتياطي المحلي والسحابي وتصدير JSON", canBackup, enabled = permissionEditingEnabled) { canBackup = it }
                WarehousePermissionsEditor(
                    warehouses = warehouses,
                    itemCategories = itemCategories,
                    personnelMainUnits = personnelMainUnits,
                    allWarehouses = allWarehouses,
                    grants = grants,
                    onAllWarehousesChange = { allWarehouses = it },
                    onGrantsChange = { grants = it },
                    allowPermissionChanges = permissionEditingEnabled
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onCreate(name, canAdd, canInward, canDisburse, canEditGeneral, canBackup, allWarehouses, grants, canDeleteItem, false, false, false, false, canEditCatalogItems, canManageUnitsAndCategories, canImportItemUnits)
                },
                enabled = permissionEditingEnabled && !isSaving && name.trim().isNotBlank() &&
                    !existingDeviceNames.any { it.trim().equals(name.trim(), ignoreCase = true) },
                modifier = Modifier.testTag("confirm_create_sub_device_btn")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("جارٍ اعتماد الحساب وحفظ الصلاحيات...")
                } else {
                    Text("اعتماد الحساب وحفظ الصلاحيات")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
private fun CredentialLine(label: String, value: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("SmartInventoryPairing", text))
}
