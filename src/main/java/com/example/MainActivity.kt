package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import com.example.data.model.VoucherType
import com.example.data.model.OperationAuditLog
import com.example.util.AppNotificationManager
import com.example.util.ArabicErrorFormatter
import com.example.ui.components.DeviceRoleStatusChip
import com.example.ui.components.KickedDeviceDialog
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DeviceManagementScreen
import com.example.ui.screens.AuditLogScreen
import com.example.ui.screens.ItemsScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.TransactionsScreen
import com.example.ui.screens.WarehousesScreen
import com.example.ui.theme.AppTheme
import com.example.ui.theme.SmartInventoryTheme
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningOrange
import com.example.ui.viewmodel.InventoryViewModel
import com.example.ui.viewmodel.DeviceAction
import com.example.ui.viewmodel.InventoryViewModelFactory
import com.example.ui.auth.GoogleSignInScreen
import com.example.data.cloud.SupabaseAuthClient
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser

typealias AppNavigationGuard = (() -> Unit) -> Unit

enum class AppNavDestination(val titleAr: String, val icon: ImageVector) {
    DASHBOARD("الرئيسية", Icons.Default.Dashboard),
    WAREHOUSES("المخازن", Icons.Default.Warehouse),
    ITEMS("الأصناف", Icons.Default.Inventory2),
    TRANSACTIONS("العمليات", Icons.AutoMirrored.Filled.ReceiptLong),
    REPORTS("التقارير", Icons.Default.Assessment),
    AUDIT_LOG("سجل العمليات", Icons.AutoMirrored.Filled.ReceiptLong),
    SETTINGS("الإعدادات", Icons.Default.Settings),
    DEVICES("الأجهزة", Icons.Default.Devices)
}

