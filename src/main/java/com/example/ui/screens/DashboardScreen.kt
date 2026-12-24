package com.example.ui.screens

import android.content.Context
import android.graphics.Paint as PdfPaint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.widget.Toast
import com.example.util.makeCenteredToast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.dao.VoucherWithItems
import com.example.data.model.OperationAuditLog
import com.example.data.cloud.LinkedSubDevice
import com.example.data.cloud.DevicePermissions
import com.example.data.cloud.SecurityDashboardSnapshot
import com.example.data.model.VoucherType
import com.example.data.model.Item
import com.example.data.model.Warehouse
import com.example.data.model.PersonnelRecord
import com.example.data.model.PersonnelLookupOption
import com.example.data.model.PERSONNEL_WAREHOUSE_NAME
import com.example.data.model.WarehouseItemSerialSummary
import com.example.data.model.WarehouseStockSummary
import com.example.data.repository.StockSnapshot
import com.example.util.ArabicErrorFormatter
import com.example.util.calculatePersonnelOutsideRates
import com.example.util.calculatePersonnelOutsideTotal
import com.example.util.parsePersonnelOutsideLimits
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningOrange
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun selectPersonnelWarehouse(
    warehouses: List<Warehouse>,
    personnelRecords: List<PersonnelRecord>,
    personnelLookupOptions: List<PersonnelLookupOption>
): Warehouse? {
    return warehouses
        .asSequence()
        .filter { it.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true) }
        .maxWithOrNull(
            compareBy<Warehouse>(
                { warehouse -> personnelRecords.count { it.warehouseId == warehouse.id } },
                { warehouse -> personnelLookupOptions.count { it.warehouseId == warehouse.id } },
                { it.createdAt },
                { it.id }
            )
        )
}