class MainActivity : ComponentActivity() {
    private val viewModel: InventoryViewModel by viewModels {
        InventoryViewModelFactory(application)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val currentTheme by viewModel.theme.collectAsState()
            SmartInventoryTheme(theme = currentTheme) {
                // Ensure RTL layout for Arabic
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    MainApp(viewModel = viewModel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainApp(viewModel: InventoryViewModel) {
    var showSplash by remember { mutableStateOf(true) }
    var currentDestination by remember { mutableStateOf(AppNavDestination.DASHBOARD) }
    var transactionFilterPreset by remember { mutableStateOf<VoucherType?>(null) }
    var personnelReportsTab by remember { mutableStateOf(false) }
    var activeNavigationGuard by remember { mutableStateOf<AppNavigationGuard?>(null) }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val navigationScope = rememberCoroutineScope()

    fun navigateAfterGuard(destination: AppNavDestination) {
        val continueNavigation = {
            personnelReportsTab = false
            currentDestination = destination
        }
        val guard = activeNavigationGuard
        if (guard == null) continueNavigation() else guard(continueNavigation)
    }

    fun navigateTo(destination: AppNavDestination) {
        if (destination == AppNavDestination.REPORTS) {
            viewModel.checkPermission(
                action = DeviceAction.VIEW_REPORTS,
                onDenied = { navigationScope.launch { snackbarHostState.showSnackbar("لا تملك صلاحية عرض التقارير لأي مخزن.") } }
            ) {
                navigateAfterGuard(destination)
            }
        } else {
            navigateAfterGuard(destination)
        }
    }
    val stockSnapshot by viewModel.stockSnapshot.collectAsState()
    val currentTheme by viewModel.theme.collectAsState()
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val isSubConnected by viewModel.isSubConnected.collectAsState()
    val isCloudConnected by viewModel.isCloudConnected.collectAsState()
    val isOperationInProgress by viewModel.isOperationInProgress.collectAsState()
    val isSyncingNow by viewModel.isSyncingNow.collectAsState()
    val lastSyncError by viewModel.lastSyncError.collectAsState()
    val lastSyncAt by viewModel.lastSyncAt.collectAsState()

    // Realtime is the fast path. While the Activity is visible, run a short
    // authenticated reconciliation loop to recover missed socket events.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.setForegroundCollaborationSyncEnabled(true)
                Lifecycle.Event.ON_STOP -> viewModel.setForegroundCollaborationSyncEnabled(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            viewModel.setForegroundCollaborationSyncEnabled(true)
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setForegroundCollaborationSyncEnabled(false)
        }
    }
    val securityDashboard by viewModel.securityDashboard.collectAsState()
    val securityDashboardLoading by viewModel.securityDashboardLoading.collectAsState()
    val isResolvingSecurityIssues by viewModel.isResolvingSecurityIssues.collectAsState()
    val securityDashboardError by viewModel.securityDashboardError.collectAsState()
    val lastCloudBackupAt by viewModel.lastCloudBackupAt.collectAsState()
    val lastCloudBackupName by viewModel.lastCloudBackupName.collectAsState()
    val autoBackupNeedsConsent by viewModel.autoBackupNeedsConsent.collectAsState()
    val kickedAlertMessage by viewModel.kickedAlertMessage.collectAsState()
    val operationAuditLogs by viewModel.operationAuditLogs.collectAsState()
    val personnelRecords by viewModel.personnelRecords.collectAsState()
    val personnelLookupOptions by viewModel.personnelLookupOptions.collectAsState()
    val dashboardPersonnelWarehouseId = remember(stockSnapshot?.warehouses, personnelRecords, personnelLookupOptions) {
        stockSnapshot?.warehouses
            ?.filter { it.name.trim().equals("البشرية", ignoreCase = true) }
            ?.maxWithOrNull(
                compareBy(
                    { warehouse -> personnelRecords.count { it.warehouseId == warehouse.id } },
                    { warehouse -> personnelLookupOptions.count { it.warehouseId == warehouse.id } },
                    { it.createdAt },
                    { it.id }
                )
            )?.id
    }
    val linkedSubDevices by viewModel.linkedSubDevices.collectAsState()
    val currentDeviceName by viewModel.deviceName.collectAsState()
    var showOperationLoading by remember { mutableStateOf(false) }

    LaunchedEffect(isOperationInProgress, isSyncingNow, lastSyncError) {
        val busy = isOperationInProgress || isSyncingNow
        if (!busy) {
            showOperationLoading = false
        } else {
            showOperationLoading = true
            delay(10_000)
            if (isOperationInProgress || isSyncingNow) {
                showOperationLoading = false
                val reason = lastSyncError?.takeIf { it.isNotBlank() }
                    ?: "لم تكتمل العملية خلال 10 ثوانٍ. تم إخفاء شاشة التحميل؛ تحقق من الاتصال وحاول مرة أخرى."
                snackbarHostState.showSnackbar(reason)
            }
        }
    }

    var hasAskedNotificationPermission by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(showSplash) {
        if (!showSplash && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasAskedNotificationPermission) {
            hasAskedNotificationPermission = true
            if (!AppNotificationManager.hasNotificationPermission(context)) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(showSplash, isMainDevice) {
        if (!showSplash && isMainDevice) {
            // The reserved personnel warehouse is part of the owner's workspace,
            // so create it during normal startup even before the user opens Warehouses.
            viewModel.ensurePersonnelWarehouse()
        }
    }

    LaunchedEffect(currentDestination, isMainDevice, showSplash) {
        if (!showSplash && currentDestination == AppNavDestination.DASHBOARD && isMainDevice) {
            viewModel.refreshSecurityDashboard()
        }
    }

    // Refresh the sub-device session whenever the user changes screens.
    // The ViewModel serializes this with the background one-second sync loop.
    LaunchedEffect(currentDestination, isSubConnected, isMainDevice) {
        if (!isMainDevice && isSubConnected && !showSplash) {
            viewModel.syncOnNavigation()
        }
    }

    // Handle ViewModel snackbar messages
    LaunchedEffect(Unit) {
        viewModel.userMessage.collect { message ->
            snackbarHostState.showSnackbar(ArabicErrorFormatter.translate(message))
        }
    }

    // Show immediate notification when kicked from Main Device
    if (!showSplash && kickedAlertMessage != null) {
        KickedDeviceDialog(
            message = kickedAlertMessage!!,
            onDismiss = { viewModel.dismissKickedAlert() }
        )
    }

    // Handle Back Press on Subscreens
    BackHandler(enabled = !showSplash && currentDestination != AppNavDestination.DASHBOARD) {
        navigateTo(AppNavDestination.DASHBOARD)
    }

    if (showSplash) {
        SplashScreen(
            onSplashFinished = { showSplash = false }
        )
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isExpandedWidth = maxWidth >= 700.dp
            // Do not reserve the bottom navigation bar while the IME is visible.
            val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

            Scaffold(
                snackbarHost = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)
                        ) { data ->
                            Snackbar(
                                snackbarData = data,
                                modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
                                shape = RoundedCornerShape(20.dp),
                                containerColor = Color(0xFF263548),
                                contentColor = Color.White,
                                actionColor = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                },
                topBar = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                    ) {
                        CenterAlignedTopAppBar(
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = CircleShape,
                                        modifier = Modifier.size(32.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Image(
                                            painter = painterResource(id = R.drawable.ic_warehouse_launcher_fg),
                                            contentDescription = null,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(CircleShape)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "مخزني الذكي",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            navigationIcon = {
                                val syncReady = FirebaseAuth.getInstance().currentUser != null &&
                                    ((isMainDevice && isCloudConnected && lastSyncError.isNullOrBlank()) ||
                                        (isSubConnected && isCloudConnected && lastSyncError.isNullOrBlank()))
                                IconButton(
                                    onClick = { navigateTo(AppNavDestination.DEVICES) },
                                    modifier = Modifier.testTag("top_bar_sync_status_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Hub,
                                        contentDescription = "إعدادات ربط الأجهزة",
                                        tint = if (syncReady) SuccessGreen else WarningOrange
                                    )
                                }
                            },
                            actions = {
                                // Quick Theme Switcher Action
                                var themeMenuExpanded by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(
                                        onClick = { themeMenuExpanded = true },
                                        modifier = Modifier.testTag("top_bar_theme_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Palette,
                                            contentDescription = "تغيير الثيم",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = themeMenuExpanded,
                                        onDismissRequest = { themeMenuExpanded = false }
                                    ) {
                                        AppTheme.values().forEach { thm ->
                                            DropdownMenuItem(
                                                text = {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(16.dp)
                                                                .background(Color(thm.primaryColorHex), CircleShape)
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                            text = thm.titleAr,
                                                            fontWeight = if (currentTheme == thm) FontWeight.Bold else FontWeight.Normal
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    viewModel.setTheme(thm)
                                                    themeMenuExpanded = false
                                                }
                                            )
                                        }
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            )
                        )

                        // Cloud connection status (Click opens device management)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { navigateTo(AppNavDestination.DEVICES) }
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DeviceRoleStatusChip(
                                isMainDevice = isMainDevice,
                                permissions = devicePermissions,
                                modifier = Modifier.weight(1f)
                            )
                            val linkLabel = when {
                                isMainDevice && isCloudConnected && lastSyncError.isNullOrBlank() ->
                                    "🌐 اتصال الخدمة السحابية مؤكد"
                                isMainDevice && !lastSyncError.isNullOrBlank() ->
                                    "⚠️ تعذر الاتصال بالخدمة السحابية"
                                isMainDevice && FirebaseAuth.getInstance().currentUser != null ->
                                    "⏳ لم يتم التحقق من الاتصال السحابي"
                                isMainDevice ->
                                    "⚠️ سجّل الدخول بحساب Google"
                                isSubConnected && isCloudConnected && lastSyncError.isNullOrBlank() ->
                                    "🔗 مرتبط بالخدمة السحابية"
                                isSubConnected ->
                                    "⚠️ غير مرتبط بالخدمة السحابية"
                                else ->
                                    "⚠️ بانتظار موافقة الربط"
                            }
                            Text(
                                text = linkLabel,
                                modifier = Modifier.weight(1f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.End,
                                fontWeight = FontWeight.Medium,
                                color = if (
                                    (isMainDevice && isCloudConnected && lastSyncError.isNullOrBlank()) ||
                                        (isSubConnected && isCloudConnected && lastSyncError.isNullOrBlank())
                                ) SuccessGreen else WarningOrange
                            )
                        }
                    }
                },
                bottomBar = {
                    if (!isExpandedWidth && !imeVisible) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 8.dp
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppNavDestination.values().forEach { destination ->
                                    val isSelected = currentDestination == destination
                                    NavigationBarItem(
                                        selected = isSelected,
                                        onClick = {
                                            if (destination == AppNavDestination.TRANSACTIONS) transactionFilterPreset = null
                                            navigateTo(destination)
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = destination.icon,
                                                contentDescription = destination.titleAr,
                                                modifier = Modifier.size(if (isSelected) 24.dp else 21.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = destination.titleAr,
                                                fontSize = 10.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1
                                            )
                                        },
                                        modifier = Modifier.width(82.dp).testTag("nav_item_${destination.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isExpandedWidth) {
                        NavigationRail(
                            modifier = Modifier.fillMaxHeight(),
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            Spacer(modifier = Modifier.size(8.dp))
                            AppNavDestination.values().forEach { destination ->
                                val isSelected = currentDestination == destination
                                NavigationRailItem(
                                    selected = isSelected,
                                    onClick = {
                                        if (destination == AppNavDestination.TRANSACTIONS) {
                                            transactionFilterPreset = null
                                        }
                                        navigateTo(destination)
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = destination.icon,
                                            contentDescription = destination.titleAr
                                        )
                                    },
                                    label = { Text(destination.titleAr, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        AnimatedContent(
                            targetState = currentDestination,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "screen_transition"
                        ) { destination ->
                            when (destination) {
                                AppNavDestination.DASHBOARD -> DashboardScreen(
                                    snapshot = stockSnapshot,
                                    warehouseItemSerialSummaries = viewModel.warehouseItemSerialSummaries,
                                    operationAuditLogs = operationAuditLogs,
                                    personnelRecords = personnelRecords,
                                    personnelLookupOptions = personnelLookupOptions,
                                    canSavePersonnelReports = isMainDevice || devicePermissions.warehousePermissions.any { grant ->
                                        grant.canSavePersonnelReports && grant.warehouseId == dashboardPersonnelWarehouseId
                                    },
                                    onAuthorizePersonnelReportExport = { warehouseId, onAllowed ->
                                        viewModel.authorizePersonnelReportExport(
                                            warehouseId = warehouseId,
                                            armingOnly = false,
                                            onAllowed = onAllowed
                                        )
                                    },
                                    linkedSubDevices = linkedSubDevices,
                                    isMainDevice = isMainDevice,
                                    devicePermissions = devicePermissions,
                                    currentDeviceName = currentDeviceName,
                                    isCloudConnected = isCloudConnected,
                                    isSyncing = isSyncingNow,
                                    isOperationInProgress = isOperationInProgress,
                                    lastSyncError = lastSyncError,
                                    lastSyncAt = lastSyncAt,
                                    securityDashboard = securityDashboard,
                                    securityDashboardLoading = securityDashboardLoading,
                                    securityDashboardError = securityDashboardError,
                                    lastCloudBackupAt = lastCloudBackupAt,
                                    lastCloudBackupName = lastCloudBackupName,
                                    autoBackupNeedsConsent = autoBackupNeedsConsent,
                                    isResolvingSecurityIssues = isResolvingSecurityIssues,
                                    onRefreshSecurityDashboard = { viewModel.refreshSecurityDashboard() },
                                    onResolveSecurityIssues = { viewModel.resolveSecurityIssues() },
                                    onNavigateToAuditLog = {
                                        currentDestination = AppNavDestination.AUDIT_LOG
                                    },
                                    onNavigateToTransactions = {
                                        transactionFilterPreset = null
                                        currentDestination = AppNavDestination.TRANSACTIONS
                                    },
                                    onNavigateToInward = {
                                        transactionFilterPreset = VoucherType.INWARD
                                        currentDestination = AppNavDestination.TRANSACTIONS
                                    },
                                    onNavigateToWarehouses = {
                                        currentDestination = AppNavDestination.WAREHOUSES
                                    },
                                    onNavigateToItems = {
                                        currentDestination = AppNavDestination.ITEMS
                                    }
                                )
                                AppNavDestination.WAREHOUSES -> WarehousesScreen(
                                    viewModel = viewModel,
                                    snapshot = stockSnapshot,
                                    onNavigationGuardChanged = { guard -> activeNavigationGuard = guard },
                                    onOpenPersonnelReports = {
                                        viewModel.checkPermission(
                                            action = DeviceAction.VIEW_REPORTS,
                                            onDenied = { navigationScope.launch { snackbarHostState.showSnackbar("لا تملك صلاحية عرض التقارير لأي مخزن.") } }
                                        ) {
                                            personnelReportsTab = true
                                            currentDestination = AppNavDestination.REPORTS
                                        }
                                    }
                                )
                                AppNavDestination.ITEMS -> ItemsScreen(
                                    viewModel = viewModel,
                                    snapshot = stockSnapshot
                                )
                                AppNavDestination.TRANSACTIONS -> TransactionsScreen(
                                    viewModel = viewModel,
                                    snapshot = stockSnapshot,
                                    initialTypeFilter = transactionFilterPreset
                                )
                                AppNavDestination.REPORTS -> ReportsScreen(
                                    viewModel = viewModel,
                                    snapshot = stockSnapshot,
                                    initialPersonnelTab = personnelReportsTab,
                                    onOpenPersonnelReports = { personnelReportsTab = true },
                                    onShowInventoryReports = { personnelReportsTab = false }
                                )
                                AppNavDestination.AUDIT_LOG -> AuditLogScreen(
                                    viewModel = viewModel,
                                    isMainDevice = isMainDevice,
                                    currentDeviceName = currentDeviceName,
                                    snapshot = stockSnapshot
                                )
                                AppNavDestination.SETTINGS -> SettingsScreen(
                                    viewModel = viewModel
                                )
                                AppNavDestination.DEVICES -> DeviceManagementScreen(viewModel = viewModel)
                            }
                        }
                    }
                }
            }
        }

        if (showOperationLoading) {
            Dialog(
                onDismissRequest = { },
                properties = DialogProperties(
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false
                )
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 8.dp,
                    shadowElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(30.dp),
                            strokeWidth = 3.dp
                        )
                        Column {
                            Text(
                                "جارٍ تنفيذ العملية",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "يرجى الانتظار حتى اكتمال الحفظ والمزامنة",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