@Composable
fun DashboardScreen(
    snapshot: StockSnapshot?,
    operationAuditLogs: List<OperationAuditLog> = emptyList(),
    personnelRecords: List<PersonnelRecord> = emptyList(),
    personnelLookupOptions: List<PersonnelLookupOption> = emptyList(),
    canSavePersonnelReports: Boolean,
    onAuthorizePersonnelReportExport: (Long, () -> Unit) -> Unit,
    linkedSubDevices: List<LinkedSubDevice> = emptyList(),
    isMainDevice: Boolean = true,
    devicePermissions: DevicePermissions = DevicePermissions(isMainDevice = true),
    currentDeviceName: String = "",
    isCloudConnected: Boolean = false,
    isSyncing: Boolean = false,
    isOperationInProgress: Boolean = false,
    lastSyncError: String? = null,
    lastSyncAt: Long = 0L,
    securityDashboard: SecurityDashboardSnapshot? = null,
    securityDashboardLoading: Boolean = false,
    securityDashboardError: String? = null,
    lastCloudBackupAt: Long = 0L,
    lastCloudBackupName: String = "",
    autoBackupNeedsConsent: Boolean = false,
    isResolvingSecurityIssues: Boolean = false,
    onRefreshSecurityDashboard: () -> Unit = {},
    onResolveSecurityIssues: () -> Unit = {},
    onNavigateToAuditLog: () -> Unit = {},
    onNavigateToTransactions: () -> Unit,
    onNavigateToInward: () -> Unit,
    onNavigateToWarehouses: () -> Unit,
    onNavigateToItems: () -> Unit,
    warehouseItemSerialSummaries: Flow<List<WarehouseItemSerialSummary>> = emptyFlow()
) {
    if (snapshot == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text("جاري تحميل بيانات المخازن...", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    // Subscribe to compact SQL aggregates only while the dashboard is visible.
    val serialSummaries by warehouseItemSerialSummaries.collectAsState(initial = emptyList())

    var selectedWarehouseFilterId by remember(snapshot.warehouses) {
        mutableLongStateOf(snapshot.warehouses.firstOrNull()?.id ?: 0L)
    }
    var selectedComparisonTab by remember { mutableStateOf(0) }

    val personnelWarehouseId = remember(snapshot.warehouses, personnelRecords, personnelLookupOptions) {
        selectPersonnelWarehouse(snapshot.warehouses, personnelRecords, personnelLookupOptions)?.id
    }
    val personnelWarehouseGrant = remember(devicePermissions, personnelWarehouseId) {
        devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == personnelWarehouseId }
    }
    val canViewPersonnelWarehouse = isMainDevice || devicePermissions.isMainDevice ||
        (devicePermissions.canViewAllWarehouses && devicePermissions.warehousePermissions.isEmpty()) ||
        personnelWarehouseGrant?.canView == true
    val restrictPersonnelMainUnits = canViewPersonnelWarehouse && !isMainDevice &&
        !devicePermissions.isMainDevice && personnelWarehouseGrant?.restrictPersonnelMainUnits == true
    val allowedPersonnelMainUnits = remember(personnelWarehouseGrant, restrictPersonnelMainUnits) {
        if (restrictPersonnelMainUnits) personnelWarehouseGrant?.visiblePersonnelMainUnits.orEmpty().toSet()
        else emptySet()
    }
    val visiblePersonnelRecords = remember(
        personnelRecords, personnelWarehouseId, allowedPersonnelMainUnits,
        restrictPersonnelMainUnits, canViewPersonnelWarehouse
    ) {
        if (!canViewPersonnelWarehouse) emptyList() else personnelRecords.filter { record ->
            record.warehouseId == personnelWarehouseId &&
                (!restrictPersonnelMainUnits || record.mainUnit in allowedPersonnelMainUnits)
        }
    }
    val visiblePersonnelLookupOptions = remember(
        personnelLookupOptions, personnelWarehouseId, visiblePersonnelRecords,
        allowedPersonnelMainUnits, restrictPersonnelMainUnits, canViewPersonnelWarehouse
    ) {
        if (!canViewPersonnelWarehouse) emptyList() else {
            val warehouseOptions = personnelLookupOptions.filter { it.warehouseId == personnelWarehouseId }
            if (!restrictPersonnelMainUnits) warehouseOptions else {
                val visibleSubUnits = visiblePersonnelRecords.map { it.subUnit }.filter { it.isNotBlank() }.toSet()
                val visibleStatuses = visiblePersonnelRecords.map { it.personStatus }.filter { it.isNotBlank() }.toSet()
                val visibleRanks = visiblePersonnelRecords.map { it.rank }.filter { it.isNotBlank() }.toSet()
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

    val dashboardCategoryAccess = remember(
        snapshot.warehouses, snapshot.items, snapshot.warehouseItemStocks, devicePermissions, isMainDevice
    ) {
        val grants = devicePermissions.warehousePermissions.filter { it.canView }.associateBy { it.warehouseId }
        val globalAccess = isMainDevice || devicePermissions.isMainDevice ||
            (devicePermissions.canViewAllWarehouses && devicePermissions.warehousePermissions.isEmpty())
        val allowedWarehouseIds = if (globalAccess) {
            snapshot.warehouses.map { it.id }.toSet()
        } else {
            grants.keys
        }
        val categoryByItemId = snapshot.items.associate { it.id to it.category.ifBlank { "عام" } }
        val allowedPairs = snapshot.warehouseItemStocks.asSequence()
            .filter { it.warehouseId in allowedWarehouseIds }
            .filter { stock ->
                if (globalAccess) true
                else {
                    val grant = grants[stock.warehouseId]
                    grant != null && (!grant.restrictItemCategories ||
                        (categoryByItemId[stock.itemId] ?: stock.category.ifBlank { "عام" }) in grant.visibleItemCategories)
                }
            }
            .map { it.warehouseId to it.itemId }
            .toSet()
        allowedWarehouseIds to allowedPairs
    }
    val dashboardVisibleWarehouseIds = dashboardCategoryAccess.first
    val dashboardVisibleWarehouseItemPairs = dashboardCategoryAccess.second

    val dashboardAmmunitionItemIds = remember(snapshot.items) {
        snapshot.items.asSequence()
            .filter { it.category.trim().replace("ـ", "").contains("ذخائر", ignoreCase = true) }
            .map { it.id }
            .toSet()
    }
    val dashboardItemCount = remember(snapshot.items, dashboardAmmunitionItemIds) {
        snapshot.items.count { it.id !in dashboardAmmunitionItemIds }
    }
    // The main available-quantity KPI must exclude ammunition completely.
    // Permission-scoped warehouse/item pairs also prevent counting hidden stock.
    val dashboardAvailableQuantity = remember(
        snapshot.warehouseItemStocks,
        dashboardVisibleWarehouseItemPairs,
        dashboardAmmunitionItemIds
    ) {
        snapshot.warehouseItemStocks.asSequence()
            .filter { (it.warehouseId to it.itemId) in dashboardVisibleWarehouseItemPairs }
            .filterNot { it.itemId in dashboardAmmunitionItemIds }
            .sumOf { it.currentStock }
    }
    // Ammunition is displayed separately from its active unit rows, never from stock balance.
    val dashboardAmmunitionBalance = remember(
        serialSummaries,
        dashboardVisibleWarehouseItemPairs,
        dashboardAmmunitionItemIds
    ) {
        serialSummaries.asSequence()
            .filter { (it.warehouseId to it.itemId) in dashboardVisibleWarehouseItemPairs }
            .filter { it.itemId in dashboardAmmunitionItemIds && !it.isExcluded }
            .sumOf { it.totalCount }
    }

    val entryAnim = remember { Animatable(0f) }
    LaunchedEffect(
        dashboardItemCount,
        snapshot.vouchers.size,
        dashboardAvailableQuantity
    ) {
        entryAnim.snapTo(0f)
        entryAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 950, easing = FastOutSlowInEasing)
        )
    }
    val animProgress = entryAnim.value

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("dashboard_screen_scroll"),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        // 1. Animated Hero Executive Overview Banner
        item {
            ExecutivePortfolioHero(
                snapshot = snapshot,
                itemCount = dashboardItemCount,
                animProgress = animProgress
            )
        }

        // 2. KPI Top Summary Grid
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                KpiCard(
                    title = "إجمالي الأصناف",
                    value = "${(dashboardItemCount * animProgress).toInt()} صنف",
                    icon = Icons.Default.Category,
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = onNavigateToItems,
                    modifier = Modifier.weight(1f)
                )
                KpiCard(
                    title = "الكمية المتاحة",
                    value = "%.0f وحدة".format(dashboardAvailableQuantity * animProgress),
                    icon = Icons.Default.Inventory2,
                    tint = SuccessGreen,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                KpiCard(
                    title = "المخازن النشطة",
                    value = "${snapshot.warehouses.size} مخازن",
                    icon = Icons.Default.Warehouse,
                    tint = MaterialTheme.colorScheme.secondary,
                    onClick = onNavigateToWarehouses,
                    modifier = Modifier.weight(1f)
                )
                KpiCard(
                    title = "رصيد الذخائر",
                    value = "$dashboardAmmunitionBalance وحدة",
                    icon = Icons.Default.Inventory2,
                    tint = WarningOrange,
                    onClick = onNavigateToWarehouses,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 3. Animated Voucher Movement Donut Chart (تقرير رسومي متحرك لحركة السندات)
        item {
            AnimatedVoucherMovementDonutCard(
                snapshot = snapshot,
                animProgress = animProgress,
                onNavigateToTransactions = onNavigateToTransactions
            )
        }

        // 4. Animated Stock Health Multi-Segment Chart & Alert Card
        item {
            AnimatedStockHealthCard(
                snapshot = snapshot,
                animProgress = animProgress,
                onNavigateToInward = onNavigateToInward
            )
        }

        if (canViewPersonnelWarehouse && (isMainDevice || devicePermissions.isMainDevice || personnelWarehouseGrant?.showPersonnelOutsideRateOnDashboard != false)) {
            item {
                PersonnelOutsideHealthCard(
                    snapshot = snapshot,
                    personnelRecords = visiblePersonnelRecords,
                    personnelLookupOptions = visiblePersonnelLookupOptions
                )
            }
        }

        // Daily activity follows the stock-health indicator for faster access.
        item {
            DailyUserActivityCard(
                logs = operationAuditLogs,
                linkedDevices = linkedSubDevices,
                isMainDevice = isMainDevice,
                currentDeviceName = currentDeviceName
            )
        }

        // 5. Separate comparison tabs: normal stock warehouses and personnel.
        item {
            Column {
                TabRow(selectedTabIndex = selectedComparisonTab) {
                    Tab(
                        selected = selectedComparisonTab == 0,
                        onClick = { selectedComparisonTab = 0 },
                        text = { Text("مقارنة المخازن") }
                    )
                    Tab(
                        selected = selectedComparisonTab == 1,
                        onClick = { selectedComparisonTab = 1 },
                        text = { Text("البشرية") }
                    )
                }
                if (selectedComparisonTab == 0) {
                    AnimatedWarehouseBarChartCard(
                        snapshot = snapshot,
                        serialSummaries = serialSummaries,
                        animProgress = animProgress,
                        visibleWarehouseIds = dashboardVisibleWarehouseIds,
                        visibleWarehouseItemPairs = dashboardVisibleWarehouseItemPairs,
                        onNavigateToWarehouses = onNavigateToWarehouses
                    )
                } else {
                    if (canViewPersonnelWarehouse) {
                        PersonnelComparisonCard(
                            snapshot = snapshot,
                            personnelRecords = visiblePersonnelRecords,
                            personnelLookupOptions = visiblePersonnelLookupOptions,
                            canSavePersonnelReports = canSavePersonnelReports,
                            showPersonnelStatus = isMainDevice || devicePermissions.isMainDevice || personnelWarehouseGrant?.showPersonnelStatusInCards != false,
                            showPersonnelArmedStatus = isMainDevice || devicePermissions.isMainDevice || personnelWarehouseGrant?.showPersonnelArmedStatusInCards != false,
                            showPersonnelOutsideRate = isMainDevice || devicePermissions.isMainDevice || personnelWarehouseGrant?.showPersonnelOutsideRateOnDashboard != false,
                            onAuthorizePersonnelReportExport = onAuthorizePersonnelReportExport,
                            onNavigateToWarehouses = onNavigateToWarehouses
                        )
                    } else {
                        Text(
                            "لا تملك صلاحية عرض مخزن البشرية.",
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }


        // 7. Recent Operations Feed
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "آخر الحركات والعمليات",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "عرض الكل",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { onNavigateToTransactions() }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (snapshot.vouchers.isEmpty()) {
                        Text(
                            text = "لا توجد عمليات مسجلة بعد",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val dateFormat = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            snapshot.vouchers.take(5).forEach { vWithItems ->
                                RecentOperationItem(vWithItems, dateFormat)
                            }
                        }
                    }
                }
            }
        }

    }
}

@Composable
private fun DailyUserActivityCard(
    logs: List<OperationAuditLog>,
    linkedDevices: List<LinkedSubDevice>,
    isMainDevice: Boolean,
    currentDeviceName: String
) {
    val visibleLogs = if (isMainDevice) logs else logs.filter { it.deviceName == currentDeviceName }
    var selectedActorName by remember(isMainDevice) { mutableStateOf<String?>(null) }
    val actorNames = remember(visibleLogs) { visibleLogs.map { it.actorName.trim() }.filter { it.isNotBlank() }.distinct().sorted() }
    LaunchedEffect(actorNames) { if (selectedActorName != null && selectedActorName !in actorNames) selectedActorName = null }
    val activityLogs = remember(visibleLogs, selectedActorName) {
        if (isMainDevice && selectedActorName != null) visibleLogs.filter { it.actorName.trim() == selectedActorName } else visibleLogs
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isMainDevice) {
        while (isMainDevice) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(5_000L)
        }
    }
    val registeredDevices = if (isMainDevice) linkedDevices.filter { it.isClaimed && !it.isKicked } else emptyList()
    val online = registeredDevices.filter { it.lastSeenAt > 0L && now - it.lastSeenAt < 40_000L }
    val dayFormat = remember { SimpleDateFormat("MM/dd", Locale.getDefault()) }
    val days = remember(activityLogs) {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
        calendar.set(java.util.Calendar.MINUTE, 0)
        calendar.set(java.util.Calendar.SECOND, 0)
        calendar.set(java.util.Calendar.MILLISECOND, 0)
        (6 downTo 0).map { offset ->
            val day = calendar.clone() as java.util.Calendar
            day.add(java.util.Calendar.DAY_OF_YEAR, -offset)
            val start = day.timeInMillis
            val end = start + 86_400_000L
            val dayLogs = activityLogs.filter { it.timestamp in start until end }
            Triple(dayFormat.format(java.util.Date(start)), dayLogs.size, dayLogs.map { it.actorName }.filter { it.isNotBlank() }.distinct().size)
        }
    }
    val maxCount = days.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(if (isMainDevice) "نشاط المستخدمين اليومي" else "نشاطي اليومي", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (isMainDevice) "عدد العمليات والمستخدمين النشطين خلال آخر 7 أيام" else "عدد عمليات هذا الجهاز فقط خلال آخر 7 أيام", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = RoundedCornerShape(12.dp), color = SuccessGreen.copy(alpha = 0.12f)) {
                    Text(
                        if (isMainDevice) "متصل الآن: ${online.size}" else "عمليات اليوم: ${days.lastOrNull()?.second ?: 0}",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        color = SuccessGreen, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            if (isMainDevice) {
                Text("عرض النشاط حسب المستخدم", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    item {
                        FilterChip(selected = selectedActorName == null, onClick = { selectedActorName = null },
                            label = { Text("جميع المستخدمين (${visibleLogs.size})", fontSize = 11.sp) })
                    }
                    items(actorNames) { actor ->
                        FilterChip(selected = selectedActorName == actor, onClick = { selectedActorName = if (selectedActorName == actor) null else actor },
                            label = { Text("$actor (${visibleLogs.count { it.actorName.trim() == actor }})", fontSize = 11.sp, maxLines = 1) })
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                days.forEach { (label, count, users) ->
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("$count", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Box(modifier = Modifier.fillMaxWidth().height(78.dp), contentAlignment = Alignment.BottomCenter) {
                            Box(modifier = Modifier.fillMaxWidth(0.72f).height((count.toFloat() / maxCount * 72f).coerceAtLeast(if (count > 0) 5f else 2f).dp).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)).background(MaterialTheme.colorScheme.primary))
                        }
                        Text(label, style = MaterialTheme.typography.labelSmall)
                        Text("$users", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (isMainDevice) {
                Text("نشاط واتصال الأجهزة الفرعية", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                if (registeredDevices.isEmpty()) {
                    Text("لا توجد أجهزة فرعية مرتبطة حالياً", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    registeredDevices.forEach { device ->
                        val deviceOnline = device.lastSeenAt > 0L && now - device.lastSeenAt < 40_000L
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(device.deviceName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "آخر ظهور: ${formatDeviceLastSeen(device.lastSeenAt, now)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                if (deviceOnline) "متصل الآن" else "غير متصل",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (deviceOnline) SuccessGreen else WarningOrange,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MainSecurityStabilityCard(
    logs: List<OperationAuditLog>,
    linkedDevices: List<LinkedSubDevice>,
    isCloudConnected: Boolean,
    isSyncing: Boolean,
    isOperationInProgress: Boolean,
    lastSyncError: String?,
    lastSyncAt: Long,
    securityDashboard: SecurityDashboardSnapshot?,
    securityDashboardLoading: Boolean,
    securityDashboardError: String?,
    lastCloudBackupAt: Long,
    lastCloudBackupName: String,
    autoBackupNeedsConsent: Boolean,
    isResolvingSecurityIssues: Boolean,
    onRefreshSecurityDashboard: () -> Unit,
    onResolveSecurityIssues: () -> Unit,
    onOpenAuditLog: () -> Unit
) {
    var selectedMetricInfo by remember { mutableStateOf<StabilityMetricInfo?>(null) }
    val now = System.currentTimeMillis()
    val last24Hours = now - 24L * 60L * 60L * 1000L
    val recentLogs = logs
        .filter { it.timestamp in last24Hours..now }
        .sortedByDescending { it.timestamp }
    val activeDevices = linkedDevices.filter { it.isClaimed && !it.isKicked }
    val onlineDevices = activeDevices.count {
        it.lastSeenAt > 0L && now - it.lastSeenAt < 40_000L
    }
    val suspendedDevices = linkedDevices.count { it.isKicked }
    val securityIssues = (securityDashboard?.criticalEvents ?: 0) + (securityDashboard?.highEvents ?: 0)
    val syncProblem = !isCloudConnected || !lastSyncError.isNullOrBlank()
    val statusColor = when {
        syncProblem || (securityDashboard?.criticalEvents ?: 0) > 0 -> DangerRed
        securityIssues > 0 || (securityDashboard?.warningEvents ?: 0) > 0 -> WarningOrange
        securityDashboard != null -> SuccessGreen
        else -> InfoBlue
    }
    val statusLabel = when {
        syncProblem -> "تحتاج مراجعة"
        (securityDashboard?.criticalEvents ?: 0) > 0 -> "تنبيه أمني مهم"
        securityIssues > 0 -> "أحداث تتطلب فحصاً"
        securityDashboard != null -> "المراقبة تعمل"
        else -> "بانتظار البيانات"
    }
    val pulse = rememberInfiniteTransition(label = "security_status_pulse")
    val pulseScale by pulse.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "security_status_pulse_scale"
    )
    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }
    val latestEvents = securityDashboard?.recentEvents.orEmpty()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_security_stability_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .scale(pulseScale)
                            .clip(CircleShape)
                            .background(statusColor.copy(alpha = 0.16f))
                    )
                    Box(
                        modifier = Modifier
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "مركز الأمان واستقرار التطبيق",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        "مراقبة خاصة بالجهاز الرئيسي • آخر ٢٤ ساعة",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = statusColor.copy(alpha = 0.13f)
                ) {
                    Text(
                        statusLabel,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                        color = statusColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecurityMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "أحداث مرصودة",
                    value = securityDashboard?.totalEvents?.toString() ?: "—",
                    color = InfoBlue,
                    onClick = {
                        selectedMetricInfo = StabilityMetricInfo(
                            "أحداث مرصودة",
                            securityDashboard?.totalEvents?.toString() ?: "—",
                            "إجمالي الأحداث التي سجلها التطبيق خلال الفترة المعروضة، مثل تغييرات الصلاحيات، رفض الوصول، أخطاء التطبيق وأحداث المزامنة.",
                            "قد تكون أحداثاً طبيعية أو تنبيهات تحتاج مراجعة. افتح قائمة آخر الأحداث لمعرفة نوع الحدث والجهاز والوقت.",
                            "يمكن للإصلاح العام تحديث المؤشرات وإعادة محاولة المزامنة، لكن تحديد نوع الحدث ومعالجة سببه يحتاج فتح الحدث نفسه ومراجعته.",
                            canAutoFix = false
                        )
                    }
                )
                SecurityMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "حرجة",
                    value = securityDashboard?.criticalEvents?.toString() ?: "—",
                    color = DangerRed,
                    onClick = {
                        selectedMetricInfo = StabilityMetricInfo(
                            "حالات حرجة",
                            securityDashboard?.criticalEvents?.toString() ?: "—",
                            "أحداث عالية الأثر قد تشير إلى مشكلة أمنية أو خطأ يؤثر في سلامة التشغيل.",
                            "راجع تفاصيل الحدث والجهاز والوقت. لا توقف جهازاً أو تلغِ صلاحية تلقائياً قبل التأكد من أن النشاط غير مصرح به.",
                            "راجع هوية الجهاز والوقت ونوع الحدث. لا يغيّر الإصلاح التلقائي صلاحيات المستخدمين ولا يوقف الأجهزة؛ اتخذ الإجراء بعد التحقق من سجل الحدث.",
                            canAutoFix = false
                        )
                    }
                )
                SecurityMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "تحذيرات",
                    value = securityDashboard?.warningEvents?.toString() ?: "—",
                    color = WarningOrange,
                    onClick = {
                        selectedMetricInfo = StabilityMetricInfo(
                            "تحذيرات",
                            securityDashboard?.warningEvents?.toString() ?: "—",
                            "أحداث لا تعني دائماً وجود عطل؛ قد تكون محاولة عملية بصلاحية غير متاحة أو اتصالاً مؤقتاً.",
                            "افحص اسم الجهاز والعملية والصلاحيات. إذا كان الرفض متوقعاً فلا حاجة لتغيير الصلاحيات.",
                            "تحقق من أن العملية تتوافق مع الصلاحيات الممنوحة. لا يوسع الإصلاح التلقائي الصلاحيات ولا يلغي رفض الوصول؛ اطلب من الرئيسي تعديل الإذن عند الحاجة.",
                            canAutoFix = false
                        )
                    }
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecurityMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "انهيارات",
                    value = securityDashboard?.appCrashes?.toString() ?: "—",
                    color = DangerRed,
                    onClick = {
                        selectedMetricInfo = StabilityMetricInfo(
                            "انهيارات التطبيق",
                            securityDashboard?.appCrashes?.toString() ?: "—",
                            "عدد مرات إغلاق التطبيق بسبب خطأ غير معالج أو انهيار في التطبيق أو إحدى المكتبات.",
                            "حدّث التطبيق، وأعد تشغيل الجهاز، ثم راجع تقرير الانهيار في أداة تتبع الأعطال. لا تمسح بيانات التطبيق قبل وجود نسخة احتياطية.",
                            "لا يمكن إصلاح انهيار حدث في الماضي أو محو أثره تلقائياً. يمكن فقط إرسال سجل الحدث المعلق وتحديث المزامنة.",
                            canAutoFix = false
                        )
                    }
                )
                SecurityMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "توقف مفاجئ",
                    value = securityDashboard?.appAnrs?.toString() ?: "—",
                    color = WarningOrange,
                    onClick = {
                        selectedMetricInfo = StabilityMetricInfo(
                            "توقف التطبيق عن الاستجابة",
                            securityDashboard?.appAnrs?.toString() ?: "—",
                            "عدد حالات توقف التطبيق عن الاستجابة (ANR)، عندما لا يستجيب التطبيق خلال المهلة التي يراقبها Android.",
                            "أغلق التطبيقات الثقيلة، حدّث التطبيق، وأرسل تقرير المشكلة. لا تحذف قاعدة البيانات المحلية بسبب هذا المؤشر.",
                            "لا يمكن تغيير سجل توقف سابق. يمكن فحص الاتصال وإرسال الحدث المعلق وإعادة مزامنة البيانات.",
                            canAutoFix = false
                        )
                    }
                )
                SecurityMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "فشل المزامنة",
                    value = securityDashboard?.syncFailures?.toString() ?: "—",
                    color = InfoBlue,
                    onClick = {
                        selectedMetricInfo = StabilityMetricInfo(
                            "فشل المزامنة",
                            securityDashboard?.syncFailures?.toString() ?: "—",
                            "عدد محاولات المزامنة التي لم تكتمل خلال الفترة المعروضة.",
                            "قد يكون السبب انقطاع الإنترنت، أو انتهاء جلسة الدخول، أو رفض الصلاحيات، أو تأخر الخادم. تأكد من الاتصال ثم تحقق من بقاء البيانات المحلية.",
                            "سيحاول الإصلاح الآمن إرسال الأحداث المعلقة وتشغيل المزامنة السحابية. لا يحذف عمليات أو أرصدة محلية."
                        )
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "استقرار الاتصال والأجهزة",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (isCloudConnected) "الخدمة السحابية متصلة" else "الخدمة السحابية غير متصلة",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCloudConnected) SuccessGreen else DangerRed
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "$onlineDevices / ${activeDevices.size} أجهزة متصلة",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "$suspendedDevices جهاز موقوف",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (suspendedDevices == 0) MaterialTheme.colorScheme.onSurfaceVariant else WarningOrange
                    )
                }
            }
            StabilityMetricRow(
                label = "حالة المزامنة",
                value = when {
                    isSyncing || isOperationInProgress -> "جارٍ التنفيذ"
                    !lastSyncError.isNullOrBlank() -> "يوجد خطأ"
                    else -> "لا توجد مزامنة جارية"
                },
                color = when {
                    isSyncing || isOperationInProgress -> InfoBlue
                    !lastSyncError.isNullOrBlank() -> DangerRed
                    else -> SuccessGreen
                }
            )
            StabilityMetricRow(
                label = "فشل تسجيل الدخول الملتقط من التطبيق",
                value = securityDashboard?.authSessionFailures?.toString() ?: "—",
                color = if ((securityDashboard?.authSessionFailures ?: 0) > 0) WarningOrange else SuccessGreen
            )
            StabilityMetricRow(
                label = "رفض الوصول أو الصلاحية من التطبيق",
                value = securityDashboard?.permissionDenials?.toString() ?: "—",
                color = if ((securityDashboard?.permissionDenials ?: 0) > 0) WarningOrange else SuccessGreen
            )
            StabilityMetricRow(
                label = "آخر مزامنة مسجلة",
                value = if (lastSyncAt > 0L) dateFormat.format(Date(lastSyncAt)) else "غير متوفر",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StabilityMetricRow(
                label = "آخر نسخة احتياطية على Google Drive",
                value = if (lastCloudBackupAt > 0L) {
                    dateFormat.format(Date(lastCloudBackupAt)) +
                        if (lastCloudBackupName.isNotBlank()) " • " + lastCloudBackupName else ""
                } else {
                    "لم يتم إنشاء نسخة بعد"
                },
                color = if (lastCloudBackupAt > 0L) SuccessGreen else WarningOrange
            )
            StabilityMetricRow(
                label = "جدولة Google Drive",
                value = "تلقائي كل ٢٤ ساعة • الاحتفاظ بآخر ٥ نسخ",
                color = MaterialTheme.colorScheme.primary
            )

            if (securityDashboardLoading) {
                androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (!securityDashboardError.isNullOrBlank()) {
                Text(
                    ArabicErrorFormatter.translate(securityDashboardError),
                    color = DangerRed,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (!lastSyncError.isNullOrBlank()) {
                Text(
                    "خطأ مزامنة: " + ArabicErrorFormatter.translate(lastSyncError),
                    color = DangerRed,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Text(
                "حركة الأحداث خلال آخر ٢٤ ساعة",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            AnimatedSecurityHourlyChart(values = securityDashboard?.hourlyCounts.orEmpty())

            if (latestEvents.isNotEmpty()) {
                Text(
                    "آخر أحداث الأمان والصحة",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                latestEvents.take(5).forEach { event ->
                    val eventColor = when (event.severity.uppercase()) {
                        "CRITICAL", "HIGH" -> DangerRed
                        "WARNING", "ERROR" -> WarningOrange
                        else -> InfoBlue
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                selectedMetricInfo = explainSecurityEvent(
                                    eventType = event.eventType,
                                    summary = event.summary,
                                    severity = event.severity,
                                    occurredAt = event.occurredAt
                                )
                            }
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(eventColor)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                event.summary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${event.eventType} • ${event.occurredAt.replace("T", " ").take(16)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            event.severity,
                            style = MaterialTheme.typography.labelSmall,
                            color = eventColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else if (securityDashboard != null) {
                Text(
                    "لا توجد أحداث تطبيق أو تغييرات صلاحيات مسجلة في هذه الفترة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    "لم تصل بيانات المراقبة بعد. تحقق من الاتصال ثم حدّث اللوحة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (autoBackupNeedsConsent) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = WarningOrange.copy(alpha = 0.12f)
                ) {
                    Text(
                        "يلزم فتح إعدادات النسخ السحابي ومنح Google إذن مساحة التطبيق الخاصة ليعمل النسخ التلقائي.",
                        modifier = Modifier.padding(10.dp),
                        color = WarningOrange,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else if (lastCloudBackupAt <= 0L) {
                Text(
                    "لم تُرفع نسخة إلى Google Drive بعد. اربط حساب Google وامنح إذن Drive مرة واحدة لبدء النسخ اليومي.",
                    style = MaterialTheme.typography.labelSmall,
                    color = WarningOrange
                )
            }

            SecurityRecommendations(
                dashboard = securityDashboard,
                isCloudConnected = isCloudConnected,
                autoBackupNeedsConsent = autoBackupNeedsConsent
            )

            Button(
                onClick = onResolveSecurityIssues,
                enabled = !isResolvingSecurityIssues && !securityDashboardLoading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isResolvingSecurityIssues) "جارٍ فحص الإشكاليات ومحاولة إصلاحها..." else "حل الإشكاليات تلقائياً")
            }
            Text(
                "سيتم فحص الاتصال، وإرسال الأحداث المعلقة، وتشغيل المزامنة السحابية وتحديث المؤشرات. لا يحذف هذا الإجراء أرصدة أو عمليات، ولا يمحو سجلات الانهيارات السابقة.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRefreshSecurityDashboard,
                    enabled = !securityDashboardLoading,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (securityDashboardLoading) "جارٍ التحديث" else "تحديث المؤشرات")
                }
                Button(
                    onClick = onOpenAuditLog,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("سجل العمليات")
                }
            }
        }
    }

    selectedMetricInfo?.let { info ->
        AlertDialog(
            onDismissRequest = { selectedMetricInfo = null },
            title = { Text(info.title, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("العدد الحالي: ${info.count}", fontWeight = FontWeight.Bold)
                    Text("ما معنى المؤشر؟", fontWeight = FontWeight.Bold)
                    Text(info.meaning, style = MaterialTheme.typography.bodySmall)
                    Text("الأسباب المحتملة:", fontWeight = FontWeight.Bold)
                    Text(info.causes, style = MaterialTheme.typography.bodySmall)
                    Text("طريقة المعالجة:", fontWeight = FontWeight.Bold)
                    Text(info.resolution, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedMetricInfo = null }) { Text("إغلاق") }
            },
            dismissButton = {
                if (info.canAutoFix) {
                    TextButton(
                        onClick = {
                            selectedMetricInfo = null
                            onResolveSecurityIssues()
                        },
                        enabled = !isResolvingSecurityIssues
                    ) { Text("محاولة الإصلاح الآمن") }
                }
            }
        )
    }
}

private data class StabilityMetricInfo(
    val title: String,
    val count: String,
    val meaning: String,
    val causes: String,
    val resolution: String,
    val canAutoFix: Boolean = true
)

private fun explainSecurityEvent(
    eventType: String,
    summary: String,
    severity: String,
    occurredAt: String
): StabilityMetricInfo {
    val details = when (eventType.uppercase()) {
        "APP_CRASH", "NATIVE_CRASH" -> Triple(
            "هذا الحدث يعني أن Android أغلق التطبيق بسبب استثناء غير معالج أو انهيار في التطبيق أو مكتبة أصلية.",
            "قد ينتج عن خطأ برمجي أو نقص ذاكرة أو تعارض في مكتبة أو مشكلة خاصة بإصدار Android.",
            "حدّث التطبيق إلى أحدث نسخة، ثم أرسل تفاصيل الحدث للمطور. لا تمسح بيانات التطبيق ولا تحذف قاعدة البيانات المحلية قبل التأكد من وجود نسخة احتياطية."
        ) to false
        "APP_ANR" -> Triple(
            "توقف التطبيق عن الاستجابة (ANR)، أي أن واجهة التطبيق لم تستجب خلال المهلة التي يراقبها Android.",
            "قد تكون عملية ثقيلة على الواجهة أو انتظار شبكة أو قاعدة بيانات أو معالجة طويلة.",
            "أغلق التطبيق وافتحه مجدداً، وتأكد من استخدام أحدث نسخة. يلزم تحليل تقرير ANR لإصلاح السبب البرمجي؛ لا يمكن محو الحادث السابق تلقائياً."
        ) to false
        "SYNC_FAILURE" -> Triple(
            "فشلت محاولة إرسال أو استقبال تغييرات المخزون عبر الخدمة السحابية.",
            "انقطاع الإنترنت أو DNS، انتهاء جلسة الدخول، رفض صلاحية، أو تأخر الخادم.",
            "اضغط «محاولة الإصلاح الآمن» لإرسال الأحداث المعلقة وإعادة المزامنة. احتفظ بالبيانات المحلية ولا تحذف العمليات قبل التأكد من وصولها للطرف الآخر."
        ) to true
        "AUTH_SESSION_FAILURE" -> Triple(
            "فشلت مرحلة من مراحل تسجيل الدخول أو استعادة جلسة الحساب.",
            "قد تكون جلسة Google منتهية أو الاتصال غير مستقر أو الحساب لم يمنح الإذن المطلوب.",
            "تحقق من اتصال الإنترنت ثم سجّل الدخول مجدداً بحساب Google الصحيح. لا تشارك رموز التحقق أو كلمات المرور."
        ) to false
        "PERMISSION_DENIED" -> Triple(
            "رفض التطبيق أو الخادم تنفيذ عملية لأن الجهاز لا يملك الصلاحية المطلوبة.",
            "قد تكون صلاحية المخزن غير ممنوحة أو أن المستخدم يحاول تنفيذ إجراء مخصص للجهاز الرئيسي.",
            "راجع صلاحيات الجهاز والمخزن من حساب المستخدم الرئيسي. لا توسع الصلاحيات تلقائياً قبل التأكد من هوية الجهاز والعملية."
        ) to false
        "CLIENT_EXCEPTION" -> Triple(
            "سجّل التطبيق استثناءً أثناء تنفيذ عملية. هذا لا يعني بالضرورة أن التطبيق انهار.",
            "قد يكون خطأ إدخال أو اتصال أو حالة غير متوقعة في الشاشة أو قاعدة البيانات.",
            "أعد المحاولة بعد التأكد من الاتصال. إذا تكرر الحدث، أرسل نوع الحدث ووقته للمطور حتى يمكن تحديد موضع الخطأ."
        ) to false
        "DEVICE_REVOKED", "MEMBER_DEACTIVATED" -> Triple(
            "تم إيقاف جهاز أو تعطيل عضوية مستخدم في مساحة العمل.",
            "قد يكون ذلك إجراءً مقصوداً من المستخدم الرئيسي أو تغييراً يحتاج إلى مراجعة.",
            "راجع شاشة الأجهزة والعضويات. أعد تفعيل الجهاز أو العضوية فقط إذا تأكدت من أن الطلب صحيح."
        ) to false
        "DEVICE_RESTORED", "MEMBER_REACTIVATED" -> Triple(
            "تمت إعادة تفعيل جهاز أو عضوية مستخدم.",
            "هذا سجل تغيّر إداري ناجح وليس عطلاً بحد ذاته.",
            "تحقق من أن إعادة التفعيل تمت بواسطة المستخدم الرئيسي وأن الصلاحيات الحالية مناسبة."
        ) to false
        "MEMBER_ROLE_CHANGED", "WAREHOUSE_PERMISSION_CHANGED" -> Triple(
            "تم تغيير دور مستخدم أو صلاحياته على أحد المخازن.",
            "قد يكون التغيير مقصوداً أو يحتاج إلى مراجعة إذا لم يتعرف عليه المستخدم الرئيسي.",
            "راجع العضوية والمخازن المصرح بها وسجل التغييرات. لا توجد معالجة آلية آمنة لتغيير الصلاحيات."
        ) to false
        else -> Triple(
            "سجّل التطبيق حدثاً أمنياً أو تشغيلياً من النوع: $eventType.",
            "راجع ملخص الحدث ومصدره ووقت حدوثه لتحديد ما إذا كان متوقعاً.",
            "إذا كان الحدث متعلقاً بالمزامنة استخدم الإصلاح الآمن؛ أما تغييرات الحسابات والصلاحيات والانهيارات فتحتاج مراجعة يدوية."
        ) to false
    }
    return StabilityMetricInfo(
        title = summary.ifBlank { eventType },
        count = "$severity • ${occurredAt.replace("T", " ").take(16)}",
        meaning = details.first.first,
        causes = details.first.second,
        resolution = details.first.third,
        canAutoFix = details.second
    )
}

@Composable
private fun SecurityRecommendations(
    dashboard: SecurityDashboardSnapshot?,
    isCloudConnected: Boolean,
    autoBackupNeedsConsent: Boolean
) {
    val suggestions = buildList {
        if (!isCloudConnected) {
            add("الاتصال غير متاح: تأكد من اتصال الإنترنت، ثم افتح التطبيق واضغط تحديث المؤشرات. لا تعتمد على حالة الاتصال السابقة.")
        }
        if ((dashboard?.criticalEvents ?: 0) > 0) {
            add("أحداث حرجة: افتح أحدث الأحداث، تحقق من الجهاز والوقت، وأوقف الجهاز المشبوه من شاشة الأجهزة بعد التأكد من هويته.")
        }
        if ((dashboard?.highEvents ?: 0) > 0) {
            add("أحداث مرتفعة الخطورة: راجع تغييرات العضوية والصلاحيات، وأعد تعيين أذونات المخزن عند وجود تغيير غير معروف.")
        }
        if ((dashboard?.warningEvents ?: 0) > 0 || (dashboard?.permissionDenials ?: 0) > 0) {
            add("تحذيرات أو رفض صلاحية: قارن العملية بالصلاحيات الممنوحة. قد يكون الرفض مشروعاً، لذلك افحص اسم الجهاز وسجل العملية قبل اتخاذ إجراء.")
        }
        if ((dashboard?.authSessionFailures ?: 0) > 0) {
            add("فشل تسجيل الدخول: تحقق من حساب Google والاتصال والوقت والتاريخ، ثم أعد المحاولة. لا تشارك رموز التحقق أو كلمات المرور.")
        }
        if ((dashboard?.appCrashes ?: 0) > 0 || (dashboard?.appAnrs ?: 0) > 0) {
            add("انهيارات أو توقف مفاجئ: حدّث التطبيق إلى آخر نسخة، أعد تشغيل الجهاز، وافحص تقرير الأعطال في Firebase Crashlytics. لا تمسح بيانات التطبيق قبل التأكد من وجود نسخة احتياطية.")
        }
        if ((dashboard?.syncFailures ?: 0) > 0) {
            add("فشل المزامنة: تأكد من الإنترنت ثم نفّذ مزامنة يدوية. لا تحذف سجلات العمليات المحلية قبل ظهور تأكيد وصولها للطرف الآخر.")
        }
        if (autoBackupNeedsConsent) {
            add("النسخ التلقائي متوقف بانتظار الإذن: افتح إعدادات النسخ السحابي ووافق على الوصول إلى مساحة التطبيق الخاصة في Google Drive.")
        } else if (
            dashboard != null &&
            dashboard.criticalEvents == 0 &&
            dashboard.highEvents == 0 &&
            dashboard.warningEvents == 0 &&
            dashboard.appCrashes == 0 &&
            dashboard.appAnrs == 0 &&
            dashboard.syncFailures == 0 &&
            dashboard.permissionDenials == 0 &&
            dashboard.authSessionFailures == 0
        ) {
            add("لا توجد مؤشرات مشكلة حالياً. استمر في متابعة آخر نسخة احتياطية وحالة الأجهزة.")
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("اقتراحات وإجراءات مقترحة", fontWeight = FontWeight.Bold)
            if (suggestions.isEmpty()) {
                Text(
                    "حدّث المؤشرات لمعرفة التوصيات حسب حالة النظام.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                suggestions.forEachIndexed { index, suggestion ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            (index + 1).toString() + ".",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(suggestion, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SecurityMetricTile(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    color: Color,
    onClick: () -> Unit = {}
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = color
            )
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AnimatedSecurityHourlyChart(values: List<Int>) {
    val chartValues = values.takeLast(24).ifEmpty { List(24) { 0 } }
    val maxValue = (chartValues.maxOrNull() ?: 0).coerceAtLeast(1)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(106.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        chartValues.forEachIndexed { index, value ->
            val animatedHeight by animateFloatAsState(
                targetValue = (value.toFloat() / maxValue).coerceIn(0f, 1f),
                animationSpec = tween(
                    durationMillis = 650,
                    delayMillis = (index * 18).coerceAtMost(320),
                    easing = FastOutSlowInEasing
                ),
                label = "security_hour_bar_$index"
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom
            ) {
                if (value > 0) {
                    Text(
                        value.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height((68.dp * animatedHeight).coerceAtLeast(if (value > 0) 4.dp else 2.dp))
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.tertiary,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
                                )
                            )
                        )
                )
                if (index % 6 == 0) {
                    Text(
                        index.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun StabilityMetricRow(label: String, value: String, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = color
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
private fun ExecutivePortfolioHero(
    snapshot: StockSnapshot,
    itemCount: Int,
    animProgress: Float
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_hero_banner"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(primary, secondary)
                    )
                )
                .padding(18.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "إجمالي القيمة التقديرية للمخزون",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "%.0f $".format(snapshot.totalInventoryValue * animProgress),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.18f),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.AttachMoney,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HeroMiniPill(
                        label = "مخازن",
                        value = "${snapshot.warehouses.size}",
                        modifier = Modifier.weight(1f)
                    )
                    HeroMiniPill(
                        label = "أصناف",
                        value = "${itemCount}",
                        modifier = Modifier.weight(1f)
                    )
                    HeroMiniPill(
                        label = "نواقص",
                        value = "${snapshot.lowStockItems.size}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroMiniPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.White.copy(alpha = 0.16f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun AnimatedVoucherMovementDonutCard(
    snapshot: StockSnapshot,
    animProgress: Float,
    onNavigateToTransactions: () -> Unit
) {
    // Aggregate the full owner voucher history once per snapshot. Repeated filter()
    // calls created three extra lists of voucher objects on each dashboard recomposition.
    val movementTotals = remember(snapshot.vouchers) {
        val counts = IntArray(3)
        val quantities = DoubleArray(3)
        snapshot.vouchers.forEach { voucherWithItems ->
            val index = when (voucherWithItems.voucher.voucherType) {
                VoucherType.INWARD -> 0
                VoucherType.TRANSFER -> 1
                VoucherType.DISBURSEMENT -> 2
                else -> -1
            }
            if (index >= 0) {
                counts[index]++
                voucherWithItems.items.forEach { quantities[index] += it.quantity }
            }
        }
        counts to quantities
    }
    val inwardCount = movementTotals.first[0]
    val transferCount = movementTotals.first[1]
    val disburseCount = movementTotals.first[2]
    val totalVouchers = (inwardCount + transferCount + disburseCount).coerceAtLeast(1)
    val inwardQty = movementTotals.second[0]
    val transferQty = movementTotals.second[1]
    val disburseQty = movementTotals.second[2]

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_voucher_donut_chart"),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.PieChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "تحليل حركة السندات الرسومي",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "السجل",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onNavigateToTransactions() }
                )
            }

            if (snapshot.vouchers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "ستظهر الرسوم البيانية بمجرد تسجيل أول سند توريد أو صرف",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Animated Donut Ring
                    Box(
                        modifier = Modifier.size(136.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val trackColor = MaterialTheme.colorScheme.surfaceVariant
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val strokeWidth = 20.dp.toPx()
                            val diameter = size.minDimension - strokeWidth
                            val topLeft = Offset(
                                (size.width - diameter) / 2f,
                                (size.height - diameter) / 2f
                            )
                            val arcSize = Size(diameter, diameter)

                            drawArc(
                                color = trackColor,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth)
                            )

                            val segments = listOf(
                                inwardCount to SuccessGreen,
                                transferCount to InfoBlue,
                                disburseCount to WarningOrange
                            ).filter { it.first > 0 }

                            var startAngle = -90f
                            val totalSweep = 360f * animProgress
                            var consumedSweep = 0f
                            segments.forEach { (count, color) ->
                                val targetSegmentSweep = (count.toFloat() / totalVouchers.toFloat()) * 360f
                                val drawSweep = (totalSweep - consumedSweep).coerceIn(0f, targetSegmentSweep)
                                if (drawSweep > 1f) {
                                    drawArc(
                                        color = color,
                                        startAngle = startAngle,
                                        sweepAngle = (drawSweep - 3f).coerceAtLeast(1f),
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                                    )
                                }
                                startAngle += targetSegmentSweep
                                consumedSweep += targetSegmentSweep
                            }
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${(snapshot.vouchers.size * animProgress).toInt()}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "إجمالي السندات",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Legend Rows
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DonutLegendRow(
                            label = "سندات التوريد",
                            count = inwardCount,
                            units = inwardQty,
                            percent = (inwardCount * 100f / totalVouchers),
                            color = SuccessGreen
                        )
                        DonutLegendRow(
                            label = "تحويلات مخزنية",
                            count = transferCount,
                            units = transferQty,
                            percent = (transferCount * 100f / totalVouchers),
                            color = InfoBlue
                        )
                        DonutLegendRow(
                            label = "أوامر الصرف",
                            count = disburseCount,
                            units = disburseQty,
                            percent = (disburseCount * 100f / totalVouchers),
                            color = WarningOrange
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DonutLegendRow(
    label: String,
    count: Int,
    units: Double,
    percent: Float,
    color: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "$count سند • %.0f وحدة".format(units),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = "%.0f%%".format(percent),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.ExtraBold,
            color = color
        )
    }
}

@Composable
private fun AnimatedStockHealthCard(
    snapshot: StockSnapshot,
    animProgress: Float,
    onNavigateToInward: () -> Unit
) {
    val outCount = snapshot.itemStockInfos.count { it.isOutOfStock }
    val lowCount = snapshot.itemStockInfos.count { it.isLowStock && !it.isOutOfStock }
    val healthyCount = (snapshot.itemStockInfos.size - outCount - lowCount).coerceAtLeast(0)
    val totalItems = snapshot.itemStockInfos.size.coerceAtLeast(1)

    val healthyRatio = healthyCount.toFloat() / totalItems
    val lowRatio = lowCount.toFloat() / totalItems
    val outRatio = outCount.toFloat() / totalItems

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("smart_stock_alert_card"),
        colors = CardDefaults.cardColors(
            containerColor = if (snapshot.lowStockItems.isNotEmpty()) {
                DangerRed.copy(alpha = 0.06f)
            } else {
                SuccessGreen.copy(alpha = 0.06f)
            }
        ),
        shape = RoundedCornerShape(18.dp),
        border = CardDefaults.outlinedCardBorder().copy(
            brush = androidx.compose.ui.graphics.SolidColor(
                if (snapshot.lowStockItems.isNotEmpty()) DangerRed.copy(alpha = 0.35f)
                else SuccessGreen.copy(alpha = 0.35f)
            )
        )
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Surface(
                        shape = CircleShape,
                        color = if (snapshot.lowStockItems.isNotEmpty()) DangerRed else SuccessGreen,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "مؤشر صحة وكفاية المخزون",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (snapshot.lowStockItems.isNotEmpty())
                                "يوجد ${snapshot.lowStockItems.size} أصناف بحاجة إعادة طلب"
                            else
                                "كافة الأصناف متوفرة بمستويات آمنة",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (snapshot.lowStockItems.isNotEmpty()) {
                    Button(
                        onClick = onNavigateToInward,
                        colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("quick_inward_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("توريد عاجل", fontSize = 12.sp)
                    }
                }
            }

            // Multi-Segment Animated Health Bar
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
            ) {
                val totalWidth = size.width
                val h = size.height
                drawRect(color = Color.Gray.copy(alpha = 0.16f))

                var cursorX = 0f
                val wHealthy = totalWidth * healthyRatio * animProgress
                val wLow = totalWidth * lowRatio * animProgress
                val wOut = totalWidth * outRatio * animProgress

                if (wHealthy > 0f) {
                    drawRoundRect(
                        color = SuccessGreen,
                        topLeft = Offset(cursorX, 0f),
                        size = Size(wHealthy, h),
                        cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx())
                    )
                    cursorX += wHealthy
                }
                if (wLow > 0f) {
                    drawRoundRect(
                        color = WarningOrange,
                        topLeft = Offset(cursorX, 0f),
                        size = Size(wLow, h),
                        cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx())
                    )
                    cursorX += wLow
                }
                if (wOut > 0f) {
                    drawRoundRect(
                        color = DangerRed,
                        topLeft = Offset(cursorX, 0f),
                        size = Size(wOut, h),
                        cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx())
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                HealthStatPill("آمن: $healthyCount", SuccessGreen)
                HealthStatPill("منخفض: $lowCount", WarningOrange)
                HealthStatPill("نافد: $outCount", DangerRed)
            }

            if (snapshot.lowStockItems.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    snapshot.lowStockItems.take(3).forEach { low ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = low.item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "الوحدة: ${low.item.unit} | حد الطلب: ${low.item.minStockLevel.toInt()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                color = DangerRed.copy(alpha = 0.15f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "الرصيد: ${low.currentStock.toInt()}",
                                    color = DangerRed,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthStatPill(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

private data class PersonnelChartBar(val mainUnit: String, val categoryLabel: String, val value: Int)
private data class PersonnelChartGroup(val categoryLabel: String, val bars: List<PersonnelChartBar>)

@Composable
private fun PersonnelComparisonCard(
    snapshot: StockSnapshot,
    personnelRecords: List<PersonnelRecord>,
    personnelLookupOptions: List<PersonnelLookupOption>,
    canSavePersonnelReports: Boolean,
    showPersonnelStatus: Boolean,
    showPersonnelArmedStatus: Boolean,
    showPersonnelOutsideRate: Boolean,
    isMainDevice: Boolean = true,
    devicePermissions: DevicePermissions = DevicePermissions(isMainDevice = true),
    onAuthorizePersonnelReportExport: (Long, () -> Unit) -> Unit,
    onNavigateToWarehouses: () -> Unit
) {
    val personnelWarehouse = remember(snapshot.warehouses, personnelRecords, personnelLookupOptions) {
        selectPersonnelWarehouse(snapshot.warehouses, personnelRecords, personnelLookupOptions)
    }
    val personnelWarehouseGrant = remember(devicePermissions, personnelWarehouse?.id) {
        devicePermissions.warehousePermissions.firstOrNull { it.warehouseId == personnelWarehouse?.id }
    }
    val canShowPersonnelHomeOnlyToggle = isMainDevice || devicePermissions.isMainDevice ||
        personnelWarehouseGrant?.showPersonnelHomeOnlyToggle != false
    var showHomeOnly by remember { mutableStateOf(false) }
    val allWarehouseRecords = remember(personnelRecords, personnelWarehouse?.id) {
        personnelWarehouse?.let { warehouse ->
            personnelRecords.filter { it.warehouseId == warehouse.id }
        }.orEmpty()
    }
    val records = remember(allWarehouseRecords, showHomeOnly, showPersonnelStatus) {
        if (!showPersonnelStatus) allWarehouseRecords
        else allWarehouseRecords.filter { it.personStatus.trim().equals("منزل", ignoreCase = true) == showHomeOnly }
    }
    val mainUnitOptions = remember(records) {
        records.map { it.mainUnit }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val allSubUnitOptions = remember(records) {
        records.map { it.subUnit }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val allStatusOptions = remember(records, showHomeOnly) {
        if (showHomeOnly) listOf("منزل")
        else records.map { it.personStatus }.filter { it.isNotBlank() }.distinct().ifEmpty { listOf("موجود", "مفقود", "عاطل") }.sorted()
    }
    var selectedMainUnits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedSubUnits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedStatuses by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedArmedStatuses by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(showHomeOnly, showPersonnelStatus, showPersonnelArmedStatus) {
        selectedMainUnits = emptySet()
        selectedSubUnits = emptySet()
        if (showHomeOnly || !showPersonnelStatus) selectedStatuses = emptySet()
        if (showHomeOnly || !showPersonnelArmedStatus) selectedArmedStatuses = emptySet()
    }
    LaunchedEffect(showPersonnelStatus) {
        if (!showPersonnelStatus) showHomeOnly = false
    }
    val mainUnitScopedRecords = remember(records, selectedMainUnits) {
        if (selectedMainUnits.isEmpty()) records else records.filter { it.mainUnit in selectedMainUnits }
    }
    val filteredSubUnitOptions = remember(mainUnitScopedRecords, allSubUnitOptions, selectedMainUnits) {
        mainUnitScopedRecords.map { it.subUnit }.filter { it.isNotBlank() }.distinct().sorted()
            .ifEmpty { if (selectedMainUnits.isEmpty()) allSubUnitOptions else emptyList() }
    }
    LaunchedEffect(filteredSubUnitOptions) { selectedSubUnits = selectedSubUnits.intersect(filteredSubUnitOptions.toSet()) }
    val mainAndSubUnitScopedRecords = remember(mainUnitScopedRecords, selectedSubUnits) {
        if (selectedSubUnits.isEmpty()) mainUnitScopedRecords else mainUnitScopedRecords.filter { it.subUnit in selectedSubUnits }
    }
    val filteredStatusOptions = remember(mainAndSubUnitScopedRecords, selectedMainUnits, selectedSubUnits, allStatusOptions) {
        if (selectedMainUnits.isEmpty() && selectedSubUnits.isEmpty()) allStatusOptions
        else mainAndSubUnitScopedRecords.map { it.personStatus }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val filteredArmedOptions = remember(mainAndSubUnitScopedRecords, selectedMainUnits, selectedSubUnits) {
        if (selectedMainUnits.isEmpty() && selectedSubUnits.isEmpty()) listOf("مسلح", "غير مسلح")
        else mainAndSubUnitScopedRecords.map { it.armedStatus }.filter { it.isNotBlank() }.distinct().sorted()
    }
    LaunchedEffect(filteredStatusOptions) { selectedStatuses = selectedStatuses.intersect(filteredStatusOptions.toSet()) }
    LaunchedEffect(filteredArmedOptions) { selectedArmedStatuses = selectedArmedStatuses.intersect(filteredArmedOptions.toSet()) }
    val filtered = remember(records, selectedMainUnits, selectedSubUnits, selectedStatuses, selectedArmedStatuses) {
        records.filter { person ->
            (selectedMainUnits.isEmpty() || person.mainUnit in selectedMainUnits) &&
                (selectedSubUnits.isEmpty() || person.subUnit in selectedSubUnits) &&
                (selectedStatuses.isEmpty() || person.personStatus in selectedStatuses) &&
                (selectedArmedStatuses.isEmpty() || person.armedStatus in selectedArmedStatuses)
        }
    }
    val presentCount = filtered.count { it.personStatus == "موجود" }
    val outsideTotal = remember(filtered) { calculatePersonnelOutsideTotal(filtered) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chartDimensions = buildList {
        add("mainUnit" to "الوحدة الرئيسية")
        add("subUnit" to "الوحدة الفرعية")
        if (!showHomeOnly && showPersonnelStatus) add("personStatus" to "حالة الفرد")
        if (!showHomeOnly && showPersonnelArmedStatus) add("armedStatus" to "حالة التسليح")
    }
    var chartDimension by remember { mutableStateOf("mainUnit") }
    LaunchedEffect(showHomeOnly, showPersonnelStatus, showPersonnelArmedStatus) {
        if (showHomeOnly || (!showPersonnelStatus && chartDimension == "personStatus") ||
            (!showPersonnelArmedStatus && chartDimension == "armedStatus")) {
            chartDimension = "mainUnit"
        }
    }
    var showChartLabels by remember { mutableStateOf(true) }
    val chartTitle = chartDimensions.firstOrNull { it.first == chartDimension }?.second ?: "الوحدة الرئيسية"
    val chartData = remember(
        filtered, chartDimension, mainAndSubUnitScopedRecords, selectedSubUnits, selectedStatuses, selectedArmedStatuses,
        filteredSubUnitOptions, filteredStatusOptions, filteredArmedOptions
    ) {
        if (chartDimension == "mainUnit") {
            filtered.groupingBy { it.mainUnit.ifBlank { "غير محددة" } }.eachCount()
                .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { (mainUnit, value) ->
                    PersonnelChartGroup(
                        categoryLabel = mainUnit,
                        bars = listOf(PersonnelChartBar(mainUnit = mainUnit, categoryLabel = mainUnit, value = value))
                    )
                }
        } else {
            val categories = when (chartDimension) {
                "subUnit" -> filteredSubUnitOptions.filter { selectedSubUnits.isEmpty() || it in selectedSubUnits }
                "personStatus" -> filteredStatusOptions.filter { selectedStatuses.isEmpty() || it in selectedStatuses }
                else -> filteredArmedOptions.filter { selectedArmedStatuses.isEmpty() || it in selectedArmedStatuses }
            }
            val mainUnitsInScope = mainAndSubUnitScopedRecords.map { it.mainUnit.ifBlank { "غير محددة" } }.distinct().sorted()
            categories.map { category ->
                PersonnelChartGroup(
                    categoryLabel = category,
                    bars = mainUnitsInScope.map { mainUnit ->
                        val count = filtered.count { person ->
                            person.mainUnit.ifBlank { "غير محددة" } == mainUnit && when (chartDimension) {
                                "subUnit" -> person.subUnit.ifBlank { "غير محددة" } == category
                                "personStatus" -> person.personStatus.ifBlank { "غير محددة" } == category
                                else -> person.armedStatus.ifBlank { "غير محدد" } == category
                            }
                        }
                        PersonnelChartBar(mainUnit = mainUnit, categoryLabel = category, value = count)
                    }
                )
            }
        }
    }
    val chartMaximum = chartData.flatMap { it.bars }.maxOfOrNull { it.value }?.coerceAtLeast(1) ?: 1
    val chartAxisStep = kotlin.math.ceil(chartMaximum / 4.0).toInt().coerceAtLeast(1)
    val chartAxisMaximum = chartAxisStep * 4
    val chartAxisTicks = (4 downTo 0).map { it * chartAxisStep }
    val chartMainUnits = if (chartDimension == "mainUnit") {
        chartData.map { it.categoryLabel }
    } else {
        chartData.flatMap { group -> group.bars.map { it.mainUnit } }.distinct()
    }

val personnelChartPdfLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/pdf")
) { uri: Uri? ->
    if (uri != null) {
        val pdfHeaders = if (chartDimension == "mainUnit") listOf("عدد الأفراد") else chartMainUnits
        val pdfRows = chartData.map { group ->
            WarehouseComparisonPdfRow(
                itemName = group.categoryLabel,
                quantities = if (chartDimension == "mainUnit") {
                    listOf(group.bars.firstOrNull()?.value?.toDouble() ?: 0.0)
                } else {
                    chartMainUnits.map { unit -> group.bars.firstOrNull { it.mainUnit == unit }?.value?.toDouble() ?: 0.0 }
                }
            )
        }
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    writeWarehouseComparisonPdf(
                        context,
                        uri,
                        "مقارنة مخزن البشرية",
                        "التصنيف: $chartTitle • إجمالي الأفراد: ${filtered.size} • الموجود الفعلي: $presentCount",
                        pdfHeaders,
                        pdfRows
                    )
                }
            }
            makeCenteredToast(
                context,
                if (result.isSuccess) "تم حفظ تقرير البشرية PDF" else "تعذر حفظ PDF: ${result.exceptionOrNull()?.localizedMessage.orEmpty()}",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("رسم بياني توضيحي", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("اختر أكثر من وحدة أو حالة لمقارنة العدد", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (showPersonnelStatus && canShowPersonnelHomeOnlyToggle) {
                        OutlinedButton(onClick = { showHomeOnly = !showHomeOnly }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)) {
                            Text(if (showHomeOnly) "عرض الفعلي" else "عرض المنزل", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    TextButton(onClick = onNavigateToWarehouses) { Text("فتح المخزن") }
                }
            }

            Text("الوحدة الرئيسية", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                item {
                    FilterChip(
                        modifier = Modifier.height(32.dp),
                        selected = selectedMainUnits.isEmpty(),
                        onClick = { selectedMainUnits = emptySet(); selectedSubUnits = emptySet() },
                        label = { Text("الكل") }
                    )
                }
                items(mainUnitOptions) { value ->
                    FilterChip(
                        selected = value in selectedMainUnits,
                        onClick = {
                            selectedMainUnits = if (value in selectedMainUnits) selectedMainUnits - value else selectedMainUnits + value
                            selectedSubUnits = emptySet()
                        },
                        label = { Text("$value (${records.count { it.mainUnit == value }})") }
                    )
                }
            }

            Text("الوحدة الفرعية", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                item {
                    FilterChip(
                        selected = selectedSubUnits.isEmpty(),
                        onClick = { selectedSubUnits = emptySet() },
                        label = { Text("الكل") }
                    )
                }
                items(filteredSubUnitOptions) { value ->
                    FilterChip(
                        selected = value in selectedSubUnits,
                        onClick = { selectedSubUnits = if (value in selectedSubUnits) selectedSubUnits - value else selectedSubUnits + value },
                        label = { Text("$value (${mainUnitScopedRecords.count { it.subUnit == value }})") }
                    )
                }
            }

            if (showPersonnelStatus) {
                if (showHomeOnly) {
                    FilterChip(
                        selected = true,
                        onClick = {},
                        label = { Text("منزل (${records.size})") }
                    )
                } else {
                    Text("حالة الفرد", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        item {
                            FilterChip(
                                selected = selectedStatuses.isEmpty(),
                                onClick = { selectedStatuses = emptySet() },
                                label = { Text("الكل") }
                            )
                        }
                        items(filteredStatusOptions) { value ->
                            FilterChip(
                                selected = value in selectedStatuses,
                                onClick = { selectedStatuses = if (value in selectedStatuses) selectedStatuses - value else selectedStatuses + value },
                                label = { Text("$value (${mainAndSubUnitScopedRecords.count { it.personStatus == value }})") }
                            )
                        }
                    }
                }
            }

            if (!showHomeOnly && showPersonnelArmedStatus) {
                Text("حالة التسليح", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    item {
                        FilterChip(
                            selected = selectedArmedStatuses.isEmpty(),
                            onClick = { selectedArmedStatuses = emptySet() },
                            label = { Text("الكل") }
                        )
                    }
                    items(filteredArmedOptions) { value ->
                        FilterChip(
                            selected = value in selectedArmedStatuses,
                            onClick = { selectedArmedStatuses = if (value in selectedArmedStatuses) selectedArmedStatuses - value else selectedArmedStatuses + value },
                            label = { Text("$value (${mainAndSubUnitScopedRecords.count { it.armedStatus == value }})") }
                        )
                    }
                }
            }

            androidx.compose.material3.HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("الرسم البياني للأفراد", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showChartLabels = !showChartLabels }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 1.dp)) {
                        Text(if (showChartLabels) "إخفاء الأسماء والأعداد" else "إظهار الأسماء والأعداد", fontSize = 10.sp)
                    }
                    if (canSavePersonnelReports && personnelWarehouse != null) {
                        IconButton(onClick = {
                            onAuthorizePersonnelReportExport(personnelWarehouse.id) {
                                personnelChartPdfLauncher.launch("مقارنة_البشرية.pdf")
                            }
                        }) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = "حفظ الرسم البياني PDF")
                        }
                    }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(chartDimensions) { entry ->
                    FilterChip(
                        selected = chartDimension == entry.first,
                        onClick = { chartDimension = entry.first },
                        label = { Text(entry.second, fontSize = 11.sp, maxLines = 1) }
                    )
                }
            }
            if (chartData.isEmpty()) {
                Text("لا توجد سجلات لعرض الرسم البياني.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val plotHeight = 104.dp
                // Reserve a dedicated strip above each bar for its value label so tall bars
                // never push the label outside the chart viewport.
                val barLabelSpace = 18.dp
                val availableBarHeight = (plotHeight - barLabelSpace).coerceAtLeast(4.dp)
                val grouped = chartDimension != "mainUnit"
                val labelHeight = 44.dp
                val groupWidths = chartData.map { group ->
                    if (grouped) (group.bars.size * 25 + 8).coerceAtLeast(58) else 62
                }
                val chartContentWidth = groupWidths.sum().coerceAtLeast(260).dp
                val chartContentHeight = 12.dp + plotHeight + labelHeight
                val chartPalette = listOf(
                    Color(0xFF1D4ED8), Color(0xFF16A34A), Color(0xFFF97316),
                    Color(0xFF9333EA), Color(0xFF0891B2), Color(0xFFDC2626),
                    Color(0xFFCA8A04), Color(0xFFDB2777), Color(0xFF4D7C0F),
                    Color(0xFF0F766E), Color(0xFF7C3AED), Color(0xFFB91C1C)
                )
                val chartGridColor = MaterialTheme.colorScheme.outlineVariant
                if (grouped) {
                    LazyRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(chartMainUnits) { unit ->
                            val color = chartPalette[chartMainUnits.indexOf(unit) % chartPalette.size]
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                                Spacer(Modifier.width(4.dp))
                                Text(unit, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(chartContentHeight),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Column(
                        modifier = Modifier.width(34.dp).padding(top = 12.dp).height(plotHeight),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End
                    ) {
                        chartAxisTicks.forEach { tick ->
                            Text(tick.toString(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState())) {
                        Box(modifier = Modifier.width(chartContentWidth).fillMaxHeight()) {
                            Canvas(modifier = Modifier.fillMaxSize().padding(top = 12.dp, bottom = labelHeight)) {
                                chartAxisTicks.forEach { tick ->
                                    val y = size.height * (chartAxisMaximum - tick).toFloat() / chartAxisMaximum.toFloat()
                                    drawLine(
                                        color = chartGridColor,
                                        start = Offset(0f, y),
                                        end = Offset(size.width, y),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp),
                                horizontalArrangement = Arrangement.Start,
                                verticalAlignment = Alignment.Top
                            ) {
                                chartData.forEachIndexed { groupIndex, group ->
                                    Column(
                                        modifier = Modifier.width(groupWidths[groupIndex].dp).height(chartContentHeight),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(plotHeight),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.Bottom
                                        ) {
                                            group.bars.forEach { entry ->
                                                val colorIndex = if (grouped) chartMainUnits.indexOf(entry.mainUnit).coerceAtLeast(0) else groupIndex
                                                val barColor = chartPalette[colorIndex % chartPalette.size]
                                                Box(
                                                    modifier = Modifier.width(if (grouped) 24.dp else 58.dp).height(plotHeight),
                                                    contentAlignment = Alignment.BottomCenter
                                                ) {
                                                    if (entry.value > 0) {
                                                        val targetBarRatio = (entry.value.toFloat() / chartAxisMaximum.toFloat()).coerceIn(0f, 1f)
                                                        val animatedBarRatio by animateFloatAsState(
                                                            targetValue = targetBarRatio,
                                                            animationSpec = tween(durationMillis = 720, easing = FastOutSlowInEasing),
                                                            label = "personnel_bar_${groupIndex}_${entry.mainUnit}_${entry.categoryLabel}"
                                                        )
                                                        val barHeight = (availableBarHeight.value * animatedBarRatio)
                                                            .coerceAtLeast(if (entry.value > 0) 1f else 0f).dp
                                                        Box(
                                                            modifier = Modifier.width(if (grouped) 20.dp else 30.dp).height(barHeight)
                                                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                                                .background(Brush.verticalGradient(listOf(barColor, barColor.copy(alpha = 0.68f))))
                                                        )
                                                        if (showChartLabels) {
                                                            Text(
                                                                entry.value.toString(),
                                                                modifier = Modifier.align(Alignment.TopCenter)
                                                                    .offset(y = (plotHeight - barHeight - 14.dp).coerceAtLeast(0.dp)),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Black,
                                                                color = barColor,
                                                                maxLines = 1
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Text(
                                            group.categoryLabel,
                                            modifier = Modifier.fillMaxWidth().height(labelHeight).padding(horizontal = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 2,
                                            softWrap = true,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
                Text(
                    "المحور الرأسي: عدد الأفراد • المحور الأفقي: ${chartTitle}",
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Column(modifier = Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, bottom = 9.dp)) {
                    Text("إجمالي الأفراد", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${filtered.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                if (showPersonnelStatus) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("الموجود الفعلي", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$presentCount", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = SuccessGreen)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("الخارج", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${filtered.size - presentCount}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = WarningOrange)
                    }
                }
                if (showPersonnelOutsideRate) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("نسبة الخارج", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${outsideTotal.percentage}%", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (outsideTotal.outside > 0) DangerRed else SuccessGreen)
                    }
                }
            }
        }
}

@Composable
private fun PersonnelOutsideHealthCard(
    snapshot: StockSnapshot,
    personnelRecords: List<PersonnelRecord>,
    personnelLookupOptions: List<PersonnelLookupOption>
) {
    val warehouseId = remember(snapshot.warehouses, personnelRecords, personnelLookupOptions) {
        selectPersonnelWarehouse(snapshot.warehouses, personnelRecords, personnelLookupOptions)?.id
    }
    if (warehouseId == null) return

    // People whose status is "منزل" are excluded from readiness/outside
    // calculations, including both the numerator and the total denominator.
    val records = remember(personnelRecords, warehouseId) {
        personnelRecords.filter { person ->
            person.warehouseId == warehouseId &&
                !person.personStatus.trim().equals("منزل", ignoreCase = true)
        }
    }
    if (records.isEmpty()) return

    val rates = remember(records) { calculatePersonnelOutsideRates(records) }
    val total = remember(records) { calculatePersonnelOutsideTotal(records) }
    val limits = remember(personnelLookupOptions, warehouseId) {
        parsePersonnelOutsideLimits(personnelLookupOptions.filter { it.warehouseId == warehouseId })
    }
    val exceeded = rates.filter { rate -> limits[rate.mainUnit]?.let { rate.percentage > it } == true }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (exceeded.isNotEmpty()) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Groups,
                        contentDescription = null,
                        tint = if (exceeded.isNotEmpty()) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        "مؤشر نسبة الخارج — البشرية",
                        fontWeight = FontWeight.Bold,
                        color = if (exceeded.isNotEmpty()) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    "${total.percentage}%",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (exceeded.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("الخارج: ${total.outside} فرد", style = MaterialTheme.typography.bodySmall)
                Text("من إجمالي ${total.total}", style = MaterialTheme.typography.bodySmall)
            }
            Box(
                modifier = Modifier.fillMaxWidth().height(12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(total.percentage.coerceIn(0, 100) / 100f)
                        .fillMaxHeight()
                        .background(if (exceeded.isNotEmpty()) DangerRed else SuccessGreen)
                )
            }
            when {
                limits.isEmpty() -> Text(
                    "حدد الحد المسموح لكل وحدة من داخل مخزن البشرية لتفعيل تنبيهات التجاوز.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                exceeded.isNotEmpty() -> {
                    Text("وحدات تجاوزت الحد المسموح:", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    exceeded.forEach { rate ->
                        Text(
                            "${rate.mainUnit}: ${rate.percentage}% (الحد ${limits[rate.mainUnit]}%)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                else -> Text(
                    "جميع الوحدات التي لها حدود محددة ضمن النسب المسموحة.",
                    style = MaterialTheme.typography.labelSmall,
                    color = SuccessGreen
                )
            }
        }
    }
}

private data class WarehouseComparisonPdfRow(
    val itemName: String,
    val quantities: List<Double>
)

@Composable
private fun AnimatedWarehouseBarChartCard(
    snapshot: StockSnapshot,
    serialSummaries: List<WarehouseItemSerialSummary>,
    animProgress: Float,
    visibleWarehouseIds: Set<Long>,
    visibleWarehouseItemPairs: Set<Pair<Long, Long>>,
    onNavigateToWarehouses: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visibleItems = remember(snapshot.items, visibleWarehouseItemPairs) {
        val permittedItemIds = visibleWarehouseItemPairs.map { it.second }.toSet()
        snapshot.items.filter { it.id in permittedItemIds }
    }
    val categories = remember(visibleItems) {
        visibleItems.map { it.category.ifBlank { "عام" } }.distinct().sorted()
    }
    val warehouses = remember(snapshot.warehouses, visibleWarehouseIds) {
        snapshot.warehouses.filter {
            it.id in visibleWarehouseIds &&
                !it.name.trim().equals(PERSONNEL_WAREHOUSE_NAME, ignoreCase = true)
        }
    }
    var excludedMode by remember { mutableStateOf(false) }
    val visibleSerialSummaries = remember(serialSummaries, visibleWarehouseItemPairs) {
        serialSummaries.filter { (it.warehouseId to it.itemId) in visibleWarehouseItemPairs }
    }
    val selectedSectionSerialSummaries = remember(visibleSerialSummaries, excludedMode) {
        visibleSerialSummaries.filter { it.isExcluded == excludedMode }
    }
    val subUnitOptions = remember(selectedSectionSerialSummaries) {
        (listOf("__NONE__") + selectedSectionSerialSummaries.map { it.subUnit.ifBlank { "__NONE__" } })
            .distinct()
            .filter { it == "__NONE__" || it.isNotBlank() }
    }
    val statusOptions = remember(selectedSectionSerialSummaries) {
        selectedSectionSerialSummaries.map { it.status.ifBlank { "موجود" } }.distinct().sorted()
    }

    var selectedCategory by remember(categories) {
        mutableStateOf(categories.firstOrNull() ?: "عام")
    }
    var fuelMode by remember { mutableStateOf(false) }
    var selectedFuelType by remember { mutableStateOf("بترول") }
    var selectedWarehouseIds by remember(warehouses) {
        mutableStateOf(warehouses.map { it.id }.toSet())
    }
    var selectedSubUnits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedStatuses by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hideZeroStock by remember { mutableStateOf(true) }
    var warehousesMenuExpanded by remember { mutableStateOf(false) }
    var subUnitsMenuExpanded by remember { mutableStateOf(false) }

    val chartWarehouses = remember(warehouses, selectedWarehouseIds) {
        warehouses.filter { it.id in selectedWarehouseIds }
    }
    val activeSubUnitFilter = selectedSubUnits.isNotEmpty()
    val activeStatusFilter = selectedStatuses.isNotEmpty()
    val hasSerialFilters = activeSubUnitFilter || activeStatusFilter

    val serialSummariesByPair = remember(visibleSerialSummaries) {
        visibleSerialSummaries.groupBy { it.warehouseId to it.itemId }
    }
    val stockByPair = remember(snapshot.warehouseItemStocks, visibleWarehouseItemPairs) {
        snapshot.warehouseItemStocks
            .filter { (it.warehouseId to it.itemId) in visibleWarehouseItemPairs }
            .associate { (it.warehouseId to it.itemId) to it.currentStock }
    }

    fun selectedSerialSummariesFor(warehouseId: Long, itemId: Long): List<WarehouseItemSerialSummary> {
        return serialSummariesByPair[warehouseId to itemId].orEmpty().filter { summary ->
            summary.isExcluded == excludedMode &&
                (!activeSubUnitFilter ||
                    (if (summary.subUnit.isBlank()) "__NONE__" else summary.subUnit) in selectedSubUnits) &&
                (!activeStatusFilter || summary.status in selectedStatuses)
        }
    }

    fun quantityFor(item: Item, warehouse: Warehouse): Double {
        val stock = stockByPair[warehouse.id to item.id] ?: 0.0
        val records = serialSummariesByPair[warehouse.id to item.id].orEmpty()
        val matchingRecords = selectedSerialSummariesFor(warehouse.id, item.id)
        if (excludedMode) {
            return if (!fuelMode) matchingRecords.sumOf { it.totalCount.toDouble() }
            else matchingRecords.sumOf { it.fuelCapacityTotal }
        }
        if (!fuelMode) {
            return if (hasSerialFilters) matchingRecords.sumOf { it.totalCount.toDouble() } else stock
        }

        val fuelRecords = matchingRecords.filter { summary ->
            summary.fuelTypeOverride.ifBlank { item.fuelType } == selectedFuelType
        }
        if (records.isNotEmpty()) {
            return fuelRecords.sumOf { it.fuelCapacityTotal }
        }
        if (hasSerialFilters || item.fuelType != selectedFuelType) return 0.0
        return stock * item.fuelTankCapacity
    }

    val candidateItems = remember(visibleItems, selectedCategory, fuelMode, visibleSerialSummaries, excludedMode) {
        if (fuelMode) {
            visibleItems.filter { item ->
                item.fuelTankCapacity > 0.0 ||
                    visibleSerialSummaries.any { it.itemId == item.id && it.fuelCapacityTotal > 0.0 } ||
                    item.category.equals("آليات", ignoreCase = true)
            }.sortedBy { it.name.lowercase(Locale.getDefault()) }
        } else {
            visibleItems.filter { it.category.ifBlank { "عام" } == selectedCategory }
                .sortedBy { it.name.lowercase(Locale.getDefault()) }
        }
    }
    val quantitiesByPair = remember(candidateItems, chartWarehouses, selectedStatuses, selectedSubUnits, fuelMode, selectedFuelType, excludedMode, stockByPair, serialSummariesByPair) {
        buildMap {
            candidateItems.forEach { item ->
                chartWarehouses.forEach { warehouse ->
                    put(warehouse.id to item.id, quantityFor(item, warehouse))
                }
            }
        }
    }
    val chartItems = remember(candidateItems, chartWarehouses, quantitiesByPair, hideZeroStock) {
        candidateItems.filter { item ->
            !hideZeroStock || chartWarehouses.any {
                (quantitiesByPair[it.id to item.id] ?: 0.0) > 0.0001
            }
        }
    }
    val maximumQuantity = chartItems.maxOfOrNull { item ->
        chartWarehouses.maxOfOrNull { wh -> quantitiesByPair[wh.id to item.id] ?: 0.0 } ?: 0.0
    }?.coerceAtLeast(1.0) ?: 1.0

    val barPalette = listOf(
        Color(0xFF2563EB), Color(0xFF0F9D78), Color(0xFFF59E0B),
        Color(0xFF8B5CF6), Color(0xFFEA580C), Color(0xFF0891B2),
        Color(0xFFDB2777), Color(0xFF65A30D), Color(0xFF4F46E5),
        Color(0xFFB45309)
    )
    val plotHeight = 172.dp
    val valueLabelHeight = 20.dp
    val chartRegionHeight = valueLabelHeight + plotHeight
    val xLabelHeight = 42.dp
    val chartContentHeight = chartRegionHeight + xLabelHeight
    val barWidth = 28.dp
    val barGap = 5.dp
    val groupWidth = maxOf(94.dp, (chartWarehouses.size * (barWidth.value + barGap.value) + 18f).dp)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)

    val pdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? ->
        if (uri != null) {
            val names = chartWarehouses.map { it.name }
            val rows = chartItems.map { item ->
                WarehouseComparisonPdfRow(
                    itemName = item.name,
                    quantities = chartWarehouses.map { wh -> quantitiesByPair[wh.id to item.id] ?: 0.0 }
                )
            }
            val subtitle = if (excludedMode) {
                "الوحدات المستبعدة • الفئة: " + selectedCategory
            } else if (fuelMode) {
                "الوقود: " + selectedFuelType + " • إجمالي سعة الخزانات باللتر"
            } else {
                "مقارنة أرصدة الأصناف • الفئة: " + selectedCategory
            }
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        writeWarehouseComparisonPdf(context, uri, "مقارنة أرصدة الأصناف", subtitle, names, rows)
                    }
                }
                makeCenteredToast(
                    context,
                    if (result.isSuccess) "تم حفظ ملف PDF بنجاح" else "تعذر حفظ ملف PDF: " + (result.exceptionOrNull()?.localizedMessage ?: ""),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("dashboard_warehouse_bar_chart"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ShowChart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "مقارنة أرصدة الأصناف بين المخازن",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = if (fuelMode) "سعة خزانات الآليات المسجلة (لتر)، وليست الوقود المتبقي فعلياً" else "أعمدة متجاورة لكل صنف • المحور الرأسي يمثل الكمية",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    enabled = chartItems.isNotEmpty() && chartWarehouses.isNotEmpty(),
                    onClick = { pdfLauncher.launch("comparison-stock-" + System.currentTimeMillis() + ".pdf") }
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = "حفظ مقارنة الأرصدة PDF", tint = MaterialTheme.colorScheme.primary)
                }
                Text(
                    text = "المخازن",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onNavigateToWarehouses() }
                )
            }

            if (warehouses.isEmpty() || snapshot.items.isEmpty()) {
                Text("لا توجد مخازن أو أصناف متاحة لعرض المقارنة", style = MaterialTheme.typography.bodySmall)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(modifier = Modifier.height(32.dp),
                        selected = !fuelMode && !excludedMode,
                        onClick = { fuelMode = false; excludedMode = false },
                        label = { Text("الأصناف") }
                    )
                    FilterChip(modifier = Modifier.height(32.dp),
                        selected = fuelMode && !excludedMode,
                        onClick = { fuelMode = true; excludedMode = false },
                        label = { Text("الوقود") }
                    )
                    FilterChip(modifier = Modifier.height(32.dp),
                        selected = excludedMode,
                        onClick = { excludedMode = true; fuelMode = false; selectedSubUnits = emptySet(); selectedStatuses = emptySet() },
                        label = { Text("المستبعدات") }
                    )
                    if (fuelMode && !excludedMode) {
                        FilterChip(modifier = Modifier.height(32.dp), 
                            selected = selectedFuelType == "بترول",
                            onClick = { selectedFuelType = "بترول" },
                            label = { Text("بترول") }
                        )
                        FilterChip(modifier = Modifier.height(32.dp), 
                            selected = selectedFuelType == "ديزل",
                            onClick = { selectedFuelType = "ديزل" },
                            label = { Text("ديزل") }
                        )
                    }
                }

                if (!fuelMode) {
                    Text("الفئة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                        items(categories) { category ->
                            FilterChip(modifier = Modifier.height(32.dp), 
                                selected = selectedCategory == category,
                                onClick = { selectedCategory = category },
                                label = { Text(category, maxLines = 1) }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        FilterChip(modifier = Modifier.height(32.dp), 
                            selected = warehousesMenuExpanded || selectedWarehouseIds.size != warehouses.size,
                            onClick = { warehousesMenuExpanded = true },
                            label = { Text("المخازن (${chartWarehouses.size})", maxLines = 1) }
                        )
                        DropdownMenu(
                            expanded = warehousesMenuExpanded,
                            onDismissRequest = { warehousesMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("تحديد الكل") },
                                onClick = { selectedWarehouseIds = warehouses.map { it.id }.toSet() }
                            )
                            DropdownMenuItem(
                                text = { Text("إلغاء الكل") },
                                onClick = { selectedWarehouseIds = emptySet() }
                            )
                            warehouses.forEach { warehouse ->
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = warehouse.id in selectedWarehouseIds,
                                                onCheckedChange = null,
                                                enabled = true
                                            )
                                            Text(warehouse.name, maxLines = 1)
                                        }
                                    },
                                    onClick = {
                                        selectedWarehouseIds = if (warehouse.id in selectedWarehouseIds) selectedWarehouseIds - warehouse.id
                                        else selectedWarehouseIds + warehouse.id
                                    }
                                )
                            }
                        }
                    }
                    Box {
                        FilterChip(modifier = Modifier.height(32.dp), 
                            selected = subUnitsMenuExpanded || selectedSubUnits.isNotEmpty(),
                            onClick = { subUnitsMenuExpanded = true },
                            label = { Text("الوحدات الفرعية (${selectedSubUnits.size})", maxLines = 1) }
                        )
                        DropdownMenu(
                            expanded = subUnitsMenuExpanded,
                            onDismissRequest = { subUnitsMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("كل الوحدات") },
                                onClick = { selectedSubUnits = emptySet() }
                            )
                            subUnitOptions.forEach { option ->
                                val label = if (option == "__NONE__") "بدون وحدة فرعية" else option
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = option in selectedSubUnits,
                                                onCheckedChange = null,
                                                enabled = true
                                            )
                                            Text(label, maxLines = 1)
                                        }
                                    },
                                    onClick = {
                                        selectedSubUnits = if (option in selectedSubUnits) selectedSubUnits - option
                                        else selectedSubUnits + option
                                    }
                                )
                            }
                        }
                    }
                    FilterChip(modifier = Modifier.height(32.dp), 
                        selected = !hideZeroStock,
                        onClick = { hideZeroStock = !hideZeroStock },
                        label = { Text(if (hideZeroStock) "إخفاء الصفر" else "إظهار الصفر") }
                    )
                }

                if (statusOptions.isNotEmpty()) {
                    Text("فلترة إضافية حسب الحالة (يمكن اختيار أكثر من حالة)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        item {
                            FilterChip(modifier = Modifier.height(32.dp), 
                                selected = selectedStatuses.isEmpty(),
                                onClick = { selectedStatuses = emptySet() },
                                label = { Text("كل الحالات") }
                            )
                        }
                        items(statusOptions) { status ->
                            FilterChip(modifier = Modifier.height(32.dp), 
                                selected = status in selectedStatuses,
                                onClick = {
                                    selectedStatuses = if (status in selectedStatuses) selectedStatuses - status
                                    else selectedStatuses + status
                                },
                                label = { Text(status, maxLines = 1) }
                            )
                        }
                    }
                }

                if (chartWarehouses.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
                        Text("اختر مخزناً واحداً على الأقل")
                    }
                } else if (chartItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (fuelMode) "لا توجد سعات خزانات تطابق نوع الوقود والفلاتر المحددة"
                            else "لا توجد أصناف تطابق الفلاتر المحددة",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Column(
                            modifier = Modifier.width(38.dp).padding(top = valueLabelHeight).height(plotHeight),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.End
                        ) {
                            for (tick in 4 downTo 0) {
                                val tickValue = maximumQuantity * tick / 4.0
                                val tickLabel = if (tickValue % 1.0 == 0.0) "%.0f".format(tickValue) else "%.1f".format(tickValue)
                                Text(tickLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Black, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            // A single Row rendered every item and animated every bar at once.
                            // LazyRow keeps only visible item groups composed for the full owner catalogue.
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().height(chartContentHeight),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                items(
                                    items = chartItems,
                                    key = { item -> item.id }
                                ) { item ->
                                    Column(
                                        modifier = Modifier.width(groupWidth).height(chartContentHeight),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().height(chartRegionHeight)
                                        ) {
                                            Canvas(
                                                modifier = Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .fillMaxWidth()
                                                    .height(plotHeight)
                                            ) {
                                                for (tick in 0..4) {
                                                    val y = size.height * tick / 4f
                                                    drawLine(
                                                        color = gridColor,
                                                        start = Offset(0f, y),
                                                        end = Offset(size.width, y),
                                                        strokeWidth = 1.dp.toPx()
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxSize().padding(horizontal = 3.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.Bottom
                                            ) {
                                                chartWarehouses.forEachIndexed { warehouseIndex, warehouse ->
                                                    val quantity = quantitiesByPair[warehouse.id to item.id] ?: 0.0
                                                    val ratio = (quantity / maximumQuantity).toFloat().coerceIn(0f, 1f)
                                                    val animatedRatio by animateFloatAsState(
                                                        targetValue = ratio * animProgress,
                                                        animationSpec = tween(
                                                            durationMillis = 850,
                                                            delayMillis = (warehouseIndex * 45).coerceAtMost(350),
                                                            easing = FastOutSlowInEasing
                                                        ),
                                                        label = "comparison_bar_${item.id}_${warehouse.id}"
                                                    )
                                                    val barColor = barPalette[warehouseIndex % barPalette.size]
                                                    val quantityLabel = if (quantity % 1.0 == 0.0) "%.0f".format(quantity) else "%.1f".format(quantity)
                                                    Box(modifier = Modifier.width(barWidth).height(chartRegionHeight)) {
                                                        Box(
                                                            modifier = Modifier.align(Alignment.BottomCenter).width(barWidth)
                                                                .height((plotHeight * animatedRatio).coerceAtLeast(2.dp))
                                                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                                                .background(Brush.verticalGradient(listOf(barColor, barColor.copy(alpha = 0.68f))))
                                                        )
                                                        Text(
                                                            text = quantityLabel,
                                                            modifier = Modifier.align(Alignment.TopCenter).offset(y = plotHeight * (1f - animatedRatio)),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Black,
                                                            color = barColor,
                                                            maxLines = 1
                                                        )
                                                    }
                                                    if (warehouseIndex < chartWarehouses.lastIndex) Spacer(modifier = Modifier.width(barGap))
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(5.dp))
                                        Text(
                                            text = item.name,
                                            modifier = Modifier.fillMaxWidth().height(xLabelHeight - 5.dp).padding(horizontal = 3.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            minLines = 2
                                        )
                                    }
                                }
                            }
                            Text(
                                text = if (fuelMode) "سعة الخزانات باللتر على المحور الأفقي حسب الصنف" else "الأصناف على المحور الأفقي",
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        text = if (fuelMode) "تنبيه: قيمة الوقود المعروضة هي مجموع سعات الخزانات المسجلة لكل آلية، وليست قياساً للوقود المتبقي داخل الخزان." else "مفتاح الرسم — لون كل عمود يمثل المخزن",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        items(chartWarehouses) { warehouse ->
                            val warehouseIndex = chartWarehouses.indexOfFirst { it.id == warehouse.id }
                            val color = barPalette[warehouseIndex.coerceAtLeast(0) % barPalette.size]
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(warehouse.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun writeWarehouseComparisonPdf(
    context: Context,
    uri: Uri,
    title: String,
    subtitle: String,
    warehouseNames: List<String>,
    rows: List<WarehouseComparisonPdfRow>
) {
    val pdf = PdfDocument()
    val pageWidth = 842
    val pageHeight = 595
    val rowsPerPage = 9
    val pageCount = maxOf(1, (rows.size + rowsPerPage - 1) / rowsPerPage)
    val paints = warehouseNames.indices.map { index ->
        PdfPaint(PdfPaint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(
                (38 + index * 61) % 210,
                (105 + index * 37) % 210,
                (178 + index * 23) % 210
            )
            style = PdfPaint.Style.FILL
        }
    }
    val titlePaint = PdfPaint(PdfPaint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        textSize = 23f
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = PdfPaint.Align.CENTER
    }
    val subtitlePaint = PdfPaint(PdfPaint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.DKGRAY
        textSize = 12f
        textAlign = PdfPaint.Align.CENTER
    }
    val labelPaint = PdfPaint(PdfPaint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        textSize = 10f
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = PdfPaint.Align.CENTER
    }
    val valuePaint = PdfPaint(PdfPaint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.DKGRAY
        textSize = 10f
        textAlign = PdfPaint.Align.CENTER
    }
    val gridPaint = PdfPaint(PdfPaint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.LTGRAY
        strokeWidth = 1f
    }
    val maxValue = rows.flatMap { it.quantities }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
    val dateLabel = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date())

    try {
        for (pageIndex in 0 until pageCount) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            val page = pdf.startPage(pageInfo)
            val canvas = page.canvas
            canvas.drawText(title, pageWidth / 2f, 38f, titlePaint)
            canvas.drawText(subtitle, pageWidth / 2f, 60f, subtitlePaint)
            canvas.drawText(dateLabel, pageWidth - 55f, 84f, subtitlePaint.apply { textAlign = PdfPaint.Align.RIGHT })

            var legendX = 50f
            val legendY = 105f
            warehouseNames.forEachIndexed { index, name ->
                val paint = paints.getOrNull(index) ?: valuePaint
                canvas.drawRect(legendX, legendY - 9f, legendX + 10f, legendY + 1f, paint)
                canvas.drawText(name.take(25), legendX + 15f, legendY, valuePaint.apply { textAlign = PdfPaint.Align.LEFT })
                legendX += (name.length.coerceAtMost(25) * 6.4f + 40f).coerceAtLeast(90f)
            }

            val from = pageIndex * rowsPerPage
            val pageRows = rows.drop(from).take(rowsPerPage)
            val top = 145f
            val bottom = 510f
            val chartHeight = bottom - top
            val left = 52f
            val right = 805f
            for (tick in 0..4) {
                val y = bottom - chartHeight * tick / 4f
                canvas.drawLine(left, y, right, y, gridPaint)
                val tickValue = maxValue * tick / 4.0
                canvas.drawText(String.format(Locale.getDefault(), "%.1f", tickValue), 30f, y + 3f, valuePaint.apply { textAlign = PdfPaint.Align.RIGHT })
            }
            val groupWidth = (right - left) / pageRows.size.coerceAtLeast(1)
            pageRows.forEachIndexed { rowIndex, row ->
                val centerX = left + groupWidth * (rowIndex + 0.5f)
                val totalBarsWidth = minOf(groupWidth * 0.74f, maxOf(12f, row.quantities.size * 24f))
                val perBarWidth = (totalBarsWidth / row.quantities.size.coerceAtLeast(1)).coerceAtMost(25f)
                row.quantities.forEachIndexed { warehouseIndex, quantity ->
                    val barHeight = (quantity / maxValue * chartHeight.toDouble()).toFloat().coerceAtLeast(if (quantity > 0) 1f else 0f)
                    val x = centerX - totalBarsWidth / 2f + warehouseIndex * perBarWidth
                    val colorPaint = paints.getOrNull(warehouseIndex) ?: valuePaint
                    canvas.drawRect(x + 1f, bottom - barHeight, x + perBarWidth - 1f, bottom, colorPaint)
                    canvas.drawText(
                        String.format(Locale.getDefault(), "%.1f", quantity),
                        x + perBarWidth / 2f,
                        (bottom - barHeight - 4f).coerceAtLeast(top - 4f),
                        valuePaint
                    )
                }
                val clippedName = if (row.itemName.length > 17) row.itemName.take(16) + "…" else row.itemName
                canvas.drawText(clippedName, centerX, bottom + 20f, labelPaint)
            }
            canvas.drawText("ورقة " + (pageIndex + 1) + " من " + pageCount, pageWidth / 2f, pageHeight - 18f, subtitlePaint)
            pdf.finishPage(page)
        }
        context.contentResolver.openOutputStream(uri, "w")?.use { output ->
            pdf.writeTo(output)
        } ?: throw IllegalStateException("تعذر فتح ملف الحفظ")
    } finally {
        pdf.close()
    }
}

@Composable
private fun RecentOperationItem(
    vWithItems: VoucherWithItems,
    dateFormat: SimpleDateFormat
) {
    val v = vWithItems.voucher
    val badgeColor = when (v.voucherType) {
        VoucherType.INWARD -> SuccessGreen
        VoucherType.TRANSFER -> InfoBlue
        VoucherType.DISBURSEMENT -> WarningOrange
    }
    val icon = when (v.voucherType) {
        VoucherType.INWARD -> Icons.Default.ArrowDownward
        VoucherType.TRANSFER -> Icons.Default.SwapHoriz
        VoucherType.DISBURSEMENT -> Icons.Default.ArrowUpward
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = badgeColor.copy(alpha = 0.15f),
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = v.voucherNumber,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = dateFormat.format(Date(v.date)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = when (v.voucherType) {
                    VoucherType.INWARD -> "توريد من: ${v.supplierName.ifEmpty { "مورد" }}"
                    VoucherType.TRANSFER -> "تحويل بين المخازن"
                    VoucherType.DISBURSEMENT -> "صرف لمستفيد: ${v.beneficiaryName.ifEmpty { "مستفيد" }}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "عدد الأصناف: ${vWithItems.items.size} | إجمالي الكمية: ${vWithItems.items.sumOf { it.quantity }}",
                style = MaterialTheme.typography.labelSmall,
                color = badgeColor,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun KpiCard(
    title: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Surface(
                shape = CircleShape,
                color = tint.copy(alpha = 0.12f),
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
